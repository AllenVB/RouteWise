# Demo Senaryosu

Sunumda canlı gösterim için, yaklaşık 12 dakika. Üç rol, bir gün: planlama, yolda
değişiklik, karşılaştırma ve rapor. Her adımda ekranda ne görüleceği ve hangi
sorunun cevabının verildiği yazılıdır.

## Hazırlık (sunumdan önce, bir kez)

1. Servisler çalışıyor ve yol grafı yüklü olmalı (README → Kurulum). Kontrol:
   `curl http://localhost:8090/api/v1/system/status` — 9.797 düğüm görünmeli.
2. Demo günü verisini yükle. Bu komut 14 yeni kargo ekler: adresleri gerçek Bandırma
   yol düğümleridir, hepsi doğrulanmış ve yola bağlıdır. Ayrıca 2 demo kurye ve 5 demo
   alıcı ekler. Hiçbir şey silmez; her çalıştırmada yeni bir kargo grubu ekler.

   ```bash
   cd infra
   docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1' < demo/demo-day.sql
   ```
3. Üç tarayıcı sekmesi aç (ya da biri gizli pencere), parola hepsinde `RouteWise!Dev2026`:
   `firma@routewise.local`, `kurye@routewise.local`, `alici@routewise.local`.
4. Deney panelinde tamamlanmış bir deney olsun (F8 → Deney → 30 senaryo, tohum 2026; ~4,5 dk).
   Canlıda beklememek için sunumdan önce koş.

## Akış

| # | Rol / ekran | Yapılacak | Gösterilen | Cevaplanan soru |
|---|---|---|---|---|
| 1 | Firma · Kargolar | Bugün bekleyen kargoları göster | 14 kargo, öncelik ve ağırlık | Girdi ne? |
| 2 | Firma · Adres doğrulama | Haritada bir adresi aç | Dört otomatik kontrol: hizmet alanı, yola uzaklık, sokak adı, aykırı değer | Yanlış işaretlenmiş adres rotaya nasıl giremez? |
| 3 | Firma · Karşılaştırma → Seviye 2 | Bugünün planında ≤ 10 kargo seç, karşılaştır | 5 algoritma, kesin arama referans, RouteWise %0 | RouteWise optimuma ne kadar yakın? |
| 4 | Firma · Rota planlama | Bugünün planını aç, RouteWise ile optimize et | Harita üzerinde renkli rotalar, naive'e göre TL tasarruf (provada %33) | Ne kadar kazandırıyor? |
| 5 | Firma · Rota planlama | Kuryelere sevk et | Rota kuryeye düşer | — |
| 6 | Kurye · Bugünkü rotam | Rotayı ve haritayı göster, ilk durağı **Teslim edildi** yap | Durak listesi, ETA'lar | Kurye ne görür? Konumu nereden biliniyor? (son kapanan durak, GPS yok) |
| 7 | Alıcı · Kargolarım | Yoldaki kargoyu aç, **Başka gün gelsin** → yarın | Uyarı: "kurye bugün size uğramaz" | Alıcı dağıtım sırasında ne yapabilir? |
| 8 | Kurye · Bugünkü rotam | Sayfayı izle | "Rota yeniden hesaplanıyor…" → "Rota değişti" bandı, **Ne değişti?** ekranı: çıkan durak ve sebebi | Rota kuryenin altından nasıl değişir, kurye nasıl haberdar olur? |
| 9 | Firma · Karşılaştırma → Seviye 1 | Haritada iki nokta seç | Dijkstra/A* aynı yol, BFS daha uzun, DFS dolanır (provada 4,8 km'ye 123 km) | Neden en kısa yol algoritması önemli? |
| 10 | Firma · Karşılaştırma → Deney | Tamamlanmış deneyi göster | İddia cümlesi, sapma tablosu, Wilcoxon p < 0,0001 | Sonuç istatistiksel olarak anlamlı mı? |
| 11 | Firma · Raporlar | Aylık dönemi göster, **PDF indir** | Tasarruf grafiği; PDF'in 3 sayfası | Yönetime ne raporlanır? |

## Prova notları (27.11.2026, yerel ortam)

- Tur karşılaştırması (10 kargo): NAIVE %28,6 · GREEDY_NN %2,5 · SAVINGS %1,8 · RouteWise %0 (optimum).
- Optimizasyon 1,1 sn; 526 TL, naive 786 TL — %33,1 tasarruf; tek araç yetti.
- Erteleme sonrası rota ~1 sn içinde yeniden hesaplandı; kuryeye `ALICI_ERTELEDI` sebebiyle düştü.
- Adres doğrulanmamış eski kargolar optimizasyonda "dışarıda" listelenir: beklenen davranış,
  sunumda adres doğrulamanın neden önemli olduğunu göstermek için kullanılabilir.

## Sık sorulabilecekler

- **Neden harici harita API'si yok?** Mesafe ve süre kendi yol grafımızdan, kendi Dijkstra'mızla;
  kota, anahtar ve internet bağımlılığı yok (mimari §7).
- **"Optimum" iddiası nereye kadar geçerli?** Tek araç, ≤ 10 durak; daha büyük örneklerde
  referans bulunan en iyi çözümdür ve ekran bunu açıkça yazar (`known-limitations.md` §1).
- **Aynı plan iki kez farklı sonuç verir mi?** Hayır: SA tohumludur; tohum sonuçla birlikte
  saklanır ve matris önbelleği ilk ve sonraki koşuda aynı değerleri verir.
