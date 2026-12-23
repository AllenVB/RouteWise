--liquibase formatted sql

--changeset routewise:044-stop-close-location
--comment Durak kapanırken kuryenin konumu (tek seferlik, canlı izleme değil) ve adrese uzaklığı
-- "Adreste yok" anlaşmazlığında kanıt; adresten uzakta kapatılan durak firmaya işaretlenir.
-- Konum isteğe bağlıdır: kurye izin vermezse ya da cihaz konum veremezse durak yine kapanır.
ALTER TABLE route_stops ADD COLUMN closed_lat        DOUBLE PRECISION;
ALTER TABLE route_stops ADD COLUMN closed_lon        DOUBLE PRECISION;
ALTER TABLE route_stops ADD COLUMN closed_accuracy_m INTEGER;
ALTER TABLE route_stops ADD COLUMN closed_distance_m INTEGER;
ALTER TABLE route_stops ADD CONSTRAINT ck_stops_closed_location
    CHECK ((closed_lat IS NULL) = (closed_lon IS NULL)
       AND (closed_lat IS NULL OR closed_lat BETWEEN -90 AND 90)
       AND (closed_lon IS NULL OR closed_lon BETWEEN -180 AND 180)
       AND (closed_accuracy_m IS NULL OR closed_accuracy_m >= 0)
       AND (closed_distance_m IS NULL OR closed_distance_m >= 0));
--rollback ALTER TABLE route_stops DROP CONSTRAINT ck_stops_closed_location; ALTER TABLE route_stops DROP COLUMN closed_distance_m; ALTER TABLE route_stops DROP COLUMN closed_accuracy_m; ALTER TABLE route_stops DROP COLUMN closed_lon; ALTER TABLE route_stops DROP COLUMN closed_lat;

--changeset routewise:044-approach-notification
--comment "Kurye yaklaşıyor" bildirimi: durak başına bir kez
ALTER TABLE route_stops ADD COLUMN approach_notified_at TIMESTAMPTZ;
ALTER TABLE notifications DROP CONSTRAINT ck_notif_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notif_type
    CHECK (type IN ('ETA', 'ERTELEME', 'DOGRULAMA', 'ROTA_DEGISTI', 'YAKLASIYOR'));
--rollback ALTER TABLE notifications DROP CONSTRAINT ck_notif_type; ALTER TABLE notifications ADD CONSTRAINT ck_notif_type CHECK (type IN ('ETA', 'ERTELEME', 'DOGRULAMA', 'ROTA_DEGISTI')); ALTER TABLE route_stops DROP COLUMN approach_notified_at;
