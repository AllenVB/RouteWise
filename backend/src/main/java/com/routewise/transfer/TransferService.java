package com.routewise.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.cost.CostParameters;
import com.routewise.cost.CostParametersRepository;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.optimization.Goal;
import com.routewise.optimization.GoalPolicyProperties;
import com.routewise.optimization.OptimizationService;
import com.routewise.optimization.OptimizationService.Estimate;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.shipment.Shipment;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.shipment.ShipmentStatus;
import com.routewise.vehicle.Vehicle;
import com.routewise.vehicle.VehicleRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moving waiting cargo between depots.
 *
 * <p>Consolidation: delivering a day from one depot instead of several uses fewer vehicles
 * and drivers, but one depot's fleet takes longer to cover the whole town and the cargo has
 * to be carried there first. Which matters more depends on the day, with the same rule as
 * the route screen ({@link GoalPolicyProperties}):
 * <ul>
 *   <li>few shipments ({@link Goal#COST}): time is plentiful, the cheapest set-up wins —
 *       usually a single depot;</li>
 *   <li>otherwise ({@link Goal#BALANCED}): price first — cost and finish time relative to the
 *       best option, 1% of cost weighing as much as {@link GoalPolicyProperties#COST_PRIORITY}% of
 *       finish time;</li>
 *   <li>only when the policy sets a fast threshold, above it ({@link Goal#TIME}): the set-up
 *       whose last vehicle is back first wins — usually every depot delivering in parallel.</li>
 * </ul>
 * Each set-up is solved with RouteWise for that goal on the depots' own fleets. A
 * single-depot set-up also pays for the shuttle (round trips source → target → source,
 * fuel + driver time, as many as the source's largest vehicle needs) and starts delivering
 * only after the last shuttle has arrived. A set-up that does not end within the workday
 * is not feasible.
 */
@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);
    private static final Set<ShipmentStatus> MOVABLE = Set.of(ShipmentStatus.BEKLEMEDE, ShipmentStatus.ERTELENDI);
    /** Below this a consolidation is not worth the handling: savings must be real money. */
    private static final double MIN_SAVING_TRY = 1.0;
    /** Below this finishing earlier is noise, not a reason to move cargo. */
    private static final double MIN_TIME_GAIN_S = 60.0;

    private final DepotService depots;
    private final ShipmentRepository shipments;
    private final OptimizationService optimization;
    private final GoalPolicyProperties goalPolicy;
    private final DistanceMatrixProvider matrices;
    private final VehicleRepository vehicles;
    private final CostParametersRepository costs;
    private final DepotTransferRepository transfers;
    private final Clock clock;

    public TransferService(DepotService depots, ShipmentRepository shipments, OptimizationService optimization,
                           GoalPolicyProperties goalPolicy, DistanceMatrixProvider matrices,
                           VehicleRepository vehicles, CostParametersRepository costs,
                           DepotTransferRepository transfers, Clock clock) {
        this.depots = depots;
        this.shipments = shipments;
        this.optimization = optimization;
        this.goalPolicy = goalPolicy;
        this.matrices = matrices;
        this.vehicles = vehicles;
        this.costs = costs;
        this.transfers = transfers;
        this.clock = clock;
    }

    /**
     * Cargo carried from one depot to the target.
     *
     * @param leadS when the last load reaches the target, counted from the start of the day
     */
    public record Move(Long fromDepotId, String fromDepot, List<Long> shipmentIds, double weightKg, int trips,
                       double costTry, double leadS) {}

    /**
     * One way of delivering the day.
     *
     * @param targetDepotId null = every depot delivers its own cargo (today's set-up)
     * @param durationS     all vehicles' working time added up
     * @param finishS       when the day's delivery is done: shuttle lead time + the longest route
     * @param feasible      every shipment is delivered within the workday and the target has room
     */
    public record Scenario(Long targetDepotId, String label, double deliveryCostTry, double transferCostTry,
                           double totalCostTry, double durationS, double finishS, int vehicleCount,
                           int depotsUsed, boolean feasible, String note, List<Move> moves) {}

    /**
     * @param goal               what the day is optimised for, chosen by shipment count
     * @param recommendedDepotId null = keep today's set-up
     * @param savingTry          cost difference current − recommended (negative: the recommendation costs more)
     * @param timeSavedS         finish-time difference current − recommended (negative: it finishes later)
     * @param reason             one sentence on why this is the recommendation
     */
    public record ConsolidationPlan(LocalDate date, int shipmentCount, Goal goal, Scenario current,
                                    List<Scenario> consolidated, Long recommendedDepotId, double savingTry,
                                    double timeSavedS, String reason) {}

    @Transactional
    public ConsolidationPlan plan(LocalDate date) {
        List<Depot> all = depots.all();
        if (all.isEmpty()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Tanımlı depo yok.");
        }
        Long centralId = all.get(0).getId();
        Map<Long, List<Shipment>> byDepot = new LinkedHashMap<>();
        for (Depot d : all) {
            List<Shipment> own = shipments.findPlannableOnAt(date, d.getId(), d.getId().equals(centralId));
            if (!own.isEmpty()) {
                byDepot.put(d.getId(), own);
            }
        }
        int count = byDepot.values().stream().mapToInt(List::size).sum();
        Goal goal = goalPolicy.resolve(Math.max(count, 1));
        Scenario current = current(all, byDepot, date, goal);
        if (byDepot.size() <= 1) {
            return new ConsolidationPlan(date, count, goal, current, List.of(), null, 0, 0,
                    count == 0 ? "Bu gün depoda bekleyen paket yok."
                               : "Paketler zaten tek depoda; aktarılacak bir şey yok.");
        }

        CostParameters price = costs.findFirstByEffectiveFromLessThanEqualOrderByEffectiveFromDesc(date)
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR, "Tarih için maliyet parametresi yok."));
        DistanceMatrix between = matrices.forNodes(all.stream().map(Depot::getSnappedNodeId).toList());
        Map<Long, BigDecimal> stored = storedKg(centralId);
        List<Shipment> day = byDepot.values().stream().flatMap(List::stream).toList();

        List<Scenario> consolidated = new ArrayList<>();
        for (Depot target : all) {
            consolidated.add(into(target, all, byDepot, day, date, goal, price, between, stored));
        }
        return recommend(date, count, goal, current, consolidated);
    }

    /** Picks the best feasible set-up for the goal; recommends moving cargo only if it beats today's. */
    private static ConsolidationPlan recommend(LocalDate date, int count, Goal goal, Scenario current,
                                               List<Scenario> consolidated) {
        List<Scenario> options = new ArrayList<>(consolidated.stream().filter(Scenario::feasible).toList());
        if (current.feasible()) {
            options.add(current);
        }
        if (options.isEmpty()) {
            return new ConsolidationPlan(date, count, goal, current, consolidated, null, 0, 0,
                    "Hiçbir düzen günün tüm paketlerini iş günü içinde dağıtamıyor.");
        }
        double minCost = options.stream().mapToDouble(Scenario::totalCostTry).min().orElse(0);
        double minFinish = options.stream().mapToDouble(Scenario::finishS).min().orElse(0);
        Comparator<Scenario> order = switch (goal) {
            case TIME -> Comparator.comparingDouble(Scenario::finishS).thenComparingDouble(Scenario::totalCostTry);
            case BALANCED -> Comparator.comparingDouble((Scenario s) -> ratio(s.totalCostTry(), minCost)
                    + ratio(s.finishS(), minFinish) / GoalPolicyProperties.COST_PRIORITY)
                    .thenComparingDouble(Scenario::totalCostTry);
            default -> Comparator.comparingDouble(Scenario::totalCostTry).thenComparingDouble(Scenario::finishS);
        };
        Scenario best = options.stream().min(order).orElseThrow();
        if (best == current) {
            return keep(date, count, goal, current, consolidated);
        }
        double saving = current.totalCostTry() - best.totalCostTry();
        double faster = current.finishS() - best.finishS();
        boolean worth = !current.feasible() || switch (goal) {
            case TIME -> faster >= MIN_TIME_GAIN_S;
            case COST -> saving >= MIN_SAVING_TRY;
            default -> saving >= MIN_SAVING_TRY || faster >= MIN_TIME_GAIN_S;
        };
        if (!worth) {
            return keep(date, count, goal, current, consolidated);
        }
        String why = !current.feasible()
                ? "Mevcut düzen günü bitiremiyor; tek depo bitirebiliyor."
                : switch (goal) {
                    case COST -> count + " paket az: süre bol, en ucuz düzen seçildi.";
                    case TIME -> count + " paket çok: en erken biten düzen seçildi.";
                    default -> count + " paket: fiyat öncelikli tartıldı; daha ucuz düzen seçildi.";
                };
        return new ConsolidationPlan(date, count, goal, current, consolidated, best.targetDepotId(), saving, faster, why);
    }

    private static ConsolidationPlan keep(LocalDate date, int count, Goal goal, Scenario current,
                                          List<Scenario> consolidated) {
        String why = switch (goal) {
            case TIME -> count + " paket çok: depolar paralel dağıtınca gün daha erken bitiyor; aktarma önerilmiyor.";
            case COST -> "Mevcut düzen zaten en ucuzu; aktarma önerilmiyor.";
            default -> "Fiyat öncelikli tartıldığında mevcut düzen daha iyi; aktarma önerilmiyor.";
        };
        return new ConsolidationPlan(date, count, goal, current, consolidated, null, 0, 0, why);
    }

    private static double ratio(double value, double best) {
        return best <= 0 ? (value <= 0 ? 1 : 2) : value / best;
    }

    private Scenario current(List<Depot> all, Map<Long, List<Shipment>> byDepot, LocalDate date, Goal goal) {
        double cost = 0;
        double time = 0;
        double finish = 0;
        int vehiclesUsed = 0;
        int unassigned = 0;
        for (Depot d : all) {
            List<Shipment> own = byDepot.get(d.getId());
            if (own == null) {
                continue;
            }
            Estimate e = optimization.estimate(d, own, date, goal);
            cost += e.costTry();
            time += e.durationS();
            finish = Math.max(finish, e.makespanS());   // depolar aynı anda çıkar
            vehiclesUsed += e.vehicleCount();
            unassigned += e.unassigned();
        }
        return new Scenario(null, "Her depo kendi siparişini dağıtır", cost, 0, cost, time, finish, vehiclesUsed,
                byDepot.size(), unassigned == 0,
                unassigned == 0 ? null : unassigned + " sipariş mevcut düzende dağıtılamıyor", List.of());
    }

    private Scenario into(Depot target, List<Depot> all, Map<Long, List<Shipment>> byDepot, List<Shipment> day,
                          LocalDate date, Goal goal, CostParameters price, DistanceMatrix between,
                          Map<Long, BigDecimal> stored) {
        Map<Long, Depot> depotById = all.stream().collect(Collectors.toMap(Depot::getId, Function.identity()));
        List<Move> moves = new ArrayList<>();
        BigDecimal incoming = BigDecimal.ZERO;
        double transferCost = 0;
        double lead = 0;
        String note = null;
        for (var entry : byDepot.entrySet()) {
            if (entry.getKey().equals(target.getId())) {
                continue;
            }
            Depot from = depotById.get(entry.getKey());
            BigDecimal kg = entry.getValue().stream().map(Shipment::getWeightKg).reduce(BigDecimal.ZERO, BigDecimal::add);
            Move m = shuttle(from, target, entry.getValue(), kg, price, between);
            if (m == null) {
                note = from.getName() + " deposundan " + target.getName() + " deposuna yol ya da aktarma aracı yok";
                continue;
            }
            moves.add(m);
            incoming = incoming.add(kg);
            transferCost += m.costTry();
            lead = Math.max(lead, m.leadS());   // kaynaklar aynı anda yola çıkar
        }
        boolean room = stored.getOrDefault(target.getId(), BigDecimal.ZERO).add(incoming)
                .compareTo(target.getCapacityKg()) <= 0;
        Estimate e = optimization.estimate(target, day, date, goal);
        double finish = lead + e.makespanS();
        double workday = target.getMaxRouteDurationMin() * 60.0;
        if (!room) {
            note = target.getName() + " deposunda yer yok";
        } else if (!e.complete()) {
            note = target.getName() + " araçları tüm siparişleri bir günde dağıtamıyor (" + e.unassigned() + " açıkta)";
        } else if (note == null && finish > workday) {
            note = "Aktarma + dağıtım iş gününe sığmıyor";
        }
        boolean feasible = note == null;
        return new Scenario(target.getId(), "Hepsi " + target.getName() + " üzerinden", e.costTry(), transferCost,
                e.costTry() + transferCost, e.durationS(), finish, e.vehicleCount(), 1, feasible, note, moves);
    }

    /** Shuttle round trips carrying {@code kg} from {@code from} to {@code to}, with the source's largest vehicle. */
    private Move shuttle(Depot from, Depot to, List<Shipment> cargo, BigDecimal kg, CostParameters price,
                         DistanceMatrix between) {
        List<Vehicle> fleet = vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(from.getId());
        Vehicle truck = fleet.stream().max(Comparator.comparing(Vehicle::getCapacityKg)).orElse(null);
        int i = between.indexOf(from.getSnappedNodeId());
        int j = between.indexOf(to.getSnappedNodeId());
        Double out = between.distanceM()[i][j];
        Double back = between.distanceM()[j][i];
        if (truck == null || out == null || back == null) {
            return null;
        }
        int trips = Math.max(1, kg.divide(truck.getCapacityKg(), 0, RoundingMode.CEILING).intValue());
        double km = (out + back) / 1000.0;
        double there = between.durationS()[i][j];
        double hours = (there + between.durationS()[j][i]) / 3600.0;
        double perTrip = km * truck.getFuelLPer100km().doubleValue() / 100.0 * price.getFuelPricePerL().doubleValue()
                + hours * price.getDriverCostPerHour().doubleValue();
        // Son yük: (trips − 1) tam tur + bir gidiş.
        double lead = (trips - 1) * hours * 3600.0 + there;
        return new Move(from.getId(), from.getName(), cargo.stream().map(Shipment::getId).toList(),
                kg.doubleValue(), trips, perTrip * trips, lead);
    }

    /** Result of a transfer: how many moved and where. */
    public record TransferResult(int moved, Long toDepotId, String toDepot) {}

    @Transactional
    public TransferResult transfer(List<Long> shipmentIds, Long toDepotId, Long userId) {
        if (shipmentIds == null || shipmentIds.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aktarılacak paket seçilmedi.");
        }
        Depot target = depots.byId(toDepotId);
        Long centralId = depots.primaryId();
        Map<Long, Shipment> found = shipments.findAllById(shipmentIds).stream()
                .collect(Collectors.toMap(Shipment::getId, Function.identity()));
        if (found.size() != Set.copyOf(shipmentIds).size()) {
            throw ApiException.notFound("Paket");
        }
        List<Shipment> moving = new ArrayList<>();
        for (Shipment s : found.values()) {
            if (!MOVABLE.contains(s.getStatus())) {
                throw new ApiException(ErrorCode.SHIPMENT_NOT_TRANSFERABLE,
                        s.getOrderNumber() + " araca yüklenmiş ya da teslim edilmiş; yalnızca depoda bekleyen paket aktarılır.");
            }
            if (!depotOf(s, centralId).equals(target.getId())) {
                moving.add(s);
            }
        }
        if (moving.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seçilen paketler zaten " + target.getName() + " deposunda.");
        }
        BigDecimal kg = moving.stream().map(Shipment::getWeightKg).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (storedKg(centralId).getOrDefault(target.getId(), BigDecimal.ZERO).add(kg)
                .compareTo(target.getCapacityKg()) > 0) {
            throw new ApiException(ErrorCode.DEPOT_FULL, target.getName() + " deposunda bu kadar paket için yer yok.");
        }
        Instant now = clock.instant();
        for (Shipment s : moving) {
            transfers.save(new DepotTransfer(s.getId(), depotOf(s, centralId), target.getId(), userId, now));
            s.assignTo(target.getId());
        }
        log.info("depo transferi: {} paket ({} kg) -> {}", moving.size(), kg, target.getName());
        return new TransferResult(moving.size(), target.getId(), target.getName());
    }

    /** A transfer as listed in the history. */
    public record TransferView(Long id, Long shipmentId, String orderNumber, Long fromDepotId, Long toDepotId,
                               Instant transferredAt) {}

    @Transactional(readOnly = true)
    public List<TransferView> history(int limit) {
        List<DepotTransfer> rows = transfers.findAllByOrderByTransferredAtDescIdDesc(PageRequest.of(0, limit));
        Map<Long, String> orderNo = new HashMap<>();
        shipments.findAllById(rows.stream().map(DepotTransfer::getShipmentId).distinct().toList())
                .forEach(s -> orderNo.put(s.getId(), s.getOrderNumber()));
        return rows.stream().map(t -> new TransferView(t.getId(), t.getShipmentId(), orderNo.get(t.getShipmentId()),
                t.getFromDepotId(), t.getToDepotId(), t.getTransferredAt())).toList();
    }

    private static Long depotOf(Shipment s, Long centralId) {
        return s.getDepotId() == null ? centralId : s.getDepotId();
    }

    private Map<Long, BigDecimal> storedKg(Long centralId) {
        Map<Long, BigDecimal> kg = new HashMap<>();
        for (ShipmentRepository.DepotLoad l : shipments.storedPerDepot()) {
            kg.merge(l.getDepotId() == null ? centralId : l.getDepotId(), l.getStoredKg(), BigDecimal::add);
        }
        return kg;
    }
}
