package com.routewise.courier;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.routewise.notification.Notification;
import com.routewise.notification.NotificationService;
import com.routewise.optimization.RouteStop;
import com.routewise.recipient.Recipient;
import com.routewise.recipient.RecipientRepository;
import com.routewise.shipment.Shipment;

import org.springframework.stereotype.Component;

/**
 * "Kurye yaklaşıyor": bir durak kapanınca, sıradaki birkaç açık durağın alıcısı
 * haber alır — kapıda olsun, "adreste yok" teslimatı azalsın.
 *
 * <p>Tahmini saat planlanan ETA değildir: kuryenin o anki gecikmesi (kapanan durağın
 * planlanan bitişine göre) sıradaki duraklara da yansıtılır. Canlı konum yok
 * (architecture §4); kuryenin yeri son kapattığı duraktır. Her durağa bir kez gider;
 * yeniden rotalama sırayı değiştirse de aynı alıcı ikinci kez rahatsız edilmez.
 *
 * <p>Rotanın ilk durağının alıcısı bu bildirimi almaz (önünde kapanan durak yok);
 * sevk anındaki "bugün yola çıkıyor" bildirimi ona yeter.
 */
@Component
public class ApproachNotifier {

    private final NotificationService notifications;
    private final RecipientRepository recipients;
    private final CourierProperties props;

    public ApproachNotifier(NotificationService notifications, RecipientRepository recipients,
                            CourierProperties props) {
        this.notifications = notifications;
        this.recipients = recipients;
        this.props = props;
    }

    /**
     * @param closed  az önce kapanan durak (durumu güncellenmiş)
     * @param all     rotanın bütün durakları
     * @param byId    duraklardaki kargolar
     * @return bildirilen durak sayısı
     */
    public int afterClose(RouteStop closed, List<RouteStop> all, Map<Long, Shipment> byId, Instant now) {
        if (props.approachStopsAhead() == 0) {
            return 0;
        }
        List<RouteStop> upcoming = all.stream()
                .filter(RouteStop::isOpen)
                .sorted(Comparator.comparing(RouteStop::getSequenceNo))
                .limit(props.approachStopsAhead())
                .toList();
        List<RouteStop> toNotify = upcoming.stream().filter(s -> !s.isApproachNotified()).toList();
        if (toNotify.isEmpty()) {
            return 0;
        }
        Duration delay = delay(closed, byId.get(closed.getShipmentId()), now);
        Map<Long, Long> userOf = recipients.findAllById(toNotify.stream()
                        .map(s -> byId.get(s.getShipmentId()).getRecipientId()).distinct().toList()).stream()
                .collect(Collectors.toMap(Recipient::getId, Recipient::getUserId));
        int sent = 0;
        for (RouteStop stop : toNotify) {
            Shipment s = byId.get(stop.getShipmentId());
            Long userId = userOf.get(s.getRecipientId());
            stop.markApproachNotified(now);
            if (userId == null) {
                continue;   // alıcı profili yok; bildirecek kimse yok
            }
            Map<String, Object> payload = new HashMap<>();
            payload.put("orderNumber", s.getOrderNumber());
            payload.put("stopsAway", upcoming.indexOf(stop) + 1);
            Instant eta = estimate(stop, delay, now);
            payload.put("eta", eta == null ? null : eta.toString());
            notifications.notify(userId, s.getId(), Notification.Type.YAKLASIYOR, payload);
            sent++;
        }
        return sent;
    }

    /** Kapanan durağın planlanan bitişine (ETA + planlanan teslim) göre gecikme; plan yoksa sıfır. */
    static Duration delay(RouteStop closed, Shipment shipment, Instant now) {
        if (closed.getEta() == null) {
            return Duration.ZERO;
        }
        int serviceS = closed.getPlannedServiceS() != null ? closed.getPlannedServiceS()
                : shipment == null ? 0 : shipment.getServiceTimeMin() * 60;
        return Duration.between(closed.getEta().plusSeconds(serviceS), now);
    }

    /** Planlanan varış + bugünkü gecikme; geçmişte bir saat söylenmez. */
    static Instant estimate(RouteStop stop, Duration delay, Instant now) {
        if (stop.getEta() == null) {
            return null;
        }
        Instant shifted = stop.getEta().plus(delay);
        return shifted.isBefore(now) ? now : shifted;
    }
}
