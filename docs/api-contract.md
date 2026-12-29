# API Sözleşmesi

> Sürüm: v1 · 15.10.2026 · Faz 1c
> Uçlar [ekran prototipinden](prototype/index.html) türetilmiştir. Ekranın ihtiyacı
> olmayan uç yazılmaz; karşılıksız uç bırakılmaz (§7 izlenebilirlik tablosu).

## 1. Temel kurallar

| Konu | Karar |
|---|---|
| Taban yol | `/api/v1` |
| Biçim | JSON, UTF-8 |
| Kimlik | `Authorization: Bearer <JWT>` |
| Tarih/saat | ISO-8601, UTC (`2026-10-15T07:40:00Z`) |
| Tarih | `2026-10-15` |
| Para | `NUMERIC`, kuruş değil TL (`1548.00`), birim alan adında (`costTry`) |
| Mesafe | metre (`distanceM`) · Süre: saniye (`durationS`) · Ağırlık: kg (`weightKg`) |
| Koordinat | `{ "lat": 40.3521, "lon": 27.9767 }` — WGS84 |
| Alan adları | `camelCase` |

Birim her zaman alan adının sonunda taşınır. `distance` yerine `distanceM` yazmak,
"bu km miydi metre miydi" tartışmasını baştan bitirir.

## 2. Hata biçimi

Tüm hatalar tek gövde ile döner:

```json
{
  "code": "ADDRESS_NOT_VERIFIED",
  "message": "Adres doğrulanmadığı için kargo plana alınamaz.",
  "fieldErrors": [
    { "field": "addressId", "message": "Adres DOGRULAMA_BEKLIYOR durumunda." }
  ],
  "traceId": "c7f1a4e2",
  "timestamp": "2026-10-15T07:40:00Z"
}
```

`fieldErrors` yalnızca doğrulama hatalarında dolar; diğer hatalarda boş dizidir.
`message` **kullanıcıya gösterilebilir** Türkçe metindir: ne olduğunu ve ne yapılacağını
söyler, özür dilemez.

### Hata kodları

| HTTP | `code` | Ne zaman |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Gövde doğrulaması başarısız |
| 401 | `UNAUTHENTICATED` | Token yok veya süresi dolmuş |
| 403 | `FORBIDDEN` | Rol bu kaynağa erişemez |
| 404 | `NOT_FOUND` | Kayıt yok |
| 409 | `ADDRESS_NOT_VERIFIED` | Doğrulanmamış adresli kargo plana alınmak istendi |
| 409 | `ADDRESS_LOCKED` | Teslimat `YOLDA` iken adres değiştirilmek istendi (firma kargo düzenlemesi ya da alıcının kendi adresi) |
| 409 | `CHANGE_LIMIT_REACHED` | Günlük adres değişikliği limiti aşıldı |
| 409 | `PLAN_ALREADY_DISPATCHED` | Sevk edilmiş plan yeniden optimize edilmek istendi |
| 409 | `NO_FEASIBLE_SOLUTION` | Kapasite/süre kısıtlarıyla olurlu çözüm yok |
| 409 | `PLAN_NOT_OPTIMIZED` | Sevk için uygulanan koşu yok ya da koşudan sonra kargolar değişti |
| 409 | `NOT_ENOUGH_COURIERS` | Rota sayısı kadar müsait kurye yok |
| 409 | `SHIPMENT_IN_RUN_HISTORY` | Kargo kayıtlı bir koşuda geçiyor; ölçüm geçmişi korunur, silinemez |
| 409 | `STOP_ALREADY_CLOSED` | Durak zaten teslim edildi ya da ulaşılamadı olarak kapatıldı |
| 409 | `SHIPMENT_NOT_POSTPONABLE` | Teslim edilmiş kargo ertelenmek istendi ya da kurye durağı az önce kapattı |
| 409 | `EXPERIMENT_RUNNING` | Bir deney zaten çalışıyor |
| 409 | `SUGGESTION_CLOSED` | Erteleme önerisi zaten sonuçlandırılmış (ertelendi, bugün kalsın denildi ya da geçersiz) |
| 409 | `TIME_WINDOW_FULL` | Alıcı, o günün kapasitesi dolmuş saat aralığını seçmek istedi (kargo zaten o aralıktaysa engel yok) |
| 422 | `OUTSIDE_SERVICE_AREA` | Nokta Bandırma sınırı dışında |
| 422 | `TOO_FAR_FROM_ROAD` | Nokta en yakın yola eşikten uzak |
| 502 | `OPTIMIZER_UNAVAILABLE` | Python servisine ulaşılamıyor |
| 504 | `OPTIMIZER_TIMEOUT` | Optimizasyon zaman aşımına uğradı |

409'lar iş kuralı ihlalidir; istemci gövdeyi düzelterek değil, **akışı değiştirerek**
çözer. 422'ler coğrafi doğrulama sonucudur.

## 3. Sayfalama, sıralama, filtreleme

Liste uçları aynı sözleşmeyi paylaşır:

```
GET /api/v1/shipments?page=0&size=25&sort=createdAt,desc&status=BEKLEMEDE&q=BND-2026
```

| Parametre | Varsayılan | Not |
|---|---|---|
| `page` | 0 | sıfır tabanlı |
| `size` | 25 | en fazla 100 |
| `sort` | kaynağa göre | `alan,asc\|desc` |
| `q` | — | serbest metin (sipariş no, alıcı adı, adres) |

Yanıt zarfı:

```json
{
  "content": [ ... ],
  "page": 0, "size": 25, "totalElements": 142, "totalPages": 6
}
```

## 4. Kimlik doğrulama

| Metot | Yol | Rol | İş |
|---|---|---|---|
| POST | `/auth/login` | herkes | `{email, password}` → `{accessToken, refreshToken, role, displayName}` |
| POST | `/auth/refresh` | herkes | `{refreshToken}` → yeni çift |
| POST | `/auth/logout` | kimliği doğrulanmış | refresh token'ı geçersizler |
| GET | `/auth/me` | kimliği doğrulanmış | oturum sahibinin profili |

Rol token içindedir; istemci rol bilgisini gövdeden okur ama **yetki her istekte sunucuda
yeniden doğrulanır**. İstemciye güvenilmez.

## 5. Uçlar

### 5.1 Kargo firması

| Metot | Yol | Ekran | İş |
|---|---|---|---|
| GET | `/dashboard?date=` | F2 | Gün özeti: kargo sayıları, mesafe, maliyet, bekleyen doğrulama |
| GET | `/shipments` | F3 | Kargo listesi (sayfalı, filtreli) |
| POST | `/shipments` | F4 | Kargo oluştur — sipariş no sunucuda üretilir |
| GET | `/shipments/{id}` | F3 | Tek kargo |
| PATCH | `/shipments/{id}` | F3 | Ağırlık, öncelik, teslim süresi güncelle |
| DELETE | `/shipments/{id}` | F3 | Planlanmamış kargoyu sil |
| PUT | `/shipments/{id}/time-window` | F3 | `{start, end}` (`HH:mm`) esnek teslimat saati aralığı; ikisi de `null` ise kaldırılır. Deponun dağıtım saatleri içinde, en az 60 dk (aksi 400 `VALIDATION_FAILED`); kargo sevk edildiyse 409 `ADDRESS_LOCKED`. Sipariş girişinde (`POST /orders`) `timeWindowStart`/`timeWindowEnd` ile de verilir |
| GET | `/recipients` | F4 | Alıcı arama (`q`) |
| GET | `/recipients/{id}/addresses` | F4 | Alıcının adresleri + doğrulama durumu |
| GET | `/addresses?status=` | F5 | Doğrulama kuyruğu |
| GET | `/addresses/{id}` | F5 | Adres detayı: konum, snap mesafesi, kontrol sonuçları |
| POST | `/addresses/{id}/verify` | F5 | Onayla |
| POST | `/addresses/{id}/reject` | F5 | `{reason}` ile reddet |
| GET | `/plans?date=` | F6 | Günün planı (yoksa 404) |
| POST | `/plans` | F6 | `{date}` ile plan aç |
| POST | `/plans/{id}/optimize` | F6 | RouteWise + naive baseline koşar → `runId` |
| GET | `/plans/{id}/runs` | F6 | Plana ait koşular |
| GET | `/plans/{id}/freshness` | F6 | Uygulanan koşudan sonra siparişler değişti mi: `{changed, added, removed}`. Sevk edilmiş planda, koşusuz planda ve girdisi kaydedilmemiş eski koşuda `changed=false` |
| GET | `/runs/{id}` | F6 | Koşu metrikleri + rotalar |
| POST | `/plans/{id}/dispatch` | F6 | Uygulanan koşuyu kuryelere sevk et |
| GET | `/routes/{id}` | F7 | Rota detayı: duraklar, ETA, yük, maliyet |
| POST | `/plans/{id}/compare/tour` | F8 | Seviye 2 — `{vehicleId?, shipmentIds?, repeats? (1–10, varsayılan 3), randomSeed?}`. Tek araç; NAIVE, GREEDY_NN, SAVINGS, ROUTEWISE, en fazla 10 durakta DFS_EXHAUSTIVE ve en fazla 18 durakta, amaç saate bağlı değilse HELD_KARP (koşmadıysa nedeni `heldKarpSkipped`). Algoritma başına çözüm, süre medyanı, `gapPct` (referansa göre), ROUTEWISE için tohum ve en iyi/en kötü amaç. `referenceIsOptimal` false ise referans bulunan en iyi çözümdür. Plan değişmez; en fazla 100 kargo. Tek araca/güne sığmıyorsa 409 `NO_FEASIBLE_SOLUTION` |
| POST | `/compare/path` | F8 | Seviye 1 — her uç `from: {lat, lon}` (en yakın yol düğümüne bağlanır, hizmet alanı dışıysa 422 `OUTSIDE_SERVICE_AREA`) ya da `fromNodeId`; `weight` `DISTANCE`/`DURATION`, `repeats` 1–20 (varsayılan 5). Dijkstra, A*, BFS, DFS: uzunluk, süre, kenar ve gezilen düğüm sayısı, süre medyanı, Dijkstra'dan sapma %, yol ve koordinatlar |
| POST | `/compare/experiments` | F8 | `{scenarios? (5–100, 30), stopCount? (3–10, 10), radiusM? (500–15000, 3000), repeats? (1–5, 3), seed?, vehicleId?}` → 202. Tohumdan N sentetik senaryo (gerçek yol grafı), her birinde Seviye 2; sonunda RouteWise ile NAIVE/GREEDY_NN/SAVINGS arasında tek yönlü Wilcoxon ve eşleştirilmiş t. Arka planda; aynı anda tek deney (409 `EXPERIMENT_RUNNING`) |
| GET | `/compare/experiments` | F8 | Son 20 deney, özetleriyle |
| GET | `/compare/experiments/{id}` | F8 | Durum (`QUEUED`/`RUNNING`/`DONE`/`FAILED`), `completed`/`failed`, `summary` (algoritma başına sapma istatistiği, testler, `claim` cümlesi), `scenarios` (`comparisonId`, `seed`) |
| GET | `/comparisons/{id}` | F8 | Kaydedilmiş karşılaştırma, hesaplandığı gibi; `level` `PATH` ya da `TOUR` yanıtın biçimini belirler |
| GET | `/analytics/savings?period=&from=&to=` | F9 | `period=WEEK\|MONTH\|YEAR` (varsayılan MONTH); `from`/`to` verilmezse bugüne kadar 12 hafta / 12 ay / 5 yıl, en fazla 10 yıl. Yalnızca sevk edilmiş planlar, her biri kendi naive baseline'ıyla; `buckets` (dönem başlangıcı/bitişi, plan, teslimat, maliyetler, `savingsTry`, ağırlıklı `savingsPct`, mesafe) ve `total` |
| GET | `/analytics/eta-accuracy?from=&to=` | F9 | Plan ve gerçek: sevk edilmiş planlarda teslim edilen duraklar. Sapma = kuryenin dokunuşu − (ETA + planlanan teslim süresi), dk; ±15 dk zamanında. `overall`, `couriers` (kurye başına sapma + ölçülen teslim süresi), `byHour` (planlanan varış saatine göre), `windows` (saat aralığına uyum), ölçülen/planlanan teslim süresi ortalamaları. Varsayılan son 30 gün, en fazla 1 yıl |
| GET | `/analytics/driven-cost?from=&to=` | F9 | Planlanan ve sürülen: sevk edilmiş planlarda **tamamlanan** rotalar. Sürülen yol kuryenin kapanış sırasıdır (depo → kapanan duraklar → depo, kendi yol grafımızdan); süre = depodan ilk durağa serbest akış + ilk durağın planlanan teslim süresi + ilk ve son kapanış arası + dönüş serbest akış. Para planla aynı model (yakıt + molasız sürücü süresi + aracın günü), planın günündeki fiyatlarla. `planned`/`driven` toplamları (`distanceKm`, `durationS`, `fuelL`, `costTry`, `co2Kg`), `costDiffPct`, `distanceDiffPct`, rota başına durak/erteleme/yeniden rotalama sayısı; yolu ölçülemeyen rota `unmeasured`. Varsayılan son 30 gün, en fazla 1 yıl |
| GET | `/analytics/traffic-profile` | F9 | Saate göre trafik: 24 saat için `observations`, ham `slope` (bir serbest akış saniyesinin gerçek karşılığı), `doorTimeS` (kesişim: kapıda geçen süre), planın kullandığı `factor` (1'e çekilmiş, sınırlanmış) ve `learned`. `enabled`, `lookbackDays` |
| GET | `/time-windows/availability?depotId=&date=` | F3 | Deponun o günkü hazır aralıkları (`routewise.time-window.slots`, depo saatlerine kırpılır): `capacity` = ⌊araç × aralık süresi × kullanım oranı ÷ durak başı süre⌋, `booked` (aralığın ortası o aralıkta olan, o güne ait aralıklı kargolar; ertelenmiş kargo yeni gününe, o gün geçtiyse bugüne sayılır), `full`. Durak başı süre deponun ölçülmüş kapanış aralıklarının medyanı (`measured`), yoksa varsayılan. Firma dolu aralığı yine de atayabilir. `depotId` yoksa merkez depo; `date` zorunlu |
| GET | `/depots` | — | Depolar: doluluk, filo, dağıtım saatleri, `maxStopsPerRoute` (null = sınırsız), `breakEnabled`, `breakMinutes` |
| PUT | `/depots/{id}/workload` | — | `{maxStopsPerRoute (1–299 ya da null), breakEnabled}` adil iş yükü: kurye başına durak sınırı (sert kısıt) ve İş Kanunu md. 68 molası (çalışma günü ≤ 4 sa 15 dk, ≤ 7,5 sa 30 dk, üstü 1 sa; günün ortasında). Bir sonraki optimizasyondan geçerli |
| GET | `/analytics/export?format=&period=&from=&to=` | F9 | `format=XLSX\|PDF` → dosya (`Content-Disposition: attachment`). Excel 5 sayfa; PDF 3 sayfa (tasarruf, Seviye 1, Seviye 2 deneyi) |
| GET | `/vehicles` | F6 | Filo (salt okunur, seed) |
| GET | `/lab/instances` | F10 | Standart test örnekleri: CVRPLIB A (27 CVRP) ve Solomon (56 VRPTW); `bksDistance`, `bksVehicles`, `bksOptimal` |
| GET | `/lab/results` | F10 | Hazır deney paketi (`python -m app.lab.suite`), olduğu gibi: `cvrp`/`vrptw`/`ablation` (örnek başına sonuç, yöntem özeti, eşleştirilmiş testler), `fleet`, `windows`, `robustness`, `exact`. Üretilmediyse 404 `NOT_FOUND` |
| POST | `/lab/solve` | F10 | `{instance, method (NAIVE\|GREEDY_NN\|SAVINGS\|CLUSTER\|TABU\|ALNS\|ROUTEWISE), seed? (1), hardWindows? (true)}` → hızlı bütçeyle tek koşu: mesafe, `gapPct`, araç, süre, düzlem koordinatları ve rotalar, ALNS'de `operatorWeights`. Olurlu çözüm yoksa 200 ve `feasible: false`; bilinmeyen örnek 404 |
| POST | `/lab/robustness` | F10 | `{instance, method?, seed?, buffer? (0–0,5), travelCv?, serviceCv?, dayCv?, samples? (50–2000, 1000)}` → Monte Carlo: `onTimePct`, `daysWithLatePct`, `meanLateS`, `overtimePct`, makespan ortalama/p95 |

### 5.2 Kurye

| Metot | Yol | Ekran | İş |
|---|---|---|---|
| GET | `/courier/route?date=` | K2, K4 | Kuryenin günlük rotası, duraklar ve geometri |
| GET | `/courier/stops/{id}` | K3 | Durak detayı. `closedDistanceM`, `closedAccuracyM`, `closedFarFromAddress`: kapanış konumu adrese ne kadar uzaktı; konum yoksa null |
| POST | `/courier/stops/{id}/deliver` | K3 | Teslim edildi. Gövde isteğe bağlı: `{lat, lon, accuracyM}` kapanış anındaki konum |
| POST | `/courier/stops/{id}/fail` | K3 | `{reason, lat?, lon?, accuracyM?}` — ulaşılamadı |
| GET | `/courier/route/changes?date=&since=&courierId=` | K5 | Günün yeniden rotalamaları, eskiden yeniye: `removed` (sebebiyle: `ALICI_ERTELEDI`, `FIRMA_ERTELEDI`, `ADRES_REDDEDILDI`, `EXCEEDS_WORKDAY`…), `moved` (adresi onaylı taşınan), `reordered` (`fromSeq` → `toSeq`; yalnızca kuryenin gördüğü numara değiştiyse), `orderKept` (günlük limit doldu, sıra korundu). `recomputing`: bir değişiklik geldi, yeni sıra hesaplanıyor (ilerleme göstergesi). `since` yalnızca ondan sonrakileri döner. Firma `courierId` ile okur |

`deliver` çağrısı sistemin kuryenin konumunu bilmesini sağlar: dinamik yeniden
rotalama **son tamamlanan duraktan** başlar, canlı GPS kullanılmaz.

**Kapanış konumu.** Kurye ekranı durağı kapatırken cihazın konumunu bir kez okur (izin
varsa, en fazla 8 sn); yoksa durak konumsuz kapanır. Sunucu konumu ve adrese büyük daire
uzaklığını saklar. Uzaklıktan cihazın bildirdiği konum hatası düşüldükten sonra
`routewise.courier.far-from-address-m` (varsayılan 200 m) aşılıyorsa `closedFarFromAddress`
true olur ve firmanın rota ekranında uyarı görünür. Enlem/boylam aralık dışıysa, biri
eksikse ya da hata negatifse 400 `VALIDATION_FAILED`; durak açık kalır.

**Kurye yaklaşıyor.** Her kapanış (teslim ya da ulaşılamadı), sıradaki
`routewise.courier.approach-stops-ahead` (varsayılan 3; 0 kapatır) açık durağın alıcısına
`YAKLASIYOR` bildirimi gönderir: `{orderNumber, stopsAway, eta}`. `stopsAway` 1 = sıradaki
durak. `eta` planlanan varış + kuryenin o anki gecikmesi (kapanan durağın planlanan
bitişine göre); geçmiş bir saat söylenmez. Her durağa bir kez gider; rotanın ilk durağı
bu bildirimi almaz (sevkteki `ETA` bildirimi yeter). Kurye ekranında durak ve sıradaki
durak kartında Google Haritalar / Yandex yol tarifi ve alıcıyı arama bağlantıları var.

**Erteleme önerileri (firma, maliyet artışı eşiği).** Onaylanan adres değişikliği yoldaki
rotayı yeniden hesaplatır; taşınan durak kalan turu `routewise.reroute.suggest-postpone-above`
oranından (varsayılan %15) fazla pahalılaştırırsa öneri açılır.

| Metot | Yol | Ekran | İş |
|---|---|---|---|
| GET | `/reroute/suggestions` | F5 | Bugünün açık önerileri: `orderNumber`, `addressText`, `vehiclePlate`, `costWithoutTry` / `costWithTry` (kalan tur durak yokken / varken), `extraCostTry`, `extraRatio`. Kurye durağı kapattıysa listelenmez |
| POST | `/reroute/suggestions/{id}/postpone` | F5 | Yarına ertele: durak çıkar, alıcıya `ERTELEME` (`reason: FIRMA_ERTELEDI`), rota arka planda yeniden hesaplanır. 409 `SUGGESTION_CLOSED` / `STOP_ALREADY_CLOSED` |
| POST | `/reroute/suggestions/{id}/keep` | F5 | Bugün kalsın: öneri kapanır, rota değişmez. 409 `SUGGESTION_CLOSED` |

### 5.3 Alıcı

| Metot | Yol | Ekran | İş |
|---|---|---|---|
| GET | `/me/shipments` | A2 | Alıcının kargoları |
| GET | `/me/shipments/{id}` | A3 | Kargo detayı + ETA + durum geçmişi |
| PUT | `/me/shipments/{id}/time-window` | A3 | `{start, end}` — teslimat saatim (sabah/öğle/akşam ya da kaldır). Kurallar firmadakiyle aynı; kargo sevk edildiyse 409 `ADDRESS_LOCKED`, o günün aralığı doluysa 409 `TIME_WINDOW_FULL`, başkasının kargosu 404. Yanıtta `timeWindowEditable` |
| GET | `/me/shipments/{id}/time-windows` | A3 | Kargonun günündeki hazır aralıklar ve doluluğu (biçim `/time-windows/availability` ile aynı; kargonun kendi seçimi sayılmaz). Teslim tarihi olmayan kargoda `capacity` null: sınır yok |
| POST | `/me/shipments/{id}/postpone` | A3 | `{date}` — başka gün gelsin (yarın … +14 gün). Kurye yoldaysa durak rotadan çıkar, rota son kapanan duraktan yeniden hesaplanır |
| GET | `/me/addresses` | A4 | Alıcının adresleri |
| POST | `/me/addresses` | A4 | Yeni adres |
| PUT | `/me/addresses/{id}` | A4 | Adresi güncelle → durum `DOGRULAMA_BEKLIYOR`'a düşer |
| GET | `/me/notifications` | A5 | Bildirimler |
| POST | `/me/notifications/read` | A5 | `{ids}` veya `{all:true}` |

Bildirim türleri: `ETA` (sevk / ETA değişti), `ERTELEME`, `DOGRULAMA`, `ROTA_DEGISTI`,
`YAKLASIYOR` (kurye yolda; `stopsAway`, `eta`).

### 5.4 Ortak

| Metot | Yol | Rol | İş |
|---|---|---|---|
| POST | `/addresses/validate` | firma, alıcı | **Kaydetmeden** konum kontrolü: geofence, yola snap, ters geocoding |
| GET | `/system/status` | kimliği doğrulanmış | Backend + Python servisi + yol grafı durumu |

`POST /addresses/validate` ekranlardan doğdu: hem F5'te hem A4'te kullanıcı haritaya
tıkladığı anda geri bildirim görmeli, kaydet düğmesine basmadan önce. Kaydetme ile
doğrulamayı ayırmak, hatalı noktanın veritabanına hiç girmemesini sağlar.

## 6. Yetki matrisi

| Uç grubu | Firma | Kurye | Alıcı |
|---|---|---|---|
| `/auth/**` | ✓ | ✓ | ✓ |
| `/dashboard`, `/shipments/**`, `/plans/**`, `/runs/**`, `/routes/**` | ✓ | — | — |
| `/addresses/**` (doğrulama) | ✓ | — | — |
| `/compare/**`, `/comparisons/**`, `/analytics/**`, `/lab/**` | ✓ | — | — |
| `/vehicles` | ✓ | — | — |
| `/courier/**` | ✓ (okuma) | ✓ (kendi) | — |
| `/me/**` | — | — | ✓ (kendi) |
| `/addresses/validate` | ✓ | — | ✓ |
| `/system/status` | ✓ | ✓ | ✓ |

**"kendi" kısıtı sunucuda zorlanır.** `/me/shipments/{id}` çağrısında `{id}` başkasının
kargosuysa 404 döner — 403 değil. Sebep: 403, kaynağın var olduğunu sızdırır.

Test stratejisinde her uç için **rol sızıntısı testi** zorunludur.

## 7. İzlenebilirlik — ekran ↔ uç

Her ekranın ihtiyacı karşılanıyor mu, karşılıksız uç var mı?

| Ekran | Uçlar |
|---|---|
| F1 / K1 / A1 Giriş | `POST /auth/login` |
| F2 Gösterge paneli | `GET /dashboard` |
| F3 Kargo listesi | `GET /shipments`, `PATCH /shipments/{id}`, `DELETE /shipments/{id}` |
| F4 Yeni kargo | `GET /recipients`, `GET /recipients/{id}/addresses`, `POST /shipments` |
| F5 Adres doğrulama | `GET /addresses?status=`, `GET /addresses/{id}`, `POST .../verify`, `POST .../reject`, `GET /reroute/suggestions`, `POST .../postpone`, `POST .../keep` |
| F6 Rota planlama | `GET /plans`, `POST /plans`, `POST /plans/{id}/optimize`, `GET /runs/{id}`, `GET /vehicles`, `POST /plans/{id}/dispatch` |
| F7 Rota detayı | `GET /routes/{id}` |
| F8 Karşılaştırma | `POST /plans/{id}/compare/tour`, `POST /compare/path`, `GET /comparisons/{id}` |
| F9 Tasarruf raporları | `GET /analytics/savings`, `GET /analytics/export` |
| F10 Algoritma laboratuvarı | `GET /lab/instances`, `GET /lab/results`, `POST /lab/solve`, `POST /lab/robustness` |
| K2 Bugünkü rotam | `GET /courier/route` |
| K3 Durak detayı | `GET /courier/stops/{id}`, `POST .../deliver`, `POST .../fail` |
| K4 Harita | `GET /courier/route` (geometri dahil) |
| K5 Rota değişti | `GET /courier/route/changes` |
| A2 Kargolarım | `GET /me/shipments` |
| A3 Kargo detayı | `GET /me/shipments/{id}`, `POST .../postpone` |
| A4 Adresim | `GET /me/addresses`, `POST /me/addresses`, `PUT /me/addresses/{id}`, `POST /addresses/validate` |
| A5 Bildirimler | `GET /me/notifications`, `POST /me/notifications/read` |

**Karşılıksız uç:** yok. `/system/status` tek istisnadır ve teşhis amaçlıdır.
**Karşılanmayan ekran:** yok.

## 8. Örnek gövdeler

### Kargo oluşturma

```http
POST /api/v1/shipments
```
```json
{ "recipientId": 12, "addressId": 31, "weightKg": 4.2, "priority": 2, "serviceTimeMin": 5 }
```
```json
{
  "id": 417, "orderNumber": "BND-2026-00417",
  "recipient": { "id": 12, "fullName": "Elif Demir" },
  "address": { "id": 31, "text": "Yeni Mahalle, 1204 Sk. No:7", "verificationStatus": "DOGRULANDI" },
  "weightKg": 4.2, "priority": 2, "status": "BEKLEMEDE",
  "createdAt": "2026-10-15T07:40:00Z"
}
```

Sipariş numarası istekte **gönderilmez**. Gönderilirse yok sayılır.

### Konum doğrulama (kaydetmeden)

```http
POST /api/v1/addresses/validate
```
```json
{ "lat": 40.3521, "lon": 27.9767 }
```
```json
{
  "withinServiceArea": true,
  "snappedNodeId": 48219,
  "snapDistanceM": 7.4,
  "reverseGeocoded": "Yeni Mahalle, 1204 Sk.",
  "outlier": false,
  "acceptable": true,
  "warnings": []
}
```

Kabul edilmeyen nokta için `acceptable:false` ve `warnings` dolu döner; HTTP yine 200'dür
çünkü istek başarıyla **değerlendirilmiştir**. Kaydetme denemesinde 422 döner.

### Optimizasyon

```http
POST /api/v1/plans/88/optimize
```
```json
{ "algorithm": "ROUTEWISE", "randomSeed": 42, "warmStartFromRunId": 311 }
```
```json
{
  "runId": 312, "algorithm": "ROUTEWISE", "isApplied": true,
  "totalDistanceM": 103500, "totalDurationS": 25920,
  "totalFuelL": 9.5, "totalCostTry": 1548.00, "vehicleCount": 2,
  "computationTimeMs": 1840, "randomSeed": 42,
  "baseline": { "runId": 313, "algorithm": "NAIVE", "totalCostTry": 2196.00 },
  "savingsPct": 29.5,
  "routes": [ { "id": 901, "vehicleId": 1, "courierId": 3, "stopCount": 14 } ]
}
```

`randomSeed` yanıtta **her zaman** döner: tohum olmadan sonuç tekrar üretilemez ve
tez ölçümü savunulamaz.

**Faz 4 eki (01.11.2026):**

- rota süresi (yol + teslim + depoya dönüş) deponun çalışma gününü (`max_route_duration_min`) aşamaz
- `excluded[].reason` için yeni değer: `EXCEEDS_WORKDAY` — depoya gidip dönmek bile güne sığmıyor
- `baseline` **null olabilir**: geliş sırasıyla olurlu çözüm kurulamazsa (sıkı çalışma günü)
  optimize koşu yine döner; `baselineError` sebebi, `savingsPct` / `distanceSavingsPct` null
- `GET /runs/{id}` ve `GET /routes/{id}` duraklarında `eta` dolu: plan günü + depo açılış saati
  (Europe/Istanbul) + yol ve önceki teslim süreleri

**Faz 3 sürümü (30.10.2026)** — Faz 2 notlarının yerini alır:

- gövde isteğe bağlı: `{ "algorithm": "ROUTEWISE" | "SAVINGS" | "GREEDY_NN" | "NAIVE",
  "vehicleId": 3, "randomSeed": 42, "warmStartFromRunId": 311 }`; varsayılan ROUTEWISE ve
  tüm aktif filo. `vehicleId` yalnızca o araçla planlar (tek araç senaryosu).
  `randomSeed` / `warmStartFromRunId` yalnızca ROUTEWISE ile; başkasıyla 400
- maliyet plan gününde geçerli `cost_parameters` satırıyla hesaplanır
- `totalCostTry` gerçek paradır: yakıt + sürücü + araç sabit gideri. `priorityPenalty`
  amaçtaki gecikme cezasıdır, para değildir ve maliyete eklenmez
- `savingsPct` TL maliyet üzerinden naive baseline'a göre; `distanceSavingsPct` korunur
- `randomSeed` ROUTEWISE koşusunda her zaman döner (verilmediyse üretilen); diğerlerinde null
- `GET /runs/{id}` rotalarında `totalFuelL`, `totalCostTry` ve `co2Kg` vardır; koşu özetlerinde
  (`GET /plans/{id}/runs`, optimize yanıtı) `totalCo2Kg`. CO₂ = yakıt × `routewise.emissions.co2-kg-per-fuel-l`
  (varsayılan 2,615 kg/L dizel) — planın tahminidir
- Koşu özetinde (`GET /plans/{id}/runs`, `GET /runs/{id}`) `windows: {stops, outside, offMinutes}`: saat aralıklı
  durak sayısı, planlanan varışı aralığın dışına düşen (erken ya da geç) durak sayısı ve toplam sapma (dk). Aralık
  dışı varışın cezası para değildir; maliyeti biraz yüksek bir koşunun neyi kazandığını gösterir

**Faz 2 sürümü (30.10.2026)** — tarihçe için:

- gövde isteğe bağlıdır: `{ "algorithm": "GREEDY_NN" | "NAIVE", "vehicleId": 2 }` —
  varsayılan `GREEDY_NN` ve en büyük kapasiteli aktif araç; diğer algoritmalar 400
- `totalCostTry`, `totalFuelL`, `randomSeed` **null** döner
- tasarruf **mesafe** üzerinden `distanceSavingsPct` adıyla döner. Maliyet bazlı
  `savingsPct` Faz 3'te eklenir; aynı adı şimdi mesafe için kullanmak anlamını sonradan
  sessizce değiştirirdi
- `excluded[]` — rotaya alınmayan kargolar: `{shipmentId, orderNumber, reason}`,
  `reason` = `ADDRESS_NOT_VERIFIED` (adres onaysız ya da onaydan sonra taşınmış),
  `NO_ROAD_NODE` (onaylı ama yol grafına hiç bağlanmamış — doğrulama akışı dışında
  yazılmış kayıt) veya `UNREACHABLE` (depoyla gidiş-dönüş yolu yok)
- `GET /runs/{id}` araç başına sıralı duraklar + GeoJSON `LineString` geometri döner;
  rota servisi erişilemezse duraklar yine gelir, `geometryAvailable: false` olur
- `POST /plans` aynı gün için idempotenttir: yeni plan 201, mevcut plan 200

## 9. Faz 1c kapsamı

Bu belge **sözleşmedir**; uçların gövdeleri Faz 2'den itibaren yazılır.

| Durum | İş |
|---|---|
| ✅ | Sözleşme yazıldı, ekran izlenebilirliği doğrulandı |
| ✅ | Ortak hata biçimi ve kod kataloğu |
| ✅ | Swagger/OpenAPI arayüzü açıldı |
| ✅ | Postman collection üretildi |
| ✅ Faz 2 | `/auth/**`, `/shipments/**`, `/addresses/**`, `/recipients/**`, `/vehicles` |
| ✅ Faz 2 (öne alındı) | `/plans` (aç/getir), `/plans/{id}/optimize` tek araç, `/plans/{id}/runs`, `/runs/{id}` |
| ✅ Faz 2 (öne alındı) | `/me/addresses` GET/POST/PUT — adres oluşturan başka uç yok, Faz 2 DoD'si bunu gerektiriyor |
| ✅ Faz 3 | çok araç + maliyet, `/plans/{id}/dispatch` (otomatik kurye ataması), `GET /routes/{id}` |
| ✅ Faz 4 | `/courier/route?date=&courierId=` (firma courierId ile okur), `/courier/stops/{id}`, `.../deliver`, `.../fail` `{reason}` |
| ✅ Faz 4 | `/me/shipments`, `/me/shipments/{id}`, `/me/notifications`, `/me/notifications/read` `{ids}` / `{all:true}` |
| ✅ Faz 5 (1. adım) | `/me/shipments/{id}/postpone` `{date}` — erteleme + yolda yeniden rotalama |
| ✅ Faz 5 | `/courier/route/changes?date=&since=&courierId=`, `/me/shipments/{id}/postpone` `{date}`, `/reroute/suggestions` (+ `/{id}/postpone`, `/{id}/keep`) |
| Faz 6 | `/compare/**`, `/analytics/**` |
