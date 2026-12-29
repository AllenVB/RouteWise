package com.routewise.optimization;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;

public final class RunDtos {

    private RunDtos() {}

    /**
     * Every field optional.
     *
     * @param algorithm          default ROUTEWISE
     * @param vehicleId          plan with this one vehicle only (single-vehicle scenario);
     *                           default: the whole active fleet
     * @param randomSeed         ROUTEWISE only; drawn by the optimizer when absent and
     *                           returned either way
     * @param warmStartFromRunId ROUTEWISE only; continue from that run of the same plan
     *                           so only routes that receive new stops change
     * @param goal               ROUTEWISE only; what to minimise, default COST; AUTO picks
     *                           it from the day's shipment count
     */
    public record OptimizeRequest(Algorithm algorithm, Long vehicleId, Long randomSeed,
                                  Long warmStartFromRunId, Goal goal) {

        public OptimizeRequest(Algorithm algorithm, Long vehicleId, Long randomSeed, Long warmStartFromRunId) {
            this(algorithm, vehicleId, randomSeed, warmStartFromRunId, null);
        }
    }

    /**
     * Result of {@code POST /plans/{id}/optimize}.
     *
     * <p>{@code savingsPct} is on real money ({@code totalCostTry}: fuel + driver +
     * vehicle fixed cost) against the naive baseline; {@code distanceSavingsPct}
     * is kept because distance is what the map shows. {@code priorityPenalty} is
     * the objective's lateness term — it steers the algorithm but is not money
     * and is never part of the cost.
     */
    public record OptimizeResponse(
            Long runId,
            Algorithm algorithm,
            boolean isApplied,
            BigDecimal totalDistanceM,
            Integer totalDurationS,
            BigDecimal totalFuelL,
            /** Estimated CO₂ of that fuel, kg ({@code routewise.emissions}). */
            BigDecimal totalCo2Kg,
            BigDecimal totalCostTry,
            Short vehicleCount,
            Integer computationTimeMs,
            Long randomSeed,
            BigDecimal priorityPenalty,
            BaselineSummary baseline,
            String baselineError,
            BigDecimal savingsPct,
            BigDecimal distanceSavingsPct,
            List<RouteSummary> routes,
            List<ExcludedShipment> excluded,
            Goal goal) {}

    /**
     * The thresholds behind {@link Goal#AUTO}, for showing the rule to the user.
     * {@code fastAbove} is null when the fastest goal is never picked automatically;
     * {@code costPriority}: in the balanced goal 1% of cost weighs as much as this many % of time.
     */
    public record GoalPolicy(int economyBelow, Integer fastAbove, double costPriority) {}

    public record BaselineSummary(
            Long runId,
            Algorithm algorithm,
            BigDecimal totalDistanceM,
            Integer totalDurationS,
            BigDecimal totalCostTry) {}

    public record RouteSummary(Long id, Long vehicleId, Long courierId, int stopCount) {}

    /**
     * A shipment the run left out, and why.
     *
     * @param reason {@code ADDRESS_NOT_VERIFIED} — address not approved (or moved
     *               since); {@code NO_ROAD_NODE} — approved but never snapped to the
     *               road graph (a record written outside the verification flow);
     *               {@code UNREACHABLE} — no road from the depot and back
     */
    public record ExcludedShipment(Long shipmentId, String orderNumber, String reason) {}

    /**
     * @param makespanS  when the day ends: the longest route (last vehicle back), seconds; null without routes
     * @param totalCo2Kg estimated CO₂ of the run's fuel ({@code routewise.emissions})
     */
    public record RunSummary(
            Long runId,
            Long planId,
            Algorithm algorithm,
            boolean isApplied,
            boolean isBaseline,
            BigDecimal totalDistanceM,
            Integer totalDurationS,
            BigDecimal totalFuelL,
            BigDecimal totalCostTry,
            Short vehicleCount,
            Integer computationTimeMs,
            Long randomSeed,
            Instant createdAt,
            Integer makespanS,
            BigDecimal totalCo2Kg,
            WindowFit windows) {}

    /**
     * How a run keeps the customers' time windows: {@code stops} planned stops have a window,
     * {@code outside} of them arrive early or late, {@code offMinutes} in total. Soft windows
     * cost a penalty in the optimizer, not money, so a run that keeps more of them can be a
     * little dearer; this is what it bought.
     */
    public record WindowFit(int stops, int outside, int offMinutes) {

        public static final WindowFit NONE = new WindowFit(0, 0, 0);
    }

    /**
     * {@code geometryAvailable=false} means the optimizer could not be reached for
     * drawing; the stops and metrics are still the stored truth.
     */
    public record RunDetail(
            RunSummary run,
            DepotPoint depot,
            List<RouteDetail> routes,
            boolean geometryAvailable) {}

    public record DepotPoint(String name, Double lat, Double lon) {}

    public record RouteDetail(
            Long id,
            Long vehicleId,
            String plate,
            BigDecimal totalDistanceM,
            Integer totalDurationS,
            BigDecimal totalLoadKg,
            BigDecimal totalFuelL,
            BigDecimal totalCostTry,
            List<StopDetail> stops,
            LineString geometry,
            /** The stop after which the courier takes the statutory break; null = no break. */
            Integer breakAfterSeq,
            Integer breakDurationS,
            /** Estimated CO₂ of the route's fuel, kg. */
            BigDecimal co2Kg) {}

    public record StopDetail(
            Long id,
            Integer sequenceNo,
            Long shipmentId,
            String orderNumber,
            String addressText,
            Double lat,
            Double lon,
            BigDecimal distanceFromPrevM,
            Integer durationFromPrevS,
            Instant eta,
            String status,
            String recipientName,
            String recipientPhone,
            Instant actualArrival,
            String failureReason,
            LocalTime timeWindowStart,
            LocalTime timeWindowEnd,
            /** Planned arrival against the window in minutes: negative early, positive late, 0 inside. */
            Integer windowOffsetMin,
            /** Courier's distance to the address when closing, metres; null without a reading. */
            Integer closedDistanceM,
            Integer closedAccuracyM,
            /** Closed beyond the configured distance even after the reading's error; null without a reading. */
            Boolean closedFarFromAddress) {}

    /** GeoJSON geometry — MapLibre draws it as is. Coordinates are {@code [lon, lat]}. */
    public record LineString(String type, List<double[]> coordinates) {
        public static LineString of(List<double[]> coordinates) {
            return new LineString("LineString", coordinates);
        }
    }
}
