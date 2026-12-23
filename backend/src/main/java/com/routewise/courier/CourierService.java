package com.routewise.courier;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.routewise.address.Address;
import com.routewise.address.AddressRepository;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.common.geo.Points;
import com.routewise.optimization.PlannedRoute;
import com.routewise.optimization.PlannedRouteRepository;
import com.routewise.optimization.RouteStop;
import com.routewise.optimization.RouteStopRepository;
import com.routewise.optimization.RunDtos.RunDetail;
import com.routewise.optimization.RunDtos.StopDetail;
import com.routewise.optimization.RunService;
import com.routewise.optimization.ServiceTimeLearner;
import com.routewise.plan.RouteCompletion;
import com.routewise.shipment.Shipment;
import com.routewise.shipment.ShipmentRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The courier's day (K2–K4): today's route, a stop, and closing stops.
 *
 * <p>"Own" is enforced here: a stop on another courier's route answers 404, like
 * a stop that does not exist — a 403 would confirm the id is real.
 *
 * <p>Closing a stop drives the lifecycle: the first closed stop puts the route
 * on the road (its shipments become YOLDA, so their address locks), the last
 * one completes the route, and the last route completes the plan. A failed
 * stop's shipment goes back to the pool to be planned on another day.
 * The courier's position is "the last closed stop" — no live GPS (architecture §4).
 * A delivery also records how long it took at the door ({@link ServiceTimeLearner}).
 * A close may carry the courier's position at that moment (one reading, not tracking);
 * its distance to the address is stored. Every close tells the next recipients the
 * courier is on the way ({@link ApproachNotifier}).
 */
@Service
public class CourierService {

    private static final Logger log = LoggerFactory.getLogger(CourierService.class);

    private final CourierRepository couriers;
    private final PlannedRouteRepository routes;
    private final RouteStopRepository stops;
    private final ShipmentRepository shipments;
    private final RunService runService;
    private final RouteCompletion completion;
    private final Clock clock;
    private final ServiceTimeLearner serviceTimes;
    private final AddressRepository addresses;
    private final ApproachNotifier approach;

    public CourierService(CourierRepository couriers, PlannedRouteRepository routes,
                          RouteStopRepository stops, ShipmentRepository shipments,
                          RunService runService, RouteCompletion completion, Clock clock,
                          ServiceTimeLearner serviceTimes, AddressRepository addresses, ApproachNotifier approach) {
        this.serviceTimes = serviceTimes;
        this.addresses = addresses;
        this.approach = approach;
        this.couriers = couriers;
        this.routes = routes;
        this.stops = stops;
        this.shipments = shipments;
        this.runService = runService;
        this.completion = completion;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Long courierIdOf(Long userId) {
        return couriers.findByUserId(userId).map(Courier::getId)
                .orElseThrow(() -> ApiException.notFound("Kurye profili"));
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    /** The day's dispatched route with geometry; none dispatched yet is a 404 the screen explains. */
    public RunDetail route(Long courierId, LocalDate date) {
        PlannedRoute route = routes.findDispatchedFor(courierId, date)
                .orElseThrow(() -> ApiException.notFound("Bu gün için sevk edilmiş rota"));
        return runService.route(route.getId());
    }

    /** @param courierId null for a company caller, who may read any stop */
    public StopDetail stop(Long courierId, Long stopId) {
        RouteStop stop = stops.findById(stopId).orElseThrow(() -> ApiException.notFound("Durak"));
        PlannedRoute route = routes.findById(stop.getRouteId()).orElseThrow(() -> ApiException.notFound("Durak"));
        if (courierId != null && !courierId.equals(route.getCourierId())) {
            throw ApiException.notFound("Durak");
        }
        return runService.route(route.getId(), false).routes().get(0).stops().stream()
                .filter(s -> s.id().equals(stopId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Durak"));
    }

    @Transactional
    public StopDetail deliver(Long courierId, Long stopId) {
        return deliver(courierId, stopId, null);
    }

    /** @param at the courier's position when tapping; null when the device gave none */
    @Transactional
    public StopDetail deliver(Long courierId, Long stopId, CloseLocation at) {
        Closed c = close(courierId, stopId, true, at, (stop, now) -> stop.deliver(now), Shipment::markDelivered);
        log.info("durak {} teslim edildi (kurye {}, rota {})", stopId, courierId, c.routeId());
        return detailAfterClose(c);
    }

    @Transactional
    public StopDetail fail(Long courierId, Long stopId, String reason) {
        return fail(courierId, stopId, reason, null);
    }

    /** @param at the courier's position: near the address it shows the courier was there */
    @Transactional
    public StopDetail fail(Long courierId, Long stopId, String reason, CloseLocation at) {
        Closed c = close(courierId, stopId, false, at, (stop, now) -> stop.fail(now, reason), Shipment::returnToPool);
        log.info("durak {} ulasilamadi (kurye {}, rota {}): {}", stopId, courierId, c.routeId(), reason);
        return detailAfterClose(c);
    }

    private record Closed(Long routeId, Long stopId) {}

    @FunctionalInterface
    private interface StopAction {
        void apply(RouteStop stop, Instant now);
    }

    /** @param delivered a delivery: the time at the door is observed (a failed stop says nothing about it) */
    private Closed close(Long courierId, Long stopId, boolean delivered, CloseLocation at, StopAction onStop,
                         Consumer<Shipment> onShipment) {
        // Önce rota kilidi, sonra durak: kilitten önce okunan durak bu transaction'da
        // önbellekte kalır ve eşzamanlı ikinci dokunuş kapanmış durağı açık görürdü.
        Long routeId = stops.findRouteIdOf(stopId).orElseThrow(() -> ApiException.notFound("Durak"));
        PlannedRoute route = routes.lockById(routeId).orElseThrow(() -> ApiException.notFound("Durak"));
        if (!courierId.equals(route.getCourierId())) {
            throw ApiException.notFound("Durak");
        }
        RouteStop stop = stops.findById(stopId).orElseThrow(() -> ApiException.notFound("Durak"));
        if (!stop.isOpen()) {
            throw new ApiException(ErrorCode.STOP_ALREADY_CLOSED, "Bu durak zaten kapatıldı.");
        }

        Instant now = clock.instant();
        List<RouteStop> all = stops.findByRouteIdOrderBySequenceNoAsc(route.getId());
        Map<Long, Shipment> byId = shipments.findAllById(all.stream().map(RouteStop::getShipmentId).toList())
                .stream().collect(Collectors.toMap(Shipment::getId, Function.identity()));

        if (route.startIfPlanned(now)) {
            // Rota yola çıktı: henüz kapanmamış durakların kargoları artık yolda.
            all.stream().filter(RouteStop::isOpen)
                    .forEach(s -> byId.get(s.getShipmentId()).markOnRoute());
        }
        if (delivered) {
            serviceTimes.observe(route, stop, all, now);
        }
        onStop.apply(stop, now);
        Shipment shipment = byId.get(stop.getShipmentId());
        onShipment.accept(shipment);
        if (at != null && at.present()) {
            recordLocation(stop, shipment, at);
        }
        approach.afterClose(stop, all, byId, now);

        completion.completeIfDone(route, all, now);
        return new Closed(route.getId(), stop.getId());
    }

    private void recordLocation(RouteStop stop, Shipment shipment, CloseLocation at) {
        Integer distance = addresses.findById(shipment.getAddressId())
                .map(Address::getLocation)
                .map(p -> (int) Math.round(Points.distanceM(at.lat(), at.lon(), Points.latOf(p), Points.lonOf(p))))
                .orElse(null);
        Integer accuracy = at.accuracyM() == null ? null : (int) Math.round(at.accuracyM());
        stop.recordCloseLocation(at.lat(), at.lon(), accuracy, distance);
    }

    private StopDetail detailAfterClose(Closed c) {
        // Yanıt yazılan durumu göstermeli: değişiklikler okunmadan önce veritabanına iner.
        stops.flush();
        return runService.route(c.routeId(), false).routes().get(0).stops().stream()
                .filter(s -> s.id().equals(c.stopId())).findFirst().orElseThrow();
    }
}
