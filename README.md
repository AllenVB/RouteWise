# RouteWise

**Smart Dynamic Route & Fleet Optimization**

Lojistik Dağıtım Süreçlerinde Dinamik Rota ve Araç Optimizasyonu Sağlayan Akıllı Yazılım Sistemi

## Kısaca

Bandırma'da kargo dağıtan bir firma her sabah aynı soruyu sorar: hangi kurye hangi kargoları,
hangi sırayla götürsün ki yakıt, mesai ve araç en az harcansın? RouteWise bu planı kendi
algoritmasıyla kurar, gün içinde bir alıcı teslimatı ertelediğinde rotayı kuryenin altından
yeniden hesaplar ve ayın sonunda "geliş sırasıyla dağıtsaydık" durumuna göre ne kadar
kazandırdığını raporlar. Firma, kurye ve alıcı için üç ayrı ekranı vardır.

> **Durum:** Uygulama çalışıyor: sipariş girişi ve depo seçimi, rota optimizasyonu, kuryeye sevk,
> yolda yeniden rotalama, tasarruf raporları ve algoritma laboratuvarı. Bilinen eksikler:
> [docs/known-limitations.md](docs/known-limitations.md) · Yol planı: [docs/roadmap.md](docs/roadmap.md)

---

## Amaç

Kargo dağıtım süreçlerinde oluşan **yakıt, zaman ve araç kullanım maliyetlerini**
azaltmak amacıyla dinamik rota optimizasyonu gerçekleştiren bir yazılım sistemi
geliştirmek.

**Kapsam:** Bandırma içi kargo dağıtımı, üç dağıtım merkezi.

## Özgün Yanı

Sistem yalnızca en kısa rotayı bulmaz. Maliyet, rota hesaplandıktan *sonra* eklenen bir
rapor alanı değil, **amaç fonksiyonunun parçasıdır** — algoritmanın her kararını bu
değerler yönlendirir:

| Değişken | Rol |
|---|---|
| Araç kapasitesi | sert kısıt |
| Çalışma günü süresi | sert kısıt |
| Teslimat önceliği | ceza katsayısı |
| Mesafe · süre · yakıt · sürücü maliyeti | amaç fonksiyonu bileşenleri |

### Çözülen problem

**CVRP + maksimum rota süresi** — kapasiteli araç filosu, çalışma günü sınırı; üstüne
dağıtım sırasında **dinamik yeniden rotalama**.

**Üç dağıtım merkezi.** Sipariş girildiği anda fiyat/performans olarak en uygun ve yeri olan
depoya yönlendirilir ve orada depolanır: her depo için depo → adres → depo yolunun maliyeti
(o deponun araçlarının yakıtı + sürücü) ve süresi hesaplanır, ikisi en iyi depoya göre eşit
ağırlıkla tartılır; dolu depo atlanır. Her depo kendi siparişlerini kendi araçlarıyla,
kendi günlük planında dağıtır (`/firma/depolar`, Rota sayfasında depo seçimi).

**Otomatik strateji.** RouteWise'ın hedefi günün (deponun) kargo sayısından seçilir
(`routewise.goal-policy`): 5'in altı en düşük maliyet, gerisi fiyat öncelikli
fiyat/performans (%1 maliyet = %2 süre; arada kalınca ucuz olan seçilir). "En hızlı" hedef
(son dönen araç en erken dönsün) kendiliğinden seçilmez; `fast-above` verilirse yoğun günlerde açılır.
**Fiyat bütçesi:** saat aralığı ve öncelik cezası para değildir; RouteWise önce en ucuz rotayı
bulur, sonra bunları fiyatı en fazla %2 aşarak iyileştirir ve hiçbir zaman karşılaştırılan
yöntemlerin en ucuzundan pahalı çıkmaz.

Müşteri zaman penceresi **esnektir**: firma ya da alıcı sabah/öğle/akşam seçer, pencere
dışı varış amaç fonksiyonuna TL/saat ceza yazar (günlük planlamada sert pencere yok; sert
pencere yalnızca optimizer'da ve laboratuvar deneylerinde, VRPTW olarak). Depo başına kurye
başına durak sınırı ve İş Kanunu md. 68 molası, rotalar arası iş yükü farkına ceza ve adres
bazında öğrenilen teslim süresi de planlamaya girer; "Plan ve gerçek" ekranı ETA'ların
ne kadar tuttuğunu gösterir.

### Algoritma

Hazır çözücü (OR-Tools vb.) kullanılmaz; algoritma projeye özgü geliştirilir:

```
Clarke-Wright · en yakın komşu · geliş sırası  →  yerel arama  →  simulated annealing  →  yerel arama
        (çok başlangıçlı; en iyisi seçilir)                       (tohumlanmış)            (cilalama)
```

Yerel arama hamleleri: 2-opt, relocate, exchange, Or-opt, **2-opt\*** (iki rotanın
kuyruk takası) ve **araç takası** (karışık filoda rotayı ekonomik araca geçirir).
Simulated annealing bunlara ek olarak **boz ve yeniden kur** (yakın durak grubunu söküp
en ucuz yerlere yeniden ekleme) hamlesini kullanır. Hedef seçilebilir: maliyet, süre ya da
ikisi birlikte. Karşılaştırılan yöntemlerin çözümleri başlangıç olduğu için RouteWise seçilen
hedefte hiçbirinden kötü çıkmaz. Her hamlede kapasite ve maksimum rota süresi olurluluğu
kontrol edilir.

Çözüm kalitesi üç referansa karşı ölçülür: her koşuda hesaplanan **naive baseline**'a
göre tasarruf yüzdesi; küçük örneklerde kesin optimuma göre sapma (10 durağa kadar
**DFS-exhaustive**, saat aralığı, mola ve trafik yoksa 18 durağa kadar **Held-Karp** dinamik
programlaması); ve literatürün standart test setleri (aşağıda).

### Algoritma laboratuvarı

`/firma/laboratuvar` sayfası RouteWise'ı herkesin kullandığı test setlerinde rakip yöntemlerle
ölçer: CVRPLIB A seti (27 örnek, kanıtlı optimum) ve Solomon VRPTW seti (56 örnek, saat
aralıklı). Rakipler: geliş sırası, en yakın komşu, Clarke-Wright, küme önce-rota sonra, tabu
arama ve ALNS (literatürde güçlü bir yöntem). Farklar eşleştirilmiş Wilcoxon testiyle sınanır;
ablasyon (parçaları tek tek kapatma) ve Monte Carlo dayanıklılık (plan 1000 gürültülü günde
yürütülür) deneyleri de vardır. Sayfa canlı koşu da yaptırır.

Tam paketin sonuçları (3 tohum, 27.12.2026):

- **CVRP:** RouteWise optimumdan ortalama %1,50, ALNS %1,25 uzakta; fark istatistiksel olarak
  anlamlı değil. RouteWise diğer beş yöntemden anlamlı ölçüde iyi.
- **VRPTW:** ALNS anlamlı ölçüde daha iyi: en iyi bilinen çözümden ortalama 0,6 fazla araç
  kullanıyor, RouteWise 1,7. Sebep belli: RouteWise'da bütün bir rotayı söküp dağıtan adım yok.
- **Ablasyon:** Katkının asıl kaynağı tavlama ve yık-yeniden kur; diğer parçalar bu örneklerde
  ölçülebilir fark yaratmıyor.
- **Dayanıklılık:** %30 güvenlik payı c101'de zamanında varışı %68'den %95'e çıkarıyor, araç
  sayısı 10'dan 18'e çıkıyor.

Paketi yeniden üretmek: `python -m app.lab.suite` (ayrıntı: [python/README.md](python/README.md)).

## Mimari

| Bileşen | Teknoloji | Sorumluluk |
|---|---|---|
| **Backend** | Java 21 · Spring Boot 3.4+ | Veri sahipliği, domain, JWT, matris cache, ETA, raporlar |
| **Python servisi** | Python 3.12 · FastAPI | Optimizasyon algoritmaları + analiz (durumsuz, DB erişimi yok) |
| **Frontend** | React 19 · Vite · TypeScript · MapLibre | Üç rol için arayüz, harita, grafikler |
| **Veritabanı** | PostgreSQL 17.5 · PostGIS 3.5.2 · pgRouting 4.0.1 | İş verisi, coğrafi sorgular, yol grafı |

**Mesafe verisi için harici API kullanılmaz.** Bandırma OSM çıkartması kendi
veritabanımıza yüklenir; mesafe ve süre matrisi kendi Dijkstra implementasyonumuzla
bu graf üzerinden hesaplanır. Kota, API anahtarı ve internet bağımlılığı yoktur.

Ayrıntı: [docs/architecture.md](docs/architecture.md)

## Kurulum

### Gereksinimler
- Docker Desktop (çalışır durumda)
- Disk: ~10 GB (OSM verisi + veritabanı)

### Adımlar

```bash
cd infra
cp .env.example .env          # POSTGRES_PASSWORD değerini değiştir
docker compose up -d db
```

Veritabanı hazır olunca yol grafını kur (tek seferlik, ~619 MB indirme):

```bash
docker compose --profile tools run --rm dataprep all
```

Adımlar tek tek de çalıştırılabilir: `download` · `clip` · `load` · `export` · `verify`.
Ayrıntı: [infra/dataprep/README.md](infra/dataprep/README.md)

> **`docker compose down -v` çalıştırmayın.** Volume'ler 619 MB indirme ve dakikalarca
> süren import içerir; `-v` hepsini siler. Volume'süz `down` yeterlidir.

### Tüm servisleri çalıştır

Yol grafı kurulduktan sonra:

```bash
docker compose up -d
```

| Servis | Adres | İçerik |
|---|---|---|
| Frontend | http://localhost:5173 | React + Vite |
| Backend | http://localhost:8090 | Spring Boot — API taban yolu `/api/v1` |
| Swagger | http://localhost:8090/swagger-ui.html | OpenAPI arayüzü |
| Python | http://localhost:8000 | FastAPI — `/health` |
| Veritabanı | localhost:5440 | PostgreSQL + PostGIS + pgRouting |

> Portlar bu makinedeki diğer projelerle çakışmayacak şekilde seçildi
> (8080–8086 VTS'te, 5432 başka bir projede). `infra/.env` ile değiştirilebilir.

> Backend 8080 yerine **8090**'da yayınlanır; container içi port 8080'dir.
> Sebebi bu makinede 8080–8086 aralığının başka bir projeye ait olmasıdır.
> `infra/.env` içindeki `BACKEND_PORT` ile değiştirilebilir.

### Demo hesapları

Yalnızca yerel geliştirme içindir (`010-auth.sql`, test bağlamında yüklenmez). Üç hesabın parolası
aynıdır: `RouteWise!Dev2026`. Gerçek bir kurulumda ilk açılışta değiştirilmelidir.

| Rol | E-posta | Ana ekran |
|---|---|---|
| Firma | `firma@routewise.local` | Kargolar, adres doğrulama, planlama, karşılaştırma, raporlar |
| Kurye | `kurye@routewise.local` | Bugünkü rota, durak, rota değişiklikleri |
| Alıcı | `alici@routewise.local` | Kargolarım, adreslerim, bildirimler |

### Doğrulama

```bash
curl http://localhost:8090/api/v1/system/status
```

Yanıt hem backend'i hem Python servisini ve yüklenen yol grafını göstermelidir:
9.797 düğüm, 1.259,2 km.

### Testler, coverage ve lint

Hedefler: satır ≥ %80, dal ≥ %70. Üç kod tabanında da eşiğin altına düşmek komutu başarısız yapar.

| Kod tabanı | Test + coverage | Lint |
|---|---|---|
| Backend (JaCoCo) | `cd backend && gradle check` — rapor `build/reports/jacoco/test/html` | Derleyici: `-Xlint:deprecation,unchecked` uyarısız |
| Python (pytest-cov) | `cd infra && docker compose run --rm --no-deps python pytest -q --cov=app --cov-branch --cov-fail-under=80` | `ruff check .` (`python/ruff.toml`) |
| Frontend (Vitest v8) | `cd frontend && npm run coverage` | `npm run lint` + `npm run typecheck` |

Backend testleri Testcontainers ile gerçek PostgreSQL + PostGIS kullanır; Docker çalışıyor olmalı.
Gradle yüklü değilse Docker içinden:

```bash
cd backend && docker run --rm -v "$(pwd):/src" -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /src gradle:8.12-jdk21 gradle check --no-daemon
```

## Ekranlar

Yerel ortamda gerçek Bandırma yol grafı ve demo verisiyle alınmıştır.

**Algoritma karşılaştırması — yol bulma (F8).** Haritada iki nokta seçilir; Dijkstra, A*, BFS
ve DFS aynı düğüm çiftinde koşar. Mor çizgi DFS'in bulduğu ilk yoldur: 4,8 km'lik yolculuk için
123 km dolanır.

![Yol bulma karşılaştırması](docs/screenshots/f8-yol-bulma.jpg)

**Deney — anlamlılık testi (F8).** Tohumdan üretilen 30 senaryoda RouteWise kanıtlı optimumu
30/30 buldu; geliş sırası, en yakın komşu ve Clarke-Wright karşısında farklar anlamlı.

![Deney paneli](docs/screenshots/f8-deney.jpg)

**Tasarruf raporları (F9).** Sevk edilen planlar, aynı kargoların geliş sırasıyla karşılaştırılır;
Excel ve PDF olarak indirilir. **Tez paketi (ZIP)** aynı veriyi tez raporuna hazır verir: başlıksız
şekiller (PNG 300 dpi + SVG), tablolar (Türkçe Excel'e uygun CSV + LaTeX booktabs), sonuç cümleleri ve
şekil/tablo altyazıları (`sonuclar.md`).

![Tasarruf raporları](docs/screenshots/f9-raporlar.jpg)

## Proje yapısı

```
backend/      Spring Boot          (veri, iş kuralları, JWT, raporlar)
python/       FastAPI              (optimizasyon algoritmaları, laboratuvar)
frontend/     React + Vite         (firma, kurye ve alıcı ekranları)
infra/        Docker Compose + veri hattı
docs/         mimari, yol planı, analiz dokümanları
```

## Dokümantasyon

| Doküman | İçerik |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Sistem mimarisi — 16 bölüm, veri modeli dahil |
| [docs/known-limitations.md](docs/known-limitations.md) | Bilinen eksikler ve gelecek çalışma |
| [docs/demo-scenario.md](docs/demo-scenario.md) | Sunum için demo senaryosu. Backend her açılışta, o gün yoksa her şubeye 10 sabit sipariş yazar (`DEMO_ORDERS`); ek demo günü verisi `infra/demo/demo-day.sql` |
| [docs/roadmap.md](docs/roadmap.md) | Geliştirme yol planı — 8 faz, 14–18 hafta |
| [docs/api-contract.md](docs/api-contract.md) | API sözleşmesi — uçlar, hata kodları, yetki matrisi |
| [docs/RouteWise-Ekran-Wireframe.pdf](docs/RouteWise-Ekran-Wireframe.pdf) | 19 ekranlık arayüz wireframe |
| [docs/RouteWise-Detayli-Sistem-Analizi.pdf](docs/RouteWise-Detayli-Sistem-Analizi.pdf) | Görsel sistem analizi — 25 sayfa, ER diyagramı dahil |
| [docs/proposal.md](docs/proposal.md) | Orijinal proje önerisi |
| [infra/dataprep/README.md](infra/dataprep/README.md) | Veri hattı ve sınır poligonunun kaynağı |

## Başarı Kriterleri

1. Teslimat noktalarına göre otomatik ve optimize edilmiş rotaların oluşturulabilmesi
2. Teslimat bilgilerindeki değişikliklerde rotanın yeniden oluşturulabilmesi
3. Araç kapasitesi ve teslimat önceliklerinin rota planlamasına dahil edilebilmesi
4. Toplam mesafe ve tahmini yakıt tüketiminin hesaplanabilmesi
5. Optimize edilmiş rota ile standart rota arasındaki mesafe, süre ve maliyet farkının ölçülebilmesi
6. Gerçekleştirilen dağıtımlara ait verilerin saklanabilmesi
7. Haftalık, aylık ve yıllık tasarruf analizlerinin raporlanabilmesi
8. Sistemin farklı araç ve dağıtım senaryolarında çalıştırılabilmesi
9. Geleneksel rota planlamasına kıyasla ölçülebilir bir verimlilik artışı sağlanması
