package com.routewise.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.routewise.address.AddressDtos.ValidationResult;
import com.routewise.address.AddressValidator;
import com.routewise.depot.DepotService;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.support.ApiTest;
import com.routewise.user.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Yerel demonun sabit siparişleri gerçek veritabanına, sipariş ekranıyla aynı yoldan yazılır.
 * Taklit edilenler {@link OrderFlowTest} ile aynı: bağlam paylaşılır. Yükleyici testte
 * kapalıdır (özellik varsayılanı false); burada elle kurulur.
 */
class DemoOrderSeederTest extends ApiTest {

    @MockitoBean
    private AddressValidator validator;

    @MockitoBean
    private DistanceMatrixProvider matrices;

    @Autowired private OrderService orders;
    @Autowired private ShipmentRepository shipments;
    @Autowired private DepotService depots;
    @Autowired private UserRepository users;
    @Autowired private Clock clock;
    @Autowired private ObjectMapper json;

    private DemoOrderSeeder seeder;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = LocalDate.now(clock);
        user("firma@test", "COMPANY");
        when(validator.validate(anyDouble(), anyDouble(), any())).thenReturn(
                new ValidationResult(true, 101L, 3.0, "Ordu Caddesi", 80.0, false, true, List.of(), List.of()));
        seeder = new DemoOrderSeeder(orders, shipments, depots, users, clock, json, "firma@test");
    }

    private long depot(String name, String closing) {
        return jdbc.queryForObject("""
                INSERT INTO depots (name, location, max_route_duration_min, snapped_node_id, capacity_kg, closing_time)
                VALUES (?, ST_SetSRID(ST_MakePoint(27.97, 40.35), 4326), 540, 1, 6000, ?::time) RETURNING id
                """, Long.class, name, closing);
    }

    private int dueToday(long depotId) {
        return jdbc.queryForObject("SELECT count(*) FROM shipments WHERE depot_id = ? AND delivery_date = ?",
                Integer.class, depotId, today);
    }

    @Nested
    @DisplayName("açılışta")
    class OnStart {

        @Test
        @DisplayName("her depoya bugünün 10 siparişi, doğrulanmış adresle ve dosyadaki saat aralıklarıyla yazılır")
        void shouldAddTenOrdersPerDepotForToday() {
            long central = depot("Merkez Depo", "18:00");
            long west = depot("Batı Depo", "18:00");
            long east = depot("Doğu Depo", "18:00");

            int added = seeder.seedToday();

            assertThat(added).isEqualTo(30);
            assertThat(List.of(dueToday(central), dueToday(west), dueToday(east))).containsExactly(10, 10, 10);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM shipments s JOIN addresses a ON a.id = s.address_id
                    WHERE s.delivery_date = ? AND s.status = 'BEKLEMEDE' AND a.verification_status = 'DOGRULANDI'
                    """, Integer.class, today)).isEqualTo(30);
            assertThat(jdbc.queryForList("""
                    SELECT s.time_window_start FROM shipments s
                    WHERE s.depot_id = ? AND s.time_window_start IS NOT NULL ORDER BY 1
                    """, LocalTime.class, central))
                    .containsExactly(LocalTime.of(9, 0), LocalTime.of(12, 0), LocalTime.of(15, 0));
        }

        @Test
        @DisplayName("aynı gün ikinci açılış hiçbir şey eklemez; müşteriler telefonla aynı kayda yazılır")
        void shouldNotAddTwiceOnTheSameDay() {
            long central = depot("Merkez Depo", "18:00");
            depot("Batı Depo", "18:00");
            depot("Doğu Depo", "18:00");
            seeder.seedToday();

            int again = seeder.seedToday();

            assertThat(again).isZero();
            assertThat(dueToday(central)).isEqualTo(10);
            assertThat(jdbc.queryForObject("""
                    SELECT count(DISTINCT u.id) FROM users u WHERE u.phone LIKE '0555100%'
                    """, Integer.class)).isEqualTo(30);
        }
    }

    @Nested
    @DisplayName("eksik ya da uymayan kurulumda")
    class Partial {

        @Test
        @DisplayName("dosyadaki depo yoksa onun siparişleri atlanır, diğerleri eklenir")
        void shouldSkipMissingDepot() {
            long central = depot("Merkez Depo", "18:00");

            assertThat(seeder.seedToday()).isEqualTo(10);
            assertThat(dueToday(central)).isEqualTo(10);
        }

        @Test
        @DisplayName("depo saatine sığmayan aralık düşer, sipariş aralıksız eklenir")
        void shouldDropWindowTheDepotRejects() {
            long central = depot("Merkez Depo", "12:00");

            assertThat(seeder.seedToday()).isEqualTo(10);
            assertThat(jdbc.queryForList("""
                    SELECT s.time_window_start FROM shipments s
                    WHERE s.depot_id = ? AND s.time_window_start IS NOT NULL
                    """, LocalTime.class, central)).containsExactly(LocalTime.of(9, 0));
        }

        @Test
        @DisplayName("konum kontrolünden geçmeyen nokta eklenmez, açılış durmaz")
        void shouldSkipRejectedLocation() {
            depot("Merkez Depo", "18:00");
            when(validator.validate(anyDouble(), anyDouble(), any())).thenReturn(
                    new ValidationResult(false, null, 900.0, null, 0.0, true, false, List.of(),
                            List.of("hizmet alanı dışında")));

            assertThat(seeder.seedToday()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM shipments", Integer.class)).isZero();
        }

        @Test
        @DisplayName("firma hesabı yoksa hiçbir şey eklenmez")
        void shouldDoNothingWithoutCompanyUser() {
            depot("Merkez Depo", "18:00");
            DemoOrderSeeder other = new DemoOrderSeeder(orders, shipments, depots, users, clock, json, "yok@test");

            assertThat(other.seedToday()).isZero();
        }
    }

    @Test
    @DisplayName("saat aralığı metni çözülür; yoksa boş")
    void shouldParseWindow() {
        assertThat(DemoOrderSeeder.window("09:00-12:00")).containsExactly(LocalTime.of(9, 0), LocalTime.of(12, 0));
        assertThat(DemoOrderSeeder.window(null)).containsExactly(null, null);
    }
}
