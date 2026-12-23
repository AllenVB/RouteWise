--liquibase formatted sql

-- Üç dağıtım merkezi. Batı ve doğu depolarının yeri, Bandırma teslimat
-- adreslerinin üç kümesinin ağırlık merkezidir (merkez küme mevcut şubede).
-- Filo depolara ikişer araç olarak dağıtılır; üç araç eklenir.

--changeset routewise:901-depots context:!test
--comment Batı ve doğu depoları, depo kapasiteleri
UPDATE depots SET name = 'Merkez Depo', capacity_kg = 6000 WHERE name = 'Bandırma Şube';
INSERT INTO depots (name, address_text, location, opening_time, closing_time, max_route_duration_min, capacity_kg)
VALUES
    ('Batı Depo', 'Bandırma batı, Balıkesir', ST_SetSRID(ST_MakePoint(27.94301, 40.34669), 4326), '08:00', '18:00', 540, 4000),
    ('Doğu Depo', 'Bandırma doğu, Balıkesir', ST_SetSRID(ST_MakePoint(27.99846, 40.33925), 4326), '08:00', '18:00', 540, 4000);
--rollback DELETE FROM depots WHERE name IN ('Batı Depo', 'Doğu Depo'); UPDATE depots SET name = 'Bandırma Şube' WHERE name = 'Merkez Depo';

--changeset routewise:901-depot-fleet context:!test
--comment Her depoya iki araç
INSERT INTO vehicles (depot_id, plate, capacity_kg, capacity_volume_m3, fuel_l_per_100km, fuel_type, fixed_cost_per_day)
SELECT d.id, v.plate, v.cap, v.vol, v.fuel, 'DIESEL', v.fixed
FROM (VALUES
    ('Batı Depo', '10 ABC 004', 1000.00, 7.0,  8.50, 220.00),
    ('Doğu Depo', '10 ABC 005', 1200.00, 8.0,  9.50, 250.00),
    ('Doğu Depo', '10 ABC 006',  800.00, 5.5,  7.80, 200.00)
) AS v(depot, plate, cap, vol, fuel, fixed)
JOIN depots d ON d.name = v.depot;
UPDATE vehicles SET depot_id = (SELECT id FROM depots WHERE name = 'Batı Depo') WHERE plate = '10 ABC 003';
--rollback UPDATE vehicles SET depot_id = (SELECT id FROM depots WHERE name = 'Merkez Depo') WHERE plate = '10 ABC 003'; DELETE FROM vehicles WHERE plate IN ('10 ABC 004', '10 ABC 005', '10 ABC 006');

--changeset routewise:901-depot-backfill context:!test
--comment Bekleyen kargolar adreslerine kuş uçuşu en yakın depoya
UPDATE shipments s
SET depot_id = (SELECT d.id FROM depots d ORDER BY d.location <-> a.location, d.id LIMIT 1)
FROM addresses a
WHERE a.id = s.address_id AND s.status IN ('BEKLEMEDE', 'ERTELENDI');
--rollback UPDATE shipments SET depot_id = NULL;
