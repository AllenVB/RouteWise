package com.routewise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.routewise.analytics.AnalyticsRepository.CompletedRoute;
import com.routewise.analytics.DrivenCostService.DrivenReport;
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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Sürülen yol kuryenin kapanış sırasından yeniden kurulur; para planınkiyle aynı modelle. */
class DrivenCostServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);
    private static final Instant NINE_THIRTY = Instant.parse("2026-12-21T06:30:00Z");
    /** Düğüm → konum (m); süre = mesafe / 10. */
    private static final Map<Long, Double> X = Map.of(1L, 0.0, 10L, 1000.0, 20L, 2000.0, 30L, 3000.0, 99L, 0.0);

    private final AnalyticsRepository repo = mock(AnalyticsRepository.class);
    private final RouteStopRepository stops = mock(RouteStopRepository.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final CostParametersRepository costs = mock(CostParametersRepository.class);
    private final DistanceMatrixProvider matrices = mock(DistanceMatrixProvider.class);
    private final DrivenCostService service = new DrivenCostService(repo, stops, vehicles, costs, matrices,
            new EmissionProperties(null), Clock.fixed(Instant.parse("2026-12-24T09:00:00Z"), ZoneId.of("Europe/Istanbul")));

    private static DistanceMatrix matrix(List<Long> ids) {
        int n = ids.size();
        Double[][] d = new Double[n][n];
        Double[][] t = new Double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                boolean cut = ids.get(i) == 99L || ids.get(j) == 99L;
                double m = Math.abs(X.get(ids.get(i)) - X.get(ids.get(j)));
                d[i][j] = cut && i != j ? null : m;
                t[i][j] = cut && i != j ? null : m / 10;
            }
        }
        return new DistanceMatrix("h", ids, d, t, 0);
    }

    private static RouteStop stop(int seq, long node) {
        RouteStop s = new RouteStop(5L, 100L + seq, seq, node, BigDecimal.ONE, 100);
        s.planService(300);
        return s;
    }

    private static CompletedRoute route(long id) {
        return new CompletedRoute(id, DAY, 1L, 7L, "10 A 1", 6000, 3000, 0.57, 120.0, 0, 1);
    }

    @BeforeEach
    void setUp() {
        when(matrices.forNodes(anyList())).thenAnswer(inv -> matrix(inv.getArgument(0)));
        when(vehicles.findAllById(anyList())).thenReturn(List.of(new Vehicle(7L, 1L, "10 A 1", BigDecimal.TEN)));
        when(costs.findFirstByEffectiveFromLessThanEqualOrderByEffectiveFromDesc(DAY)).thenReturn(Optional.of(
                new CostParameters(new BigDecimal("44.00"), new BigDecimal("150.00"), BigDecimal.ZERO, DAY)));
    }

    @Test
    @DisplayName("kapanış sırası izlenir: depo → 20 → 10 → depo; süre ölçülen aralık + iki serbest akış ucu")
    void shouldRebuildDrivenPathFromCloseOrder() {
        RouteStop a = stop(1, 10L);
        RouteStop b = stop(2, 20L);
        RouteStop c = stop(3, 30L);
        b.deliver(NINE_THIRTY);
        a.fail(NINE_THIRTY.plusSeconds(1800), "Adreste yok");
        c.postpone();
        when(repo.completedRoutes(LocalDate.of(2026, 11, 24), LocalDate.of(2026, 12, 24))).thenReturn(List.of(route(5L)));
        when(stops.findByRouteIdInOrderByRouteIdAscSequenceNoAsc(List.of(5L))).thenReturn(List.of(a, b, c));

        DrivenReport r = service.report(null, null);

        assertThat(r.unmeasured()).isZero();
        assertThat(r.routes()).singleElement().satisfies(row -> {
            assertThat(row.plannedStops()).isEqualTo(2);
            assertThat(row.visitedStops()).isEqualTo(2);
            assertThat(row.postponedStops()).isEqualTo(1);
            assertThat(row.reroutes()).isEqualTo(1);
            assertThat(row.driven().distanceKm()).isEqualByComparingTo("4.00");
            // 200 (depo→20) + 300 (ilk kapı) + 1800 (kapanışlar arası) + 100 (10→depo)
            assertThat(row.driven().durationS()).isEqualTo(2400);
            assertThat(row.driven().fuelL()).isEqualByComparingTo("0.380");
            assertThat(row.driven().co2Kg()).isEqualByComparingTo("0.99");
            // 0,38 L × 44 + 2400/3600 sa × 150 + 0 günlük
            assertThat(row.driven().costTry()).isEqualByComparingTo("116.72");
            assertThat(row.planned().distanceKm()).isEqualByComparingTo("6.00");
            assertThat(row.planned().costTry()).isEqualByComparingTo("120.00");
            assertThat(row.planned().co2Kg()).isEqualByComparingTo("1.49");
        });
        assertThat(r.costDiffPct()).isEqualByComparingTo("-2.7");
        assertThat(r.distanceDiffPct()).isEqualByComparingTo("-33.3");
    }

    @Test
    @DisplayName("mola sürücü ücretine girmez, sürülen süreye girer")
    void shouldNotPayTheBreak() {
        RouteStop a = stop(1, 10L);
        a.deliver(NINE_THIRTY);
        CompletedRoute withBreak = new CompletedRoute(5L, DAY, 1L, 7L, "10 A 1", 2000, 1000, 0.19, 50.0, 1800, 0);
        when(repo.completedRoutes(any(), any())).thenReturn(List.of(withBreak));
        when(stops.findByRouteIdInOrderByRouteIdAscSequenceNoAsc(List.of(5L))).thenReturn(List.of(a));

        var row = service.report(DAY, DAY).routes().get(0);

        // 100 + 300 + 0 + 100 = 500 s; ücretli süre negatif olamaz → sadece yakıt (0,19 L × 44)
        assertThat(row.driven().durationS()).isEqualTo(500);
        assertThat(row.driven().costTry()).isEqualByComparingTo("8.36");
    }

    @Test
    @DisplayName("hiç kapanmamış ya da yolu kopuk rota ölçülmez; fiyat yoksa para da yok")
    void shouldCountUnmeasuredAndMissingPrices() {
        RouteStop open = stop(1, 10L);
        RouteStop cut = stop(1, 99L);
        cut.deliver(NINE_THIRTY);
        RouteStop fine = stop(1, 10L);
        fine.deliver(NINE_THIRTY);
        List<CompletedRoute> list = new ArrayList<>(List.of(route(5L), route(6L), route(7L)));
        when(repo.completedRoutes(any(), any())).thenReturn(list);
        RouteStop[] byRoute = {open, cut, fine};
        List<RouteStop> all = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            org.springframework.test.util.ReflectionTestUtils.setField(byRoute[i], "routeId", 5L + i);
            all.add(byRoute[i]);
        }
        when(stops.findByRouteIdInOrderByRouteIdAscSequenceNoAsc(List.of(5L, 6L, 7L))).thenReturn(all);
        when(costs.findFirstByEffectiveFromLessThanEqualOrderByEffectiveFromDesc(DAY)).thenReturn(Optional.empty());

        DrivenReport r = service.report(DAY, DAY);

        assertThat(r.unmeasured()).isEqualTo(2);
        assertThat(r.routes()).singleElement().satisfies(row -> assertThat(row.driven().costTry()).isNull());
        assertThat(r.driven().costTry()).isNull();
        assertThat(r.costDiffPct()).isNull();
        assertThat(r.driven().distanceKm()).isEqualByComparingTo("2.00");
    }

    @Test
    @DisplayName("tamamlanan rota yoksa boş rapor")
    void shouldReturnEmptyReport() {
        when(repo.completedRoutes(any(), any())).thenReturn(List.of());

        DrivenReport r = service.report(DAY, DAY);

        assertThat(r.routes()).isEmpty();
        assertThat(r.planned()).isNull();
        assertThat(r.costDiffPct()).isNull();
    }

    @Test
    @DisplayName("ters ya da 366 günü aşan aralık 400")
    void shouldValidateRange() {
        assertThatThrownBy(() -> service.report(DAY, DAY.minusDays(1)))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.report(DAY.minusDays(400), DAY))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("yüzde farkı: plan sıfırsa hesaplanmaz")
    void shouldNotDivideByZero() {
        assertThat(DrivenCostService.diffPct(BigDecimal.ZERO, BigDecimal.ONE)).isNull();
        assertThat(DrivenCostService.diffPct(new BigDecimal("200"), new BigDecimal("210"))).isEqualByComparingTo("5.0");
    }
}
