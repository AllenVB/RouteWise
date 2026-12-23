package com.routewise.depot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import com.routewise.common.error.ApiException;
import com.routewise.common.geo.Points;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.vehicle.VehicleRepository;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/depots")
@Tag(name = "Depo", description = "Dağıtım merkezleri, doluluk ve filoları")
public class DepotController {

    private final DepotService depots;
    private final ShipmentRepository shipments;
    private final VehicleRepository vehicles;

    public DepotController(DepotService depots, ShipmentRepository shipments, VehicleRepository vehicles) {
        this.depots = depots;
        this.shipments = shipments;
        this.vehicles = vehicles;
    }

    public record DepotVehicle(Long id, String plate, BigDecimal capacityKg) {}

    /**
     * @param storedKg    cargo waiting in the depot (not yet on a vehicle)
     * @param occupancyPct storedKg as a share of capacity, 0–100+
     * @param maxStopsPerRoute fair workload: stops per courier at most; null = no cap
     * @param breakMinutes the statutory break each route gets (İş Kanunu md. 68); 0 when off
     */
    public record DepotView(Long id, String name, String addressText, double lat, double lon,
                            BigDecimal capacityKg, BigDecimal storedKg, long storedCount, BigDecimal occupancyPct,
                            boolean central, List<DepotVehicle> vehicles, LocalTime openingTime,
                            LocalTime closingTime, Short maxStopsPerRoute, boolean breakEnabled, int breakMinutes) {}

    /** @param maxStopsPerRoute null removes the cap */
    public record WorkloadRequest(
            @Min(value = 1, message = "Durak sınırı en az 1 olmalı.")
            @Max(value = 299, message = "Durak sınırı en fazla 299 olabilir.")
            Short maxStopsPerRoute,
            @NotNull(message = "Mola tercihi gerekli.")
            Boolean breakEnabled) {}

    @GetMapping
    @Transactional
    @Operation(summary = "Depolar",
            description = "Her depo: konum, kapasite, şu an bekleyen kargo (kg/adet), doluluk ve aktif araçları. "
                    + "Yeni sipariş fiyat/performans olarak en uygun ve yeri olan depoya yönlendirilir.")
    public List<DepotView> list() {
        List<Depot> all = depots.all();
        Long centralId = all.isEmpty() ? null : all.get(0).getId();
        Map<Long, BigDecimal> kg = new HashMap<>();
        Map<Long, Long> count = new HashMap<>();
        for (ShipmentRepository.DepotLoad l : shipments.storedPerDepot()) {
            Long id = l.getDepotId() == null ? centralId : l.getDepotId();
            kg.merge(id, l.getStoredKg(), BigDecimal::add);
            count.merge(id, l.getStoredCount(), Long::sum);
        }
        return all.stream().map(d -> {
            BigDecimal stored = kg.getOrDefault(d.getId(), BigDecimal.ZERO);
            return new DepotView(d.getId(), d.getName(), d.getAddressText(),
                    Points.latOf(d.getLocation()), Points.lonOf(d.getLocation()),
                    d.getCapacityKg(), stored, count.getOrDefault(d.getId(), 0L),
                    stored.multiply(BigDecimal.valueOf(100)).divide(d.getCapacityKg(), 1, RoundingMode.HALF_UP),
                    d.getId().equals(centralId),
                    vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(d.getId()).stream()
                            .map(v -> new DepotVehicle(v.getId(), v.getPlate(), v.getCapacityKg())).toList(),
                    d.getOpeningTime(), d.getClosingTime(), d.getMaxStopsPerRoute(), d.isBreakEnabled(),
                    d.breakMinutes());
        }).toList();
    }

    @PutMapping("/{id}/workload")
    @Transactional
    @Operation(summary = "Kurye iş yükü ayarı",
            description = "Kurye başına en fazla durak (boş = sınırsız; sert kısıt) ve İş Kanunu md. 68 molası "
                    + "(çalışma günü ≤ 4 sa 15 dk, ≤ 7,5 sa 30 dk, üstü 1 sa; günün ortasında). "
                    + "Bir sonraki optimizasyondan itibaren geçerlidir.")
    public DepotView updateWorkload(@PathVariable Long id, @Valid @RequestBody WorkloadRequest req) {
        depots.updateWorkload(id, req.maxStopsPerRoute(), req.breakEnabled());
        return list().stream().filter(v -> v.id().equals(id)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Depo"));
    }
}
