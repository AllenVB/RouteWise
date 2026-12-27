--liquibase formatted sql

--changeset routewise:045-traffic-learning
--comment Saate göre trafik öğrenmesi: bacağın serbest akış süresi ve iki kapanış arası ölçülen süre
-- Plan bacağı artık trafik çarpanlı olabilir; öğrenme serbest akış süresine dayanır, planın
-- kendi çıktısına değil — böylece öğrenilen çarpan kendini beslemez.
ALTER TABLE route_stops ADD COLUMN free_flow_from_prev_s INTEGER;
ALTER TABLE route_stops ADD COLUMN observed_gap_s INTEGER;
ALTER TABLE route_stops ADD CONSTRAINT ck_stops_traffic_nonneg
    CHECK ((free_flow_from_prev_s IS NULL OR free_flow_from_prev_s >= 0)
       AND (observed_gap_s IS NULL OR observed_gap_s >= 0));
-- 045'ten önce her bacak serbest akıştı; ölçülen teslim süresi = aralık - bacak idi.
UPDATE route_stops SET free_flow_from_prev_s = duration_from_prev_s WHERE duration_from_prev_s IS NOT NULL;
UPDATE route_stops SET observed_gap_s = observed_service_s + duration_from_prev_s
    WHERE observed_service_s IS NOT NULL AND duration_from_prev_s IS NOT NULL;
CREATE INDEX ix_stops_traffic_obs ON route_stops (actual_arrival) WHERE observed_gap_s IS NOT NULL;
--rollback DROP INDEX ix_stops_traffic_obs; ALTER TABLE route_stops DROP CONSTRAINT ck_stops_traffic_nonneg; ALTER TABLE route_stops DROP COLUMN observed_gap_s; ALTER TABLE route_stops DROP COLUMN free_flow_from_prev_s;
