--liquibase formatted sql

-- Çoklu dağıtım merkezi: her deponun bir depolama kapasitesi (kg) olur ve her
-- kargo bir depoda bekler. Kargo, sipariş girilirken fiyat/performans olarak en
-- uygun ve yeri olan depoya yönlendirilir; o deponun araçlarıyla dağıtılır.
-- Boş (NULL) depo eski kayıtlardır ve ilk depoya (merkez) sayılır.

--changeset routewise:041-multi-depot
--comment Depo kapasitesi ve kargonun deposu
ALTER TABLE depots ADD COLUMN capacity_kg NUMERIC(10,2) NOT NULL DEFAULT 5000;
ALTER TABLE depots ADD CONSTRAINT ck_depots_capacity CHECK (capacity_kg > 0);
ALTER TABLE shipments ADD COLUMN depot_id BIGINT;
ALTER TABLE shipments ADD CONSTRAINT fk_shipments_depot
    FOREIGN KEY (depot_id) REFERENCES depots (id) ON DELETE RESTRICT;
CREATE INDEX ix_shipments_depot ON shipments (depot_id);
--rollback DROP INDEX ix_shipments_depot; ALTER TABLE shipments DROP COLUMN depot_id; ALTER TABLE depots DROP COLUMN capacity_kg;
