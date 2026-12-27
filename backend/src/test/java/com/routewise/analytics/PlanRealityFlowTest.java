package com.routewise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.routewise.optimization.RouteStopRepository;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.support.ApiTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Trafik öğrenmesi, sürülen maliyet ve saat aralığı kapasitesi: uçlar gerçek güvenlik
 * zinciriyle, yerel SQL sorguları (saat dilimi, medyan, durum filtreleri) PostGIS'te.
 * Yalnızca yol grafı (mesafe matrisi) taklit edilir.
 */
class PlanRealityFlowTest extends ApiTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    /** Düğüm → konum (m); süre = mesafe / 10. */
    private static final Map<Long, Double> X = Map.of(1L, 0.0, 5L, 1000.0, 6L, 2500.0);

    @MockitoBean
    private DistanceMatrixProvider matrices;
    @Autowired
    private RouteStopRepository routeStops;

    private long depot;
    private long vehicle;
    private long recipient;
    private long address;
    private int orderSeq;

    private static DistanceMatrix matrix(List<Long> ids) {
        int n = ids.size();
        Double[][] d = new Double[n][n];
        Double[][] t = new Double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                d[i][j] = Math.abs(X.get(ids.get(i)) - X.get(ids.get(j)));
                t[i][j] = d[i][j] / 10;
            }
        }
        return new DistanceMatrix("h", ids, d, t, 0);
    }

    @BeforeEach
    void seed() {
        user("firma@test", "COMPANY");
        recipient = recipient(user("alici@test", "RECIPIENT"));
        depot = jdbc.queryForObject("""
                INSERT INTO depots (name, location, opening_time, closing_time, max_route_duration_min, snapped_node_id)
                VALUES ('Test Depo', ST_SetSRID(ST_MakePoint(27.9767, 40.3521), 4326), '08:00', '18:00', 540, 1)
                RETURNING id
                """, Long.class);
        vehicle = jdbc.queryForObject("""
                INSERT INTO vehicles (depot_id, plate, capacity_kg, fuel_l_per_100km, fixed_cost_per_day)
                VALUES (?, '10 A 1', 500, 10, 250) RETURNING id
                """, Long.class, depot);
        address = jdbc.queryForObject("""
                INSERT INTO addresses (recipient_id, address_text, location, verification_status, snapped_node_id,
                                       verified_by, verified_at)
                VALUES (?, 'Sokak', ST_SetSRID(ST_MakePoint(27.97, 40.35), 4326), 'DOGRULANDI', 5,
                        (SELECT id FROM users WHERE email = 'firma@test'), now()) RETURNING id
                """, Long.class, recipient);
        when(matrices.forNodes(anyList())).thenAnswer(inv -> matrix(inv.getArgument(0)));
    }

    private long shipment(String status, LocalDate date, String start, String end) {
        return jdbc.queryForObject("""
                INSERT INTO shipments (order_number, recipient_id, address_id, weight_kg, status, depot_id,
                                       delivery_date, time_window_start, time_window_end)
                VALUES (?, ?, ?, 2, ?, ?, ?, CAST(? AS time), CAST(? AS time)) RETURNING id
                """, Long.class, "BND-2026-%05d".formatted(++orderSeq), recipient, address, status, depot, date,
                start, end);
    }

    private long route(String planStatus, LocalDate date, String routeStatus) {
        long plan = jdbc.queryForObject(
                "INSERT INTO delivery_plans (depot_id, plan_date, status) VALUES (?, ?, ?) RETURNING id",
                Long.class, depot, date, planStatus);
        long run = jdbc.queryForObject("""
                INSERT INTO optimization_runs (plan_id, algorithm, is_applied, is_baseline)
                VALUES (?, 'ROUTEWISE', true, false) RETURNING id
                """, Long.class, plan);
        return jdbc.queryForObject("""
                INSERT INTO routes (run_id, vehicle_id, status, total_distance_m, total_duration_s, total_fuel_l,
                                    total_cost_try)
                VALUES (?, ?, ?, 7000, 3600, 0.7, 400) RETURNING id
                """, Long.class, run, vehicle, routeStatus);
    }

    /** Kapanmış durak: {@code gap} önceki kapanıştan beri, {@code freeFlow} bacağın trafiksiz süresi. */
    private void closed(long route, int seq, long node, String status, Instant at, Integer gap, Integer freeFlow) {
        jdbc.update("""
                INSERT INTO route_stops (route_id, shipment_id, sequence_no, node_id, actual_arrival, status,
                                         failure_reason, planned_service_s, observed_gap_s, free_flow_from_prev_s)
                VALUES (?, ?, ?, ?, ?, ?, ?, 300, ?, ?)
                """, route, shipment("TESLIM_EDILDI", DAY, null, null), seq, node, Timestamp.from(at), status,
                "ULASILAMADI".equals(status) ? "Adreste yok" : null, gap, freeFlow);
    }

    private ResultActions getAs(String path, String email, String... params) throws Exception {
        var req = get("/api/v1" + path).header("Authorization", bearer(email));
        for (int i = 0; i < params.length; i += 2) {
            req = req.param(params[i], params[i + 1]);
        }
        return mvc.perform(req);
    }

    private ResultActions putJson(String path, String body, String email) throws Exception {
        return mvc.perform(put("/api/v1" + path).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Authorization", bearer(email)));
    }

    @Nested
    @DisplayName("Trafik öğrenmesi")
    class Traffic {

        @Test
        @DisplayName("kalkış saati = kapanış − aralık, deponun saat diliminde; serbest akışsız ve eski gözlem yok")
        void shouldReadDepartureHourInLocalTime() {
            long r = route("SEVK_EDILDI", DAY, "TAMAMLANDI");
            // 07:10Z kapanış, 600 sn aralık → 07:00Z = 10:00 İstanbul.
            closed(r, 1, 5L, "TESLIM_EDILDI", Instant.parse("2026-12-21T07:10:00Z"), 600, 200);
            closed(r, 2, 5L, "TESLIM_EDILDI", Instant.parse("2026-12-21T07:20:00Z"), 600, null);
            closed(r, 3, 5L, "TESLIM_EDILDI", Instant.parse("2026-09-01T07:20:00Z"), 600, 200);

            List<Object[]> rows = routeStops.trafficObservations(Instant.parse("2026-12-01T00:00:00Z"),
                    "Europe/Istanbul");

            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(((Number) row[0]).intValue()).isEqualTo(10);
                assertThat(((Number) row[1]).intValue()).isEqualTo(200);
                assertThat(((Number) row[2]).intValue()).isEqualTo(600);
            });
        }

        @Test
        @DisplayName("profil 24 saat döner; yeterli gözlemli saatte çarpan serbest akıştan büyük")
        void shouldServeTrafficProfile() throws Exception {
            long r = route("SEVK_EDILDI", DAY, "TAMAMLANDI");
            Instant base = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS).plusSeconds(3000);
            int hour = base.minusSeconds(600).atZone(ZONE).getHour();
            // gap = 120 + 2 × t: her serbest akış saniyesi iki saniye sürüyor.
            for (int i = 0; i < 30; i++) {
                int t = 60 + 10 * i;
                closed(r, i + 1, 5L, "TESLIM_EDILDI", base, 120 + 2 * t, t);
            }

            getAs("/analytics/traffic-profile", "firma@test")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.enabled").value(true))
                    .andExpect(jsonPath("$.hours.length()").value(24))
                    .andExpect(jsonPath("$.hours[%d].observations".formatted(hour)).value(30))
                    .andExpect(jsonPath("$.hours[%d].slope".formatted(hour)).value(2.0))
                    .andExpect(jsonPath("$.hours[%d].doorTimeS".formatted(hour)).value(120.0))
                    // (30 × 2 + 20) / 50
                    .andExpect(jsonPath("$.hours[%d].factor".formatted(hour)).value(1.6))
                    .andExpect(jsonPath("$.hours[%d].learned".formatted((hour + 1) % 24)).value(false));
        }
    }

    @Nested
    @DisplayName("Sürülen maliyet")
    class Driven {

        @Test
        @DisplayName("yalnızca sevk edilmiş plandaki tamamlanan rota; yol kuryenin kapanış sırasından")
        void shouldCompareDrivenWithPlanned() throws Exception {
            long done = route("SEVK_EDILDI", DAY, "TAMAMLANDI");
            Instant nine = Instant.parse("2026-12-21T06:00:00Z");
            // Plan 5 → 6 sırasındaydı; kurye önce 6'yı kapattı.
            closed(done, 2, 6L, "TESLIM_EDILDI", nine, null, null);
            closed(done, 1, 5L, "ULASILAMADI", nine.plusSeconds(1200), null, null);
            jdbc.update("""
                    INSERT INTO reroute_events (route_id, trigger_type, start_node_id, open_stops_before,
                                                open_stops_after)
                    VALUES (?, 'ERTELEME', 6, 1, 1)
                    """, done);
            // Yoldaki rota ve taslak plan sayılmaz.
            closed(route("SEVK_EDILDI", DAY.minusDays(1), "YOLDA"), 1, 5L, "TESLIM_EDILDI", nine, null, null);
            closed(route("TASLAK", DAY.minusDays(2), "TAMAMLANDI"), 1, 5L, "TESLIM_EDILDI", nine, null, null);

            getAs("/analytics/driven-cost", "firma@test", "from", "2026-12-01", "to", "2026-12-31")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes.length()").value(1))
                    .andExpect(jsonPath("$.unmeasured").value(0))
                    .andExpect(jsonPath("$.routes[0].plate").value("10 A 1"))
                    .andExpect(jsonPath("$.routes[0].reroutes").value(1))
                    .andExpect(jsonPath("$.routes[0].visitedStops").value(2))
                    // depo → 6 → 5 → depo = 2500 + 1500 + 1000 m
                    .andExpect(jsonPath("$.routes[0].driven.distanceKm").value(5.0))
                    // 250 + 300 (ilk kapı) + 1200 + 100
                    .andExpect(jsonPath("$.routes[0].driven.durationS").value(1850))
                    .andExpect(jsonPath("$.routes[0].driven.fuelL").value(0.5))
                    .andExpect(jsonPath("$.routes[0].driven.co2Kg").value(1.31))
                    .andExpect(jsonPath("$.routes[0].planned.distanceKm").value(7.0))
                    .andExpect(jsonPath("$.routes[0].planned.costTry").value(400.0))
                    .andExpect(jsonPath("$.planned.co2Kg").value(1.83))
                    .andExpect(jsonPath("$.distanceDiffPct").value(-28.6));
        }

        @Test
        @DisplayName("ters aralık 400")
        void shouldRejectReversedRange() throws Exception {
            getAs("/analytics/driven-cost", "firma@test", "from", "2026-12-31", "to", "2026-12-01")
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("Saat aralığı kapasitesi")
    class Capacity {

        private static final LocalDate DUE = LocalDate.of(2027, 1, 4);

        /** 1 araç, ölçüm yok (900 sn/durak): ⌊10800 × 0,8 / 900⌋ = 9 kargo. */
        private void fillMorning() {
            for (int i = 0; i < 9; i++) {
                shipment("BEKLEMEDE", DUE, "09:00", "12:00");
            }
            // Başka günün kargosu sayılmaz.
            shipment("BEKLEMEDE", DUE.plusDays(1), "09:00", "12:00");
        }

        @Test
        @DisplayName("deponun gününde her aralığın kapasitesi ve dolan yeri")
        void shouldReportAvailability() throws Exception {
            fillMorning();
            shipment("PLANLANDI", DUE, "12:00", "15:00");

            getAs("/time-windows/availability", "firma@test", "depotId", String.valueOf(depot),
                    "date", DUE.toString())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.vehicles").value(1))
                    .andExpect(jsonPath("$.stopSeconds").value(900))
                    .andExpect(jsonPath("$.measured").value(false))
                    .andExpect(jsonPath("$.slots.length()").value(3))
                    .andExpect(jsonPath("$.slots[0].capacity").value(9))
                    .andExpect(jsonPath("$.slots[0].booked").value(9))
                    .andExpect(jsonPath("$.slots[0].full").value(true))
                    .andExpect(jsonPath("$.slots[1].booked").value(1))
                    .andExpect(jsonPath("$.slots[1].full").value(false));
        }

        private void postponed(long shipmentId, LocalDate to) {
            jdbc.update("UPDATE shipments SET status = 'ERTELENDI', postponed_to = ? WHERE id = ?", to, shipmentId);
        }

        @Test
        @DisplayName("günü geçmiş ertelenmiş kargo bugünün aralığına sayılır; ileri ertelenmiş kendi gününe")
        void shouldBookOverduePostponedOnToday() throws Exception {
            LocalDate today = LocalDate.now(ZONE);
            postponed(shipment("BEKLEMEDE", today.minusDays(10), "09:00", "12:00"), today.minusDays(5));
            postponed(shipment("BEKLEMEDE", today.minusDays(10), "09:00", "12:00"), today.plusDays(3));

            getAs("/time-windows/availability", "firma@test", "depotId", String.valueOf(depot),
                    "date", today.toString())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.slots[0].booked").value(1));
            getAs("/time-windows/availability", "firma@test", "depotId", String.valueOf(depot),
                    "date", today.plusDays(3).toString())
                    .andExpect(jsonPath("$.slots[0].booked").value(1));
            getAs("/time-windows/availability", "firma@test", "depotId", String.valueOf(depot),
                    "date", today.minusDays(5).toString())
                    .andExpect(jsonPath("$.slots[0].booked").value(1));
        }

        @Test
        @DisplayName("tarih yoksa 400")
        void shouldRequireDate() throws Exception {
            getAs("/time-windows/availability", "firma@test", "depotId", String.valueOf(depot))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("alıcı dolu aralığı seçemez (409), boşu seçer; firma doluyu yine de atar")
        void shouldBlockRecipientButNotCompany() throws Exception {
            fillMorning();
            long mine = shipment("BEKLEMEDE", DUE, null, null);

            getAs("/me/shipments/" + mine + "/time-windows", "alici@test")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.slots[0].full").value(true))
                    .andExpect(jsonPath("$.slots[1].full").value(false));
            putJson("/me/shipments/" + mine + "/time-window", "{\"start\":\"09:00\",\"end\":\"12:00\"}", "alici@test")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("TIME_WINDOW_FULL"));
            putJson("/me/shipments/" + mine + "/time-window", "{\"start\":\"12:00\",\"end\":\"15:00\"}", "alici@test")
                    .andExpect(status().isOk());
            putJson("/shipments/" + mine + "/time-window", "{\"start\":\"09:00\",\"end\":\"12:00\"}", "firma@test")
                    .andExpect(status().isOk());
            // Firma koyduktan sonra alıcı aynı aralığı yeniden kaydedebilir: zaten onun.
            putJson("/me/shipments/" + mine + "/time-window", "{\"start\":\"09:00\",\"end\":\"12:00\"}", "alici@test")
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("durak süresi deponun ölçülmüş aralıklarının medyanı; başka deponun ölçümü karışmaz")
        void shouldMeasurePaceOfDepot() {
            long r = route("SEVK_EDILDI", DAY, "TAMAMLANDI");
            Instant recent = Instant.now().minus(3, ChronoUnit.DAYS);
            for (int gap : new int[] {300, 600, 900}) {
                closed(r, gap / 300, 5L, "TESLIM_EDILDI", recent, gap, 100);
            }

            List<Object[]> rows = routeStops.stopPaceOf(depot, Instant.now().minus(60, ChronoUnit.DAYS));
            List<Object[]> other = routeStops.stopPaceOf(depot + 1000, Instant.now().minus(60, ChronoUnit.DAYS));

            assertThat(((Number) rows.get(0)[0]).doubleValue()).isEqualTo(600.0);
            assertThat(((Number) rows.get(0)[1]).intValue()).isEqualTo(3);
            assertThat(((Number) other.get(0)[1]).intValue()).isZero();
        }
    }
}
