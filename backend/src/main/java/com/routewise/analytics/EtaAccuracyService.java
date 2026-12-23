package com.routewise.analytics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.routewise.analytics.AnalyticsRepository.ClosedStop;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Plan vs. reality, part two: how well the planned arrival times held.
 *
 * <p>The courier's tap closes a stop <i>after</i> the delivery, while the ETA is the
 * arrival. So a stop is compared at its planned <b>closing</b>: ETA + the service time
 * the plan counted. The deviation is {@code closed − (eta + planned service)} in minutes,
 * positive when late; within ±{@value #TOLERANCE_MIN} minutes counts as on time.
 *
 * <p>Delivered stops only: a failed stop's tap says when the courier gave up, not when
 * a delivery would have ended. Time-window compliance estimates the moment at the door
 * the same way (closing minus planned service).
 */
@Service
public class EtaAccuracyService {

    static final int TOLERANCE_MIN = 15;
    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 366;

    private final AnalyticsRepository repo;
    private final Clock clock;

    public EtaAccuracyService(AnalyticsRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    /**
     * @param meanMin       signed mean deviation, minutes (positive = later than planned)
     * @param medianAbsMin  median of the absolute deviation
     * @param p90AbsMin     90th percentile of the absolute deviation
     */
    public record Deviation(int stops, int onTime, int early, int late, Double onTimePct, Double meanMin,
                            Double medianAbsMin, Double p90AbsMin) {}

    public record CourierAccuracy(Long courierId, String courierName, Deviation deviation,
                                  Double meanObservedServiceMin) {}

    /** By the planned hour of arrival: does the plan drift as the day goes on? */
    public record HourAccuracy(int hour, int stops, double meanMin) {}

    public record WindowCompliance(int withWindow, int inside, Double insidePct) {}

    /**
     * @param observedServiceStops delivered stops whose time at the door could be measured
     */
    public record EtaAccuracy(LocalDate from, LocalDate to, int toleranceMin, Deviation overall,
                              List<CourierAccuracy> couriers, List<HourAccuracy> byHour, WindowCompliance windows,
                              int observedServiceStops, Double meanObservedServiceMin, Double meanPlannedServiceMin) {}

    @Transactional(readOnly = true)
    public EtaAccuracy report(LocalDate from, LocalDate to) {
        LocalDate end = to == null ? LocalDate.now(clock) : to;
        LocalDate start = from == null ? end.minusDays(DEFAULT_DAYS) : from;
        if (start.isAfter(end)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Başlangıç tarihi bitişten sonra olamaz.");
        }
        if (ChronoUnit.DAYS.between(start, end) > MAX_DAYS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aralık en fazla 1 yıl olabilir.");
        }
        return summarize(start, end, repo.deliveredStops(start, end), clock.getZone());
    }

    static EtaAccuracy summarize(LocalDate from, LocalDate to, List<ClosedStop> stops, ZoneId zone) {
        List<Double> all = new ArrayList<>();
        Map<Long, List<ClosedStop>> byCourier = new LinkedHashMap<>();
        Map<Integer, List<Double>> byHour = new TreeMap<>();
        int withWindow = 0;
        int inside = 0;
        List<Double> observed = new ArrayList<>();
        List<Double> planned = new ArrayList<>();
        for (ClosedStop s : stops) {
            double dev = deviationMin(s);
            all.add(dev);
            byCourier.computeIfAbsent(s.courierId(), k -> new ArrayList<>()).add(s);
            byHour.computeIfAbsent(s.eta().atZone(zone).getHour(), k -> new ArrayList<>()).add(dev);
            planned.add(plannedServiceS(s) / 60.0);
            if (s.observedServiceS() != null) {
                observed.add(s.observedServiceS() / 60.0);
            }
            if (s.windowStart() != null && s.windowEnd() != null) {
                withWindow++;
                LocalTime door = s.closedAt().minusSeconds(plannedServiceS(s)).atZone(zone).toLocalTime();
                if (!door.isBefore(s.windowStart()) && !door.isAfter(s.windowEnd())) {
                    inside++;
                }
            }
        }
        List<CourierAccuracy> couriers = byCourier.values().stream()
                .map(list -> new CourierAccuracy(list.get(0).courierId(), list.get(0).courierName(),
                        deviation(list.stream().map(EtaAccuracyService::deviationMin).toList()),
                        mean(list.stream().filter(s -> s.observedServiceS() != null)
                                .map(s -> s.observedServiceS() / 60.0).toList())))
                .sorted(Comparator.comparing((CourierAccuracy c) -> c.deviation().stops()).reversed())
                .toList();
        List<HourAccuracy> hours = byHour.entrySet().stream()
                .map(e -> new HourAccuracy(e.getKey(), e.getValue().size(), round(mean(e.getValue()))))
                .toList();
        return new EtaAccuracy(from, to, TOLERANCE_MIN, deviation(all), couriers, hours,
                new WindowCompliance(withWindow, inside, pct(inside, withWindow)),
                observed.size(), roundOrNull(mean(observed)), roundOrNull(mean(planned)));
    }

    static double deviationMin(ClosedStop s) {
        Instant plannedClose = s.eta().plusSeconds(plannedServiceS(s));
        return Duration.between(plannedClose, s.closedAt()).toSeconds() / 60.0;
    }

    private static int plannedServiceS(ClosedStop s) {
        return s.plannedServiceS() != null ? s.plannedServiceS() : s.serviceTimeMin() * 60;
    }

    static Deviation deviation(List<Double> devs) {
        int onTime = 0;
        int early = 0;
        int late = 0;
        for (double d : devs) {
            if (d < -TOLERANCE_MIN) {
                early++;
            } else if (d > TOLERANCE_MIN) {
                late++;
            } else {
                onTime++;
            }
        }
        List<Double> abs = devs.stream().map(Math::abs).sorted().toList();
        return new Deviation(devs.size(), onTime, early, late, pct(onTime, devs.size()), roundOrNull(mean(devs)),
                roundOrNull(percentile(abs, 0.5)), roundOrNull(percentile(abs, 0.9)));
    }

    /** Nearest-rank percentile of a sorted list; null when empty. */
    static Double percentile(List<Double> sorted, double q) {
        if (sorted.isEmpty()) {
            return null;
        }
        int rank = (int) Math.ceil(q * sorted.size());
        return sorted.get(Math.max(0, rank - 1));
    }

    private static Double mean(List<Double> xs) {
        return xs.isEmpty() ? null : xs.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
    }

    private static Double pct(int part, int whole) {
        return whole == 0 ? null : round(100.0 * part / whole);
    }

    private static double round(double x) {
        return Math.round(x * 10) / 10.0;
    }

    private static Double roundOrNull(Double x) {
        return x == null ? null : round(x);
    }
}
