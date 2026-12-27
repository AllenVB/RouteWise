package com.routewise.optimization;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Plan vs. reality, part one: how long a delivery actually takes at an address.
 *
 * <p>There is no live GPS (architecture §4), so the service time is read from the
 * courier's taps: the gap between closing the previous stop and closing this one,
 * minus the planned drive between them. It is measured only when the previous
 * closed stop is the planned predecessor — otherwise the drive in between is
 * unknown — and not across the break.
 *
 * <p>The gap itself is kept too: {@link TrafficLearner} splits it into drive and door
 * time per hour of day.
 *
 * <p>The next plan uses the median of the last {@value #RECENT} observations of an
 * address once there are {@value #MIN_OBSERVATIONS}, clamped to a sane range;
 * until then the shipment's own estimate stands.
 */
@Component
public class ServiceTimeLearner {

    static final int RECENT = 10;
    static final int MIN_OBSERVATIONS = 2;
    static final int MIN_S = 60;
    static final int MAX_S = 1800;
    /** Longer than this between two taps is not a delivery but a gap in the day. */
    static final long MAX_OBSERVED_S = 3600;

    private final RouteStopRepository stops;

    public ServiceTimeLearner(RouteStopRepository stops) {
        this.stops = stops;
    }

    /**
     * Records the observed service time on {@code closing}, if it can be measured.
     * Call before the stop is closed.
     *
     * @param all every stop of the route, {@code closing} included
     */
    public void observe(PlannedRoute route, RouteStop closing, List<RouteStop> all, Instant now) {
        RouteStop prev = all.stream()
                .filter(RouteStop::isVisited)
                .filter(s -> s.getActualArrival() != null)
                .max(Comparator.comparing(RouteStop::getActualArrival).thenComparing(RouteStop::getSequenceNo))
                .orElse(null);
        if (prev == null || closing.getDurationFromPrevS() == null
                || prev.getSequenceNo() != closing.getSequenceNo() - 1
                || prev.getSequenceNo().equals(route.getBreakAfterSeq())) {
            return;
        }
        long gap = Duration.between(prev.getActualArrival(), now).toSeconds();
        if (gap < 0 || gap > MAX_OBSERVED_S) {
            return;
        }
        // Aralığın kendisi trafik öğrenmesine gider — işareti ne olursa olsun, yoksa yalnızca
        // yavaş bacaklar kalır ve çarpan yukarı kayar (TrafficLearner).
        closing.observeGap((int) gap);
        long observed = gap - closing.getDurationFromPrevS();
        if (observed >= 0) {
            closing.observeService((int) observed);
        }
    }

    /** Learned service time in seconds per address; addresses without enough history are absent. */
    public Map<Long, Integer> learned(Collection<Long> addressIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (addressIds.isEmpty()) {
            return out;
        }
        for (Object[] row : stops.learnedServiceTimes(addressIds, RECENT, MIN_OBSERVATIONS)) {
            long median = Math.round(((Number) row[1]).doubleValue());
            out.put(((Number) row[0]).longValue(), (int) Math.clamp(median, MIN_S, MAX_S));
        }
        return out;
    }
}
