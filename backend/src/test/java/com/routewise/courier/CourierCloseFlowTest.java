package com.routewise.courier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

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
 * Durak kapanışı uçtan uca: kapanış konumu ve adrese uzaklığı, "kurye yaklaşıyor"
 * bildirimi — gerçek güvenlik zinciri ve gerçek veritabanıyla.
 *
 * <p>Adres 40.3500, 27.9700. Rota: dört açık durak, her alıcı ayrı.
 */
class CourierCloseFlowTest extends ApiTest {

    @Autowired
    private EntityManager em;

    private long route;
    private final long[] stops = new long[4];
    private final long[] shipments = new long[4];

    @BeforeEach
    void seed() {
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Istanbul"));
        user("firma@test", "COMPANY");
        long courier = courier(user("kurye@test", "COURIER"));
        long depot = jdbc.queryForObject("""
                INSERT INTO depots (name, location, opening_time, closing_time, max_route_duration_min, snapped_node_id)
                VALUES ('Test Depo', ST_SetSRID(ST_MakePoint(27.9767, 40.3521), 4326), '00:00', '23:59', 1439, 1)
                RETURNING id
                """, Long.class);
        long vehicle = jdbc.queryForObject("""
                INSERT INTO vehicles (depot_id, plate, capacity_kg, fuel_l_per_100km, fixed_cost_per_day)
                VALUES (?, '10 K 1', 500, 9, 250) RETURNING id
                """, Long.class, depot);
        long plan = jdbc.queryForObject("""
                INSERT INTO delivery_plans (depot_id, plan_date, status) VALUES (?, ?, 'SEVK_EDILDI') RETURNING id
                """, Long.class, depot, today);
        long run = jdbc.queryForObject("""
                INSERT INTO optimization_runs (plan_id, algorithm, is_applied) VALUES (?, 'ROUTEWISE', true) RETURNING id
                """, Long.class, plan);
        route = jdbc.queryForObject("""
                INSERT INTO routes (run_id, vehicle_id, courier_id, status) VALUES (?, ?, ?, 'PLANLANDI') RETURNING id
                """, Long.class, run, vehicle, courier);

        Instant start = Instant.now().plus(Duration.ofMinutes(5));
        for (int i = 0; i < 4; i++) {
            long recipient = recipient(user("alici" + i + "@test", "RECIPIENT"));
            long address = jdbc.queryForObject("""
                    INSERT INTO addresses (recipient_id, address_text, location, verification_status, snapped_node_id,
                                           verified_by, verified_at)
                    VALUES (?, 'Sokak', ST_SetSRID(ST_MakePoint(27.97, 40.35), 4326), 'DOGRULANDI', ?,
                            (SELECT id FROM users WHERE email = 'firma@test'), now()) RETURNING id
                    """, Long.class, recipient, 100 + i);
            shipments[i] = jdbc.queryForObject("""
                    INSERT INTO shipments (order_number, recipient_id, address_id, weight_kg, status, depot_id)
                    VALUES (?, ?, ?, 2, 'PLANLANDI', ?) RETURNING id
                    """, Long.class, "BND-2026-0900" + i, recipient, address, depot);
            stops[i] = jdbc.queryForObject("""
                    INSERT INTO route_stops (route_id, shipment_id, sequence_no, node_id, status, eta)
                    VALUES (?, ?, ?, ?, 'BEKLEMEDE', ?) RETURNING id
                    """, Long.class, route, shipments[i], i + 1, 100 + i,
                    Timestamp.from(start.plus(Duration.ofMinutes(15L * i))));
        }
    }

    private ResultActions close(long stop, String kind, String body) throws Exception {
        var req = post("/api/v1/courier/stops/" + stop + "/" + kind).header("Authorization", bearer("kurye@test"));
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(req);
    }

    private List<String> approachedOrders() {
        em.flush();
        return jdbc.queryForList("""
                SELECT s.order_number FROM notifications n JOIN shipments s ON s.id = n.shipment_id
                WHERE n.type = 'YAKLASIYOR' AND n.channel = 'IN_APP' ORDER BY s.order_number
                """, String.class);
    }

    @Nested
    @DisplayName("Kapanış konumu")
    class Location {

        @Test
        @DisplayName("adresten ~333 m uzakta teslim: uzaklık saklanır, firmaya işaretlenir")
        void shouldFlagDeliveryFarFromAddress() throws Exception {
            close(stops[0], "deliver", "{\"lat\":40.353,\"lon\":27.97,\"accuracyM\":20}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("TESLIM_EDILDI"))
                    .andExpect(jsonPath("$.closedAccuracyM").value(20))
                    .andExpect(jsonPath("$.closedFarFromAddress").value(true));

            em.flush();
            Integer distance = jdbc.queryForObject("SELECT closed_distance_m FROM route_stops WHERE id = ?",
                    Integer.class, stops[0]);
            assertThat(distance).isBetween(330, 336);

            mvc.perform(get("/api/v1/courier/route").param("courierId", String.valueOf(courierId()))
                            .header("Authorization", bearer("firma@test")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes[0].stops[0].closedFarFromAddress").value(true));
        }

        @Test
        @DisplayName("adreste ulaşılamadı: yakın konum kuryenin oraya gittiğini gösterir")
        void shouldKeepNearbyFailUnflagged() throws Exception {
            close(stops[0], "fail", "{\"reason\":\"Adreste yok\",\"lat\":40.3501,\"lon\":27.9701,\"accuracyM\":8}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ULASILAMADI"))
                    .andExpect(jsonPath("$.closedFarFromAddress").value(false));
        }

        @Test
        @DisplayName("gövdesiz teslim ve konumsuz ulaşılamadı eskisi gibi çalışır")
        void shouldCloseWithoutLocation() throws Exception {
            close(stops[0], "deliver", null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.closedDistanceM").doesNotExist());
            close(stops[1], "fail", "{\"reason\":\"Adreste yok\"}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.closedFarFromAddress").doesNotExist());
        }

        @Test
        @DisplayName("geçersiz konum 400; durak açık kalır")
        void shouldRejectInvalidLocation() throws Exception {
            close(stops[0], "deliver", "{\"lat\":95,\"lon\":27.97}").andExpect(status().isBadRequest());
            close(stops[0], "deliver", "{\"lat\":40.35}").andExpect(status().isBadRequest());
            close(stops[0], "fail", "{\"reason\":\"Yok\",\"lon\":27.97}").andExpect(status().isBadRequest());
            close(stops[0], "fail", "{\"reason\":\"Yok\",\"lat\":40.35,\"lon\":27.97,\"accuracyM\":-1}")
                    .andExpect(status().isBadRequest());
            close(stops[0], "deliver", "{\"lat\":40.35,\"lon\":27.97,\"accuracyM\":1e12}")
                    .andExpect(status().isBadRequest());

            em.flush();
            assertThat(jdbc.queryForObject("SELECT status FROM route_stops WHERE id = ?", String.class, stops[0]))
                    .isEqualTo("BEKLEMEDE");
        }
    }

    @Nested
    @DisplayName("Kurye yaklaşıyor")
    class Approach {

        @Test
        @DisplayName("her kapanış sıradaki üç alıcıya bir kez haber verir")
        void shouldNotifyNextThreeOnce() throws Exception {
            close(stops[0], "deliver", null).andExpect(status().isOk());
            assertThat(approachedOrders()).containsExactly("BND-2026-09001", "BND-2026-09002", "BND-2026-09003");

            close(stops[1], "fail", "{\"reason\":\"Adreste yok\"}").andExpect(status().isOk());
            assertThat(approachedOrders()).containsExactly("BND-2026-09001", "BND-2026-09002", "BND-2026-09003");
        }

        @Test
        @DisplayName("alıcı bildirimi kendi kutusunda görür: kaç durak kaldı ve tahmini saat")
        void shouldShowInRecipientInbox() throws Exception {
            close(stops[0], "deliver", null).andExpect(status().isOk());

            mvc.perform(get("/api/v1/me/notifications").header("Authorization", bearer("alici2@test")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].type").value("YAKLASIYOR"))
                    .andExpect(jsonPath("$.items[0].payload.stopsAway").value(2))
                    .andExpect(jsonPath("$.items[0].payload.eta").exists());
        }
    }

    private long courierId() {
        return jdbc.queryForObject("SELECT courier_id FROM routes WHERE id = ?", Long.class, route);
    }
}
