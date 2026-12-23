--liquibase formatted sql

-- Depolar arası transfer geçmişi: bir kargonun deposu değiştiğinde kim, ne zaman,
-- nereden nereye aktardı. Kargonun güncel deposu shipments.depot_id'dedir.

--changeset routewise:042-depot-transfers
--comment Depolar arası transfer kaydı
CREATE TABLE depot_transfers (
    id              BIGSERIAL PRIMARY KEY,
    shipment_id     BIGINT NOT NULL,
    from_depot_id   BIGINT NOT NULL,
    to_depot_id     BIGINT NOT NULL,
    transferred_by  BIGINT,
    transferred_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_transfers_shipment FOREIGN KEY (shipment_id) REFERENCES shipments (id) ON DELETE CASCADE,
    CONSTRAINT fk_transfers_from FOREIGN KEY (from_depot_id) REFERENCES depots (id) ON DELETE RESTRICT,
    CONSTRAINT fk_transfers_to FOREIGN KEY (to_depot_id) REFERENCES depots (id) ON DELETE RESTRICT,
    CONSTRAINT fk_transfers_user FOREIGN KEY (transferred_by) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT ck_transfers_depots CHECK (from_depot_id <> to_depot_id)
);
CREATE INDEX ix_transfers_at ON depot_transfers (transferred_at DESC);
--rollback DROP TABLE depot_transfers;
