package com.routewise.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class TimeWindowServiceTest {

    private final DepotService depots = mock(DepotService.class);
    private final TimeWindowService service = new TimeWindowService(depots);
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        shipment = new Shipment("BND-2026-00001", 1L, 2L, BigDecimal.ONE, LocalDate.of(2026, 12, 24));
        shipment.assignTo(7L);
        Depot depot = mock(Depot.class);
        when(depot.getOpeningTime()).thenReturn(LocalTime.of(9, 0));
        when(depot.getClosingTime()).thenReturn(LocalTime.of(18, 0));
        when(depots.byIdOrPrimary(7L)).thenReturn(depot);
    }

    private static ErrorCode codeOf(Runnable r) {
        try {
            r.run();
        } catch (ApiException e) {
            return e.code();
        }
        throw new AssertionError("ApiException bekleniyordu");
    }

    @Nested
    @DisplayName("Geçerli aralık")
    class Valid {

        @Test
        @DisplayName("deponun saatleri içindeki aralık kargoya yazılır")
        void shouldSetWindowWhenWithinDepotHours() {
            service.apply(shipment, LocalTime.of(9, 0), LocalTime.of(12, 0));

            assertThat(shipment.getTimeWindowStart()).isEqualTo(LocalTime.of(9, 0));
            assertThat(shipment.getTimeWindowEnd()).isEqualTo(LocalTime.of(12, 0));
        }

        @Test
        @DisplayName("ikisi de boşsa aralık kaldırılır, depoya bakılmaz")
        void shouldClearWindowWhenBothNull() {
            shipment.setTimeWindow(LocalTime.of(9, 0), LocalTime.of(12, 0));
            reset(depots);

            service.apply(shipment, null, null);

            assertThat(shipment.getTimeWindowStart()).isNull();
            assertThat(shipment.getTimeWindowEnd()).isNull();
            verifyNoInteractions(depots);
        }

        @Test
        @DisplayName("ertelenmiş kargonun aralığı da değişebilir")
        void shouldAllowPostponedShipment() {
            ReflectionTestUtils.setField(shipment, "status", ShipmentStatus.ERTELENDI);

            service.apply(shipment, LocalTime.of(15, 0), LocalTime.of(18, 0));

            assertThat(shipment.getTimeWindowEnd()).isEqualTo(LocalTime.of(18, 0));
        }
    }

    @Nested
    @DisplayName("Reddedilen aralık")
    class Rejected {

        @Test
        @DisplayName("sevk edilmiş kargo: 409 ADDRESS_LOCKED")
        void shouldRejectWhenDispatched() {
            shipment.markPlanned();

            assertThat(codeOf(() -> service.apply(shipment, LocalTime.of(9, 0), LocalTime.of(12, 0))))
                    .isEqualTo(ErrorCode.ADDRESS_LOCKED);
            assertThat(shipment.getTimeWindowStart()).isNull();
        }

        @Test
        @DisplayName("yalnızca bir ucu verilmiş aralık")
        void shouldRejectHalfWindow() {
            assertThat(codeOf(() -> service.apply(shipment, LocalTime.of(9, 0), null)))
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }

        @Test
        @DisplayName("başı sonundan sonra")
        void shouldRejectReversedWindow() {
            assertThat(codeOf(() -> service.apply(shipment, LocalTime.of(12, 0), LocalTime.of(9, 0))))
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }

        @Test
        @DisplayName("bir saatten kısa")
        void shouldRejectShortWindow() {
            assertThat(codeOf(() -> service.apply(shipment, LocalTime.of(9, 0), LocalTime.of(9, 59))))
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }

        @Test
        @DisplayName("deponun açılışından önce ya da kapanışından sonra")
        void shouldRejectOutsideDepotHours() {
            assertThat(codeOf(() -> service.apply(shipment, LocalTime.of(8, 0), LocalTime.of(10, 0))))
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
            assertThatThrownBy(() -> service.apply(shipment, LocalTime.of(16, 0), LocalTime.of(19, 0)))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("09:00–18:00");
        }
    }
}
