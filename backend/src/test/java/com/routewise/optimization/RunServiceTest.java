package com.routewise.optimization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import com.routewise.address.AddressRepository;
import com.routewise.cost.EmissionProperties;
import com.routewise.courier.CourierProperties;
import com.routewise.depot.DepotService;
import com.routewise.optimization.RunDtos.RunSummary;
import com.routewise.optimization.RunDtos.WindowFit;
import com.routewise.optimization.client.OptimizerClient;
import com.routewise.plan.DeliveryPlanRepository;
import com.routewise.recipient.RecipientRepository;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.user.UserRepository;
import com.routewise.vehicle.VehicleRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class RunServiceTest {

    private static final ZoneId TZ = ZoneId.of("Europe/Istanbul");

    private OptimizationRunRepository runs;
    private PlannedRouteRepository routes;
    private RouteStopRepository stops;
    private DeliveryPlanRepository plans;
    private RunService service;

    @BeforeEach
    void setUp() {
        runs = mock(OptimizationRunRepository.class);
        routes = mock(PlannedRouteRepository.class);
        stops = mock(RouteStopRepository.class);
        plans = mock(DeliveryPlanRepository.class);
        service = new RunService(runs, routes, stops, plans, mock(ShipmentRepository.class),
                mock(AddressRepository.class), mock(VehicleRepository.class), mock(DepotService.class),
                mock(OptimizerClient.class), mock(RecipientRepository.class), mock(UserRepository.class),
                Clock.fixed(Instant.parse("2026-12-28T06:00:00Z"), TZ), new CourierProperties(null, null),
                new EmissionProperties(null));
    }

    /** A planned arrival at local time {@code hhmm} against a 09:00–12:00 window. */
    private static RouteStopRepository.WindowedStop stop(long runId, String hhmm) {
        Instant eta = LocalTime.parse(hhmm).atDate(LocalDate.of(2026, 12, 28)).atZone(TZ).toInstant();
        return new RouteStopRepository.WindowedStop() {
            @Override public Long getRunId() { return runId; }
            @Override public Instant getEta() { return eta; }
            @Override public LocalTime getWindowStart() { return LocalTime.of(9, 0); }
            @Override public LocalTime getWindowEnd() { return LocalTime.of(12, 0); }
        };
    }

    private static OptimizationRun run(long id, Algorithm algorithm) {
        OptimizationRun r = new OptimizationRun(3L, algorithm, false, false, BigDecimal.TEN, 600, (short) 1, 5);
        ReflectionTestUtils.setField(r, "id", id);
        return r;
    }

    @Test
    @DisplayName("Koşu başına: aralıklı durak, aralık dışında varılan (erken ya da geç) ve toplam sapma")
    void shouldCountStopsOutsideTheirWindowPerRun() {
        when(stops.windowedStopsOf(anyCollection())).thenReturn(List.of(
                stop(1, "08:30"), stop(1, "10:00"), stop(1, "12:15"),   // 30 dk erken, içinde, 15 dk geç
                stop(2, "11:59")));

        assertThat(service.windowFit(List.of(1L, 2L))).containsOnly(
                Map.entry(1L, new WindowFit(3, 2, 45)),
                Map.entry(2L, new WindowFit(1, 0, 0)));
    }

    @Test
    @DisplayName("Plan koşularının özetinde aralık bilgisi; aralıklı durağı olmayan koşuda sıfır")
    void shouldPutTheWindowFitIntoEachSummary() {
        when(plans.existsById(3L)).thenReturn(true);
        when(runs.findByPlanIdOrderByIdDesc(3L)).thenReturn(List.of(run(2, Algorithm.ROUTEWISE), run(1, Algorithm.NAIVE)));
        when(stops.windowedStopsOf(anyCollection())).thenReturn(List.of(stop(1, "08:00")));

        List<RunSummary> out = service.forPlan(3L);

        assertThat(out).extracting(RunSummary::windows)
                .containsExactly(WindowFit.NONE, new WindowFit(1, 1, 60));
    }
}
