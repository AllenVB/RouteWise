package com.routewise.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.routewise.analytics.AnalyticsRepository.CompletedRoute;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.cost.CostParameters;
import com.routewise.cost.CostParametersRepository;
import com.routewise.cost.EmissionProperties;
import com.routewise.optimization.RouteStop;
import com.routewise.optimization.RouteStopRepository;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.vehicle.Vehicle;
import com.routewise.vehicle.VehicleRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Plan vs. reality, part three: what the day really cost against what the plan said.
 *
 * <p>The plan's totals are stored when the route is planned and never move; on the road the
 * route may be re-sequenced, stops postponed, and the courier may close stops out of order.
 * What was driven is rebuilt from the courier's taps, in the order they happened:
 * <pre>depot → closed stops by close time → depot</pre>
 * Distance comes from our own road graph between those points. Time is the measured span
 * from the first close to the last, plus the two ends nobody taps: the free-flow drive out
 * to the first stop (with its planned time at the door) and back from the last. Money uses
 * the same model as the plan (fuel + driver time without the break + the vehicle's day) at
 * the prices of the plan's day, so the two are comparable.
 *
 * <p>Only completed routes: a route still on the road has nothing to compare yet. A route
 * whose path is broken in the graph (an unreachable leg) is counted as unmeasured.
 */
@Service
public class DrivenCostService {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 366;

    private final AnalyticsRepository repo;
    private final RouteStopRepository stops;
    private final VehicleRepository vehicles;
    private final CostParametersRepository costs;
    private final DistanceMatrixProvider matrices;
    private final EmissionProperties emissions;
    private final Clock clock;

    public DrivenCostService(AnalyticsRepository repo, RouteStopRepository stops, VehicleRepository vehicles,
                             CostParametersRepository costs, DistanceMatrixProvider matrices,
                             EmissionProperties emissions, Clock clock) {
        this.repo = repo;
        this.stops = stops;
        this.vehicles = vehicles;
        this.costs = costs;
        this.matrices = matrices;
        this.emissions = emissions;
        this.clock = clock;
    }

    /** One side of the comparison; money is null when no price was in force. */
    public record Totals(BigDecimal distanceKm, int durationS, BigDecimal fuelL, BigDecimal costTry,
                         BigDecimal co2Kg) {}

    /**
     * @param visitedStops   stops the courier closed (delivered or not)
     * @param postponedStops stops taken off the route on the road
     */
    public record RouteDriven(Long routeId, LocalDate planDate, String plate, int plannedStops, int visitedStops,
                              int postponedStops, int reroutes, Totals planned, Totals driven) {}

    /**
     * @param unmeasured completed routes whose driven path could not be measured
     * @param costDiffPct (driven − planned) / planned cost, %; null without prices
     */
    public record DrivenReport(LocalDate from, LocalDate to, int unmeasured, Totals planned, Totals driven,
                               BigDecimal costDiffPct, BigDecimal distanceDiffPct, List<RouteDriven> routes) {}

    @Transactional(readOnly = true)
    public DrivenReport report(LocalDate from, LocalDate to) {
        LocalDate end = to == null ? LocalDate.now(clock) : to;
        LocalDate start = from == null ? end.minusDays(DEFAULT_DAYS) : from;
        if (start.isAfter(end)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Başlangıç tarihi bitişten sonra olamaz.");
        }
        if (start.plusDays(MAX_DAYS).isBefore(end)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aralık en fazla " + MAX_DAYS + " gün olabilir.");
        }
        List<CompletedRoute> completed = repo.completedRoutes(start, end);
        if (completed.isEmpty()) {
            return new DrivenReport(start, end, 0, null, null, null, null, List.of());
        }
        Map<Long, List<RouteStop>> stopsOf = stops.findByRouteIdInOrderByRouteIdAscSequenceNoAsc(
                        completed.stream().map(CompletedRoute::routeId).toList()).stream()
                .collect(Collectors.groupingBy(RouteStop::getRouteId));
        Map<Long, Vehicle> vehicleById = vehicles.findAllById(completed.stream().map(CompletedRoute::vehicleId)
                        .filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Vehicle::getId, Function.identity()));

        List<RouteDriven> out = new ArrayList<>();
        int unmeasured = 0;
        for (CompletedRoute r : completed) {
            Vehicle v = vehicleById.get(r.vehicleId());
            CostParameters price = costs.findFirstByEffectiveFromLessThanEqualOrderByEffectiveFromDesc(r.planDate())
                    .orElse(null);
            RouteDriven row = v == null ? null : measure(r, stopsOf.getOrDefault(r.routeId(), List.of()), v, price);
            if (row == null) {
                unmeasured++;
            } else {
                out.add(row);
            }
        }
        Totals planned = sum(out.stream().map(RouteDriven::planned).toList());
        Totals driven = sum(out.stream().map(RouteDriven::driven).toList());
        return new DrivenReport(start, end, unmeasured, planned, driven,
                diffPct(planned == null ? null : planned.costTry(), driven == null ? null : driven.costTry()),
                diffPct(planned == null ? null : planned.distanceKm(), driven == null ? null : driven.distanceKm()),
                out);
    }

    /** @return null when the driven path cannot be measured */
    RouteDriven measure(CompletedRoute r, List<RouteStop> all, Vehicle v, CostParameters price) {
        List<RouteStop> visited = all.stream()
                .filter(RouteStop::isVisited)
                .filter(s -> s.getActualArrival() != null)
                .sorted(Comparator.comparing(RouteStop::getActualArrival).thenComparing(RouteStop::getSequenceNo))
                .toList();
        if (visited.isEmpty()) {
            return null;
        }
        List<Long> path = new ArrayList<>();
        path.add(r.depotNode());
        visited.forEach(s -> path.add(s.getNodeId()));
        path.add(r.depotNode());
        DistanceMatrix m = matrices.forNodes(new ArrayList<>(new LinkedHashSet<>(path)));

        double meters = 0;
        for (int i = 1; i < path.size(); i++) {
            Double d = m.distance(path.get(i - 1), path.get(i));
            if (d == null || !Double.isFinite(d)) {
                return null;
            }
            meters += d;
        }
        RouteStop first = visited.get(0);
        RouteStop last = visited.get(visited.size() - 1);
        Double out = m.duration(r.depotNode(), first.getNodeId());
        Double back = m.duration(last.getNodeId(), r.depotNode());
        if (out == null || back == null) {
            return null;
        }
        long span = Duration.between(first.getActualArrival(), last.getActualArrival()).toSeconds();
        int firstDoor = first.getPlannedServiceS() == null ? 0 : first.getPlannedServiceS();
        int seconds = (int) Math.round(out + firstDoor + span + back);

        double fuel = meters / 1000.0 * v.getFuelLPer100km().doubleValue() / 100.0;
        Totals driven = new Totals(km(meters), seconds, liters(fuel),
                price == null ? null : cost(fuel, seconds - r.breakDurationS(), v, price), emissions.co2Kg(fuel));
        Totals planned = new Totals(km(r.distanceM()), r.durationS(), liters(r.fuelL()),
                r.costTry() == null ? null : money(r.costTry()), emissions.co2Kg(r.fuelL()));
        int postponed = (int) all.stream().filter(RouteStop::isPostponed).count();
        return new RouteDriven(r.routeId(), r.planDate(), r.plate(), all.size() - postponed, visited.size(),
                postponed, r.reroutes(), planned, driven);
    }

    /** The plan's money model: fuel + paid driver time + the vehicle's day. */
    static BigDecimal cost(double fuelL, int paidSeconds, Vehicle v, CostParameters price) {
        double money = fuelL * price.getFuelPricePerL().doubleValue()
                + Math.max(0, paidSeconds) / 3600.0 * price.getDriverCostPerHour().doubleValue()
                + v.getFixedCostPerDay().doubleValue();
        return money(money);
    }

    static Totals sum(List<Totals> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        boolean priced = rows.stream().allMatch(t -> t.costTry() != null);
        return new Totals(
                rows.stream().map(Totals::distanceKm).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().mapToInt(Totals::durationS).sum(),
                rows.stream().map(Totals::fuelL).reduce(BigDecimal.ZERO, BigDecimal::add),
                priced ? rows.stream().map(Totals::costTry).reduce(BigDecimal.ZERO, BigDecimal::add) : null,
                rows.stream().map(Totals::co2Kg).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    static BigDecimal diffPct(BigDecimal planned, BigDecimal driven) {
        if (planned == null || driven == null || planned.signum() == 0) {
            return null;
        }
        return driven.subtract(planned).multiply(BigDecimal.valueOf(100))
                .divide(planned, 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal km(double meters) {
        return BigDecimal.valueOf(meters / 1000.0).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal liters(double l) {
        return BigDecimal.valueOf(l).setScale(3, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(double x) {
        return BigDecimal.valueOf(x).setScale(2, RoundingMode.HALF_UP);
    }
}
