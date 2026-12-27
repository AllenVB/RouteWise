package com.routewise.optimization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.routewise.optimization.TrafficLearner.HourFit;
import com.routewise.optimization.TrafficLearner.Observation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Saate göre trafik: kapanış aralığından "kapı süresi + çarpan × serbest akış" ayrıştırılır. */
class TrafficLearnerTest {

    private static final TrafficProperties DEFAULTS = new TrafficProperties(null, null, null, null, null, null, null);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T09:00:00Z"), ZoneId.of("Europe/Istanbul"));

    /** {@code gap = door + slope × t}, t = 120, 180, … (yeterince yayılmış bacaklar). */
    private static List<Observation> line(int hour, int n, double door, double slope) {
        List<Observation> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double t = 120 + 60.0 * i;
            out.add(new Observation(hour, t, door + slope * t));
        }
        return out;
    }

    private static TrafficProperties props(int minObs, int prior, double min, double max) {
        return new TrafficProperties(true, 60, minObs, prior, 60, min, max);
    }

    @Nested
    @DisplayName("Saat başı uydurma")
    class Fit {

        @Test
        @DisplayName("eğim çarpandır, kesişim kapı süresi; az veride 1'e çekilir")
        void shouldSeparateDoorTimeFromDriveAndShrink() {
            HourFit fit = TrafficLearner.fitHour(9, line(9, 40, 150, 1.5), DEFAULTS);

            assertThat(fit.learned()).isTrue();
            assertThat(fit.observations()).isEqualTo(40);
            assertThat(fit.slope()).isEqualTo(1.5);
            assertThat(fit.doorTimeS()).isEqualTo(150.0);
            // (40 × 1,5 + 20 × 1) / 60
            assertThat(fit.factor()).isEqualTo(1.333);
        }

        @Test
        @DisplayName("öncül ağırlığı 0 ise ham eğim kullanılır")
        void shouldUseRawSlopeWithoutPrior() {
            assertThat(TrafficLearner.fitHour(8, line(8, 12, 100, 1.2), props(10, 0, 0.8, 2.5)).factor())
                    .isEqualTo(1.2);
        }

        @Test
        @DisplayName("çarpan alt ve üst sınıra kırpılır")
        void shouldClamp() {
            assertThat(TrafficLearner.fitHour(17, line(17, 50, 60, 6.0), props(10, 0, 0.8, 2.5)).factor())
                    .isEqualTo(2.5);
            assertThat(TrafficLearner.fitHour(3, line(3, 50, 60, 0.2), props(10, 0, 0.8, 2.5)).factor())
                    .isEqualTo(0.8);
        }

        @Test
        @DisplayName("az gözlemli saat öğrenilmez: çarpan 1")
        void shouldNotLearnFromFewObservations() {
            HourFit fit = TrafficLearner.fitHour(9, line(9, 9, 150, 1.5), DEFAULTS);

            assertThat(fit.learned()).isFalse();
            assertThat(fit.factor()).isEqualTo(1.0);
            assertThat(fit.slope()).isNull();
        }

        @Test
        @DisplayName("bacaklar hep aynı uzunluktaysa eğim okunamaz: çarpan 1")
        void shouldNotLearnWithoutSpreadOfLegs() {
            List<Observation> same = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                same.add(new Observation(9, 300, 600 + i));
            }

            assertThat(TrafficLearner.fitHour(9, same, DEFAULTS).learned()).isFalse();
        }

        @Test
        @DisplayName("24 saat sırayla döner; saat dışı gözlem yok sayılır")
        void shouldFitAllHours() {
            List<Observation> obs = new ArrayList<>(line(9, 40, 150, 1.5));
            obs.add(new Observation(24, 100, 100));
            obs.add(new Observation(-1, 100, 100));

            List<HourFit> fits = TrafficLearner.fit(obs, DEFAULTS);

            assertThat(fits).hasSize(24);
            assertThat(fits).extracting(HourFit::hour).containsExactlyElementsOf(
                    java.util.stream.IntStream.range(0, 24).boxed().toList());
            assertThat(fits).filteredOn(HourFit::learned).extracting(HourFit::hour).containsExactly(9);
        }
    }

    @Nested
    @DisplayName("Profil")
    class ProfileOf {

        private final RouteStopRepository repo = mock(RouteStopRepository.class);

        @Test
        @DisplayName("gözlemler deponun saat diliminde, geriye bakma süresiyle okunur")
        void shouldReadObservationsAndSendFactors() {
            List<Object[]> rows = new ArrayList<>();
            for (Observation o : line(9, 40, 150, 1.5)) {
                rows.add(new Object[] {o.hour(), (int) o.freeFlowS(), (int) o.gapS()});
            }
            when(repo.trafficObservations(Instant.parse("2026-10-25T09:00:00Z"), "Europe/Istanbul"))
                    .thenReturn(rows);

            TrafficLearner learner = new TrafficLearner(repo, DEFAULTS, CLOCK);

            assertThat(learner.profile().enabled()).isTrue();
            assertThat(learner.factors()).hasSize(24).element(9).isEqualTo(1.333);
            assertThat(learner.factors()).element(10).isEqualTo(1.0);
        }

        @Test
        @DisplayName("hiçbir saat öğrenilmediyse çarpan gönderilmez (serbest akış)")
        void shouldSendNothingWhenNothingLearned() {
            when(repo.trafficObservations(any(), anyString())).thenReturn(List.of());

            assertThat(new TrafficLearner(repo, DEFAULTS, CLOCK).factors()).isNull();
        }

        @Test
        @DisplayName("kapalıysa veritabanına bakılmaz, çarpan gönderilmez")
        void shouldStayOffWhenDisabled() {
            TrafficProperties off = new TrafficProperties(false, null, null, null, null, null, null);

            TrafficLearner learner = new TrafficLearner(repo, off, CLOCK);

            assertThat(learner.profile().enabled()).isFalse();
            assertThat(learner.factors()).isNull();
            verifyNoInteractions(repo);
        }
    }

    @Nested
    @DisplayName("Ayarlar")
    class Settings {

        @Test
        @DisplayName("varsayılanlar")
        void shouldDefault() {
            assertThat(DEFAULTS.enabled()).isTrue();
            assertThat(DEFAULTS.lookbackDays()).isEqualTo(60);
            assertThat(DEFAULTS.minObservations()).isEqualTo(10);
            assertThat(DEFAULTS.priorWeight()).isEqualTo(20);
            assertThat(DEFAULTS.minLegSpreadS()).isEqualTo(60);
            assertThat(DEFAULTS.minFactor()).isEqualTo(0.8);
            assertThat(DEFAULTS.maxFactor()).isEqualTo(2.5);
        }

        @Test
        @DisplayName("optimizerın kabul etmediği ya da 1'i dışlayan sınırlar reddedilir")
        void shouldRejectBadBounds() {
            assertThatThrownBy(() -> new TrafficProperties(true, 60, 10, 20, 60, 0.4, 2.0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TrafficProperties(true, 60, 10, 20, 60, 0.8, 4.5))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TrafficProperties(true, 60, 10, 20, 60, 1.1, 2.0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TrafficProperties(true, 0, 10, 20, 60, 0.8, 2.0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TrafficProperties(true, 60, 1, 20, 60, 0.8, 2.0))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
