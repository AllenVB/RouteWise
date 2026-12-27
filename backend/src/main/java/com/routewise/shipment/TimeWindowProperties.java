package com.routewise.shipment;

import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Teslimat saati aralıklarının kapasitesi ({@link TimeWindowCapacity}).
 *
 * @param slots           seçilebilir aralıklar, "SS:dd-SS:dd"; ekrandaki hazır seçeneklerle aynı olmalı
 * @param utilization     bir aralığın ne kadarı aralıklı teslimata ayrılır (0–1, varsayılan 0,8):
 *                        geri kalanı aralıksız kargolara, yola ve sapmalara kalır
 * @param defaultStopS    ölçüm yokken bir durağın süresi (yol + teslim), saniye (varsayılan 900)
 * @param lookbackDays    durak süresi bu kadar günlük kapanışlardan ölçülür (varsayılan 60)
 * @param minObservations bundan az ölçüm varsa varsayılan durak süresi kullanılır (varsayılan 10)
 */
@ConfigurationProperties(prefix = "routewise.time-window")
public record TimeWindowProperties(List<String> slots, Double utilization, Integer defaultStopS,
                                   Integer lookbackDays, Integer minObservations) {

    /** Ölçülen durak süresi bu sınırlar dışına taşmaz (kirli veri bir günü kilitlemesin). */
    static final int MIN_STOP_S = 120;
    static final int MAX_STOP_S = 3600;

    public record Slot(LocalTime start, LocalTime end) {}

    public TimeWindowProperties {
        slots = slots != null ? List.copyOf(slots) : List.of("09:00-12:00", "12:00-15:00", "15:00-18:00");
        utilization = utilization != null ? utilization : 0.8;
        defaultStopS = defaultStopS != null ? defaultStopS : 900;
        lookbackDays = lookbackDays != null ? lookbackDays : 60;
        minObservations = minObservations != null ? minObservations : 10;
        if (utilization <= 0 || utilization > 1 || defaultStopS < MIN_STOP_S || defaultStopS > MAX_STOP_S
                || lookbackDays < 1 || minObservations < 1) {
            throw new IllegalArgumentException("routewise.time-window: 0 < utilization <= 1, "
                    + MIN_STOP_S + " <= default-stop-s <= " + MAX_STOP_S + ", lookback-days >= 1, "
                    + "min-observations >= 1 olmalı");
        }
        parse(slots);
    }

    public List<Slot> slotList() {
        return parse(slots);
    }

    private static List<Slot> parse(List<String> raw) {
        return raw.stream().map(s -> {
            String[] p = s.trim().split("-");
            try {
                if (p.length != 2) {
                    throw new IllegalArgumentException(s);
                }
                Slot slot = new Slot(LocalTime.parse(p[0].trim()), LocalTime.parse(p[1].trim()));
                if (!slot.start().isBefore(slot.end())) {
                    throw new IllegalArgumentException(s);
                }
                return slot;
            } catch (DateTimeParseException | IllegalArgumentException e) {
                throw new IllegalArgumentException("routewise.time-window.slots: \"" + s
                        + "\" SS:dd-SS:dd biçiminde ve başı sonundan önce olmalı", e);
            }
        }).toList();
    }
}
