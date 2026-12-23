package com.routewise.optimization;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One vehicle's route within a run. Totals include the return leg to the depot. */
@Entity
@Table(name = "routes")
public class PlannedRoute {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private Long runId;

    @Column(name = "vehicle_id", nullable = false)
    private Long vehicleId;

    @Column(name = "courier_id")
    private Long courierId;

    @Column(name = "total_distance_m")
    private BigDecimal totalDistanceM;

    @Column(name = "total_duration_s")
    private Integer totalDurationS;

    @Column(name = "total_load_kg")
    private BigDecimal totalLoadKg;

    @Column(name = "total_fuel_l")
    private BigDecimal totalFuelL;

    @Column(name = "total_cost_try")
    private BigDecimal totalCostTry;

    @Column(nullable = false)
    private String status = "PLANLANDI";

    /** Molanın verildiği durağın sıra numarası; mola yoksa null. */
    @Column(name = "break_after_seq")
    private Short breakAfterSeq;

    @Column(name = "break_duration_s")
    private Integer breakDurationS;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected PlannedRoute() {}

    public PlannedRoute(Long runId, Long vehicleId, BigDecimal totalDistanceM,
                        Integer totalDurationS, BigDecimal totalLoadKg) {
        this(runId, vehicleId, totalDistanceM, totalDurationS, totalLoadKg, null, null);
    }

    public PlannedRoute(Long runId, Long vehicleId, BigDecimal totalDistanceM,
                        Integer totalDurationS, BigDecimal totalLoadKg,
                        BigDecimal totalFuelL, BigDecimal totalCostTry) {
        this.runId = runId;
        this.vehicleId = vehicleId;
        this.totalDistanceM = totalDistanceM;
        this.totalDurationS = totalDurationS;
        this.totalLoadKg = totalLoadKg;
        this.totalFuelL = totalFuelL;
        this.totalCostTry = totalCostTry;
    }

    /** İlk durak kapandığında: rota yola çıkmış sayılır. */
    public boolean startIfPlanned(Instant at) {
        if (!"PLANLANDI".equals(status)) {
            return false;
        }
        this.status = "YOLDA";
        this.startedAt = at;
        return true;
    }

    public void complete(Instant at) {
        this.status = "TAMAMLANDI";
        this.completedAt = at;
    }

    public void assignCourier(Long courierId) {
        this.courierId = courierId;
    }

    /** Mola planı: optimize ve yeniden rotalama sonrası. {@code afterSeq} null = mola yok. */
    public void scheduleBreak(Integer afterSeq, Integer durationS) {
        this.breakAfterSeq = afterSeq == null ? null : afterSeq.shortValue();
        this.breakDurationS = afterSeq == null ? null : durationS;
    }

    public Integer getBreakAfterSeq() { return breakAfterSeq == null ? null : breakAfterSeq.intValue(); }
    public Integer getBreakDurationS() { return breakDurationS; }
    public Long getId() { return id; }
    public Long getRunId() { return runId; }
    public Long getVehicleId() { return vehicleId; }
    public Long getCourierId() { return courierId; }
    public BigDecimal getTotalDistanceM() { return totalDistanceM; }
    public Integer getTotalDurationS() { return totalDurationS; }
    public BigDecimal getTotalLoadKg() { return totalLoadKg; }
    public BigDecimal getTotalFuelL() { return totalFuelL; }
    public BigDecimal getTotalCostTry() { return totalCostTry; }
    public String getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
