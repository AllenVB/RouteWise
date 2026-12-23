package com.routewise.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;

import com.routewise.address.AddressDtos.ValidationResult;
import com.routewise.address.AddressValidator;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.shipment.ShipmentRepository;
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
 * Sade sipariş akışı uçtan uca: gerçek filtre zinciri ve veritabanı; yalnızca konum
 * kontrolü (yol grafı ister) taklit edilir.
 */
class OrderFlowTest extends ApiTest {

    private static final ZoneId TZ = ZoneId.of("Europe/Istanbul");

    @MockitoBean
    private AddressValidator validator;

    @MockitoBean
    private DistanceMatrixProvider matrices;

    @Autowired
    private ShipmentRepository shipments;

    @Autowired
    private EntityManager em;

    private LocalDate today;
    private long central;
    private long east;

    @BeforeEach
    void seed() {
        today = LocalDate.now(TZ);
        user("firma@test", "COMPANY");
        when(validator.validate(anyDouble(), anyDouble(), any())).thenReturn(acceptable("Cumhuriyet Caddesi"));
        central = depot("Merkez", 1L, 6000);
        east = depot("Doğu", 2L, 4000);
        jdbc.update("""
                INSERT INTO cost_parameters (fuel_price_per_l, driver_cost_per_hour, priority_penalty, effective_from)
                VALUES (44, 150, 25, DATE '2026-01-01')
                """);
        // Adres (düğüm 101) doğu deposuna 1 km, merkeze 5 km: doğu hem ucuz hem hızlı.
        when(matrices.forNodes(anyList())).thenAnswer(inv -> matrix(inv.getArgument(0)));
    }

    private long depot(String name, long node, int capacityKg) {
        long id = jdbc.queryForObject("""
                INSERT INTO depots (name, location, max_route_duration_min, snapped_node_id, capacity_kg)
                VALUES (?, ST_SetSRID(ST_MakePoint(27.97, 40.35), 4326), 540, ?, ?) RETURNING id
                """, Long.class, name, node, capacityKg);
        jdbc.update("""
                INSERT INTO vehicles (depot_id, plate, capacity_kg, fuel_l_per_100km, fixed_cost_per_day)
                VALUES (?, ?, 1000, 9, 250)
                """, id, "10 T " + node);
        return id;
    }

    private static DistanceMatrix matrix(List<Long> ids) {
        Map<Long, Double> toAddress = Map.of(1L, 5000.0, 2L, 1000.0, 101L, 0.0);
        int n = ids.size();
        Double[][] d = new Double[n][n];
        Double[][] t = new Double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                long a = ids.get(i);
                long b = ids.get(j);
                double m = a == b ? 0 : a == 101L ? toAddress.get(b) : b == 101L ? toAddress.get(a) : 4000;
                d[i][j] = m;
                t[i][j] = m / 10;   // 36 km/sa
            }
        }
        return new DistanceMatrix("h", ids, d, t, 0);
    }

    private static ValidationResult acceptable(String street) {
        return new ValidationResult(true, 101L, 12.4, street, 80.0, false, true, List.of(), List.of());
    }

    private ResultActions order(String body) throws Exception {
        return mvc.perform(post("/api/v1/orders").header("Authorization", bearer("firma@test"))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String body(String name, String phone, String date) {
        return """
                {"customerName": "%s", %s "weightKg": 4.5, "deliveryDate": "%s",
                 "location": {"lat": 40.35, "lon": 27.97}}
                """.formatted(name, phone == null ? "" : "\"phone\": \"" + phone + "\",", date);
    }

    @Nested
    @DisplayName("sipariş oluşturma")
    class Create {

        @Test
        @DisplayName("müşteri, doğrulanmış adres ve o güne ait kargo tek istekte yazılır")
        void shouldCreateCustomerVerifiedAddressAndDatedShipment() throws Exception {
            order(body("Ayşe Yılmaz", "0555 111 22 33", today.toString()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.orderNumber").isString())
                    .andExpect(jsonPath("$.recipient.fullName").value("Ayşe Yılmaz"))
                    .andExpect(jsonPath("$.address.text").value("Cumhuriyet Caddesi, Bandırma"))
                    .andExpect(jsonPath("$.address.verificationStatus").value("DOGRULANDI"))
                    .andExpect(jsonPath("$.deliveryDate").value(today.toString()))
                    .andExpect(jsonPath("$.status").value("BEKLEMEDE"));

            Map<String, Object> u = jdbc.queryForMap(
                    "SELECT email, is_active, role FROM users WHERE full_name = 'Ayşe Yılmaz'");
            assertThat(u.get("is_active")).isEqualTo(false);          // giriş yapamayan müşteri kaydı
            assertThat((String) u.get("email")).endsWith(OrderService.CUSTOMER_EMAIL_DOMAIN);
            Map<String, Object> a = jdbc.queryForMap(
                    "SELECT snapped_node_id, verified_by FROM addresses ORDER BY id DESC LIMIT 1");
            assertThat(a.get("snapped_node_id")).isEqualTo(101L);
            assertThat(a.get("verified_by")).isEqualTo(
                    jdbc.queryForObject("SELECT id FROM users WHERE email = 'firma@test'", Long.class));
        }

        @Test
        @DisplayName("aynı telefonla ikinci sipariş aynı müşteriye yazılır; adres notu metnin başına eklenir")
        void shouldReuseCustomerByPhone() throws Exception {
            order(body("Ali Kaya", "05551112233", today.toString())).andExpect(status().isCreated());
            order("""
                    {"customerName": "Ali K.", "phone": "05551112233", "weightKg": 2, "deliveryDate": "%s",
                     "location": {"lat": 40.35, "lon": 27.97}, "addressNote": "No: 5 Daire 3"}
                    """.formatted(today))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.recipient.fullName").value("Ali Kaya"))
                    .andExpect(jsonPath("$.address.text").value("No: 5 Daire 3, Cumhuriyet Caddesi, Bandırma"));

            assertThat(jdbc.queryForObject("SELECT count(*) FROM recipients", Long.class)).isEqualTo(1L);
        }

        @Test
        @DisplayName("kontrolden geçmeyen nokta 422 ve hiçbir şey yazılmaz")
        void shouldRejectUnacceptableLocationAndWriteNothing() throws Exception {
            when(validator.validate(anyDouble(), anyDouble(), any())).thenReturn(new ValidationResult(
                    false, null, null, null, null, false, false, List.of(), List.of("Nokta hizmet alanı dışında.")));

            order(body("Uzak Müşteri", null, today.toString()))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("OUTSIDE_SERVICE_AREA"))
                    .andExpect(jsonPath("$.message").value("Nokta hizmet alanı dışında."));

            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE full_name = 'Uzak Müşteri'", Long.class))
                    .isZero();
            assertThat(shipments.count()).isZero();
        }

        @Test
        @DisplayName("geçmiş gün ve eksik alanlar 400")
        void shouldRejectPastDayAndMissingFields() throws Exception {
            order(body("Eski", null, today.minusDays(1).toString()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Teslim günü geçmiş bir gün olamaz."));
            order("""
                    {"customerName": " ", "weightKg": 0, "deliveryDate": "%s"}
                    """.formatted(today))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            assertThat(shipments.count()).isZero();
        }
    }

    @Nested
    @DisplayName("depoya yönlendirme")
    class DepotRouting {

        @Test
        @DisplayName("sipariş fiyat/performans olarak en uygun depoya yönlendirilir ve orada bekler")
        void shouldRouteOrderToBestDepot() throws Exception {
            order(body("Doğulu", null, today.toString()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.depotId").value(east));

            mvc.perform(get("/api/v1/depots").header("Authorization", bearer("firma@test")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(central))
                    .andExpect(jsonPath("$[0].central").value(true))
                    .andExpect(jsonPath("$[0].storedCount").value(0))
                    .andExpect(jsonPath("$[1].id").value(east))
                    .andExpect(jsonPath("$[1].storedKg").value(4.5))
                    .andExpect(jsonPath("$[1].storedCount").value(1))
                    .andExpect(jsonPath("$[1].vehicles[0].plate").value("10 T 2"));
            mvc.perform(get("/api/v1/shipments").param("date", today.toString())
                            .param("depotId", String.valueOf(central))
                            .header("Authorization", bearer("firma@test")))
                    .andExpect(jsonPath("$.content.length()").value(0));
            assertThat(shipments.findPlannableOnAt(today, east, false)).hasSize(1);
            assertThat(shipments.findPlannableOnAt(today, central, true)).isEmpty();
        }

        @Test
        @DisplayName("en uygun depo doluysa sıradaki depoya yönlendirilir")
        void shouldSkipFullDepot() throws Exception {
            jdbc.update("UPDATE depots SET capacity_kg = 3 WHERE id = ?", east);

            order(body("Doğulu", null, today.toString()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.depotId").value(central));
        }

        @Test
        @DisplayName("tüm depolar doluysa 409 ve hiçbir şey yazılmaz")
        void shouldRejectWhenAllDepotsFull() throws Exception {
            jdbc.update("UPDATE depots SET capacity_kg = 3");

            order(body("Sığmayan", null, today.toString()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Tüm depolar dolu; yeni sipariş alınamıyor."));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE full_name = 'Sığmayan'", Long.class))
                    .isZero();
            assertThat(shipments.count()).isZero();
        }
    }

    @Test
    @DisplayName("kargo listesi teslim gününe göre süzülür; plan yalnızca o günün kargolarını alır")
    void shouldFilterByDeliveryDayAndPlanOnlyThatDay() throws Exception {
        order(body("Bugün", null, today.toString())).andExpect(status().isCreated());
        order(body("Yarın", null, today.plusDays(1).toString())).andExpect(status().isCreated());

        mvc.perform(get("/api/v1/shipments").param("date", today.plusDays(1).toString())
                        .header("Authorization", bearer("firma@test")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].recipient.fullName").value("Yarın"));

        assertThat(shipments.findPlannableOn(today)).extracting(s -> s.getDeliveryDate()).containsExactly(today);
        assertThat(shipments.findPlannableOn(today.plusDays(1))).hasSize(1);
    }

    @Test
    @DisplayName("günü geçmiş ertelenmiş kargo hem sonraki günün listesinde hem rotasında görünür")
    void shouldListCarriedOverPostponedShipmentWhereItIsRouted() throws Exception {
        order(body("Ertelenen", null, today.toString())).andExpect(status().isCreated());
        em.flush();
        jdbc.update("UPDATE shipments SET status = 'ERTELENDI', postponed_to = ?", today);
        em.clear();    // JDBC güncellemesi Hibernate önbelleğini atlar
        LocalDate later = today.plusDays(2);

        mvc.perform(get("/api/v1/shipments").param("date", later.toString())
                        .header("Authorization", bearer("firma@test")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].status").value("ERTELENDI"));
        assertThat(shipments.findPlannableOn(later)).hasSize(1);
    }
}
