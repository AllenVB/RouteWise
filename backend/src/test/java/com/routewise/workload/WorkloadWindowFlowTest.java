package com.routewise.workload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.routewise.optimization.RouteStopRepository;
import com.routewise.support.ApiTest;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Adil iş yükü, esnek saat aralığı ve plan–gerçek: uçlar gerçek güvenlik zinciri ve
 * gerçek veritabanıyla; yerel SQL sorguları (medyan, tarih filtresi) PostGIS'te.
 */
class WorkloadWindowFlowTest extends ApiTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);

    @Autowired
    private RouteStopRepository routeStops;
    @Autowired
    private EntityManager em;

    private long depot;
    private long vehicle;
    private long recipient;
    private long address;
    private long shipment;
    private int orderSeq;

    @BeforeEach
    void seed() {
        user("firma@test", "COMPANY");
        recipient = recipient(user("alici@test", "RECIPIENT"));
        recipient(user("diger@test", "RECIPIENT"));
        depot = jdbc.queryForObject("""
                INSERT INTO depots (name, location, opening_time, closing_time, max_route_duration_min, snapped_node_id)
                VALUES ('Test Depo', ST_SetSRID(ST_MakePoint(27.9767, 40.3521), 4326), '09:00', '18:00', 540, 1)
                RETURNING id
                """, Long.class);
        vehicle = jdbc.queryForObject("""
                INSERT INTO vehicles (depot_id, plate, capacity_kg, fuel_l_per_100km, fixed_cost_per_day)
                VALUES (?, '10 A 1', 500, 9, 250) RETURNING id
                """, Long.class, depot);
        address = address();
        shipment = shipment(address, "BEKLEMEDE");
    }

    private long address() {
        return jdbc.queryForObject("""
                INSERT INTO addresses (recipient_id, address_text, location, verification_status, snapped_node_id,
                                       verified_by, verified_at)
                VALUES (?, 'Sokak', ST_SetSRID(ST_MakePoint(27.97, 40.35), 4326), 'DOGRULANDI', 5,
                        (SELECT id FROM users WHERE email = 'firma@test'), now()) RETURNING id
                """, Long.class, recipient);
    }

    private long shipment(long addressId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO shipments (order_number, recipient_id, address_id, weight_kg, status, depot_id,
                                       delivery_date)
                VALUES (?, ?, ?, 2, ?, ?, ?) RETURNING id
                """, Long.class, "BND-2026-%05d".formatted(++orderSeq), recipient, addressId, status, depot, DAY);
    }

    private ResultActions putJson(String path, String body, String email) throws Exception {
        return mvc.perform(put("/api/v1" + path).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Authorization", bearer(email)));
    }

    /** Servisin yazdığı entity aynı transaction'da; JDBC okumadan önce flush edilir. */
    private String windowOf(long id) {
        em.flush();
        return jdbc.queryForObject("SELECT time_window_start || '-' || time_window_end FROM shipments WHERE id = ?",
                String.class, id);
    }

    @Nested
    @DisplayName("Saat aralığı")
    class TimeWindow {

        @Test
        @DisplayName("firma aralığı koyar ve kaldırır")
        void shouldSetAndClearByCompany() throws Exception {
            putJson("/shipments/" + shipment + "/time-window", "{\"start\":\"09:00\",\"end\":\"12:00\"}",
                    "firma@test")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(shipment));
            assertThat(windowOf(shipment)).isEqualTo("09:00:00-12:00:00");

            putJson("/shipments/" + shipment + "/time-window", "{\"start\":null,\"end\":null}", "firma@test")
                    .andExpect(status().isOk());
            assertThat(windowOf(shipment)).isNull();
        }

        @Test
        @DisplayName("deponun saatleri dışı 400, sevk edilmiş kargo 409")
        void shouldRejectOutsideHoursAndDispatched() throws Exception {
            putJson("/shipments/" + shipment + "/time-window", "{\"start\":\"07:00\",\"end\":\"10:00\"}",
                    "firma@test")
                    .andExpect(status().isBadRequest());

            long dispatched = shipment(address, "PLANLANDI");
            putJson("/shipments/" + dispatched + "/time-window", "{\"start\":\"09:00\",\"end\":\"12:00\"}",
                    "firma@test")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ADDRESS_LOCKED"));
        }

        @Test
        @DisplayName("alıcı kendi kargosuna aralık seçer; başkasının kargosu 404")
        void shouldLetRecipientChooseOwnWindow() throws Exception {
            putJson("/me/shipments/" + shipment + "/time-window", "{\"start\":\"15:00\",\"end\":\"18:00\"}",
                    "alici@test")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.timeWindowEditable").value(true))
                    .andExpect(jsonPath("$.timeWindowStart").exists());
            assertThat(windowOf(shipment)).isEqualTo("15:00:00-18:00:00");

            putJson("/me/shipments/" + shipment + "/time-window", "{\"start\":\"09:00\",\"end\":\"12:00\"}",
                    "diger@test")
                    .andExpect(status().isNotFound());
            assertThat(windowOf(shipment)).isEqualTo("15:00:00-18:00:00");
        }
    }

    @Nested
    @DisplayName("Depo iş yükü")
    class Workload {

        @Test
        @DisplayName("durak sınırı ve mola güncellenir; 9 saatlik günde mola 1 saat")
        void shouldUpdateWorkload() throws Exception {
            putJson("/depots/" + depot + "/workload", "{\"maxStopsPerRoute\":20,\"breakEnabled\":true}",
                    "firma@test")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.maxStopsPerRoute").value(20))
                    .andExpect(jsonPath("$.breakEnabled").value(true))
                    .andExpect(jsonPath("$.breakMinutes").value(60));

            putJson("/depots/" + depot + "/workload", "{\"maxStopsPerRoute\":null,\"breakEnabled\":false}",
                    "firma@test")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.maxStopsPerRoute").doesNotExist())
                    .andExpect(jsonPath("$.breakMinutes").value(0));
            assertThat(jdbc.queryForObject("SELECT break_enabled FROM depots WHERE id = ?", Boolean.class, depot))
                    .isFalse();
        }

        @Test
        @DisplayName("sıfır durak sınırı 400, bilinmeyen depo 404")
        void shouldValidateWorkload() throws Exception {
            putJson("/depots/" + depot + "/workload", "{\"maxStopsPerRoute\":0,\"breakEnabled\":true}",
                    "firma@test")
                    .andExpect(status().isBadRequest());
            putJson("/depots/999999/workload", "{\"breakEnabled\":true}", "firma@test")
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("Plan ve gerçek")
    class PlanVsActual {

        private long plan(String status, LocalDate date) {
            return jdbc.queryForObject(
                    "INSERT INTO delivery_plans (depot_id, plan_date, status) VALUES (?, ?, ?) RETURNING id",
                    Long.class, depot, date, status);
        }

        private long route(long plan, boolean applied, Long courierId) {
            long run = jdbc.queryForObject("""
                    INSERT INTO optimization_runs (plan_id, algorithm, is_applied, is_baseline) VALUES (?, 'ROUTEWISE', ?, false)
                    RETURNING id
                    """, Long.class, plan, applied);
            return jdbc.queryForObject("INSERT INTO routes (run_id, vehicle_id, courier_id) VALUES (?, ?, ?) RETURNING id",
                    Long.class, run, vehicle, courierId);
        }

        /** Kapanış = ETA + planlanan teslim (300 sn) + {@code lateS}. */
        private void stop(long route, int seq, long addressId, String status, Instant eta, long lateS,
                          Integer observedS) {
            jdbc.update("""
                    INSERT INTO route_stops (route_id, shipment_id, sequence_no, node_id, eta, actual_arrival, status,
                                             failure_reason, planned_service_s, observed_service_s)
                    VALUES (?, ?, ?, 5, ?, ?, ?, ?, 300, ?)
                    """, route, shipment(addressId, "TESLIM_EDILDI"), seq, java.sql.Timestamp.from(eta),
                    java.sql.Timestamp.from(eta.plusSeconds(300 + lateS)), status,
                    "ULASILAMADI".equals(status) ? "Adreste yok" : null, observedS);
        }

        @Test
        @DisplayName("yalnızca sevk edilmiş planlarda uygulanan koşunun teslim edilen durakları sayılır")
        void shouldReportEtaAccuracyOfDeliveredStops() throws Exception {
            long courier = courier(user("kurye@test", "COURIER"));
            Instant nine = Instant.parse("2026-12-21T06:00:00Z");
            long dispatched = plan("SEVK_EDILDI", DAY);
            long r = route(dispatched, true, courier);
            stop(r, 1, address, "TESLIM_EDILDI", nine, 60, null);
            stop(r, 2, address, "TESLIM_EDILDI", nine.plusSeconds(1800), 30 * 60, 240);
            stop(r, 3, address, "ULASILAMADI", nine.plusSeconds(3600), 0, null);
            // Aynı planın uygulanmamış koşusu ve taslak planın durakları sayılmaz.
            stop(route(dispatched, false, courier), 1, address, "TESLIM_EDILDI", nine, 0, null);
            stop(route(plan("TASLAK", DAY.minusDays(1)), true, courier), 1, address, "TESLIM_EDILDI", nine, 0, null);
            // Aralık dışı gün.
            stop(route(plan("TAMAMLANDI", DAY.minusDays(60)), true, courier), 1, address, "TESLIM_EDILDI", nine,
                    0, null);

            mvc.perform(get("/api/v1/analytics/eta-accuracy").param("from", "2026-12-01").param("to", "2026-12-31")
                            .header("Authorization", bearer("firma@test")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.overall.stops").value(2))
                    .andExpect(jsonPath("$.overall.onTime").value(1))
                    .andExpect(jsonPath("$.overall.late").value(1))
                    .andExpect(jsonPath("$.overall.meanMin").value(15.5))
                    .andExpect(jsonPath("$.couriers[0].courierId").value(courier))
                    .andExpect(jsonPath("$.couriers[0].courierName").value("Test kurye@test"))
                    .andExpect(jsonPath("$.observedServiceStops").value(1))
                    .andExpect(jsonPath("$.meanObservedServiceMin").value(4.0));
        }

        @Test
        @DisplayName("öğrenilen teslim süresi: adresin son 10 gözleminin medyanı, en az 2 gözlemle")
        void shouldLearnMedianOfRecentObservations() {
            long r = route(plan("SEVK_EDILDI", DAY), true, null);
            Instant t = Instant.parse("2026-12-21T06:00:00Z");
            // En eski gözlem (5000 sn) son 10'un dışında kalır.
            stop(r, 1, address, "TESLIM_EDILDI", t, 0, 5000);
            for (int i = 0; i < 10; i++) {
                stop(r, i + 2, address, "TESLIM_EDILDI", t.plusSeconds(600L * (i + 1)), 0, i < 6 ? 100 : 400);
            }
            long once = address();
            stop(r, 20, once, "TESLIM_EDILDI", t, 0, 200);

            List<Object[]> rows = routeStops.learnedServiceTimes(List.of(address, once), 10, 2);

            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(((Number) row[0]).longValue()).isEqualTo(address);
                assertThat(((Number) row[1]).doubleValue()).isEqualTo(100.0);
                assertThat(((Number) row[2]).longValue()).isEqualTo(10);
            });
        }
    }
}
