package com.routewise.optimization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;

import com.routewise.depot.Depot;
import com.routewise.shipment.Shipment;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class StopTimingTest {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 23);
    /** 09:00 İstanbul. */
    private static final Instant OPEN = Instant.parse("2026-12-23T06:00:00Z");

    @Test
    @DisplayName("saat, çıkıştan saniyeye çevrilir; yeniden rotalamada geçmiş saat negatiftir")
    void shouldConvertWallClockToSecondsFromBase() {
        assertThat(StopTiming.secondsFrom(OPEN, DAY, LocalTime.of(12, 0), IST)).isEqualTo(10_800.0);
        assertThat(StopTiming.secondsFrom(OPEN.plusSeconds(4 * 3600), DAY, LocalTime.of(12, 0), IST))
                .isEqualTo(-3_600.0);
        assertThat(StopTiming.secondsFrom(OPEN, DAY, null, IST)).isNull();
    }

    @Test
    @DisplayName("öğrenilmiş süre varsa o, yoksa kargonun kendi tahmini")
    void shouldPreferLearnedServiceTime() {
        Shipment s = new Shipment("BND-1", 1L, 42L, BigDecimal.ONE, (short) 0, 4);

        assertThat(StopTiming.serviceS(s, Map.of(42L, 95))).isEqualTo(95.0);
        assertThat(StopTiming.serviceS(s, Map.of())).isEqualTo(240.0);
    }

    @Nested
    @DisplayName("Mola")
    class Break {

        private Depot depot(Double at, int minutes) {
            Depot d = mock(Depot.class);
            when(d.breakAtS()).thenReturn(at);
            when(d.breakMinutes()).thenReturn(minutes);
            return d;
        }

        @Test
        @DisplayName("yeniden rotalamada molaya kalan süre, saat geçtiyse mola yok")
        void shouldShiftBreakToRerouteBase() {
            Depot d = depot(18_000.0, 60);

            assertThat(StopTiming.breakAtS(d, OPEN, OPEN)).isEqualTo(18_000.0);
            assertThat(StopTiming.breakAtS(d, OPEN, OPEN.plusSeconds(3_000))).isEqualTo(15_000.0);
            assertThat(StopTiming.breakAtS(d, OPEN, OPEN.plusSeconds(18_000))).isNull();
            assertThat(StopTiming.breakAtS(depot(null, 0), OPEN, OPEN)).isNull();
        }

        @Test
        @DisplayName("mola süresi saniye; kapalıysa null")
        void shouldReportBreakDuration() {
            assertThat(StopTiming.breakDurationS(depot(1.0, 30))).isEqualTo(1_800.0);
            assertThat(StopTiming.breakDurationS(depot(null, 0))).isNull();
        }
    }

    @Nested
    @DisplayName("Aralığa göre varış")
    class WindowOffset {

        private final LocalTime from = LocalTime.of(12, 0);
        private final LocalTime to = LocalTime.of(15, 0);

        @Test
        @DisplayName("erken negatif, geç pozitif, içeride 0 (yukarı yuvarlanmış dakika)")
        void shouldSignOffset() {
            Instant noon = Instant.parse("2026-12-23T09:00:00Z");
            assertThat(StopTiming.windowOffsetMin(noon.minusSeconds(61), from, to, IST)).isEqualTo(-2);
            assertThat(StopTiming.windowOffsetMin(noon, from, to, IST)).isZero();
            assertThat(StopTiming.windowOffsetMin(noon.plusSeconds(3 * 3600), from, to, IST)).isZero();
            assertThat(StopTiming.windowOffsetMin(noon.plusSeconds(3 * 3600 + 30), from, to, IST)).isEqualTo(1);
        }

        @Test
        @DisplayName("aralık ya da ETA yoksa null")
        void shouldBeNullWithoutWindowOrEta() {
            assertThat(StopTiming.windowOffsetMin(null, from, to, IST)).isNull();
            assertThat(StopTiming.windowOffsetMin(OPEN, null, null, IST)).isNull();
        }
    }

    @Test
    @DisplayName("durak sınırı int olarak, sınırsızsa null")
    void shouldExposeStopCap() {
        Depot d = mock(Depot.class);
        when(d.getMaxStopsPerRoute()).thenReturn((short) 25);
        assertThat(StopTiming.maxStops(d)).isEqualTo(25);
        when(d.getMaxStopsPerRoute()).thenReturn(null);
        assertThat(StopTiming.maxStops(d)).isNull();
    }
}
