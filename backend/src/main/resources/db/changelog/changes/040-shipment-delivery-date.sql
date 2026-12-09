--liquibase formatted sql

-- Sade sipariş akışı: her sipariş bir teslim gününe girilir; rota o günün
-- siparişlerinden kurulur. Boş (NULL) teslim günü eski akışın kargolarıdır ve
-- her günün planına girer — eski kargo ekranı ve testleri değişmeden çalışsın.
-- Var olan kargolara oluşturuldukları gün (İstanbul) yazılır: eski kayıtlar
-- her güne taşmasın, yalnızca kendi günlerinde görünsün.

--changeset routewise:040-shipment-delivery-date
--comment Kargo teslim günü
ALTER TABLE shipments ADD COLUMN delivery_date DATE;
UPDATE shipments SET delivery_date = (created_at AT TIME ZONE 'Europe/Istanbul')::date;
CREATE INDEX ix_shipments_delivery_date ON shipments (delivery_date);
--rollback DROP INDEX ix_shipments_delivery_date; ALTER TABLE shipments DROP COLUMN delivery_date;
