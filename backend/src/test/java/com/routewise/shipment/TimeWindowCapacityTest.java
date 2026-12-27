package com.routewise.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.optimization.RouteStopRepository;
import com.routewise.shipment.TimeWindowCapacity.Availability;
import com.routewise.shipment.TimeWindowCapacity.SlotAvailability;
import com.routewise.shipment.TimeWindowProperties.Slot;
import com.routewise.vehicle.Vehicle;
import com.routewise.vehicle.VehicleRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Saat aralığı kapasitesi: araç × aralık süresi × kullanım ÷ durak başı süre. */
class TimeWindowCapacityTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);
    private static final LocalTime NINE = LocalTime.of(9, 0);
    private static final LocalTime NOON = LocalTime.of(12, 0);
    private static final TimeWindowProperties DEFAULTS = new TimeWindowProperties(null, null, null, null, null);

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final RouteStopRepository stops = mock(RouteStopRepository.class);
    private final DepotService depots = mock(DepotService.class);
    private final TimeWindowCapacity capacity = new TimeWindowCapacity(shipments, vehicles, stops, depots, DEFAULTS,
            Clock.fixed(Instant.parse("2026-12-24T09:00:00Z"), ZoneId.of("Europe/Istanbul")));

    private static Shipment windowed(long id, LocalTime start, LocalTime end) {
        Shipment s = new Shipment("BND-2026-%05d".formatted(id), 12L, 31L, BigDecimal.ONE, DAY);
        ReflectionTestUtils.setField(s, "id", id);
        s.setTimeWindow(start, end);
        return s;
    }

    private void fleet(int n) {
        List<Vehicle> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(new Vehicle((long) i + 1, 1L, "10 A " + i, BigDecimal.TEN));
        }
        when(vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(1L)).thenReturn(list);
    }

    private void pace(double medianS, long n) {
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] {medianS, n});
        when(stops.stopPaceOf(1L, Instant.parse("2026-10-25T09:00:00Z"))).thenReturn(rows);
    }

    @BeforeEach
    void setUp() {
        Depot depot = mock(Depot.class);
        when(depot.getId()).thenReturn(1L);
        when(depot.getOpeningTime()).thenReturn(LocalTime.of(8, 0));
        when(depot.getClosingTime()).thenReturn(LocalTime.of(17, 0));
        when(depots.byIdOrPrimary(1L)).thenReturn(depot);
        when(depots.byIdOrPrimary(null)).thenReturn(depot);
        when(depots.primaryId()).thenReturn(1L);
        when(stops.stopPaceOf(anyLong(), any())).thenReturn(Collections.emptyList());
    }

    @Nested
    @DisplayName("Günün doluluğu")
    class Day {

        @Test
        @DisplayName("ölçülen durak süresiyle kapasite; aralık depo saatine kırpılır; ortası hangi aralıktaysa oraya sayılır")
        void shouldComputeCapacityAndBookings() {
            fleet(2);
            pace(600.4, 30);
            when(shipments.findWindowedOn(DAY, false, 1L, true, -1L)).thenReturn(List.of(
                    windowed(1, NINE, NOON), windowed(2, NINE, NOON), windowed(3, NINE, NOON),
                    windowed(4, LocalTime.of(10, 30), LocalTime.of(13, 30)),   // ortası 12:00 → öğle
                    windowed(5, LocalTime.of(17, 0), LocalTime.of(18, 0))));   // depo kapalıyken: sayılmaz

            Availability a = capacity.forDepot(1L, DAY);

            assertThat(a.vehicles()).isEqualTo(2);
            assertThat(a.stopSeconds()).isEqualTo(600);
            assertThat(a.measured()).isTrue();
            assertThat(a.slots()).extracting(SlotAvailability::end)
                    .containsExactly(NOON, LocalTime.of(15, 0), LocalTime.of(17, 0));
            // ⌊2 × 10800 × 0,8 / 600⌋ = 28; ⌊2 × 7200 × 0,8 / 600⌋ = 19
            assertThat(a.slots()).extracting(SlotAvailability::capacity).containsExactly(28, 28, 19);
            assertThat(a.slots()).extracting(SlotAvailability::booked).containsExactly(3, 1, 0);
            assertThat(a.slots()).noneMatch(SlotAvailability::full);
        }

        @Test
        @DisplayName("az ölçümde varsayılan durak süresi; araç yoksa her aralık dolu")
        void shouldFallBackAndFillWithoutFleet() {
            fleet(0);
            pace(100, 3);

            Availability a = capacity.forDepot(1L, DAY);

            assertThat(a.stopSeconds()).isEqualTo(900);
            assertThat(a.measured()).isFalse();
            assertThat(a.slots()).allMatch(s -> s.capacity() == 0 && s.full());
        }

        @Test
        @DisplayName("ölçülen süre 120–3600 sn aralığına kırpılır")
        void shouldClampMeasuredPace() {
            fleet(1);
            pace(30, 50);

            assertThat(capacity.forDepot(1L, DAY).stopSeconds()).isEqualTo(120);
        }

        @Test
        @DisplayName("teslim tarihi olmayan kargoda kapasite yok, doluluk yok")
        void shouldHaveNoLimitWithoutDate() {
            fleet(1);
            Shipment undated = new Shipment("BND-2026-00007", 12L, 31L, BigDecimal.ONE, (short) 0, 5);
            ReflectionTestUtils.setField(undated, "id", 7L);

            Availability a = capacity.forShipment(undated);

            assertThat(a.date()).isNull();
            assertThat(a.slots()).allMatch(s -> s.capacity() == null && !s.full() && s.booked() == 0);
        }

        @Test
        @DisplayName("ertelenen kargonun günü yeni günüdür; o gün geçtiyse bugündür (o günden beri planlanabilir)")
        void shouldUsePostponedDayOrToday() {
            LocalDate today = LocalDate.of(2026, 12, 24);
            Shipment ahead = windowed(8, NINE, NOON);
            ahead.postponeTo(DAY.plusDays(2));
            Shipment overdue = windowed(9, NINE, NOON);
            overdue.postponeTo(LocalDate.of(2026, 11, 28));

            assertThat(TimeWindowCapacity.dayOf(ahead, today)).isEqualTo(DAY.plusDays(2));
            assertThat(TimeWindowCapacity.dayOf(overdue, today)).isEqualTo(today);
        }

        @Test
        @DisplayName("bugünün doluluğu, günü geçmiş ertelenmiş kargoları da sayar")
        void shouldAskForOverduePostponedOnToday() {
            fleet(1);
            LocalDate today = LocalDate.of(2026, 12, 24);
            when(shipments.findWindowedOn(today, true, 1L, true, -1L)).thenReturn(List.of(windowed(1, NINE, NOON)));

            assertThat(capacity.forDepot(1L, today).slots().get(0).booked()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("Dolu aralık")
    class Full {

        private void fullMorning() {
            fleet(1);
            List<Shipment> nine = new ArrayList<>();
            for (int i = 0; i < 9; i++) {      // ⌊10800 × 0,8 / 900⌋ = 9
                nine.add(windowed(100 + i, NINE, NOON));
            }
            when(shipments.findWindowedOn(DAY, false, 1L, true, 51L)).thenReturn(nine);
        }

        @Test
        @DisplayName("dolu aralık döner; boş olan için null")
        void shouldReportFullSlot() {
            fullMorning();
            Shipment mine = windowed(51, null, null);

            assertThat(capacity.fullSlotFor(mine, NINE, NOON))
                    .satisfies(s -> assertThat(s.booked()).isEqualTo(9))
                    .satisfies(s -> assertThat(s.capacity()).isEqualTo(9));
            assertThat(capacity.fullSlotFor(mine, NOON, LocalTime.of(15, 0))).isNull();
        }

        @Test
        @DisplayName("kargo zaten o aralıktaysa engel yok; aralığı kaldırmak ve aralık dışı seçim de serbest")
        void shouldAllowKeepingOrClearing() {
            fullMorning();

            assertThat(capacity.fullSlotFor(windowed(51, NINE, NOON), NINE, NOON)).isNull();
            assertThat(capacity.fullSlotFor(windowed(51, null, null), null, null)).isNull();
            assertThat(capacity.fullSlotFor(windowed(51, null, null), LocalTime.of(6, 0), LocalTime.of(7, 0)))
                    .isNull();
        }
    }

    @Nested
    @DisplayName("Yardımcılar ve ayarlar")
    class Helpers {

        @Test
        @DisplayName("kapasite aşağı yuvarlanır")
        void shouldFloorCapacity() {
            assertThat(TimeWindowCapacity.capacity(3, 3600, 0.8, 1000)).isEqualTo(8);
        }

        @Test
        @DisplayName("tamamen depo saati dışındaki aralık düşer")
        void shouldDropSlotOutsideHours() {
            List<Slot> slots = List.of(new Slot(LocalTime.of(6, 0), LocalTime.of(8, 0)), new Slot(NINE, NOON));

            assertThat(TimeWindowCapacity.clip(slots, LocalTime.of(8, 0), LocalTime.of(17, 0)))
                    .containsExactly(new Slot(NINE, NOON));
        }

        @Test
        @DisplayName("varsayılan aralıklar ekrandaki hazır seçeneklerle aynı")
        void shouldDefaultToScreenPresets() {
            assertThat(DEFAULTS.slotList()).containsExactly(new Slot(NINE, NOON),
                    new Slot(NOON, LocalTime.of(15, 0)), new Slot(LocalTime.of(15, 0), LocalTime.of(18, 0)));
            assertThat(DEFAULTS.utilization()).isEqualTo(0.8);
            assertThat(DEFAULTS.defaultStopS()).isEqualTo(900);
        }

        @Test
        @DisplayName("bozuk aralık ya da sınır dışı ayar reddedilir")
        void shouldRejectBadSettings() {
            assertThatThrownBy(() -> new TimeWindowProperties(List.of("12:00-09:00"), null, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TimeWindowProperties(List.of("sabah"), null, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TimeWindowProperties(List.of("9-12"), null, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TimeWindowProperties(null, 1.5, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TimeWindowProperties(null, null, 30, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
