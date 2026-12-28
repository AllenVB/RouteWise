package com.routewise.optimization;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RouteStopRepository extends JpaRepository<RouteStop, Long> {

    List<RouteStop> findByRouteIdInOrderByRouteIdAscSequenceNoAsc(Collection<Long> routeIds);

    List<RouteStop> findByRouteIdOrderBySequenceNoAsc(Long routeId);

    /** A planned stop of a shipment with a time window: where it lands against that window. */
    interface WindowedStop {
        Long getRunId();
        Instant getEta();
        LocalTime getWindowStart();
        LocalTime getWindowEnd();
    }

    /** Every planned stop with a time window on the given runs. */
    @Query("""
            SELECT r.runId AS runId, s.eta AS eta, sh.timeWindowStart AS windowStart, sh.timeWindowEnd AS windowEnd
            FROM RouteStop s, PlannedRoute r, Shipment sh
            WHERE r.id = s.routeId AND sh.id = s.shipmentId AND r.runId IN :runIds
              AND sh.timeWindowStart IS NOT NULL AND sh.timeWindowEnd IS NOT NULL
            """)
    List<WindowedStop> windowedStopsOf(@Param("runIds") Collection<Long> runIds);

    /**
     * Stops of the given shipments on dispatched plans, newest first — what the
     * recipient is told. Draft runs are excluded: an ETA from a plan that never
     * left the depot would be a promise nobody made.
     */
    @Query("""
            SELECT s FROM RouteStop s, PlannedRoute r, OptimizationRun run, DeliveryPlan p
            WHERE s.routeId = r.id AND r.runId = run.id AND run.planId = p.id
              AND run.applied = true
              AND p.status <> com.routewise.plan.PlanStatus.TASLAK
              AND s.shipmentId IN :ids
            ORDER BY s.id DESC
            """)
    List<RouteStop> findDispatchedForShipments(@Param("ids") Collection<Long> shipmentIds);

    /**
     * The route of a stop, as a scalar. Callers lock the route first and load
     * the stop afterwards: a stop entity read before the lock stays cached in the
     * persistence context and would hide a concurrent close.
     */
    @Query("SELECT s.routeId FROM RouteStop s WHERE s.id = :id")
    Optional<Long> findRouteIdOf(@Param("id") Long stopId);

    /** Routes on which the shipment still has an open stop, on a dispatched plan. */
    @Query("""
            SELECT s.routeId FROM RouteStop s, PlannedRoute r, OptimizationRun run, DeliveryPlan p
            WHERE s.routeId = r.id AND r.runId = run.id AND run.planId = p.id
              AND run.applied = true
              AND p.status = com.routewise.plan.PlanStatus.SEVK_EDILDI
              AND s.shipmentId = :shipmentId
              AND s.status = 'BEKLEMEDE'
            """)
    List<Long> findOpenDispatchedRouteIds(@Param("shipmentId") Long shipmentId);

    /**
     * {@code [routeId, shipmentId]} of open stops on dispatched plans whose
     * shipment goes to this address. Scalars, for the same reason as
     * {@link #findRouteIdOf}: the caller locks each route before loading stops.
     */
    @Query("""
            SELECT s.routeId, s.shipmentId FROM RouteStop s, Shipment sh, PlannedRoute r,
                   OptimizationRun run, DeliveryPlan p
            WHERE s.shipmentId = sh.id AND s.routeId = r.id AND r.runId = run.id AND run.planId = p.id
              AND run.applied = true
              AND p.status = com.routewise.plan.PlanStatus.SEVK_EDILDI
              AND sh.addressId = :addressId
              AND s.status = 'BEKLEMEDE'
            ORDER BY s.routeId, s.shipmentId
            """)
    List<Object[]> findOpenDispatchedByAddress(@Param("addressId") Long addressId);

    /**
     * {@code [addressId, medianServiceS, observations]}: the median of the last
     * {@code recent} observed service times per address, for addresses with at
     * least {@code minObservations}. Median, not mean: one stop where the courier
     * waited for a neighbour must not shift every later plan.
     */
    @Query(nativeQuery = true, value = """
            SELECT x.address_id,
                   percentile_cont(0.5) WITHIN GROUP (ORDER BY x.observed_service_s) AS median_s,
                   count(*) AS n
            FROM (SELECT sh.address_id, rs.observed_service_s,
                         row_number() OVER (PARTITION BY sh.address_id ORDER BY rs.actual_arrival DESC, rs.id DESC) AS rn
                  FROM route_stops rs JOIN shipments sh ON sh.id = rs.shipment_id
                  WHERE rs.observed_service_s IS NOT NULL AND sh.address_id IN (:addressIds)) x
            WHERE x.rn <= :recent
            GROUP BY x.address_id
            HAVING count(*) >= :minObservations
            """)
    List<Object[]> learnedServiceTimes(@Param("addressIds") Collection<Long> addressIds,
                                       @Param("recent") int recent,
                                       @Param("minObservations") int minObservations);

    /**
     * Trafik öğrenmesinin gözlemleri: [yerel kalkış saati, serbest akış bacağı s, ölçülen aralık s].
     * Kalkış = önceki kapanış = bu kapanış − aralık; saat deponun saat diliminde.
     */
    @Query(nativeQuery = true, value = """
            SELECT CAST(EXTRACT(HOUR FROM (rs.actual_arrival - make_interval(secs => rs.observed_gap_s))
                                AT TIME ZONE :zone) AS integer) AS hour,
                   rs.free_flow_from_prev_s, rs.observed_gap_s
            FROM route_stops rs
            WHERE rs.observed_gap_s IS NOT NULL
              AND rs.free_flow_from_prev_s IS NOT NULL
              AND rs.actual_arrival >= :since
            """)
    List<Object[]> trafficObservations(@Param("since") java.time.Instant since, @Param("zone") String zone);

    /**
     * Bir deponun ölçülmüş kapanıştan kapanışa süresi: [medyan s, gözlem sayısı].
     * Saat aralığı kapasitesinin "bir durak ne kadar sürer" girdisi.
     */
    @Query(nativeQuery = true, value = """
            SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY rs.observed_gap_s), count(*)
            FROM route_stops rs
            JOIN routes r ON r.id = rs.route_id
            JOIN optimization_runs o ON o.id = r.run_id
            JOIN delivery_plans p ON p.id = o.plan_id
            WHERE rs.observed_gap_s IS NOT NULL
              AND rs.actual_arrival >= :since
              AND p.depot_id = :depotId
            """)
    List<Object[]> stopPaceOf(@Param("depotId") long depotId, @Param("since") java.time.Instant since);

}
