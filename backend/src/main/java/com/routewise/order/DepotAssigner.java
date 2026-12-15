package com.routewise.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.cost.CostParameters;
import com.routewise.cost.CostParametersRepository;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.vehicle.VehicleRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Picks the depot a new order is stored in and delivered from.
 *
 * <p>For every depot that still has room and has vehicles, the round trip
 * depot → address → depot is priced with that depot's own fleet (average fuel use)
 * and the day's fuel and driver prices. Cost and time are then weighed the way
 * RouteWise's balanced goal does: each relative to the best depot, equal weight.
 * The lowest score wins — price/performance, not just the nearest depot.
 * A full depot is skipped, so the order goes to the next best one.
 */
@Service
public class DepotAssigner {

    private final DepotService depots;
    private final VehicleRepository vehicles;
    private final ShipmentRepository shipments;
    private final DistanceMatrixProvider matrices;
    private final CostParametersRepository costs;

    public DepotAssigner(DepotService depots, VehicleRepository vehicles, ShipmentRepository shipments,
                         DistanceMatrixProvider matrices, CostParametersRepository costs) {
        this.depots = depots;
        this.vehicles = vehicles;
        this.shipments = shipments;
        this.matrices = matrices;
        this.costs = costs;
    }

    /** One depot's offer for the address: round trip cost, time and whether it can take the order. */
    public record Option(Depot depot, double costTry, double durationS, double score, boolean hasRoom) {}

    @Transactional
    public Depot choose(long addressNode, BigDecimal weightKg, LocalDate day) {
        List<Option> options = options(addressNode, weightKg, day);
        return options.stream().filter(Option::hasRoom).min(Comparator.comparingDouble(Option::score))
                .map(Option::depot)
                .orElseThrow(() -> new ApiException(ErrorCode.NO_FEASIBLE_SOLUTION, options.isEmpty()
                        ? "Bu adrese araç gönderebilen depo yok."
                        : "Tüm depolar dolu; yeni sipariş alınamıyor."));
    }

    /** Every depot that can reach the address with its own vehicles, scored; full ones marked. */
    List<Option> options(long addressNode, BigDecimal weightKg, LocalDate day) {
        List<Depot> all = depots.all();
        CostParameters price = costs.findFirstByEffectiveFromLessThanEqualOrderByEffectiveFromDesc(day)
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR,
                        "Teslim günü için tanımlı maliyet parametresi yok."));
        double fuelPrice = price.getFuelPricePerL().doubleValue();
        double driverPerHour = price.getDriverCostPerHour().doubleValue();

        List<Long> nodes = new ArrayList<>(all.stream().map(Depot::getSnappedNodeId).toList());
        nodes.add(addressNode);
        DistanceMatrix m = matrices.forNodes(nodes);
        int a = m.indexOf(addressNode);
        Map<Long, BigDecimal> stored = storedKg(all.get(0).getId());

        record Raw(Depot depot, double cost, double time, boolean room) {}
        List<Raw> raw = new ArrayList<>();
        for (Depot d : all) {
            OptionalDouble fuel = vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(d.getId()).stream()
                    .mapToDouble(v -> v.getFuelLPer100km().doubleValue()).average();
            int i = m.indexOf(d.getSnappedNodeId());
            Double out = m.distanceM()[i][a];
            Double back = m.distanceM()[a][i];
            if (fuel.isEmpty() || out == null || back == null) {
                continue;   // aracı olmayan ya da adrese yolu olmayan depo teslim edemez
            }
            double km = (out + back) / 1000.0;
            double seconds = m.durationS()[i][a] + m.durationS()[a][i];
            double cost = km * fuel.getAsDouble() / 100.0 * fuelPrice + seconds / 3600.0 * driverPerHour;
            boolean room = stored.getOrDefault(d.getId(), BigDecimal.ZERO).add(weightKg)
                    .compareTo(d.getCapacityKg()) <= 0;
            raw.add(new Raw(d, cost, seconds, room));
        }
        double bestCost = raw.stream().mapToDouble(Raw::cost).min().orElse(0);
        double bestTime = raw.stream().mapToDouble(Raw::time).min().orElse(0);
        return raw.stream().map(r -> new Option(r.depot(), r.cost(), r.time(),
                ratio(r.cost(), bestCost) + ratio(r.time(), bestTime), r.room())).toList();
    }

    /** Waiting cargo per depot; records without a depot count for the central one. */
    private Map<Long, BigDecimal> storedKg(Long centralId) {
        Map<Long, BigDecimal> kg = new HashMap<>();
        for (ShipmentRepository.DepotLoad l : shipments.storedPerDepot()) {
            kg.merge(l.getDepotId() == null ? centralId : l.getDepotId(), l.getStoredKg(), BigDecimal::add);
        }
        return kg;
    }

    /** Value relative to the best one (1 = best); an address on a depot's own node costs 0. */
    private static double ratio(double value, double best) {
        return best <= 0 ? (value <= 0 ? 1 : 2) : value / best;
    }
}
