# Bilinen Eksikler ve Gelecek Çalışma

Sistemin bilinçli olarak yapmadıkları ve bilinen sınırları. Her madde, neden böyle
olduğunu ve nasıl giderileceğini söyler. Tez raporunun "Sınırlılıklar ve Gelecek
Çalışma" bölümünün kaynağıdır.

## 1. Algoritma ve iddia sınırları

| Sınır | Neden | Gelecek çalışma |
|---|---|---|
| "RouteWise kanıtlı optimumda" iddiası yalnızca **tek araç ve ≤ 18 durak** için geçerli (DFS ≤ 10, Held-Karp ≤ 18; Held-Karp saat aralığı, mola ve trafikte koşmaz) | Held-Karp 2ⁿ·n² durumla 18 durakta yarım saniye, her ek durakta iki kattan fazla büyür; amaç saate bağlıysa alt küme değeri sıradan bağımsız değildir | Çok araçlı küçük örneklerde tam sayılı programlama (OR-Tools / CBC); büyüklerde standart test setlerindeki en iyi bilinen çözüme göre sapma (laboratuvar) |
| Deney senaryoları **sentetik** (gerçek yol grafı, rastgele nokta) | Yerel veritabanında yeterli gerçek teslimat geçmişi yok | Gerçek sevk geçmişinden örnekleme; mevsim / gün içi trafik farkı |
| Trafik **saat başına tek çarpan**: gün, mevsim, bölge ve yol sınıfı ayrımı yok; çarpan bacağın başladığı saatten alınır (saat sınırında FIFO garantisi yok) | Ölçüm yalnızca kapanış aralığı; veri azken daha ince ayrım gürültü öğrenir | Hafta içi/sonu ayrımı; bölge/yol sınıfı çarpanı; sürekli (parçalı doğrusal) hız profili |
| Trafik çarpanı **planlanan sırayla kapanan ardışık duraklardan** öğrenilir; kurye aradaki duraklarda mola verdiyse ya da bekledi ise aralık şişer | Canlı GPS yok; tek ölçüm dokunuş | En küçük kareler kesişimi kapıdaki süreyi ayırır; uç değerler için medyan tabanlı (Theil–Sen) eğim |
| Günlük planlamada zaman pencereleri yalnızca **esnek** (ceza); sert pencere ve erken varışta bekleme yalnızca optimizer'da ve laboratuvar deneylerinde (Solomon) | Sert pencerede gün kurulamayabilir; firmanın "geç kalsa da teslim et" tercihi bozulur | Planlama ekranında kargo başına sert/esnek seçimi |
| Laboratuvarda **genetik algoritma yok**; popülasyon tabanlı rakip yerine tabu arama ve ALNS seçildi | ALNS VRPTW literatüründe en güçlü tek-çözüm yöntemlerinden; GA'nın çaprazlama operatörü (OX/EAX) ayrı bir çalışma | Hibrit genetik arama (HGS, Vidal 2012) ile kıyas |
| RouteWise sert aralıkta **araç sayısını düşürmekte** ALNS'nin gerisinde (Solomon, 56 örnek: en iyi bilinenden ortalama 1,7 fazla araç, ALNS 0,6; araç ağırlıklı amaçta ALNS 43 örnekte daha iyi, Wilcoxon p < 0,0001) | Araç kapatmayı yalnız rastgele hamleler dener; bir rotanın bütün duraklarını söküp başkalarına dağıtan bir adım yok | ALNS'nin rota sökme operatörünü RouteWise'a almak; önce araç azaltma, sonra mesafe evresi |
| Laboratuvarın **canlı koşusu hızlı bütçeyle** (tam deneyin ~dörtte biri) | Backend'in optimizer okuma zaman aşımı 60 sn; Solomon'da tam bütçeli ALNS 20–50 sn | Canlı koşuyu deney gibi arka plan işine almak |
| Monte Carlo gürültüsü **bağımsız log-normal** (bacak, teslim, gün); trafik sıkışmasının bacaklar arası korelasyonu yok | Gerçek sevk geçmişi yetersiz | Öğrenilen saatlik trafikten ve ölçülen teslim sürelerinden örnekleme |
| Teslim süresi kurye dokunuşlarından **ölçülür**, yalnızca planlanan sırayla kapatılan ardışık duraklarda | Canlı GPS yok; sıra dışı kapanışta aradaki yol süresi bilinmez | Kurye uygulamasından varış anı (geofence) ile ölçüm |
| Mola, çalışma gününün ortasından sonraki **ilk teslimin ardından** verilir; yeri kurye seçemez | Kanunun "ortalama bir zamanda" kuralı; amaç fonksiyonu basit kalsın | Molayı yerel aramada taşınabilir bir durak gibi modellemek |
| Depo seçimi **sipariş anında**, sipariş başına (fiyat/performans); her depo kendi gününü ayrı planlar | Sipariş girerken anlık karar; depolar arası birlikte optimizasyon (MDVRP) ağır | Gün kapanışında MDVRP: depo ataması ile rotalar tek problemde |
| Depo kapasitesi **bugün depoda bekleyen** yükle denetlenir, teslim gününe göre değil | Paketler depoya geldiği an yer kaplar | Gün bazlı stok projeksiyonu (gelecek tarihli siparişler için ayrı alan) |
| Depo transferinde aktarma seferinin **araç günlük gideri** sayılmaz (yalnızca yakıt + sürücü süresi) | Aktarmayı kaynak deponun o gün zaten çalışan aracı yapar varsayımı | Ayrı servis aracı modeli; aktarma ile dağıtımın aynı araçla zincirlenmesi |
| "En hızlı" strateji ek aracı **bitişi ₺ başına 1,2 sn** öne çektiğinde çıkarır | Sabit ödünleşim (`objective.SECONDS_PER_TL`); firma başına ayar yok | Firmanın "1 saat erken bitiş kaç TL eder" tercihini ayardan almak |
| Deney ve tur karşılaştırma ekranları **merkez depodan** koşar | Algoritma karşılaştırması depodan bağımsız; tek depo tekrar üretilebilirliği korur | Deney kurulumuna depo seçimi |

## 2. Dinamik yeniden rotalama

| Sınır | Neden | Gelecek çalışma |
|---|---|---|
| Kuryenin konumu = **son kapattığı durak** (canlı GPS yok) | Mimari kararı (§4): kurye uygulamasında sürekli konum izni ve pil yükü | İsteğe bağlı konum bildirimi; yoksa bugünkü davranış |
| Bekleyen (debounce'lu) yeniden rotalamalar **bellekte** | Tek backend örneği; basitlik | Değişiklik zaten kalıcı (durak/kargo satırı); kuyruk Redis/RabbitMQ'ya taşınabilir. Sunucu yeniden başlarsa yalnızca sıra yeniden hesaplanmaz |
| Günlük limit dolunca (rota başına 10) kalan sıra korunur, **ETA'lar güncellenmez** | Kuryenin sırası sabit kalsın diye bilinçli | ETA'ları sıra değiştirmeden yeniden hesaplamak (yalnızca süre toplamı) |
| Yeniden rotalama sonrası `routes` satırındaki toplam mesafe/maliyet **güncellenmez** | Rota satırı planın ölçümüdür; sürülen taraf ayrı raporda (`/analytics/driven-cost`) kapanış sırasından türetilir | — |
| Kurye ekranı değişiklikleri **sorgulayarak** öğrenir (30 sn, hesaplama sürerken 2 sn) | Push altyapısı yok | Server-Sent Events / WebSocket |
| Firmanın bildirim kutusu yok; erteleme önerileri F5'te 10 sn'de bir sorulur | Bildirimler alıcı ve kurye için tasarlandı | Firma bildirim kutusu ya da e-posta |
| "Kurye yaklaşıyor" saati **son kapanıştaki gecikmeyi** sıradaki duraklara aynen taşır; kurye yoldayken güncellenmez | Canlı konum yok; tek ölçüm son dokunuş | Plan zaten öğrenilmiş trafikle yapılıyor; gecikmeyi kalan bacaklara saat çarpanıyla dağıtmak; isteğe bağlı canlı konum |
| Kapanış konumu **tarayıcının bildirdiğidir**; sahte konum uygulaması ya da kapalı konum izni engellenemez | Web uygulaması; cihaz doğrulaması yok | Konum yoksa ya da uzaktaysa fotoğraf/imza kanıtı istemek |
| Adrese uzaklık **kuş uçuşu** (haversine); yol ağı değil | Kanıt için yeterli, ucuz | Bina girişine göre ölçüm (giriş noktası kaydı) |

## 3. Analiz ve raporlar

| Sınır | Neden | Gelecek çalışma |
|---|---|---|
| Tasarruf **plan anındaki** maliyetle ölçülür; sürülen maliyet ayrı rapordadır | Plan ile sürülen rota ayrı kavramlar | Tasarruf raporuna "sürülen" sütunu |
| Sürülen yol **kapanış sırasından** yeniden kurulur (kendi yol grafımız, GPS izi değil); depodan ilk durağa ve son duraktan dönüş **serbest akış** sayılır; ulaşılamayan durak da gidilmiş sayılır | Canlı GPS yok; depodan çıkış ve dönüş dokunulmaz | Depodan çıkış/dönüş dokunuşu; isteğe bağlı konum izi |
| CO₂ **yakıttan tahmindir**: yakıt = km × aracın L/100 km'si, tek katsayı (varsayılan dizel 2,615 kg/L); rölanti, yük, eğim ve sürüş biçimi girmez | Araç telemetrisi yok | Araç tipine göre katsayı (benzin, elektrik); yük ve hızla değişen tüketim modeli |
| Saat aralığı kapasitesi **yaklaşık**: araç × aralık süresi × kullanım ÷ durak başı süre; aralıksız kargolar ve depo uzaklığı ayrı hesaplanmaz. İki alıcı son yeri aynı anda alırsa ikisi de kabul edilebilir (kilit yok); firma dolu aralığı bilerek atayabilir | Esnek aralık zaten söz değil; kapasite fazla sözü önler, katı rezervasyon değildir | Gün planından (öngörülen rotalar) aralık başına gerçek doluluk; satır kilidiyle rezervasyon |
| Teslim günü olmayan kargo saat aralığı **kapasitesine sayılmaz** ve kendisi sınırlanmaz | Hangi güne düşeceği plana kadar belli değil | Plan oluşunca ilgili günün kapasitesini yeniden denetlemek |
| Deneyler arka planda, **bellek içi** tek iş parçacığında; sunucu yeniden başlarsa deney FAILED olur | Deney nadir ve tohumla yeniden üretilebilir | Kalıcı iş kuyruğu; yarıda kalan deneyi kaldığı senaryodan sürdürmek |
| Ters geocoding **sokak düzeyinde** (en yakın isimli yol), bina numarası yok | Harici servis kullanılmıyor (mimari karar) | Self-hosted Nominatim |

## 4. Mühendislik

| Sınır | Neden | Gelecek çalışma |
|---|---|---|
| **CI yok**; testler, coverage ve lint yerelde koşuluyor | Proje tek geliştiricili; bütçe | GitHub Actions: üç test paketi + coverage eşiği + lint; Testcontainers için Docker'lı runner |
| Formatter (spotless, prettier, ruff format) ve mypy **yok** | İlk çalıştırma binlerce satırlık biçim diff'i getirir | Ayrı, yalnızca biçim değiştiren bir commit'le eklemek; mypy'ı modül modül açmak |
| Python test ve lint araçları çalışma imajına da kuruluyor | Tek `requirements.txt` | `requirements-dev.txt` ayrımı |
| `typescript-eslint` 8.72.2'nin getirdiği `minimatch` için orta seviye audit uyarısı (yalnızca geliştirme aracı) | Düzelten 8.73.0 sürüm seçme kuralımız için henüz çok yeni | 8.73.0 iki haftayı doldurunca yükseltmek |
| Harita bileşeni (`MapView`) birim testinde yok | MapLibre WebGL ister, jsdom'da çalışmaz. Bu yüzden maplibre 6 yükseltmesinde rota çizgilerinin kaybolması (worker adresi) testlerde değil, elle ekran kontrolünde bulundu | Playwright ile uçtan uca harita testleri (çizgi katmanında özellik sayısı) |
| Tek backend örneği varsayımı (bellek içi debounce ve deney) | Basitlik | Yatay ölçek için kuyruk ve dağıtık kilit |
| Yerel demoda giriş ekranı atlanır (`DEMO_LOGIN`, compose'ta varsayılan açık) | Sunum ve geliştirme kolaylığı | Gerçek kurulumda `DEMO_LOGIN=false` (uygulama varsayılanı kapalı) |
