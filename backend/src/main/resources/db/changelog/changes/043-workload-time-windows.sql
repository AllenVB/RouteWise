--liquibase formatted sql

-- Kurye iş yükü, esnek zaman aralığı ve plan–gerçek karşılaştırması.

--changeset routewise:043-depot-workload
--comment Adil iş yükü: kurye başına durak sınırı ve mola (İş Kanunu md. 68)
-- Sınır boşsa yoktur. Mola açıkken süresi çalışma gününün uzunluğundan çıkar
-- (≤ 4 sa 15 dk, ≤ 7,5 sa 30 dk, üstü 1 sa) ve günün ortasında verilir.
ALTER TABLE depots ADD COLUMN max_stops_per_route SMALLINT;
ALTER TABLE depots ADD CONSTRAINT ck_depots_max_stops
    CHECK (max_stops_per_route IS NULL OR max_stops_per_route > 0);
ALTER TABLE depots ADD COLUMN break_enabled BOOLEAN NOT NULL DEFAULT TRUE;
--rollback ALTER TABLE depots DROP COLUMN break_enabled; ALTER TABLE depots DROP CONSTRAINT ck_depots_max_stops; ALTER TABLE depots DROP COLUMN max_stops_per_route;

--changeset routewise:043-cost-workload
--comment Zaman aralığı ve adil iş yükü ceza katsayıları (TL/saat; para değildir)
ALTER TABLE cost_parameters ADD COLUMN time_window_penalty NUMERIC(8,2) NOT NULL DEFAULT 0;
ALTER TABLE cost_parameters ADD COLUMN fairness_penalty    NUMERIC(8,2) NOT NULL DEFAULT 0;
ALTER TABLE cost_parameters ADD CONSTRAINT ck_cost_workload_nonneg
    CHECK (time_window_penalty >= 0 AND fairness_penalty >= 0);
--rollback ALTER TABLE cost_parameters DROP CONSTRAINT ck_cost_workload_nonneg; ALTER TABLE cost_parameters DROP COLUMN fairness_penalty; ALTER TABLE cost_parameters DROP COLUMN time_window_penalty;

--changeset routewise:043-cost-workload-seed context:!test
--comment Seed katsayıları
-- Zaman aralığı 120 TL/sa = dakikası 2 TL: sürücünün dakikası 2,5 TL olduğundan
-- aralığı tutturmak için ancak kayda değer bir sapma (~1 dk geç kalmaya ~1 dk yol)
-- göze alınır; müşteri sözü maliyeti ezmez. Adil iş yükü 50 TL/sa: iki kurye
-- arasındaki 1 saatlik fark, 20 dk sürücü süresi kadar cezalandırılır.
UPDATE cost_parameters SET time_window_penalty = 120.00, fairness_penalty = 50.00
WHERE effective_from = DATE '2026-01-01' AND time_window_penalty = 0 AND fairness_penalty = 0;
--rollback UPDATE cost_parameters SET time_window_penalty = 0, fairness_penalty = 0 WHERE effective_from = DATE '2026-01-01';

--changeset routewise:043-shipment-time-window
--comment Esnek teslimat saati aralığı (depo saat diliminde); ikisi birlikte dolu ya da boş
ALTER TABLE shipments ADD COLUMN time_window_start TIME;
ALTER TABLE shipments ADD COLUMN time_window_end   TIME;
ALTER TABLE shipments ADD CONSTRAINT ck_shipments_time_window CHECK (
    (time_window_start IS NULL AND time_window_end IS NULL)
    OR (time_window_start IS NOT NULL AND time_window_end IS NOT NULL AND time_window_start < time_window_end));
--rollback ALTER TABLE shipments DROP CONSTRAINT ck_shipments_time_window; ALTER TABLE shipments DROP COLUMN time_window_end; ALTER TABLE shipments DROP COLUMN time_window_start;

--changeset routewise:043-route-break
--comment Rotada molanın verildiği durak ve süresi
ALTER TABLE routes ADD COLUMN break_after_seq  SMALLINT;
ALTER TABLE routes ADD COLUMN break_duration_s INTEGER;
--rollback ALTER TABLE routes DROP COLUMN break_duration_s; ALTER TABLE routes DROP COLUMN break_after_seq;

--changeset routewise:043-observed-service
--comment Gözlenen teslim süresi: iki ardışık durak kapanışı arası, planlanan yol süresi düşülerek
-- Yalnızca kurye bir önceki durağı planlanan sırayla kapattıysa ölçülür; aksi hâlde
-- aradaki yolun süresi bilinmez. Adres bazında öğrenilen teslim süresinin kaynağıdır.
-- Planlanan teslim süresi de saklanır: kuryenin dokunuşu teslimin bitişidir, ETA ise
-- varıştır; plan–gerçek karşılaştırması ETA + planlanan teslim süresine göre yapılır.
ALTER TABLE route_stops ADD COLUMN observed_service_s INTEGER;
ALTER TABLE route_stops ADD COLUMN planned_service_s  INTEGER;
ALTER TABLE route_stops ADD CONSTRAINT ck_stops_service_nonneg
    CHECK ((observed_service_s IS NULL OR observed_service_s >= 0) AND (planned_service_s IS NULL OR planned_service_s >= 0));
CREATE INDEX ix_route_stops_observed ON route_stops (shipment_id) WHERE observed_service_s IS NOT NULL;
--rollback DROP INDEX ix_route_stops_observed; ALTER TABLE route_stops DROP CONSTRAINT ck_stops_service_nonneg; ALTER TABLE route_stops DROP COLUMN planned_service_s; ALTER TABLE route_stops DROP COLUMN observed_service_s;
