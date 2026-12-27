package com.routewise.optimization;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Plan vs. reality, part two: how much slower than free flow the roads are, by hour of day.
 *
 * <p>Without live GPS the only measurement is the gap between two closes in planned order
 * ({@link ServiceTimeLearner}): {@code gap = door time + drive}. One gap cannot be split
 * into the two, but many can: within an hour of the day,
 * <pre>gap = s + m × t</pre>
 * where {@code t} is the leg's free-flow time. Long and short legs separate them — the slope
 * {@code m} (ordinary least squares) is how much a free-flow second really takes, the
 * intercept {@code s} the average time at the door. Learning stands on free-flow {@code t},
 * never on the plan's own traffic-stretched legs, so a learned factor cannot feed itself.
 *
 * <p>Few observations make a noisy slope, so it is pulled towards 1 (free flow):
 * {@code factor = (n·m + k) / (n + k)} with prior weight {@code k}, then clamped. An hour
 * with too few observations, or with legs all about the same length (no slope to read),
 * stays at 1. With no hour learned at all the optimizer gets no profile — exactly the
 * free-flow plan of before.
 */
@Component
public class TrafficLearner {

    static final int HOURS = 24;

    private final RouteStopRepository stops;
    private final TrafficProperties props;
    private final Clock clock;

    public TrafficLearner(RouteStopRepository stops, TrafficProperties props, Clock clock) {
        this.stops = stops;
        this.props = props;
        this.clock = clock;
    }

    /** A close-to-close gap: {@code hour} is the local hour the leg started in. */
    public record Observation(int hour, double freeFlowS, double gapS) {}

    /**
     * @param slope     raw least-squares slope; null when the hour has too little to read one
     * @param doorTimeS the intercept: average time at the door in that hour; null like the slope
     * @param factor    what the plan uses: shrunk towards 1 and clamped; 1 when not learned
     */
    public record HourFit(int hour, int observations, Double slope, Double doorTimeS, double factor) {

        @JsonProperty("learned")
        public boolean learned() {
            return slope != null;
        }
    }

    /** @param hours all 24 hours, in order */
    public record Profile(boolean enabled, int lookbackDays, List<HourFit> hours) {

        /** The 24 factors to send, or null to plan with free flow (off, or nothing learned). */
        public List<Double> factorsOrNull() {
            if (!enabled || hours.stream().noneMatch(HourFit::learned)) {
                return null;
            }
            return hours.stream().map(HourFit::factor).toList();
        }
    }

    @Transactional(readOnly = true)
    public Profile profile() {
        if (!props.enabled()) {
            return new Profile(false, props.lookbackDays(), fit(List.of(), props));
        }
        Instant since = clock.instant().minus(Duration.ofDays(props.lookbackDays()));
        List<Observation> obs = new ArrayList<>();
        for (Object[] row : stops.trafficObservations(since, clock.getZone().getId())) {
            obs.add(new Observation(((Number) row[0]).intValue(), ((Number) row[1]).doubleValue(),
                    ((Number) row[2]).doubleValue()));
        }
        return new Profile(true, props.lookbackDays(), fit(obs, props));
    }

    /** The 24 factors for an optimizer request, or null for free flow. */
    public List<Double> factors() {
        return profile().factorsOrNull();
    }

    static List<HourFit> fit(List<Observation> observations, TrafficProperties p) {
        List<List<Observation>> byHour = new ArrayList<>(Collections.nCopies(HOURS, null));
        for (int h = 0; h < HOURS; h++) {
            byHour.set(h, new ArrayList<>());
        }
        for (Observation o : observations) {
            if (o.hour() >= 0 && o.hour() < HOURS) {
                byHour.get(o.hour()).add(o);
            }
        }
        List<HourFit> out = new ArrayList<>(HOURS);
        for (int h = 0; h < HOURS; h++) {
            out.add(fitHour(h, byHour.get(h), p));
        }
        return out;
    }

    static HourFit fitHour(int hour, List<Observation> obs, TrafficProperties p) {
        int n = obs.size();
        if (n < p.minObservations()) {
            return new HourFit(hour, n, null, null, 1.0);
        }
        double meanT = obs.stream().mapToDouble(Observation::freeFlowS).average().orElse(0);
        double meanG = obs.stream().mapToDouble(Observation::gapS).average().orElse(0);
        double varT = 0;
        double cov = 0;
        for (Observation o : obs) {
            double dt = o.freeFlowS() - meanT;
            varT += dt * dt;
            cov += dt * (o.gapS() - meanG);
        }
        varT /= n;
        cov /= n;
        double spread = p.minLegSpreadS();
        if (varT <= 0 || varT < spread * spread) {
            return new HourFit(hour, n, null, null, 1.0);
        }
        double slope = cov / varT;
        double door = meanG - slope * meanT;
        double shrunk = (n * slope + p.priorWeight()) / (n + p.priorWeight());
        double factor = Math.clamp(shrunk, p.minFactor(), p.maxFactor());
        return new HourFit(hour, n, round(slope), round(door), round(factor));
    }

    private static double round(double x) {
        return Math.round(x * 1000) / 1000.0;
    }
}
