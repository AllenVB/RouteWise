package com.routewise.recipient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import com.routewise.address.AddressRepository;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.optimization.RouteStop;
import com.routewise.optimization.RouteStopRepository;
import com.routewise.shipment.Shipment;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.shipment.TimeWindowCapacity;
import com.routewise.shipment.TimeWindowCapacity.Availability;
import com.routewise.shipment.TimeWindowCapacity.SlotAvailability;
import com.routewise.shipment.TimeWindowService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A2/A3 — rol sızıntısı ve "hangi ETA" kuralı. */
class MyShipmentServiceTest {

    private final RecipientRepository recipients = mock(RecipientRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final AddressRepository addresses = mock(AddressRepository.class);
    private final RouteStopRepository stops = mock(RouteStopRepository.class);
    private final TimeWindowService timeWindows = mock(TimeWindowService.class);
    private final TimeWindowCapacity capacity = mock(TimeWindowCapacity.class);
    private final MyShipmentService service = new MyShipmentService(recipients, shipments, addresses, stops,
            timeWindows, capacity);

    private Shipment mine;

    private static <T> T withId(T e, long id) {
        ReflectionTestUtils.setField(e, "id", id);
        return e;
    }

    @BeforeEach
    void setUp() {
        Recipient me = mock(Recipient.class);
        when(me.getId()).thenReturn(12L);
        when(recipients.findByUserId(3L)).thenReturn(Optional.of(me));
        mine = withId(new Shipment("BND-2026-00051", 12L, 31L, BigDecimal.ONE, (short) 0, 5), 51L);
        Shipment others = withId(new Shipment("BND-2026-00099", 77L, 41L, BigDecimal.ONE, (short) 0, 5), 99L);
        when(shipments.findById(51L)).thenReturn(Optional.of(mine));
        when(shipments.findById(99L)).thenReturn(Optional.of(others));
        when(addresses.findAllById(anyList())).thenReturn(List.of());
    }

    @Test
    @DisplayName("Başkasının kargosu 404, var olmayan kargo da 404 — ayırt edilemez")
    void othersShipmentIsNotFound() {
        when(shipments.findById(1234L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(3L, 99L))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> service.get(3L, 1234L)).hasMessage("Kargo bulunamadı.");
        assertThatThrownBy(() -> service.get(3L, 99L)).hasMessage("Kargo bulunamadı.");
    }

    @Test
    @DisplayName("Sevk edilmemiş kargoda ETA yok")
    void noEtaBeforeDispatch() {
        when(stops.findDispatchedForShipments(List.of(51L))).thenReturn(List.of());

        assertThat(service.get(3L, 51L).eta()).isNull();
    }

    @Test
    @DisplayName("Yeniden planlanan kargoda en yeni durağın saati gösterilir (sorgu yeniden eskiye döner)")
    void newestStopWins() {
        RouteStop today = new RouteStop(8L, 51L, 2, 1L, BigDecimal.ONE, 1, Instant.parse("2026-11-03T06:00:00Z"));
        RouteStop yesterday = new RouteStop(7L, 51L, 1, 1L, BigDecimal.ONE, 1, Instant.parse("2026-11-02T06:00:00Z"));
        yesterday.fail(Instant.parse("2026-11-02T06:05:00Z"), "Kimse yok");
        when(stops.findDispatchedForShipments(List.of(51L))).thenReturn(List.of(today, yesterday));

        var view = service.get(3L, 51L);

        assertThat(view.eta()).isEqualTo(Instant.parse("2026-11-03T06:00:00Z"));
        assertThat(view.stopStatus()).isEqualTo("BEKLEMEDE");
        assertThat(view.failureReason()).isNull();
    }

    @Test
    @DisplayName("Dolu saat aralığı alıcıya 409 TIME_WINDOW_FULL")
    void fullSlotIsRefused() {
        LocalTime nine = LocalTime.of(9, 0);
        LocalTime noon = LocalTime.of(12, 0);
        when(capacity.fullSlotFor(mine, nine, noon)).thenReturn(new SlotAvailability(nine, noon, 4, 4, true));

        assertThatThrownBy(() -> service.setTimeWindow(3L, 51L, nine, noon))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.TIME_WINDOW_FULL);
    }

    @Test
    @DisplayName("Kilitli kargoda kural önce konuşur: dolu aralık değil ADDRESS_LOCKED")
    void lockBeatsFullSlot() {
        LocalTime nine = LocalTime.of(9, 0);
        LocalTime noon = LocalTime.of(12, 0);
        when(capacity.fullSlotFor(mine, nine, noon)).thenReturn(new SlotAvailability(nine, noon, 4, 4, true));
        org.mockito.Mockito.doThrow(new ApiException(ErrorCode.ADDRESS_LOCKED, "kilitli"))
                .when(timeWindows).apply(mine, nine, noon);

        assertThatThrownBy(() -> service.setTimeWindow(3L, 51L, nine, noon))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.ADDRESS_LOCKED);
    }

    @Test
    @DisplayName("Boş aralık kaydedilir; günün doluluğu kargonun kendi seçimi hariç sorulur")
    void freeSlotIsSavedAndAvailabilityIsPerShipment() {
        LocalTime nine = LocalTime.of(9, 0);
        LocalTime noon = LocalTime.of(12, 0);
        Availability day = new Availability(1L, null, 2, 900, false, List.of());
        when(capacity.forShipment(mine)).thenReturn(day);

        service.setTimeWindow(3L, 51L, nine, noon);

        org.mockito.Mockito.verify(timeWindows).apply(mine, nine, noon);
        assertThat(service.timeWindows(3L, 51L)).isSameAs(day);
        assertThatThrownBy(() -> service.timeWindows(3L, 99L))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("Alıcı profili yoksa 404")
    void noRecipientProfile() {
        when(recipients.findByUserId(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.list(9L))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.NOT_FOUND);
    }
}
