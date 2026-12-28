package com.routewise.order;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.routewise.address.AddressDtos.Coordinate;
import com.routewise.common.error.ApiException;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.user.User;
import com.routewise.user.UserRepository;

/**
 * Local demo only: on start-up, every depot gets the same fixed orders for today
 * ({@code demo/demo-orders.json}), so a presentation always opens with something to
 * plan. Runs once per day: if any of the demo customers already has an order due
 * today, nothing is added. Nothing is ever deleted; earlier days stay as they are.
 *
 * <p>Orders go through {@link OrderService#createAt}, the same address checks as the
 * order screen, but into the depot named in the file instead of the cheapest one.
 */
@Component
@ConditionalOnProperty(prefix = "routewise.demo-orders", name = "enabled", havingValue = "true")
public class DemoOrderSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoOrderSeeder.class);
    static final String RESOURCE = "demo/demo-orders.json";

    private final OrderService orders;
    private final ShipmentRepository shipments;
    private final DepotService depots;
    private final UserRepository users;
    private final Clock clock;
    private final List<DemoOrder> demo;
    private final String companyEmail;

    public DemoOrderSeeder(OrderService orders, ShipmentRepository shipments, DepotService depots,
                           UserRepository users, Clock clock, ObjectMapper json,
                           @Value("${routewise.demo-orders.company-email:firma@routewise.local}") String companyEmail) {
        this.orders = orders;
        this.shipments = shipments;
        this.depots = depots;
        this.users = users;
        this.clock = clock;
        this.companyEmail = companyEmail;
        this.demo = read(json);
    }

    /** One fixed order; {@code window} is "HH:mm-HH:mm" or absent. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record DemoOrder(String depot, String customer, String phone, BigDecimal weightKg, double lat, double lon,
                     String note, String window) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DemoFile(List<DemoOrder> orders) {}

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        // Dönüş değeri olan dinleyici o değeri yeni olay olarak yayınlar: sayım ayrı metotta.
        seedToday();
    }

    /** How many orders were added today: 0 when they already existed or nothing could be added. */
    public int seedToday() {
        LocalDate today = LocalDate.now(clock);
        List<String> phones = demo.stream().map(DemoOrder::phone).toList();
        if (shipments.countDueOnForPhones(today, phones) > 0) {
            log.info("demo siparisleri {} icin zaten var", today);
            return 0;
        }
        User company = users.findByEmailIgnoreCase(companyEmail).orElse(null);
        if (company == null) {
            log.warn("demo siparisleri eklenmedi: {} yok", companyEmail);
            return 0;
        }
        Map<String, Depot> byName = depots.all().stream()
                .collect(Collectors.toMap(Depot::getName, Function.identity(), (a, b) -> a));
        int added = 0;
        for (DemoOrder o : demo) {
            Depot depot = byName.get(o.depot());
            if (depot == null) {
                log.warn("demo siparisi atlandi: '{}' adli depo yok ({})", o.depot(), o.customer());
                continue;
            }
            if (place(o, today, company.getId(), depot)) {
                added++;
            }
        }
        log.info("demo siparisleri eklendi: {} / {} ({})", added, demo.size(), today);
        return added;
    }

    /** Places one order; a window the depot rejects is dropped rather than losing the order. */
    private boolean place(DemoOrder o, LocalDate day, Long companyUserId, Depot depot) {
        LocalTime[] window = window(o.window());
        try {
            orders.createAt(request(o, day, window[0], window[1]), companyUserId, depot);
            return true;
        } catch (ApiException e) {
            if (window[0] == null) {
                log.warn("demo siparisi eklenemedi: {} ({})", o.customer(), e.getMessage());
                return false;
            }
        }
        try {
            orders.createAt(request(o, day, null, null), companyUserId, depot);
            log.warn("demo siparisi saat araliksiz eklendi: {}", o.customer());
            return true;
        } catch (ApiException e) {
            log.warn("demo siparisi eklenemedi: {} ({})", o.customer(), e.getMessage());
            return false;
        }
    }

    private static OrderRequest request(DemoOrder o, LocalDate day, LocalTime start, LocalTime end) {
        return new OrderRequest(o.customer(), o.phone(), o.weightKg(), day, new Coordinate(o.lat(), o.lon()),
                o.note(), start, end);
    }

    /** "09:00-12:00" → [09:00, 12:00]; absent → [null, null]. */
    static LocalTime[] window(String s) {
        if (s == null || s.isBlank()) {
            return new LocalTime[] {null, null};
        }
        String[] parts = s.split("-");
        return new LocalTime[] {LocalTime.parse(parts[0].trim()), LocalTime.parse(parts[1].trim())};
    }

    private static List<DemoOrder> read(ObjectMapper json) {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            return List.copyOf(json.readValue(in, DemoFile.class).orders());
        } catch (IOException e) {
            throw new UncheckedIOException("demo siparis dosyasi okunamadi: " + RESOURCE, e);
        }
    }
}
