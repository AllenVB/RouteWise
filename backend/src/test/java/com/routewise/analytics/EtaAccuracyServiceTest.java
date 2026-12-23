package com.routewise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import com.routewise.analytics.AnalyticsRepository.ClosedStop;
import com.routewise.analytics.EtaAccuracyService.EtaAccuracy;
import com.routewise.common.error.ApiException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class EtaAccuracyServiceTest {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 23);
    /** 10:00 İstanbul. */
    private static final Instant TEN = Instant.parse("2026-12-23T07:00:00Z");

    /** ETA {@code etaMin} dakika sonra, planlanan teslim 5 dk; kapanış ETA + 5 + {@code lateMin}. */
    private static ClosedStop stop(long courier, int etaMin, double lateMin, Integer observedS) {
        Instant eta = TEN.plusSeconds(etaMin * 60L);
        return new ClosedStop(eta, eta.plusSeconds(300 + Math.round(lateMin * 60)), 300, 9, observedS, courier,
                "Kurye " + courier, null, null);
    }

    @Nested
    @DisplayName("Özet")
    class Summary {

        @Test
        @DisplayName("sapma planlanan kapanışa göre; ±15 dk zamanında, ötesi erken/geç")
        void shouldClassifyAgainstPlannedClose() {
            List<ClosedStop> stops = List.of(stop(1, 0, 0, 240), stop(1, 30, 15, 360), stop(1, 60, -16, null),
                    stop(2, 90, 40, null));

            EtaAccuracy r = EtaAccuracyService.summarize(DAY, DAY, stops, IST);

            assertThat(r.overall().stops()).isEqualTo(4);
            assertThat(r.overall().onTime()).isEqualTo(2);
            assertThat(r.overall().early()).isEqualTo(1);
            assertThat(r.overall().late()).isEqualTo(1);
            assertThat(r.overall().onTimePct()).isEqualTo(50.0);
            assertThat(r.overall().meanMin()).isEqualTo(9.8);
            assertThat(r.overall().medianAbsMin()).isEqualTo(15.0);
            assertThat(r.overall().p90AbsMin()).isEqualTo(40.0);
            assertThat(r.toleranceMin()).isEqualTo(15);
        }

        @Test
        @DisplayName("kurye bazında, en çok durağı olan önce; gözlenen teslim süresi ortalaması")
        void shouldBreakDownByCourier() {
            List<ClosedStop> stops = List.of(stop(2, 0, 20, null), stop(1, 0, 0, 240), stop(1, 30, 2, 360));

            EtaAccuracy r = EtaAccuracyService.summarize(DAY, DAY, stops, IST);

            assertThat(r.couriers()).extracting(c -> c.courierId()).containsExactly(1L, 2L);
            assertThat(r.couriers().get(0).deviation().onTimePct()).isEqualTo(100.0);
            assertThat(r.couriers().get(0).meanObservedServiceMin()).isEqualTo(5.0);
            assertThat(r.couriers().get(1).meanObservedServiceMin()).isNull();
            assertThat(r.observedServiceStops()).isEqualTo(2);
            assertThat(r.meanObservedServiceMin()).isEqualTo(5.0);
            assertThat(r.meanPlannedServiceMin()).isEqualTo(5.0);
        }

        @Test
        @DisplayName("planlanan ETA saatine göre gruplanır")
        void shouldGroupByPlannedHour() {
            List<ClosedStop> stops = List.of(stop(1, 0, 10, null), stop(1, 30, 20, null), stop(1, 70, -4, null));

            EtaAccuracy r = EtaAccuracyService.summarize(DAY, DAY, stops, IST);

            assertThat(r.byHour()).extracting(h -> h.hour()).containsExactly(10, 11);
            assertThat(r.byHour().get(0).meanMin()).isEqualTo(15.0);
            assertThat(r.byHour().get(1).stops()).isEqualTo(1);
        }

        @Test
        @DisplayName("aralık uyumu kapıdaki ana göre (kapanış − planlanan teslim)")
        void shouldMeasureWindowAtTheDoor() {
            Instant eta = TEN;
            // Kapıda 11:55 — aralık içinde; kapanış 12:00 aralığın ucunda değil, kapı ölçülür.
            ClosedStop inside = new ClosedStop(eta, Instant.parse("2026-12-23T09:00:00Z"), 300, 5, null, 1L, "K",
                    LocalTime.of(9, 0), LocalTime.of(11, 55));
            ClosedStop late = new ClosedStop(eta, Instant.parse("2026-12-23T09:30:00Z"), 300, 5, null, 1L, "K",
                    LocalTime.of(9, 0), LocalTime.of(12, 0));

            EtaAccuracy r = EtaAccuracyService.summarize(DAY, DAY, List.of(inside, late, stop(1, 0, 0, null)), IST);

            assertThat(r.windows().withWindow()).isEqualTo(2);
            assertThat(r.windows().inside()).isEqualTo(1);
            assertThat(r.windows().insidePct()).isEqualTo(50.0);
        }

        @Test
        @DisplayName("planlanan teslim süresi kaydı yoksa kargonun tahmini kullanılır")
        void shouldFallBackToShipmentEstimate() {
            ClosedStop old = new ClosedStop(TEN, TEN.plusSeconds(9 * 60), null, 9, null, 1L, "K", null, null);

            assertThat(EtaAccuracyService.deviationMin(old)).isZero();
        }

        @Test
        @DisplayName("veri yoksa yüzdeler ve ortalamalar boş")
        void shouldBeEmptyWithoutStops() {
            EtaAccuracy r = EtaAccuracyService.summarize(DAY, DAY, List.of(), IST);

            assertThat(r.overall().stops()).isZero();
            assertThat(r.overall().onTimePct()).isNull();
            assertThat(r.overall().medianAbsMin()).isNull();
            assertThat(r.windows().insidePct()).isNull();
            assertThat(r.couriers()).isEmpty();
        }
    }

    @Nested
    @DisplayName("Aralık")
    class Range {

        private final AnalyticsRepository repo = mock(AnalyticsRepository.class);
        private final EtaAccuracyService service = new EtaAccuracyService(repo, Clock.fixed(TEN, IST));

        @Test
        @DisplayName("varsayılan son 30 gün, bugüne kadar")
        void shouldDefaultToLast30Days() {
            when(repo.deliveredStops(any(), any())).thenReturn(List.of());

            EtaAccuracy r = service.report(null, null);

            assertThat(r.from()).isEqualTo(DAY.minusDays(30));
            assertThat(r.to()).isEqualTo(DAY);
            verify(repo).deliveredStops(DAY.minusDays(30), DAY);
        }

        @Test
        @DisplayName("ters ya da bir yıldan uzun aralık reddedilir")
        void shouldRejectBadRange() {
            assertThatThrownBy(() -> service.report(DAY, DAY.minusDays(1))).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> service.report(DAY.minusDays(400), DAY)).isInstanceOf(ApiException.class);
        }
    }
}
