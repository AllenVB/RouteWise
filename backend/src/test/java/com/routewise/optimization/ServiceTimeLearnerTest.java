package com.routewise.optimization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ServiceTimeLearnerTest {

    private static final Instant T0 = Instant.parse("2026-12-23T07:00:00Z");

    private final RouteStopRepository repo = mock(RouteStopRepository.class);
    private final ServiceTimeLearner learner = new ServiceTimeLearner(repo);
    private final PlannedRoute route = new PlannedRoute(1L, 2L, BigDecimal.ONE, 1000, BigDecimal.ONE);

    private static RouteStop stop(int seq, int driveS) {
        return new RouteStop(1L, 100L + seq, seq, 5L, BigDecimal.ONE, driveS);
    }

    @Nested
    @DisplayName("Gözlem")
    class Observe {

        @Test
        @DisplayName("iki kapanış arası, planlanan yol düşülerek teslim süresi olur")
        void shouldMeasureGapMinusDrive() {
            RouteStop first = stop(1, 300);
            RouteStop second = stop(2, 240);
            first.deliver(T0);

            learner.observe(route, second, List.of(first, second), T0.plusSeconds(240 + 180));

            assertThat(second.getObservedServiceS()).isEqualTo(180);
        }

        @Test
        @DisplayName("aralığın kendisi trafik öğrenmesi için yazılır — yoldan kısa sürse de (seçim yanlılığı yok)")
        void shouldRecordGapRegardlessOfSign() {
            RouteStop first = stop(1, 300);
            RouteStop fast = stop(2, 500);
            first.deliver(T0);

            learner.observe(route, fast, List.of(first, fast), T0.plusSeconds(400));

            assertThat(fast.getObservedGapS()).isEqualTo(400);
            assertThat(fast.getObservedServiceS()).isNull();
        }

        @Test
        @DisplayName("ilk durakta önceki kapanış yok: ölçülmez")
        void shouldSkipFirstStop() {
            RouteStop first = stop(1, 300);

            learner.observe(route, first, List.of(first), T0);

            assertThat(first.getObservedServiceS()).isNull();
        }

        @Test
        @DisplayName("sıra atlandıysa aradaki yol bilinmez: ölçülmez")
        void shouldSkipWhenOutOfOrder() {
            RouteStop first = stop(1, 300);
            RouteStop second = stop(2, 240);
            RouteStop third = stop(3, 200);
            first.deliver(T0);

            learner.observe(route, third, List.of(first, second, third), T0.plusSeconds(600));

            assertThat(third.getObservedServiceS()).isNull();
        }

        @Test
        @DisplayName("önceki durak başarısız da olsa kapanışı başlangıçtır")
        void shouldCountFailedPredecessor() {
            RouteStop first = stop(1, 300);
            RouteStop second = stop(2, 100);
            first.fail(T0, "Adreste yok");

            learner.observe(route, second, List.of(first, second), T0.plusSeconds(400));

            assertThat(second.getObservedServiceS()).isEqualTo(300);
        }

        @Test
        @DisplayName("mola araya girdiyse ölçülmez")
        void shouldSkipAcrossBreak() {
            route.scheduleBreak(1, 1800);
            RouteStop first = stop(1, 300);
            RouteStop second = stop(2, 100);
            first.deliver(T0);

            learner.observe(route, second, List.of(first, second), T0.plusSeconds(2100));

            assertThat(second.getObservedServiceS()).isNull();
        }

        @Test
        @DisplayName("yoldan kısa süren aralık (negatif) ve bir saati aşan boşluk sayılmaz")
        void shouldSkipImplausibleGaps() {
            RouteStop first = stop(1, 300);
            RouteStop fast = stop(2, 500);
            first.deliver(T0);
            learner.observe(route, fast, List.of(first, fast), T0.plusSeconds(400));
            assertThat(fast.getObservedServiceS()).isNull();

            RouteStop slow = stop(2, 100);
            learner.observe(route, slow, List.of(first, slow), T0.plusSeconds(3601));
            assertThat(slow.getObservedServiceS()).isNull();
            assertThat(slow.getObservedGapS()).isNull();
        }

        @Test
        @DisplayName("yol süresi bilinmeyen durak ölçülmez")
        void shouldSkipWithoutPlannedDrive() {
            RouteStop first = stop(1, 300);
            RouteStop second = new RouteStop(1L, 102L, 2, 5L, BigDecimal.ONE, null);
            first.deliver(T0);

            learner.observe(route, second, List.of(first, second), T0.plusSeconds(400));

            assertThat(second.getObservedServiceS()).isNull();
        }
    }

    @Nested
    @DisplayName("Öğrenilen süre")
    class Learned {

        @Test
        @DisplayName("medyan saniyeye yuvarlanır ve 60–1800 sn aralığına kırpılır")
        void shouldRoundAndClamp() {
            when(repo.learnedServiceTimes(anyCollection(), anyInt(), anyInt())).thenReturn(List.of(
                    new Object[] {1L, 150.4, 3L},
                    new Object[] {2L, 20.0, 2L},
                    new Object[] {3L, 5000.0, 4L}));

            var learned = learner.learned(List.of(1L, 2L, 3L, 4L));

            assertThat(learned).containsEntry(1L, 150).containsEntry(2L, 60).containsEntry(3L, 1800)
                    .doesNotContainKey(4L);
        }

        @Test
        @DisplayName("adres yoksa sorgu atılmaz")
        void shouldNotQueryWithoutAddresses() {
            assertThat(learner.learned(List.of())).isEmpty();
            verifyNoInteractions(repo);
        }
    }
}
