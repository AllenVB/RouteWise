package com.routewise.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import com.routewise.optimization.client.OptimizerClient;
import com.routewise.optimization.client.OptimizerDtos.OptimizeRequest;
import com.routewise.optimization.client.OptimizerDtos.OptimizeResult;
import com.routewise.optimization.client.OptimizerDtos.RouteOut;
import com.routewise.optimization.client.OptimizerDtos.SolutionOut;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.support.ApiTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Depolar arası transfer uçtan uca. Optimizer taklit: tek araç kullanır, maliyet =
 * araç günlük gideri (250) + durak başına 10 TL. İki depo da kargo dağıtırsa iki araç
 * gideri ödenir; tek depoda bir tane — fark, aktarma seferinden büyükse öneri çıkar.
 */
class TransferFlowTest extends ApiTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    @MockitoBean
    private DistanceMatrixProvider matrices;

    @MockitoBean
    private OptimizerClient optimizer;

    /** Test ve istekler aynı işlemi paylaşır: JDBC okumadan önce flush, JDBC yazdıktan sonra clear. */
    @PersistenceContext
    private EntityManager em;

    private long central;
    private long east;
    private long recipient;
    private long a1;
    private long a2;
    private long e1;

    @BeforeEach
    void seed() {
        user("firma@test", "COMPANY");
        recipient = recipient(user("alici@test", "RECIPIENT"));
        central = depot("Merkez", 1L, 6000);
        east = depot("Doğu", 2L, 4000);
        jdbc.update("""
                INSERT INTO cost_parameters (fuel_price_per_l, driver_cost_per_hour, priority_penalty, effective_from)
                VALUES (44, 150, 25, DATE '2026-01-01')
                """);
        a1 = shipment("BND-2026-08001", central, 101L);
        a2 = shipment("BND-2026-08002", central, 102L);
        e1 = shipment("BND-2026-08003", east, 103L);

        // Depolar arası 3 km / 5 dk.
        when(matrices.forNodes(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            int n = ids.size();
            Double[][] d = new Double[n][n];
            Double[][] t = new Double[n][n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    d[i][j] = i == j ? 0.0 : 3000.0;
                    t[i][j] = i == j ? 0.0 : 300.0;
                }
            }
            return new DistanceMatrix("h", ids, d, t, 0);
        });
        when(optimizer.optimize(any())).thenAnswer(inv -> {
            OptimizeRequest r = inv.getArgument(0);
            int n = r.stops().size();
            double cost = 250 + 10.0 * n;
            double time = 600.0 * n;   // tek araç, durak başına 10 dk
            RouteOut route = new RouteOut(1, List.of(), 0, 0, 1000, time, 0, time, 5.0 * n, 1, cost);
            SolutionOut s = new SolutionOut("ROUTEWISE", List.of(route), 1000, time, 1, 1, 1, cost, 0.0, cost);
            return new OptimizeResult(1L, s, s, null, List.of());
        });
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

    private long shipment(String order, long depot, long node) {
        long address = jdbc.queryForObject("""
                INSERT INTO addresses (recipient_id, address_text, location, verification_status, snapped_node_id,
                                       verified_by, verified_at)
                VALUES (?, 'Test Sokağı', ST_SetSRID(ST_MakePoint(27.97, 40.35), 4326), 'DOGRULANDI', ?,
                        (SELECT id FROM users WHERE email = 'firma@test'), now())
                RETURNING id
                """, Long.class, recipient, node);
        return jdbc.queryForObject("""
                INSERT INTO shipments (order_number, recipient_id, address_id, weight_kg, status, delivery_date, depot_id)
                VALUES (?, ?, ?, 5, 'BEKLEMEDE', ?, ?) RETURNING id
                """, Long.class, order, recipient, address, DAY, depot);
    }

    private ResultActions transfer(String body) throws Exception {
        return mvc.perform(post("/api/v1/depot-transfers").header("Authorization", bearer("firma@test"))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    @DisplayName("tek depodan dağıtım bir aracı kurtarıyorsa önerilir; aktarma maliyeti düşülür")
    void shouldRecommendConsolidationWhenItSavesAVehicle() throws Exception {
        // Mevcut: 2 depo × (250 + durak) = 270 + 260 = 530. Tek depo: 250 + 30 = 280 + aktarma.
        // Aktarma: 6 km × 9 L/100 × 44 = 23.76 + 10 dk × 150/sa = 25 → 48.76. Tasarruf 530 − 328.76 = 201.24.
        mvc.perform(get("/api/v1/depot-transfers/plan").param("date", DAY.toString())
                        .header("Authorization", bearer("firma@test")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentCount").value(3))
                .andExpect(jsonPath("$.goal").value("COST"))
                .andExpect(jsonPath("$.current.totalCostTry").value(closeTo(530.0, 1e-6)))
                .andExpect(jsonPath("$.current.vehicleCount").value(2))
                .andExpect(jsonPath("$.consolidated.length()").value(2))
                .andExpect(jsonPath("$.consolidated[0].targetDepotId").value(central))
                .andExpect(jsonPath("$.consolidated[0].transferCostTry").value(closeTo(48.76, 1e-6)))
                .andExpect(jsonPath("$.consolidated[0].moves[0].shipmentIds[0]").value(e1))
                .andExpect(jsonPath("$.recommendedDepotId").value(central))
                .andExpect(jsonPath("$.savingTry").value(closeTo(201.24, 1e-6)))
                // Tek depo daha geç biter (5 dk aktarma + 30 dk tek araç) ama az pakette süre önemsiz.
                .andExpect(jsonPath("$.current.finishS").value(closeTo(1200.0, 1e-6)))
                .andExpect(jsonPath("$.consolidated[0].finishS").value(closeTo(2100.0, 1e-6)))
                .andExpect(jsonPath("$.timeSavedS").value(closeTo(-900.0, 1e-6)));
    }

    @Test
    @DisplayName("paket çok olsa da fiyat öncelikli: tek depo ucuzsa biraz geç bitse de önerilir")
    void shouldPreferTheCheaperSetUpOnABusyDay() throws Exception {
        for (int i = 0; i < 9; i++) {
            shipment("BND-2026-0810" + i, east, 110L + i);   // Doğu'da 10, Merkez'de 2 → 12 paket
        }
        // Mevcut: 2 depo × (250 + durak) = 350 + 270 = 620 TL, bitiş Doğu 10 × 10 dk = 6000 s.
        // Tek depo: 250 + 120 + 48.76 aktarma = 418.76 TL, bitiş 300 s aktarma + 12 × 10 dk = 7500 s.
        // Fiyat öncelikli: 620/418.76 + 1/2 = 1.98 > 1 + (7500/6000)/2 = 1.63 → %32 ucuz, %25 geç: aktar.
        mvc.perform(get("/api/v1/depot-transfers/plan").param("date", DAY.toString())
                        .header("Authorization", bearer("firma@test")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goal").value("BALANCED"))
                .andExpect(jsonPath("$.current.finishS").value(closeTo(6000.0, 1e-6)))
                .andExpect(jsonPath("$.consolidated[0].finishS").value(closeTo(7500.0, 1e-6)))
                .andExpect(jsonPath("$.recommendedDepotId").exists())
                .andExpect(jsonPath("$.savingTry").value(closeTo(201.24, 1e-6)))
                .andExpect(jsonPath("$.reason").value(containsString("fiyat öncelikli")));
    }

    @Test
    @DisplayName("aktarma + dağıtım iş gününe sığmıyorsa senaryo uygun sayılmaz")
    void shouldRejectConsolidationBeyondTheWorkday() throws Exception {
        jdbc.update("UPDATE depots SET max_route_duration_min = 30");   // tek depo 35 dk sürer

        mvc.perform(get("/api/v1/depot-transfers/plan").param("date", DAY.toString())
                        .header("Authorization", bearer("firma@test")))
                .andExpect(jsonPath("$.consolidated[0].feasible").value(false))
                .andExpect(jsonPath("$.consolidated[0].note").value("Aktarma + dağıtım iş gününe sığmıyor"))
                .andExpect(jsonPath("$.recommendedDepotId").doesNotExist());
    }

    @Test
    @DisplayName("hedef deponun yeri yoksa o senaryo uygun sayılmaz")
    void shouldMarkTargetWithoutRoomInfeasible() throws Exception {
        jdbc.update("UPDATE depots SET capacity_kg = 12 WHERE id = ?", east);   // 5 kg var, 10 kg gelecek

        mvc.perform(get("/api/v1/depot-transfers/plan").param("date", DAY.toString())
                        .header("Authorization", bearer("firma@test")))
                .andExpect(jsonPath("$.consolidated[1].feasible").value(false))
                .andExpect(jsonPath("$.consolidated[1].note").value("Doğu deposunda yer yok"));
    }

    @Test
    @DisplayName("aktarılan paketin deposu değişir ve geçmişe yazılır")
    void shouldMoveShipmentsAndRecordHistory() throws Exception {
        transfer("{\"shipmentIds\": [%d], \"toDepotId\": %d}".formatted(e1, central))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moved").value(1))
                .andExpect(jsonPath("$.toDepot").value("Merkez"));

        em.flush();
        assertThat(jdbc.queryForObject("SELECT depot_id FROM shipments WHERE id = ?", Long.class, e1))
                .isEqualTo(central);
        mvc.perform(get("/api/v1/depot-transfers").header("Authorization", bearer("firma@test")))
                .andExpect(jsonPath("$[0].orderNumber").value("BND-2026-08003"))
                .andExpect(jsonPath("$[0].fromDepotId").value(east))
                .andExpect(jsonPath("$[0].toDepotId").value(central));
    }

    @Test
    @DisplayName("araca yüklenmiş paket ve dolu depo reddedilir; hiçbir şey taşınmaz")
    void shouldRefuseLoadedShipmentAndFullDepot() throws Exception {
        jdbc.update("UPDATE shipments SET status = 'PLANLANDI' WHERE id = ?", a2);
        transfer("{\"shipmentIds\": [%d, %d], \"toDepotId\": %d}".formatted(a1, a2, east))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHIPMENT_NOT_TRANSFERABLE"));

        jdbc.update("UPDATE depots SET capacity_kg = 7 WHERE id = ?", east);
        em.clear();
        transfer("{\"shipmentIds\": [%d], \"toDepotId\": %d}".formatted(a1, east))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEPOT_FULL"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM depot_transfers", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT depot_id FROM shipments WHERE id = ?", Long.class, a1))
                .isEqualTo(central);
    }

    @Test
    @DisplayName("zaten hedef depodaki paket için 400")
    void shouldRejectTransferToSameDepot() throws Exception {
        transfer("{\"shipmentIds\": [%d], \"toDepotId\": %d}".formatted(a1, central))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Seçilen paketler zaten Merkez deposunda."));
    }
}
