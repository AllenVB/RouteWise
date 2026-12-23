package com.routewise.optimization;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;

import com.routewise.depot.Depot;
import com.routewise.shipment.Shipment;

/**
 * Turns wall-clock rules into the optimizer's "seconds from departure".
 *
 * <p>The optimizer knows no dates: a time window, the break and every arrival are
 * seconds from the moment the vehicle leaves. A plan leaves at the depot's opening
 * time; a reroute leaves "now", so the same window can start in the past (negative
 * seconds) — which the optimizer accepts and simply cannot be early for.
 */
public final class StopTiming {

    private StopTiming() {}

    /** Seconds from {@code base} to {@code time} on {@code day}; null if no time. */
    public static Double secondsFrom(Instant base, LocalDate day, LocalTime time, ZoneId zone) {
        if (time == null) {
            return null;
        }
        return (double) Duration.between(base, day.atTime(time).atZone(zone).toInstant()).toSeconds();
    }

    /** Learned service time of the shipment's address, or its own estimate. */
    public static double serviceS(Shipment s, Map<Long, Integer> learned) {
        Integer known = learned.get(s.getAddressId());
        return known != null ? known : s.getServiceTimeMin() * 60.0;
    }

    /**
     * Break for a route leaving at {@code base} on a plan that left at {@code departure}:
     * the depot's break time is fixed to the plan's day, so a reroute after it means the
     * break is already behind (null).
     */
    public static Double breakAtS(Depot depot, Instant departure, Instant base) {
        Double at = depot.breakAtS();
        if (at == null) {
            return null;
        }
        double left = at - Duration.between(departure, base).toSeconds();
        return left > 0 ? left : null;
    }

    public static Double breakDurationS(Depot depot) {
        int min = depot.breakMinutes();
        return min == 0 ? null : min * 60.0;
    }

    /**
     * Where a planned arrival falls against the shipment's window, in whole minutes:
     * negative early, positive late, 0 inside; null without a window or an ETA.
     */
    public static Integer windowOffsetMin(Instant eta, LocalTime start, LocalTime end, ZoneId zone) {
        if (eta == null || start == null || end == null) {
            return null;
        }
        LocalDate day = eta.atZone(zone).toLocalDate();
        Instant from = day.atTime(start).atZone(zone).toInstant();
        Instant to = day.atTime(end).atZone(zone).toInstant();
        if (eta.isBefore(from)) {
            return (int) -Math.ceil(Duration.between(eta, from).toSeconds() / 60.0);
        }
        if (eta.isAfter(to)) {
            return (int) Math.ceil(Duration.between(to, eta).toSeconds() / 60.0);
        }
        return 0;
    }

    public static Integer maxStops(Depot depot) {
        return depot.getMaxStopsPerRoute() == null ? null : depot.getMaxStopsPerRoute().intValue();
    }
}
