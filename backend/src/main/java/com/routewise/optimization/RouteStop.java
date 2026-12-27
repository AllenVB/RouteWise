package com.routewise.optimization;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A stop in visiting order; sequence starts at 1, the depot is not a row. */
@Entity
@Table(name = "route_stops")
public class RouteStop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "route_id", nullable = false)
    private Long routeId;

    @Column(name = "shipment_id", nullable = false)
    private Long shipmentId;

    @Column(name = "sequence_no", nullable = false)
    private Integer sequenceNo;

    /** Graph node at run time — the run stays reproducible if the address moves later. */
    @Column(name = "node_id")
    private Long nodeId;

    @Column(name = "distance_from_prev_m")
    private BigDecimal distanceFromPrevM;

    @Column(name = "duration_from_prev_s")
    private Integer durationFromPrevS;

    @Column
    private Instant eta;

    @Column(nullable = false)
    private String status = "BEKLEMEDE";

    @Column(name = "actual_arrival")
    private Instant actualArrival;

    @Column(name = "failure_reason")
    private String failureReason;

    /** Gözlenen teslim süresi (saniye); ölçülemediyse null. Bkz. {@code ServiceTimeLearner}. */
    @Column(name = "observed_service_s")
    private Integer observedServiceS;

    /** Önceki noktadan bu durağa serbest akış (trafiksiz) yol süresi; trafik öğrenmesinin girdisi. */
    @Column(name = "free_flow_from_prev_s")
    private Integer freeFlowFromPrevS;

    /** Önceki kapanıştan bu kapanışa ölçülen süre (yol + teslim), yalnızca planlanan sırada. */
    @Column(name = "observed_gap_s")
    private Integer observedGapS;

    /** Kapanış anında kuryenin konumu (isteğe bağlı) ve adrese uzaklığı, metre. */
    @Column(name = "closed_lat")
    private Double closedLat;

    @Column(name = "closed_lon")
    private Double closedLon;

    @Column(name = "closed_accuracy_m")
    private Integer closedAccuracyM;

    @Column(name = "closed_distance_m")
    private Integer closedDistanceM;

    /** Alıcıya "kurye yaklaşıyor" bildirimi gittiyse ne zaman; durak başına bir kez. */
    @Column(name = "approach_notified_at")
    private Instant approachNotifiedAt;

    /** Teslim süresi planda ne sayıldı (öğrenilmiş ya da kargonun kendi tahmini). */
    @Column(name = "planned_service_s")
    private Integer plannedServiceS;

    public static final String PENDING = "BEKLEMEDE";
    public static final String DELIVERED = "TESLIM_EDILDI";
    public static final String FAILED = "ULASILAMADI";
    /** Rotadan çıkarıldı: alıcı erteledi ya da kalan güne sığmadı. Ziyaret edilmez. */
    public static final String POSTPONED = "ERTELENDI";

    protected RouteStop() {}

    public RouteStop(Long routeId, Long shipmentId, Integer sequenceNo, Long nodeId,
                     BigDecimal distanceFromPrevM, Integer durationFromPrevS) {
        this(routeId, shipmentId, sequenceNo, nodeId, distanceFromPrevM, durationFromPrevS, null);
    }

    /** @param eta planned arrival: plan day + depot opening time + travel and earlier service */
    public RouteStop(Long routeId, Long shipmentId, Integer sequenceNo, Long nodeId,
                     BigDecimal distanceFromPrevM, Integer durationFromPrevS, Instant eta) {
        this.routeId = routeId;
        this.shipmentId = shipmentId;
        this.sequenceNo = sequenceNo;
        this.nodeId = nodeId;
        this.distanceFromPrevM = distanceFromPrevM;
        this.durationFromPrevS = durationFromPrevS;
        this.eta = eta;
    }

    public boolean isOpen() {
        return PENDING.equals(status);
    }

    /** Kurye uğradı (teslim etti ya da ulaşamadı) — yeniden rotalamada sabit kalır. */
    public boolean isVisited() {
        return DELIVERED.equals(status) || FAILED.equals(status);
    }

    public boolean isPostponed() {
        return POSTPONED.equals(status);
    }

    public void postpone() {
        this.status = POSTPONED;
        this.eta = null;
    }

    /** Yeniden rotalama: açık durağın yeni yeri, önceki duraktan bacak ve yeni ETA. */
    public void reschedule(int sequenceNo, BigDecimal distanceFromPrevM, Integer durationFromPrevS, Instant eta) {
        this.sequenceNo = sequenceNo;
        this.distanceFromPrevM = distanceFromPrevM;
        this.durationFromPrevS = durationFromPrevS;
        this.eta = eta;
    }

    /** Adres onaylı olarak taşındı: kurye artık yeni noktaya gidecek. */
    public void moveTo(Long nodeId) {
        this.nodeId = nodeId;
    }

    /** Yalnızca sıra numarası: ziyaret edilmiş ve ertelenmiş duraklar listede yer değiştirir. */
    public void renumber(int sequenceNo) {
        this.sequenceNo = sequenceNo;
    }

    public void deliver(Instant at) {
        this.status = DELIVERED;
        this.actualArrival = at;
    }

    /**
     * Kapanıştaki konum. Adrese uzaklık çağıranın hesabıdır (adres konumu bu entity'de yok).
     *
     * @param distanceM null: adresin konumu bilinmiyor
     */
    public void recordCloseLocation(double lat, double lon, Integer accuracyM, Integer distanceM) {
        this.closedLat = lat;
        this.closedLon = lon;
        this.closedAccuracyM = accuracyM;
        this.closedDistanceM = distanceM;
    }

    public boolean isApproachNotified() {
        return approachNotifiedAt != null;
    }

    public void markApproachNotified(Instant at) {
        this.approachNotifiedAt = at;
    }

    public void planService(Integer seconds) {
        this.plannedServiceS = seconds;
    }

    /** Planın bu bacak için kullandığı trafiksiz süre (trafik çarpanı öncesi). */
    public void recordFreeFlow(Integer seconds) {
        this.freeFlowFromPrevS = seconds;
    }

    public void observeGap(int seconds) {
        this.observedGapS = seconds;
    }

    public void observeService(int seconds) {
        this.observedServiceS = seconds;
    }

    public void fail(Instant at, String reason) {
        this.status = FAILED;
        this.actualArrival = at;
        this.failureReason = reason;
    }

    public Long getId() { return id; }
    public Long getRouteId() { return routeId; }
    public Long getShipmentId() { return shipmentId; }
    public Integer getSequenceNo() { return sequenceNo; }
    public Long getNodeId() { return nodeId; }
    public BigDecimal getDistanceFromPrevM() { return distanceFromPrevM; }
    public Integer getDurationFromPrevS() { return durationFromPrevS; }
    public Instant getEta() { return eta; }
    public String getStatus() { return status; }
    public Instant getActualArrival() { return actualArrival; }
    public String getFailureReason() { return failureReason; }
    public Integer getObservedServiceS() { return observedServiceS; }
    public Integer getPlannedServiceS() { return plannedServiceS; }
    public Integer getFreeFlowFromPrevS() { return freeFlowFromPrevS; }
    public Integer getObservedGapS() { return observedGapS; }
    public Double getClosedLat() { return closedLat; }
    public Double getClosedLon() { return closedLon; }
    public Integer getClosedAccuracyM() { return closedAccuracyM; }
    public Integer getClosedDistanceM() { return closedDistanceM; }
    public Instant getApproachNotifiedAt() { return approachNotifiedAt; }
}
