package com.routewise.analytics;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.routewise.optimization.client.OptimizerDtos.PathStatIn;
import com.routewise.optimization.client.OptimizerDtos.PlanRowIn;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

/**
 * Read-only queries behind the savings report (F9). Native SQL: percentiles and
 * the "baseline of the same optimization" pairing have no JPQL equivalent.
 */
@Repository
public class AnalyticsRepository {

    private final EntityManager em;

    public AnalyticsRepository(EntityManager em) {
        this.em = em;
    }

    /**
     * One row per dispatched plan (what was actually driven) in {@code [from, to]}.
     *
     * <p>Each optimization writes the naive baseline right before its result, on the same
     * shipments; the applied run is paired with the latest baseline at or before it. When
     * NAIVE itself was applied, the run is its own baseline and saves nothing.
     */
    @SuppressWarnings("unchecked")
    public List<PlanRowIn> planRows(LocalDate from, LocalDate to) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT p.plan_date, a.total_cost_try, b.total_cost_try, a.total_distance_m, b.total_distance_m,
                       COALESCE(a.vehicle_count, 0),
                       (SELECT count(*) FROM route_stops s JOIN routes rt ON rt.id = s.route_id WHERE rt.run_id = a.id)
                FROM delivery_plans p
                JOIN optimization_runs a ON a.plan_id = p.id AND a.is_applied
                JOIN LATERAL (
                    SELECT x.total_cost_try, x.total_distance_m FROM optimization_runs x
                    WHERE x.plan_id = p.id AND x.is_baseline AND x.id <= a.id
                    ORDER BY x.id DESC LIMIT 1
                ) b ON true
                WHERE p.status IN ('SEVK_EDILDI', 'TAMAMLANDI')
                  AND p.plan_date BETWEEN :from AND :to
                  AND a.total_cost_try IS NOT NULL AND b.total_cost_try IS NOT NULL
                ORDER BY p.plan_date
                """)
                .setParameter("from", from)
                .setParameter("to", to)
                .getResultList();
        return rows.stream().map(r -> new PlanRowIn(
                toDate(r[0]), num(r[1]), num(r[2]), num(r[3]), num(r[4]),
                ((Number) r[5]).intValue(), ((Number) r[6]).intValue())).toList();
    }

    /** Level-1 comparisons in {@code [from, to)}: per algorithm, only runs that found a path. */
    @SuppressWarnings("unchecked")
    public List<PathStatIn> pathStats(Instant from, Instant to) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT algorithm, count(*),
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY deviation_pct),
                       max(deviation_pct),
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY nodes_visited),
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY computation_time_ms)
                FROM path_comparison_runs
                WHERE found AND deviation_pct IS NOT NULL AND created_at >= :from AND created_at < :to
                GROUP BY algorithm
                ORDER BY array_position(ARRAY['DIJKSTRA', 'ASTAR', 'BFS', 'DFS']::varchar[], algorithm)
                """)
                .setParameter("from", from)
                .setParameter("to", to)
                .getResultList();
        return rows.stream().map(r -> new PathStatIn((String) r[0], ((Number) r[1]).intValue(), num(r[2]),
                num(r[3]), num(r[4]), num(r[5]))).toList();
    }

    /** Gap over the proven optimum per scenario, by algorithm, for one experiment. */
    @SuppressWarnings("unchecked")
    public Map<String, List<Double>> experimentGaps(Long experimentId) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT r.algorithm, r.gap_pct
                FROM tour_comparison_runs r JOIN comparisons c ON c.id = r.comparison_id
                WHERE c.experiment_id = :id AND r.reference_is_optimal AND r.feasible AND r.gap_pct IS NOT NULL
                ORDER BY array_position(ARRAY['NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE', 'DFS_EXHAUSTIVE', 'HELD_KARP']::varchar[],
                                        r.algorithm), c.scenario_seed
                """)
                .setParameter("id", experimentId)
                .getResultList();
        Map<String, List<Double>> out = new LinkedHashMap<>();
        for (Object[] r : rows) {
            out.computeIfAbsent((String) r[0], k -> new java.util.ArrayList<>()).add(num(r[1]));
        }
        return out;
    }

    /**
     * A delivered stop of a dispatched plan with its plan and its reality.
     *
     * @param plannedServiceS what the plan counted at the door; null on stops planned before it was stored
     */
    public record ClosedStop(Instant eta, Instant closedAt, Integer plannedServiceS, int serviceTimeMin,
                             Integer observedServiceS, Long courierId, String courierName,
                             LocalTime windowStart, LocalTime windowEnd) {}

    /** Delivered stops on applied runs of dispatched plans dated in {@code [from, to]}, in closing order. */
    @SuppressWarnings("unchecked")
    public List<ClosedStop> deliveredStops(LocalDate from, LocalDate to) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT s.eta, s.actual_arrival, s.planned_service_s, sh.service_time_min, s.observed_service_s,
                       rt.courier_id, u.full_name, sh.time_window_start, sh.time_window_end
                FROM route_stops s
                JOIN routes rt ON rt.id = s.route_id
                JOIN optimization_runs run ON run.id = rt.run_id AND run.is_applied
                JOIN delivery_plans p ON p.id = run.plan_id
                JOIN shipments sh ON sh.id = s.shipment_id
                LEFT JOIN couriers c ON c.id = rt.courier_id
                LEFT JOIN users u ON u.id = c.user_id
                WHERE p.status IN ('SEVK_EDILDI', 'TAMAMLANDI')
                  AND p.plan_date BETWEEN :from AND :to
                  AND s.status = 'TESLIM_EDILDI'
                  AND s.eta IS NOT NULL AND s.actual_arrival IS NOT NULL
                ORDER BY s.actual_arrival, s.id
                """)
                .setParameter("from", from)
                .setParameter("to", to)
                .getResultList();
        return rows.stream().map(r -> new ClosedStop(toInstant(r[0]), toInstant(r[1]), toInt(r[2]),
                ((Number) r[3]).intValue(), toInt(r[4]), r[5] == null ? null : ((Number) r[5]).longValue(),
                (String) r[6], toTime(r[7]), toTime(r[8]))).toList();
    }

    /**
     * A completed route of a dispatched plan, as planned.
     *
     * @param breakDurationS the planned statutory break, 0 without one
     * @param reroutes       how many times the route was re-sequenced on the road
     */
    public record CompletedRoute(Long routeId, LocalDate planDate, long depotNode, Long vehicleId, String plate,
                                 double distanceM, int durationS, double fuelL, Double costTry, int breakDurationS,
                                 int reroutes) {}

    /** Completed routes of dispatched plans with {@code plan_date} in {@code [from, to]}, by date. */
    @SuppressWarnings("unchecked")
    public List<CompletedRoute> completedRoutes(LocalDate from, LocalDate to) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT r.id, p.plan_date, d.snapped_node_id, r.vehicle_id, v.plate,
                       r.total_distance_m, r.total_duration_s, r.total_fuel_l, r.total_cost_try,
                       CASE WHEN r.break_after_seq IS NULL THEN 0 ELSE COALESCE(r.break_duration_s, 0) END,
                       (SELECT count(*) FROM reroute_events e WHERE e.route_id = r.id)
                FROM routes r
                JOIN optimization_runs o ON o.id = r.run_id AND o.is_applied
                JOIN delivery_plans p ON p.id = o.plan_id AND p.status IN ('SEVK_EDILDI', 'TAMAMLANDI')
                JOIN depots d ON d.id = p.depot_id
                LEFT JOIN vehicles v ON v.id = r.vehicle_id
                WHERE r.status = 'TAMAMLANDI'
                  AND p.plan_date BETWEEN :from AND :to
                ORDER BY p.plan_date, r.id
                """)
                .setParameter("from", from)
                .setParameter("to", to)
                .getResultList();
        return rows.stream().map(r -> new CompletedRoute(((Number) r[0]).longValue(), toDate(r[1]),
                ((Number) r[2]).longValue(), r[3] == null ? null : ((Number) r[3]).longValue(), (String) r[4],
                num(r[5]), toInt(r[6]) == null ? 0 : toInt(r[6]), num(r[7]), r[8] == null ? null : num(r[8]),
                ((Number) r[9]).intValue(), ((Number) r[10]).intValue())).toList();
    }

    private static Integer toInt(Object o) {
        return o == null ? null : ((Number) o).intValue();
    }

    private static Instant toInstant(Object o) {
        return switch (o) {
            case null -> null;
            case Instant i -> i;
            case java.time.OffsetDateTime odt -> odt.toInstant();
            case java.sql.Timestamp ts -> ts.toInstant();
            default -> throw new IllegalStateException("beklenmeyen zaman tipi: " + o.getClass());
        };
    }

    private static LocalTime toTime(Object o) {
        return switch (o) {
            case null -> null;
            case LocalTime t -> t;
            case java.sql.Time t -> t.toLocalTime();
            default -> throw new IllegalStateException("beklenmeyen saat tipi: " + o.getClass());
        };
    }

    private static double num(Object o) {
        return o == null ? 0.0 : ((Number) o).doubleValue();
    }

    private static LocalDate toDate(Object o) {
        return o instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) o;
    }
}
