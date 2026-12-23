package com.routewise.depot;

import java.math.BigDecimal;

import java.time.LocalTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.locationtech.jts.geom.Point;

/** Distribution centre. Schema owned by Liquibase; seeded. Shipments wait here until delivered. */
@Entity
@Table(name = "depots")
public class Depot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(name = "address_text")
    private String addressText;

    @Column(columnDefinition = "geometry(Point,4326)", nullable = false)
    private Point location;

    /** Every route starts and ends here, so it must be a node of the road graph. */
    @Column(name = "snapped_node_id")
    private Long snappedNodeId;

    @Column(name = "opening_time", nullable = false)
    private LocalTime openingTime;

    @Column(name = "closing_time", nullable = false)
    private LocalTime closingTime;

    @Column(name = "max_route_duration_min", nullable = false)
    private Integer maxRouteDurationMin;

    /** How much waiting cargo the depot can hold; a full depot gets no new orders. */
    @Column(name = "capacity_kg", nullable = false)
    private BigDecimal capacityKg;

    /** Adil iş yükü: bir kuryenin en fazla durak sayısı; null = sınır yok. */
    @Column(name = "max_stops_per_route")
    private Short maxStopsPerRoute;

    /** İş Kanunu md. 68 ara dinlenmesi rotalara eklensin mi. */
    @Column(name = "break_enabled", nullable = false)
    private boolean breakEnabled = true;

    protected Depot() {}

    /** Visible for tests; production depots come from the seed. */
    Depot(Long id, String name, Point location, Long snappedNodeId) {
        this.id = id;
        this.name = name;
        this.location = location;
        this.snappedNodeId = snappedNodeId;
        this.openingTime = LocalTime.of(8, 0);
        this.closingTime = LocalTime.of(18, 0);
        this.maxRouteDurationMin = 540;
        this.capacityKg = new BigDecimal("5000");
    }

    /** Visible for tests. */
    Depot(Long id, String name, Point location, Long snappedNodeId, BigDecimal capacityKg) {
        this(id, name, location, snappedNodeId);
        this.capacityKg = capacityKg;
    }

    void snapTo(long nodeId) {
        this.snappedNodeId = nodeId;
    }

    /** Firma ayarı: durak sınırı (null kaldırır) ve mola. */
    void setWorkload(Short maxStopsPerRoute, boolean breakEnabled) {
        if (maxStopsPerRoute != null && maxStopsPerRoute < 1) {
            throw new IllegalArgumentException("Durak sınırı en az 1 olmalı.");
        }
        this.maxStopsPerRoute = maxStopsPerRoute;
        this.breakEnabled = breakEnabled;
    }

    /**
     * Ara dinlenme süresi, İş Kanunu md. 68'e göre çalışma gününün uzunluğundan:
     * 4 saat veya daha kısa 15 dk, 4 – 7,5 saat 30 dk, 7,5 saatten uzun 1 saat.
     * Mola kapalıysa 0.
     */
    public int breakMinutes() {
        if (!breakEnabled) {
            return 0;
        }
        int day = maxRouteDurationMin;
        return day <= 240 ? 15 : day <= 450 ? 30 : 60;
    }

    /**
     * Molanın zamanı, rotanın çıkışından saniye: kanun ara dinlenmeyi "çalışma süresinin
     * ortalama bir zamanında" ister. Mola kapalıysa null.
     */
    public Double breakAtS() {
        return breakMinutes() == 0 ? null : maxRouteDurationMin * 60 / 2.0;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getAddressText() { return addressText; }
    public Point getLocation() { return location; }
    public Long getSnappedNodeId() { return snappedNodeId; }
    public LocalTime getOpeningTime() { return openingTime; }
    public LocalTime getClosingTime() { return closingTime; }
    public Integer getMaxRouteDurationMin() { return maxRouteDurationMin; }
    public BigDecimal getCapacityKg() { return capacityKg; }
    public Short getMaxStopsPerRoute() { return maxStopsPerRoute; }
    public boolean isBreakEnabled() { return breakEnabled; }
}
