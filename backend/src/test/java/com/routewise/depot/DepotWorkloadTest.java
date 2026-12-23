package com.routewise.depot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

/** İş Kanunu md. 68: ara dinlenme süresi ve zamanı. */
class DepotWorkloadTest {

    private static Depot depot(int workdayMin) {
        Depot d = new Depot(1L, "Merkez", null, 1L);
        ReflectionTestUtils.setField(d, "maxRouteDurationMin", workdayMin);
        ReflectionTestUtils.setField(d, "breakEnabled", true);
        return d;
    }

    @ParameterizedTest(name = "{0} dk çalışma günü → {1} dk mola")
    @CsvSource({"180, 15", "240, 15", "241, 30", "450, 30", "451, 60", "600, 60"})
    @DisplayName("mola süresi çalışma gününün uzunluğundan")
    void shouldFollowLabourLaw(int workdayMin, int breakMin) {
        assertThat(depot(workdayMin).breakMinutes()).isEqualTo(breakMin);
    }

    @Test
    @DisplayName("mola günün ortasında")
    void shouldPlaceBreakMidDay() {
        assertThat(depot(600).breakAtS()).isEqualTo(18_000.0);
    }

    @Test
    @DisplayName("mola kapatılınca süre 0, zaman yok; durak sınırı yazılır")
    void shouldTurnBreakOffAndSetCap() {
        Depot d = depot(600);

        d.setWorkload((short) 30, false);

        assertThat(d.breakMinutes()).isZero();
        assertThat(d.breakAtS()).isNull();
        assertThat(d.getMaxStopsPerRoute()).isEqualTo((short) 30);
        assertThat(d.isBreakEnabled()).isFalse();
    }

    @Test
    @DisplayName("sıfır durak sınırı reddedilir, boş sınırsız demektir")
    void shouldRejectNonPositiveCap() {
        Depot d = depot(600);
        assertThatThrownBy(() -> d.setWorkload((short) 0, true)).isInstanceOf(IllegalArgumentException.class);

        d.setWorkload(null, true);
        assertThat(d.getMaxStopsPerRoute()).isNull();
    }
}
