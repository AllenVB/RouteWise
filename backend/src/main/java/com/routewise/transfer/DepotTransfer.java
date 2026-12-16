package com.routewise.transfer;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One shipment moved from one depot to another. Schema owned by Liquibase. */
@Entity
@Table(name = "depot_transfers")
public class DepotTransfer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shipment_id", nullable = false, updatable = false)
    private Long shipmentId;

    @Column(name = "from_depot_id", nullable = false, updatable = false)
    private Long fromDepotId;

    @Column(name = "to_depot_id", nullable = false, updatable = false)
    private Long toDepotId;

    @Column(name = "transferred_by", updatable = false)
    private Long transferredBy;

    @Column(name = "transferred_at", nullable = false, updatable = false)
    private Instant transferredAt;

    protected DepotTransfer() {}

    public DepotTransfer(Long shipmentId, Long fromDepotId, Long toDepotId, Long transferredBy, Instant at) {
        this.shipmentId = shipmentId;
        this.fromDepotId = fromDepotId;
        this.toDepotId = toDepotId;
        this.transferredBy = transferredBy;
        this.transferredAt = at;
    }

    public Long getId() { return id; }
    public Long getShipmentId() { return shipmentId; }
    public Long getFromDepotId() { return fromDepotId; }
    public Long getToDepotId() { return toDepotId; }
    public Long getTransferredBy() { return transferredBy; }
    public Instant getTransferredAt() { return transferredAt; }
}
