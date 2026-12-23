package com.routewise.shipment;

import java.math.BigDecimal;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShipmentRepository
        extends JpaRepository<Shipment, Long>, JpaSpecificationExecutor<Shipment> {

    Optional<Shipment> findByOrderNumber(String orderNumber);

    boolean existsByAddressId(Long addressId);

    boolean existsByAddressIdAndStatus(Long addressId, ShipmentStatus status);

    List<Shipment> findByRecipientIdOrderByCreatedAtDesc(Long recipientId);

    /**
     * Whether the shipment appears in any stored optimization run.
     *
     * <p>Native on purpose: the shipment package does not depend on the
     * optimization package, which already depends on it.
     */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM route_stops WHERE shipment_id = :id)", nativeQuery = true)
    boolean appearsInAnyRun(@Param("id") Long id);

    /**
     * Shipments a plan for {@code date} may route: waiting ones entered for that day
     * (or with no day: the older entry flow), plus those postponed to that day or earlier.
     *
     * <p>Ordered by creation: this order <b>is</b> the naive baseline's visiting
     * order, so it must be stable and meaningful, not whatever the database returns.
     * Address verification is checked by the caller, which reports exclusions.
     */
    @Query("""
            SELECT s FROM Shipment s
            WHERE (s.status = com.routewise.shipment.ShipmentStatus.BEKLEMEDE
                   AND (s.deliveryDate IS NULL OR s.deliveryDate = :date))
               OR (s.status = com.routewise.shipment.ShipmentStatus.ERTELENDI
                   AND s.postponedTo <= :date)
            ORDER BY s.createdAt ASC, s.id ASC
            """)
    List<Shipment> findPlannableOn(@Param("date") LocalDate date);

    /**
     * {@link #findPlannableOn} for one depot. Shipments without a depot (older records)
     * belong to the central depot, so they are included when {@code central} is true.
     */
    @Query("""
            SELECT s FROM Shipment s
            WHERE ((s.status = com.routewise.shipment.ShipmentStatus.BEKLEMEDE
                    AND (s.deliveryDate IS NULL OR s.deliveryDate = :date))
                OR (s.status = com.routewise.shipment.ShipmentStatus.ERTELENDI
                    AND s.postponedTo <= :date))
              AND (s.depotId = :depotId OR (:central = TRUE AND s.depotId IS NULL))
            ORDER BY s.createdAt ASC, s.id ASC
            """)
    List<Shipment> findPlannableOnAt(@Param("date") LocalDate date, @Param("depotId") Long depotId,
                                     @Param("central") boolean central);

    /** Cargo waiting in a depot (not yet on a vehicle): per depot id, kg and count; null = central. */
    @Query(value = """
            SELECT depot_id AS depotId, COALESCE(SUM(weight_kg), 0) AS storedKg, COUNT(*) AS storedCount
            FROM shipments WHERE status IN ('BEKLEMEDE', 'ERTELENDI')
            GROUP BY depot_id
            """, nativeQuery = true)
    List<DepotLoad> storedPerDepot();

    interface DepotLoad {
        Long getDepotId();
        BigDecimal getStoredKg();
        long getStoredCount();
    }
}
