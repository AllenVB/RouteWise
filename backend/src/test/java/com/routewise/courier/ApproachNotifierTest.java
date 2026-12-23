package com.routewise.courier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.routewise.notification.Notification.Type;
import com.routewise.notification.NotificationService;
import com.routewise.optimization.RouteStop;
import com.routewise.recipient.Recipient;
import com.routewise.recipient.RecipientRepository;
import com.routewise.shipment.Shipment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class ApproachNotifierTest {

    private static final Instant PLANNED = Instant.parse("2026-11-01T08:00:00Z");

    private final NotificationService notifications = mock(NotificationService.class);
    private final RecipientRepository recipients = mock(RecipientRepository.class);

    private List<RouteStop> all;
    private Map<Long, Shipment> byId;

    private static <T> T withId(T e, long id) {
        ReflectionTestUtils.setField(e, "id", id);
        return e;
    }

    /** Durak n: planlanan varış 08:00 + (n-1)*15 dk, kargo 60+n, alıcı 30+n, kullanıcı 900+n. */
    private RouteStop stop(int n) {
        return withId(new RouteStop(7L, 60L + n, n, (long) n, BigDecimal.ONE, 60,
                PLANNED.plus(Duration.ofMinutes(15L * (n - 1)))), 100L + n);
    }

    @BeforeEach
    void setUp() {
        all = List.of(stop(1), stop(2), stop(3), stop(4), stop(5));
        byId = new java.util.HashMap<>();
        for (int n = 1; n <= 5; n++) {
            byId.put(60L + n, withId(new Shipment("BND-2026-0006" + n, 30L + n, 40L + n,
                    BigDecimal.ONE, (short) 0, 5), 60L + n));
            all.get(n - 1).planService(300);
        }
        when(recipients.findAllById(anyList())).thenAnswer(inv -> ((List<?>) inv.getArgument(0)).stream()
                .map(id -> withId(new Recipient(900L + ((Long) id - 30L)), (Long) id)).toList());
    }

    private ApproachNotifier notifier(int ahead) {
        return new ApproachNotifier(notifications, recipients, new CourierProperties(ahead, 200));
    }

    @Nested
    @DisplayName("Kime gider")
    class Who {

        @Test
        @DisplayName("Kapanan duraktan sonraki ilk N açık durağın alıcısına, uzaklık sırasıyla")
        void shouldNotifyNextOpenStopsWhenStopCloses() {
            RouteStop first = all.get(0);
            first.deliver(PLANNED.plusSeconds(300));

            int sent = notifier(3).afterClose(first, all, byId, PLANNED.plusSeconds(300));

            assertThat(sent).isEqualTo(3);
            ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.captor();
            verify(notifications).notify(eq(902L), eq(62L), eq(Type.YAKLASIYOR), payload.capture());
            assertThat(payload.getValue()).containsEntry("stopsAway", 1).containsEntry("orderNumber", "BND-2026-00062");
            verify(notifications).notify(eq(903L), eq(63L), eq(Type.YAKLASIYOR), anyMap());
            verify(notifications).notify(eq(904L), eq(64L), eq(Type.YAKLASIYOR), anyMap());
            verify(notifications, never()).notify(eq(905L), any(), any(), anyMap());
            assertThat(all.get(3).isApproachNotified()).isTrue();
            assertThat(all.get(4).isApproachNotified()).isFalse();
        }

        @Test
        @DisplayName("Aynı alıcıya ikinci kez gitmez; pencereye yeni giren durağa gider")
        void shouldNotNotifyTwiceWhenNextStopCloses() {
            Instant t1 = PLANNED.plusSeconds(300);
            all.get(0).deliver(t1);
            notifier(3).afterClose(all.get(0), all, byId, t1);
            Instant t2 = t1.plusSeconds(900);
            all.get(1).fail(t2, "Adreste yok");

            int sent = notifier(3).afterClose(all.get(1), all, byId, t2);

            assertThat(sent).isEqualTo(1);
            verify(notifications).notify(eq(905L), eq(65L), eq(Type.YAKLASIYOR), anyMap());
        }

        @Test
        @DisplayName("Kapalı ve ertelenmiş duraklar sayılmaz")
        void shouldSkipClosedAndPostponedStops() {
            all.get(0).deliver(PLANNED);
            all.get(1).postpone();

            notifier(1).afterClose(all.get(0), all, byId, PLANNED);

            verify(notifications).notify(eq(903L), eq(63L), eq(Type.YAKLASIYOR), anyMap());
            verify(notifications, never()).notify(eq(902L), any(), any(), anyMap());
        }

        @Test
        @DisplayName("Alıcı profili yoksa bildirim atlanır ama durak işaretlenir")
        void shouldMarkStopWhenRecipientMissing() {
            when(recipients.findAllById(anyList())).thenReturn(List.of());
            all.get(0).deliver(PLANNED);

            int sent = notifier(2).afterClose(all.get(0), all, byId, PLANNED);

            assertThat(sent).isZero();
            assertThat(all.get(1).isApproachNotified()).isTrue();
            verify(notifications, never()).notify(any(), any(), any(), anyMap());
        }

        @Test
        @DisplayName("0 ayarı bildirimi kapatır")
        void shouldDoNothingWhenDisabled() {
            all.get(0).deliver(PLANNED);

            assertThat(notifier(0).afterClose(all.get(0), all, byId, PLANNED)).isZero();

            verify(notifications, never()).notify(any(), any(), any(), anyMap());
        }

        @Test
        @DisplayName("Son durak kapanınca bildirecek kimse kalmaz")
        void shouldDoNothingWhenNoOpenStopsLeft() {
            all.forEach(s -> s.deliver(PLANNED));

            assertThat(notifier(3).afterClose(all.get(4), all, byId, PLANNED)).isZero();

            verify(recipients, never()).findAllById(anyList());
        }
    }

    @Nested
    @DisplayName("Tahmini saat")
    class Estimate {

        @Test
        @DisplayName("Kuryenin gecikmesi sıradaki durağa yansır")
        void shouldShiftEtaByCurrentDelay() {
            RouteStop first = all.get(0);
            // Plan: 08:00 varış + 5 dk teslim = 08:05 bitiş; kurye 08:25'te kapattı → 20 dk geç.
            Instant now = PLANNED.plus(Duration.ofMinutes(25));
            first.deliver(now);

            notifier(1).afterClose(first, all, byId, now);

            ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.captor();
            verify(notifications).notify(eq(902L), eq(62L), eq(Type.YAKLASIYOR), payload.capture());
            assertThat(payload.getValue()).containsEntry("eta", "2026-11-01T08:35:00Z");
        }

        @Test
        @DisplayName("Erken kapanış saati öne çeker ama geçmiş bir saat söylenmez")
        void shouldNeverPromisePastTime() {
            RouteStop stop = all.get(1);
            Instant now = Instant.parse("2026-11-01T08:20:00Z");

            assertThat(ApproachNotifier.estimate(stop, Duration.ofMinutes(-10), now)).isEqualTo(now);
            assertThat(ApproachNotifier.estimate(stop, Duration.ofMinutes(-2), now)).isEqualTo(now);
            assertThat(ApproachNotifier.estimate(all.get(3), Duration.ofMinutes(-5), now))
                    .isEqualTo(Instant.parse("2026-11-01T08:40:00Z"));
        }

        @Test
        @DisplayName("Planlanan saati olmayan durak için saat boş, gecikme sıfır")
        void shouldHandleMissingEta() {
            RouteStop noEta = withId(new RouteStop(7L, 61L, 1, 1L, BigDecimal.ONE, 60), 199L);

            assertThat(ApproachNotifier.estimate(noEta, Duration.ofMinutes(5), PLANNED)).isNull();
            assertThat(ApproachNotifier.delay(noEta, byId.get(61L), PLANNED)).isZero();
        }

        @Test
        @DisplayName("Planlanan teslim süresi yoksa kargonun kendi süresi kullanılır")
        void shouldFallBackToShipmentServiceTime() {
            RouteStop stop = withId(new RouteStop(7L, 61L, 1, 1L, BigDecimal.ONE, 60, PLANNED), 198L);

            Duration d = ApproachNotifier.delay(stop, byId.get(61L), PLANNED.plus(Duration.ofMinutes(15)));

            assertThat(d).isEqualTo(Duration.ofMinutes(10));
            assertThat(ApproachNotifier.delay(stop, null, PLANNED)).isZero();
        }
    }
}
