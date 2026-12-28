package com.routewise.optimization;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.routewise.address.Address;
import com.routewise.address.AddressRepository;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.common.geo.Points;
import com.routewise.cost.EmissionProperties;
import com.routewise.courier.CourierProperties;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.optimization.RunDtos.DepotPoint;
import com.routewise.optimization.RunDtos.LineString;
import com.routewise.optimization.RunDtos.RouteDetail;
import com.routewise.optimization.RunDtos.RunDetail;
import com.routewise.optimization.RunDtos.RunSummary;
import com.routewise.optimization.RunDtos.StopDetail;
import com.routewise.optimization.RunDtos.WindowFit;
import com.routewise.optimization.client.OptimizerClient;
import com.routewise.optimization.client.OptimizerDtos.GeometryResult;
import com.routewise.optimization.client.OptimizerDtos.LegGeometry;
import com.routewise.plan.DeliveryPlanRepository;
import com.routewise.recipient.RecipientRepository;
import com.routewise.user.User;
import com.routewise.user.UserRepository;
import com.routewise.shipment.Shipment;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.vehicle.Vehicle;
import com.routewise.vehicle.VehicleRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of runs: summaries, and the detail the planning map draws. */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final OptimizationRunRepository runs;
    private final PlannedRouteRepository routes;
    private final RouteStopRepository stops;
    private final DeliveryPlanRepository plans;
    private final ShipmentRepository shipments;
    private final AddressRepository addresses;
    private final VehicleRepository vehicles;
    private final DepotService depots;
    private final OptimizerClient optimizer;
    private final RecipientRepository recipients;
    private final UserRepository users;
    private final Clock clock;
    private final CourierProperties courierProps;
    private final EmissionProperties emissions;

    public RunService(OptimizationRunRepository runs, PlannedRouteRepository routes,
                      RouteStopRepository stops, DeliveryPlanRepository plans,
                      ShipmentRepository shipments, AddressRepository addresses,
                      VehicleRepository vehicles, DepotService depots, OptimizerClient optimizer,
                      RecipientRepository recipients, UserRepository users, Clock clock,
                      CourierProperties courierProps, EmissionProperties emissions) {
        this.clock = clock;
        this.emissions = emissions;
        this.courierProps = courierProps;
        this.runs = runs;
        this.routes = routes;
        this.stops = stops;
        this.plans = plans;
        this.shipments = shipments;
        this.addresses = addresses;
        this.vehicles = vehicles;
        this.depots = depots;
        this.optimizer = optimizer;
        this.recipients = recipients;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public List<RunSummary> forPlan(Long planId) {
        if (!plans.existsById(planId)) {
            throw ApiException.notFound("Plan");
        }
        List<OptimizationRun> list = runs.findByPlanIdOrderByIdDesc(planId);
        Map<Long, Integer> makespan = new HashMap<>();
        Map<Long, WindowFit> windows = new HashMap<>();
        if (!list.isEmpty()) {
            List<Long> ids = list.stream().map(OptimizationRun::getId).toList();
            routes.makespanOf(ids).forEach(m -> makespan.put(m.getRunId(), m.getMakespanS()));
            windows.putAll(windowFit(ids));
        }
        return list.stream()
                .map(r -> summary(r, makespan.get(r.getId()), windows.getOrDefault(r.getId(), WindowFit.NONE)))
                .toList();
    }

    /** Per run: stops with a window, how many miss it and by how many minutes (by planned ETA). */
    Map<Long, WindowFit> windowFit(List<Long> runIds) {
        Map<Long, int[]> acc = new HashMap<>();
        for (RouteStopRepository.WindowedStop s : stops.windowedStopsOf(runIds)) {
            Integer off = StopTiming.windowOffsetMin(s.getEta(), s.getWindowStart(), s.getWindowEnd(), clock.getZone());
            if (off == null) {
                continue;
            }
            int[] a = acc.computeIfAbsent(s.getRunId(), k -> new int[3]);
            a[0]++;
            if (off != 0) {
                a[1]++;
                a[2] += Math.abs(off);
            }
        }
        Map<Long, WindowFit> out = new HashMap<>();
        acc.forEach((id, a) -> out.put(id, new WindowFit(a[0], a[1], a[2])));
        return out;
    }

    /**
     * Run detail with road geometry.
     *
     * <p>Not transactional as a whole: geometry is an HTTP call to the optimizer
     * and must not hold a connection. Stored stops and metrics are the truth;
     * if the optimizer is down they are still returned, with
     * {@code geometryAvailable=false} instead of failing the screen.
     */
    public RunDetail detail(Long runId) {
        OptimizationRun run = runs.findById(runId).orElseThrow(() -> ApiException.notFound("Koşu"));
        return build(run, routes.findByRunIdOrderByIdAsc(runId));
    }

    /**
     * One route of a run (F7), in the same shape as the run detail with a single
     * route — the screen reuses one renderer for both.
     */
    public RunDetail route(Long routeId) {
        return route(routeId, true);
    }

    /** @param withGeometry false: durak listesi yeterliyse rota servisine gidilmez */
    public RunDetail route(Long routeId, boolean withGeometry) {
        PlannedRoute route = routes.findById(routeId).orElseThrow(() -> ApiException.notFound("Rota"));
        OptimizationRun run = runs.findById(route.getRunId()).orElseThrow(() -> ApiException.notFound("Koşu"));
        return build(run, List.of(route), withGeometry);
    }

    private RunDetail build(OptimizationRun run, List<PlannedRoute> runRoutes) {
        return build(run, runRoutes, true);
    }

    private RunDetail build(OptimizationRun run, List<PlannedRoute> runRoutes, boolean withGeometry) {
        Long runId = run.getId();
        // Rotanın başladığı depo, planın deposudur.
        Depot depot = plans.findById(run.getPlanId())
                .map(p -> depots.byIdOrPrimary(p.getDepotId()))
                .orElseGet(depots::primary);

        Map<Long, List<RouteStop>> stopsByRoute = stops
                .findByRouteIdInOrderByRouteIdAscSequenceNoAsc(
                        runRoutes.stream().map(PlannedRoute::getId).toList())
                .stream().collect(Collectors.groupingBy(RouteStop::getRouteId));

        List<RouteStop> allStops = stopsByRoute.values().stream().flatMap(List::stream).toList();
        Map<Long, Shipment> shipmentById = byId(shipments.findAllById(
                allStops.stream().map(RouteStop::getShipmentId).distinct().toList()), Shipment::getId);
        Map<Long, Address> addressById = byId(addresses.findAllById(
                shipmentById.values().stream().map(Shipment::getAddressId).distinct().toList()),
                Address::getId);
        Map<Long, User> people = recipientUsers(shipmentById.values());
        Map<Long, Vehicle> vehicleById = byId(vehicles.findAllById(
                runRoutes.stream().map(PlannedRoute::getVehicleId).distinct().toList()), Vehicle::getId);

        boolean geometryAvailable = withGeometry;
        List<RouteDetail> details = new ArrayList<>();
        for (PlannedRoute r : runRoutes) {
            List<RouteStop> rs = stopsByRoute.getOrDefault(r.getId(), List.of());
            LineString geometry = null;
            if (geometryAvailable && !rs.isEmpty()) {
                try {
                    geometry = geometry(depot.getSnappedNodeId(), rs);
                } catch (ApiException e) {
                    if (e.code() != ErrorCode.OPTIMIZER_UNAVAILABLE && e.code() != ErrorCode.OPTIMIZER_TIMEOUT) {
                        throw e;
                    }
                    log.warn("kosu {} geometrisi alinamadi: {}", runId, e.getMessage());
                    geometryAvailable = false;
                }
            }
            Vehicle v = vehicleById.get(r.getVehicleId());
            details.add(new RouteDetail(r.getId(), r.getVehicleId(), v == null ? null : v.getPlate(),
                    r.getTotalDistanceM(), r.getTotalDurationS(), r.getTotalLoadKg(),
                    r.getTotalFuelL(), r.getTotalCostTry(),
                    rs.stream().map(s -> stopDetail(s, shipmentById, addressById, people)).toList(),
                    geometry, r.getBreakAfterSeq(), r.getBreakDurationS(), emissions.co2Kg(r.getTotalFuelL())));
        }

        Integer makespan = runRoutes.stream().map(PlannedRoute::getTotalDurationS)
                .filter(Objects::nonNull).max(Integer::compare).orElse(null);
        return new RunDetail(summary(run, makespan, windowFit(List.of(run.getId())).getOrDefault(run.getId(), WindowFit.NONE)),
                new DepotPoint(depot.getName(), Points.latOf(depot.getLocation()),
                        Points.lonOf(depot.getLocation())),
                details, geometryAvailable);
    }

    /** Uses the nodes stored with the run, so a moved address does not redraw an old run. */
    private LineString geometry(Long depotNode, List<RouteStop> rs) {
        List<Long> sequence = new ArrayList<>();
        sequence.add(depotNode);
        // Ertelenen durağa uğranmaz; çizgi kalan sırayı göstermeli.
        rs.stream().filter(s -> !s.isPostponed()).forEach(s -> sequence.add(s.getNodeId()));
        sequence.add(depotNode);

        GeometryResult g = optimizer.routeGeometry(sequence);
        List<double[]> line = new ArrayList<>();
        for (LegGeometry leg : g.legs()) {
            List<double[]> c = leg.coordinates();
            // Ardışık bacaklar ortak düğümde birleşir; aynı noktayı iki kez koyma.
            line.addAll(line.isEmpty() ? c : c.subList(Math.min(1, c.size()), c.size()));
        }
        return LineString.of(line);
    }

    private StopDetail stopDetail(RouteStop s, Map<Long, Shipment> shipments,
                                         Map<Long, Address> addresses, Map<Long, User> recipientUsers) {
        Shipment sh = shipments.get(s.getShipmentId());
        Address a = sh == null ? null : addresses.get(sh.getAddressId());
        User u = sh == null ? null : recipientUsers.get(sh.getRecipientId());
        return new StopDetail(s.getId(), s.getSequenceNo(), s.getShipmentId(),
                sh == null ? null : sh.getOrderNumber(),
                a == null ? null : a.getAddressText(),
                a == null ? null : Points.latOf(a.getLocation()),
                a == null ? null : Points.lonOf(a.getLocation()),
                s.getDistanceFromPrevM(), s.getDurationFromPrevS(), s.getEta(), s.getStatus(),
                u == null ? null : u.getFullName(), u == null ? null : u.getPhone(),
                s.getActualArrival(), s.getFailureReason(),
                sh == null ? null : sh.getTimeWindowStart(), sh == null ? null : sh.getTimeWindowEnd(),
                sh == null ? null : StopTiming.windowOffsetMin(s.getEta(), sh.getTimeWindowStart(),
                        sh.getTimeWindowEnd(), clock.getZone()),
                s.getClosedDistanceM(), s.getClosedAccuracyM(),
                courierProps.isFar(s.getClosedDistanceM(), s.getClosedAccuracyM()));
    }

    /** recipientId -> o alıcının kullanıcı kaydı (ad, telefon); kurye alıcıyı arayabilsin. */
    private Map<Long, User> recipientUsers(Iterable<Shipment> list) {
        Map<Long, Long> userOf = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        list.forEach(s -> ids.add(s.getRecipientId()));
        recipients.findAllById(ids).forEach(r -> userOf.put(r.getId(), r.getUserId()));
        Map<Long, User> byUser = byId(users.findAllById(userOf.values()), User::getId);
        Map<Long, User> out = new HashMap<>();
        userOf.forEach((rid, uid) -> {
            User u = byUser.get(uid);
            if (u != null) {
                out.put(rid, u);
            }
        });
        return out;
    }

    RunSummary summary(OptimizationRun r, Integer makespanS, WindowFit windows) {
        return new RunSummary(r.getId(), r.getPlanId(), r.getAlgorithm(), r.isApplied(), r.isBaseline(),
                r.getTotalDistanceM(), r.getTotalDurationS(), r.getTotalFuelL(), r.getTotalCostTry(),
                r.getVehicleCount(), r.getComputationTimeMs(), r.getRandomSeed(), r.getCreatedAt(), makespanS,
                emissions.co2Kg(r.getTotalFuelL()), windows);
    }

    private static <T> Map<Long, T> byId(List<T> rows, Function<T, Long> id) {
        return rows.stream().collect(Collectors.toMap(id, Function.identity()));
    }
}
