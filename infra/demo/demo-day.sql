-- RouteWise demo günü — YALNIZCA YEREL GELİŞTİRME VERİTABANI İÇİNDİR.
--
-- Ne yapar (her çalıştırmada):
--   * Bir kez: 2 demo kurye (kurye2/kurye3@routewise.local) ve 5 demo alıcı ekler; parolaları
--     seed hesaplarıyla aynıdır (RouteWise!Dev2026). Var olan hesaplara dokunmaz.
--   * 14 yeni BEKLEMEDE kargo ekler. Adresler gerçek Bandırma yol grafının düğümleridir
--     (depo çevresinde ~3 km), doğrulanmış ve yola bağlıdır; böylece planlama, sevk ve
--     yolda değişiklik akışlarının tamamı denenebilir. 2 kargo alici@routewise.local'a aittir
--     (alıcı ekranından erteleme / adres değiştirme demosu için).
--
-- Silme yapmaz. Tekrar çalıştırmak yeni bir kargo grubu ekler (bir sonraki demo günü için).
--
-- Çalıştırma (infra klasöründen):
--   docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1' < demo/demo-day.sql

BEGIN;

-- Doğrulamayı yapan firma kullanıcısı (adres CHECK kuralı doğrulayan ve zaman ister).
CREATE TEMP TABLE demo_ctx ON COMMIT DROP AS
SELECT (SELECT id FROM users WHERE email = 'firma@routewise.local') AS company_user,
       (SELECT password_hash FROM users WHERE email = 'firma@routewise.local') AS dev_hash,
       (SELECT location FROM depots ORDER BY id LIMIT 1) AS depot_location;

DO $$
BEGIN
    IF (SELECT company_user FROM demo_ctx) IS NULL THEN
        RAISE EXCEPTION 'firma@routewise.local yok: önce seed verisi yüklenmeli (backend ilk açılış).';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM ways_vertices_pgr) THEN
        RAISE EXCEPTION 'Yol grafı yüklenmemiş: önce "docker compose --profile tools run --rm dataprep all".';
    END IF;
END $$;

-- 1. Demo kuryeler: plan birden çok araca dağılırsa her rotaya bir kurye gerekir.
INSERT INTO users (email, password_hash, full_name, phone, role)
SELECT v.email, c.dev_hash, v.name, v.phone, 'COURIER'
FROM demo_ctx c
CROSS JOIN (VALUES ('kurye2@routewise.local', 'Demo Kurye 2', '05000000012'),
                   ('kurye3@routewise.local', 'Demo Kurye 3', '05000000013')) AS v(email, name, phone)
ON CONFLICT (email) DO NOTHING;

INSERT INTO couriers (user_id, employee_code)
SELECT u.id, 'KRY-DEMO-' || right(split_part(u.email, '@', 1), 1)
FROM users u
WHERE u.email IN ('kurye2@routewise.local', 'kurye3@routewise.local')
  AND NOT EXISTS (SELECT 1 FROM couriers k WHERE k.user_id = u.id);

-- 2. Demo alıcılar.
INSERT INTO users (email, password_hash, full_name, phone, role)
SELECT 'demo-alici-' || n || '@routewise.local', c.dev_hash, v.name, '0500000002' || n, 'RECIPIENT'
FROM demo_ctx c
CROSS JOIN (VALUES (1, 'Ayşe Demir'), (2, 'Mehmet Kaya'), (3, 'Zeynep Çelik'),
                   (4, 'Ali Yıldız'), (5, 'Elif Şahin')) AS v(n, name)
ON CONFLICT (email) DO NOTHING;

INSERT INTO recipients (user_id)
SELECT u.id FROM users u
WHERE u.email LIKE 'demo-alici-%@routewise.local'
  AND NOT EXISTS (SELECT 1 FROM recipients r WHERE r.user_id = u.id);

-- 3. 14 teslimat noktası: depo çevresinde, ismi olan bir yola bağlı graf düğümleri.
--    Her çalıştırmada farklı düğümler (random) — demo her gün aynı görünmesin.
CREATE TEMP TABLE demo_points ON COMMIT DROP AS
WITH candidates AS (
    SELECT v.id AS node_id, v.the_geom,
           (SELECT w.name FROM ways w WHERE (w.source = v.id OR w.target = v.id)
                                         AND w.name IS NOT NULL AND w.name <> '' LIMIT 1) AS street
    FROM ways_vertices_pgr v, demo_ctx c
    WHERE ST_DWithin(v.the_geom::geography, c.depot_location::geography, 3000)
      AND ST_Distance(v.the_geom::geography, c.depot_location::geography) > 400
)
SELECT row_number() OVER () AS k, node_id, the_geom, street
FROM (SELECT * FROM candidates WHERE street IS NOT NULL ORDER BY random() LIMIT 14) s;

DO $$
BEGIN
    IF (SELECT count(*) FROM demo_points) < 14 THEN
        RAISE EXCEPTION 'Depo çevresinde yeterli isimli yol düğümü bulunamadı.';
    END IF;
END $$;

-- Alıcı ataması: ilk 2 nokta alici@routewise.local, kalanlar 5 demo alıcıya sırayla.
CREATE TEMP TABLE demo_assign ON COMMIT DROP AS
SELECT p.*,
       CASE WHEN p.k <= 2
            THEN (SELECT r.id FROM recipients r JOIN users u ON u.id = r.user_id WHERE u.email = 'alici@routewise.local')
            ELSE (SELECT r.id FROM recipients r JOIN users u ON u.id = r.user_id
                  WHERE u.email = 'demo-alici-' || (((p.k - 3) % 5) + 1) || '@routewise.local')
       END AS recipient_id
FROM demo_points p;

-- 4. Doğrulanmış adresler (nokta düğümün kendisi: yola uzaklık 0 m).
CREATE TEMP TABLE demo_addr ON COMMIT DROP AS
WITH ins AS (
    INSERT INTO addresses (recipient_id, address_text, location, verification_status, snapped_node_id,
                           snap_distance_m, verified_by, verified_at)
    SELECT a.recipient_id, a.street || ' No: ' || (10 + a.k * 3) || ', Bandırma', a.the_geom, 'DOGRULANDI',
           a.node_id, 0, c.company_user, now()
    FROM demo_assign a, demo_ctx c
    ORDER BY a.k
    RETURNING id, recipient_id, snapped_node_id
)
SELECT ins.*, a.k FROM ins JOIN demo_assign a ON a.node_id = ins.snapped_node_id AND a.recipient_id = ins.recipient_id;

-- 5. Kargolar: ağırlık 2–25 kg, teslim süresi 3–8 dk, birkaçı öncelikli.
INSERT INTO shipments (order_number, recipient_id, address_id, weight_kg, priority, service_time_min, status)
SELECT 'BND-' || extract(year FROM now())::int || '-' || lpad(nextval('shipment_number_seq')::text, 5, '0'),
       d.recipient_id, d.id,
       round((2 + (d.k * 7 % 24))::numeric, 2),
       CASE WHEN d.k IN (3, 8) THEN 3 WHEN d.k IN (5, 11) THEN 1 ELSE 0 END,
       3 + (d.k % 6),
       'BEKLEMEDE'
FROM demo_addr d
ORDER BY d.k;

SELECT count(*) AS eklenen_kargo FROM demo_addr;

COMMIT;
