package com.routewise.shipment;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.optimization.RouteStopRepository;
import com.routewise.shipment.TimeWindowProperties.Slot;
import com.routewise.vehicle.VehicleRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * How many deliveries a time slot of one depot's day can promise.
 *
 * <p>A window is a soft wish, but promising it to everyone makes it worthless: forty
 * people in 09–12 with two couriers means most are missed. So each slot has a capacity
 * <pre>capacity = ⌊ vehicles × slot length × utilization / time per stop ⌋</pre>
 * where time per stop (drive + door) is the depot's measured median close-to-close gap,
 * or a configured default until enough closes exist. The slot is cut to the depot's
 * delivery hours. Utilization keeps room for shipments without a window and for the road.
 *
 * <p>A shipment's window books the slot that holds its middle, so a custom window counts
 * exactly once. Shipments without a delivery date are not bound to a day and book nothing.
 * The recipient cannot pick a full slot; the company may (it sees the slot as full).
 */
@Component
public class TimeWindowCapacity {

    private final ShipmentRepository shipments;
    private final VehicleRepository vehicles;
    private final RouteStopRepository stops;
    private final DepotService depots;
    private final TimeWindowProperties props;
    private final Clock clock;

    public TimeWindowCapacity(ShipmentRepository shipments, VehicleRepository vehicles, RouteStopRepository stops,
                              DepotService depots, TimeWindowProperties props, Clock clock) {
        this.shipments = shipments;
        this.vehicles = vehicles;
        this.stops = stops;
        this.depots = depots;
        this.props = props;
        this.clock = clock;
    }

    /** @param capacity null when the day is not known (no delivery date): no limit applies */
    public record SlotAvailability(LocalTime start, LocalTime end, Integer capacity, int booked, boolean full) {}

    /**
     * @param stopSeconds time per stop the capacity was computed with
     * @param measured    whether {@code stopSeconds} comes from this depot's closes
     */
    public record Availability(Long depotId, LocalDate date, int vehicles, int stopSeconds, boolean measured,
                               List<SlotAvailability> slots) {}

    /** The slots of the depot's day as {@code shipment} would see them (its own booking left out). */
    @Transactional(readOnly = true)
    public Availability forShipment(Shipment shipment) {
        Depot depot = depots.byIdOrPrimary(shipment.getDepotId());
        LocalDate day = dayOf(shipment, LocalDate.now(clock));
        return availability(depot, day, shipment.getId() == null ? -1 : shipment.getId());
    }

    @Transactional(readOnly = true)
    public Availability forDepot(Long depotId, LocalDate date) {
        return availability(depots.byIdOrPrimary(depotId), date, -1);
    }

    /**
     * The slot {@code [start, end]} books, if any is full for this shipment.
     *
     * @return the full slot, or null when the window fits (or books no slot, or has no day)
     */
    @Transactional(readOnly = true)
    public SlotAvailability fullSlotFor(Shipment shipment, LocalTime start, LocalTime end) {
        if (start == null || dayOf(shipment, LocalDate.now(clock)) == null) {
            return null;
        }
        Depot depot = depots.byIdOrPrimary(shipment.getDepotId());
        List<Slot> slots = clip(props.slotList(), depot.getOpeningTime(), depot.getClosingTime());
        // Zaten bu aralıktaysa (ör. firma doldurduktan sonra alıcı aynı seçimi yeniden kaydeder) engel yok.
        Slot current = slotOf(shipment.getTimeWindowStart(), shipment.getTimeWindowEnd(), slots);
        Slot wanted = slotOf(start, end, slots);
        if (wanted == null || wanted.equals(current)) {
            return null;
        }
        return forShipment(shipment).slots().stream()
                .filter(a -> a.start().equals(wanted.start()) && a.end().equals(wanted.end()))
                .filter(SlotAvailability::full)
                .findFirst().orElse(null);
    }

    private Availability availability(Depot depot, LocalDate day, long excludeId) {
        int fleet = vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(depot.getId()).size();
        Pace pace = pace(depot);
        List<Slot> slots = clip(props.slotList(), depot.getOpeningTime(), depot.getClosingTime());
        int[] booked = new int[slots.size()];
        if (day != null) {
            boolean central = depot.getId().equals(depots.primaryId());
            boolean today = day.equals(LocalDate.now(clock));
            for (Shipment s : shipments.findWindowedOn(day, today, depot.getId(), central, excludeId)) {
                int i = indexOf(slotOf(s.getTimeWindowStart(), s.getTimeWindowEnd(), slots), slots);
                if (i >= 0) {
                    booked[i]++;
                }
            }
        }
        List<SlotAvailability> out = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            Integer cap = day == null ? null
                    : capacity(fleet, Duration.between(s.start(), s.end()).toSeconds(), props.utilization(),
                    pace.seconds());
            out.add(new SlotAvailability(s.start(), s.end(), cap, booked[i], cap != null && booked[i] >= cap));
        }
        return new Availability(depot.getId(), day, fleet, pace.seconds(), pace.measured(), out);
    }

    record Pace(int seconds, boolean measured) {}

    private Pace pace(Depot depot) {
        List<Object[]> rows = stops.stopPaceOf(depot.getId(),
                clock.instant().minus(Duration.ofDays(props.lookbackDays())));
        Object[] r = rows.isEmpty() ? null : rows.get(0);
        if (r == null || r[0] == null || ((Number) r[1]).intValue() < props.minObservations()) {
            return new Pace(props.defaultStopS(), false);
        }
        int median = (int) Math.round(((Number) r[0]).doubleValue());
        return new Pace(Math.clamp(median, TimeWindowProperties.MIN_STOP_S, TimeWindowProperties.MAX_STOP_S), true);
    }

    static int capacity(int vehicles, long slotSeconds, double utilization, int stopSeconds) {
        return (int) Math.floor(vehicles * slotSeconds * utilization / stopSeconds);
    }

    /** Slots cut to the depot's hours; a slot entirely outside them is dropped. */
    static List<Slot> clip(List<Slot> slots, LocalTime open, LocalTime close) {
        List<Slot> out = new ArrayList<>();
        for (Slot s : slots) {
            LocalTime a = s.start().isBefore(open) ? open : s.start();
            LocalTime b = s.end().isAfter(close) ? close : s.end();
            if (a.isBefore(b)) {
                out.add(new Slot(a, b));
            }
        }
        return out;
    }

    /** The slot holding the window's middle; null without a window or outside every slot. */
    static Slot slotOf(LocalTime start, LocalTime end, List<Slot> slots) {
        if (start == null || end == null) {
            return null;
        }
        LocalTime mid = start.plusSeconds(Duration.between(start, end).toSeconds() / 2);
        return slots.stream()
                .filter(s -> !mid.isBefore(s.start()) && mid.isBefore(s.end()))
                .findFirst().orElse(null);
    }

    private static int indexOf(Slot slot, List<Slot> slots) {
        return slot == null ? -1 : slots.indexOf(slot);
    }

    /**
     * The day the shipment is due. A postponed one is plannable on its new day and every
     * day after it (until planned), so once that day has passed it is due today.
     */
    static LocalDate dayOf(Shipment s, LocalDate today) {
        if (s.getStatus() == ShipmentStatus.ERTELENDI && s.getPostponedTo() != null) {
            return s.getPostponedTo().isBefore(today) ? today : s.getPostponedTo();
        }
        return s.getDeliveryDate();
    }
}
