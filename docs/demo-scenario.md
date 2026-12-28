# Demo Senaryosu

Sunumda canlı gösterim için, yaklaşık 14 dakika. Üç rol, bir gün: planlama, yolda
değişiklik, karşılaştırma, rapor ve son olarak standart test setlerinde laboratuvar. Her adımda ekranda ne görüleceği ve hangi
sorunun cevabının verildiği yazılıdır.

## Hazırlık (sunumdan önce, bir kez)

1. Servisler çalışıyor ve yol grafı yüklü olmalı (README → Kurulum). Kontrol:
   `curl http://localhost:8090/api/v1/system/status` — 9.797 düğüm görünmeli.
2. Günün siparişleri kendiliğinden gelir: backend her açılışta, o gün için yoksa her şubeye
   (Merkez, Batı, Doğu) 10 sabit sipariş yazar (`backend/src/main/resources/demo/demo-orders.json`).
   Adresler gerçek Bandırma sokaklarıdır, doğrulanmış ve yola bağlıdır; her şubede üç sipariş
   saat aralıklıdır (09–12, 12–15, 15–18). Sunum sabahı backend'i yeniden başlatmak yeter:
   `docker compose restart backend`. Kapatmak için `DEMO_ORDERS=false`. Hiçbir şey silmez;
   aynı gün ikinci açılışta eklemez.

   İsteğe bağlı, kurye ve alıcı adımları için: aşağıdaki komut 14 kargo daha, 2 demo kurye ve
   5 demo alıcı ekler. Her çalıştırmada yeni bir kargo grubu ekler.

   ```bash
   cd infra
   docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1' < demo/demo-day.sql
   ```
3. Üç tarayıcı sekmesi aç (ya da biri gizli pencere), parola hepsinde `RouteWise!Dev2026`:
   `firma@routewise.local`, `kurye@routewise.local`, `alici@routewise.local`.
4. Deney panelinde tamamlanmış bir deney olsun (F8 → Deney → 30 senaryo, tohum 2026; ~4,5 dk).
   Canlıda beklememek için sunumdan önce koş.
5. Laboratuvar sayfası (`/firma/laboratuvar`) en üstte **Kısaca sonuç** kutusunu göstermeli: hazır
   sonuç dosyası repoda (`python/app/lab/results/lab-results.json`). Kutu yoksa dosya eksiktir.

## Akış

| # | Rol / ekran | Yapılacak | Gösterilen | Cevaplanan soru |
|---|---|---|---|---|
| 1 | Firma · Kargolar | Bugün bekleyen kargoları göster | Her şubede 10 sipariş, ağırlık ve saat aralığı | Girdi ne? |
| 2 | Firma · Adres doğrulama | Haritada bir adresi aç | Dört otomatik kontrol: hizmet alanı, yola uzaklık, sokak adı, aykırı değer | Yanlış işaretlenmiş adres rotaya nasıl giremez? |
| 3 | Firma · Karşılaştırma → Seviye 2 | Bugünün planında ≤ 10 kargo seç, karşılaştır | 5 algoritma, kesin arama referans, RouteWise %0 | RouteWise optimuma ne kadar yakın? |
| 4 | Firma · Rota planlama | Şube seç, **1. Rota oluştur**, sonra **2. Optimize et** | Önce geliş sırasıyla rota, sonra RouteWise. Butonun hemen altında yeşil (avantaj), kırmızı (dezavantaj), gri (aynı) kutular: maliyet, mesafe, toplam süre, bitiş, araç, CO₂ | Ne kadar kazandırıyor, neyden veriyor? |
| 4a | Firma · Sipariş ver / Aktarım | Aynı şubeye bir sipariş ekle ya da bir siparişi başka şubeye aktar, rota ekranına dön | Sarı uyarı: "Rota oluşturulduktan sonra siparişler değişti"; **Rotayı güncelle ve yeniden optimize et** | Sonradan gelen sipariş rotaya nasıl girer? (otomatik değil: firma onaylar) |
| 5 | Firma · Rota planlama | Kuryelere sevk et | Rota kuryeye düşer | — |
| 6 | Kurye · Bugünkü rotam | Rotayı ve haritayı göster, ilk durağı **Teslim edildi** yap | Durak listesi, ETA'lar | Kurye ne görür? Konumu nereden biliniyor? (son kapanan durak, GPS yok) |
| 7 | Alıcı · Kargolarım | Yoldaki kargoyu aç, **Başka gün gelsin** → yarın | Uyarı: "kurye bugün size uğramaz" | Alıcı dağıtım sırasında ne yapabilir? |
| 8 | Kurye · Bugünkü rotam | Sayfayı izle | "Rota yeniden hesaplanıyor…" → "Rota değişti" bandı, **Ne değişti?** ekranı: çıkan durak ve sebebi | Rota kuryenin altından nasıl değişir, kurye nasıl haberdar olur? |
| 9 | Firma · Karşılaştırma → Seviye 1 | Haritada iki nokta seç | Dijkstra/A* aynı yol, BFS daha uzun, DFS dolanır (provada 4,8 km'ye 123 km) | Neden en kısa yol algoritması önemli? |
| 10 | Firma · Karşılaştırma → Deney | Tamamlanmış deneyi göster | İddia cümlesi, sapma tablosu, Wilcoxon p < 0,0001 | Sonuç istatistiksel olarak anlamlı mı? |
| 11 | Firma · Raporlar | Aylık dönemi göster, **PDF indir** | Tasarruf grafiği; PDF'in 3 sayfası | Yönetime ne raporlanır? |
| 12 | Firma · Laboratuvar | **Kısaca sonuç** kutusunu oku; aşağıda **Canlı koşu**'da A-n32-k5'i önce RouteWise, sonra ALNS ile koştur (birkaç saniye) | Dört-beş cümlelik sonuç; rotaların çizimi ve optimumdan sapma (provada ALNS %5,6, hızlı bütçe) | Literatürün standart setlerinde ne kadar iyi, nerede geride? |

## Prova notları (27.11.2026, yerel ortam)

- Tur karşılaştırması (10 kargo): NAIVE %28,6 · GREEDY_NN %2,5 · SAVINGS %1,8 · RouteWise %0 (optimum).
- Optimizasyon 1,1 sn; 526 TL, naive 786 TL — %33,1 tasarruf; tek araç yetti.
- Erteleme sonrası rota ~1 sn içinde yeniden hesaplandı; kuryeye `ALICI_ERTELEDI` sebebiyle düştü.
- Adres doğrulanmamış eski kargolar optimizasyonda "dışarıda" listelenir: beklenen davranış,
  sunumda adres doğrulamanın neden önemli olduğunu göstermek için kullanılabilir.

## Sık sorulabilecekler

- **Neden harici harita API'si yok?** Mesafe ve süre kendi yol grafımızdan, kendi Dijkstra'mızla;
  kota, anahtar ve internet bağımlılığı yok (mimari §7).
- **"Optimum" iddiası nereye kadar geçerli?** Tek araç; 10 durağa kadar her durumda (DFS), saat
  aralığı, mola ve trafik yoksa 18 durağa kadar (Held-Karp). Daha büyük örneklerde referans
  bulunan en iyi çözümdür ve ekran bunu açıkça yazar (`known-limitations.md` §1).
- **RouteWise neden saat aralıklı testte ALNS'nin gerisinde?** Fazla araç kullanıyor: bütün bir
  rotayı söküp duraklarını başka araçlara dağıtan adımı yok; ALNS'de var. CVRP'de fark anlamlı
  değil. Zayıflık ölçülerek bulundu ve `known-limitations.md`'de çözüm yoluyla birlikte yazılı.
- **"Fark kanıtlanamadı" eşit mi demek?** Hayır: test tek yönlü; adayın daha iyi olduğu
  gösterilemedi demek.
- **Aynı plan iki kez farklı sonuç verir mi?** Hayır: SA tohumludur; tohum sonuçla birlikte
  saklanır ve matris önbelleği ilk ve sonraki koşuda aynı değerleri verir.
