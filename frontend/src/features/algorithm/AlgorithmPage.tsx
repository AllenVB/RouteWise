import { Link } from 'react-router';

/** Karşılaştırılan yöntemler: ne yapar, nerede kalır. */
const RIVALS: { name: string; does: string; limit: string }[] = [
  { name: 'Rastgele rota (geliş sırası)', does: 'Siparişleri girildiği sırayla araçlara dizer.', limit: 'Hiç optimizasyon yok; karşılaştırma tabanı.' },
  { name: 'En yakın komşu', does: 'Her adımda en yakın teslim noktasına gider.', limit: 'Açgözlü: başta iyi görünen seçim sonda pahalı dönüşler bırakır.' },
  { name: 'Clarke-Wright', does: 'İki noktayı aynı turda birleştirmenin kazandırdığı mesafeye göre rotaları birleştirir.', limit: 'Tek geçişte kurar, kurduğunu bir daha düzeltmez; araç sabit giderini ve süreyi gözetmez.' },
];

/** RouteWise'ın kullandığı hamleler. */
const MOVES: { name: string; what: string }[] = [
  { name: '2-opt', what: 'Rotada kesişen iki yolu düzeltir (bir bölümü ters çevirir).' },
  { name: 'Relocate / Or-opt', what: 'Bir ya da birkaç ardışık durağı başka yere, gerekirse başka araca taşır.' },
  { name: 'Exchange', what: 'İki durağın yerini değiştirir.' },
  { name: '2-opt*', what: 'İki aracın rotalarının kuyruklarını takas eder.' },
  { name: 'Araç takası', what: 'Bütün bir rotayı daha ucuz ya da boştaki araca verir.' },
  { name: 'Yık ve yeniden kur', what: 'Birbirine yakın 3–8 durağı söküp her birini en ucuz yere geri yerleştirir.' },
];

/**
 * Algoritma mantığı: RouteWise neyi, nasıl ve diğer yöntemlerden farklı olarak ne yapar.
 * Metin koddaki akışla birebir: python/app/vrp/routewise.py.
 */
export function AlgorithmPage() {
  return (
    <>
      <div className="page-head">
        <div>
          <h1>Algoritma mantığı</h1>
          <p className="muted">RouteWise ne yapar, diğer yöntemlerden farkı ne.</p>
        </div>
      </div>

      <div className="stack">
        <section className="card stack" aria-label="Problem">
          <h2>Çözülen problem</h2>
          <p>
            Günün siparişlerini deponun araçlarına dağıtıp her aracın durak sırasını belirlemek. Kısıtlar: <b>araç
            kapasitesi</b> ve <b>9 saatlik çalışma günü</b> aşılamaz.
          </p>
          <p>
            Maliyet = <b>yakıt</b> (mesafe × aracın kendi tüketimi × yakıt fiyatı) + <b>sürücü</b> (saat ücreti) +
            kullanılan her aracın <b>günlük sabit gideri</b>. Mesafe ve süre kuş uçuşu değil, gerçek Bandırma yol ağından gelir.
          </p>
        </section>

        <section className="card stack" aria-label="RouteWise nasıl çalışır">
          <h2>RouteWise nasıl çalışır</h2>
          <ol className="steps">
            <li><b>Çoklu başlangıç.</b> Clarke-Wright, en yakın komşu ve geliş sırası çözümlerini kurar, her birini iyileştirir, en iyisinden devam eder.</li>
            <li><b>Yerel arama.</b> Aşağıdaki hamleleri iyileşme kalmayana kadar uygular.</li>
            <li><b>Benzetilmiş tavlama.</b> 20 000 adımda rastgele hamle dener; başta arada bir kötü hamleyi de kabul eder, böylece yerel tuzaktan çıkar, sonra giderek seçici olur.</li>
            <li><b>Son cilalama.</b> Bulunan en iyi çözüme yeniden yerel arama.</li>
          </ol>
          <div className="table-wrap">
            <table aria-label="Hamleler">
              <thead><tr><th>Hamle</th><th>Ne yapar</th></tr></thead>
              <tbody>{MOVES.map((m) => <tr key={m.name}><td className="nowrap"><b>{m.name}</b></td><td>{m.what}</td></tr>)}</tbody>
            </table>
          </div>
          <p className="muted">Her hamle kapasite ve çalışma günü kısıtına karşı denetlenir; kısıtı bozan hamle uygulanmaz.</p>
        </section>

        <section className="card stack" aria-label="Diğerlerinden farkı">
          <h2>Diğer yöntemlerden farkı</h2>
          <div className="table-wrap">
            <table aria-label="Karşılaştırılan yöntemler">
              <thead><tr><th>Yöntem</th><th>Ne yapar</th><th>Nerede kalır</th></tr></thead>
              <tbody>
                {RIVALS.map((r) => <tr key={r.name}><td><b>{r.name}</b></td><td>{r.does}</td><td>{r.limit}</td></tr>)}
                <tr className="selected">
                  <td><b>RouteWise</b></td>
                  <td>Bu üç çözümden başlar, araçlar arası hamlelerle ve tavlamayla iyileştirir.</td>
                  <td>Yalnızca hesap süresi: birkaç saniye.</td>
                </tr>
              </tbody>
            </table>
          </div>
          <ul className="facts">
            <li><b>Asla geride kalmaz:</b> rakiplerin çözümleri RouteWise'ın başlangıç adaylarıdır; sonuç seçilen ölçüde en kötü ihtimalle onlara eşittir.</li>
            <li><b>Gerçek maliyeti küçültür:</b> yalnızca mesafeyi değil yakıt, sürücü saati ve araç sabit giderini birlikte; gerekirse daha az ya da daha ucuz araç kullanır.</li>
            <li><b>Karma filoyu bilir:</b> her aracın kendi tüketimi ve sabit gideri ayrı hesaplanır, rota doğru araca verilir.</li>
          </ul>
        </section>

        <section className="card stack" aria-label="Otomatik strateji">
          <h2>Otomatik strateji</h2>
          <p>RouteWise neyi küçülteceğini günün kargo sayısına göre seçer:</p>
          <ul className="facts">
            <li><b>5'ten az kargo → en tasarruflu:</b> öncelik en düşük maliyet.</li>
            <li><b>5 ve daha fazla kargo → fiyat / performans, fiyat öncelikli:</b> maliyet ve süre, rakiplerin en iyisine göre yüzde olarak tartılır; %1 maliyet %2 süreye denk. Arada kalınca ucuz olan seçilir: %1 ucuzluk için süre en fazla %2 uzayabilir.</li>
            <li><b>En hızlı</b> (gün en erken bitsin; gerekirse ek araç) kendiliğinden seçilmez, çünkü müşterinin ilk baktığı ölçü maliyettir. Sunucu ayarında üst eşik verilirse (<code>fast-above</code>) çok yoğun günlerde devreye girer.</li>
          </ul>
          <p><b>Fiyat bütçesi:</b> RouteWise önce en ucuz rotayı bulur; teslimat saatlerini ve süreyi ancak fiyatı en fazla %2 aşarak iyileştirir. Hiçbir zaman karşılaştırılan yöntemlerin en ucuzundan pahalı çıkmaz.</p>
          <p className="muted">Diğer yöntemler her zaman maliyete göre koşar; karşılaştırma tabanı değişmez.</p>
        </section>

        <section className="card stack" aria-label="Kesin yöntemler ve laboratuvar">
          <h2>Kesin yöntemler ve laboratuvar</h2>
          <p>
            Küçük turlarda RouteWise gerçek optimumla ölçülür: <b>kesin arama (DFS)</b> 10 durağa, <b>Held-Karp</b>
            (dinamik programlama) 18 durağa kadar optimumu kanıtlar. Büyük örneklerde karşılaştırma literatürün standart
            test setleriyle yapılır: CVRPLIB ve Solomon örneklerinde ALNS, tabu arama ve küme önce-rota sonra
            yöntemleriyle yan yana, ablasyon, anlamlılık testi ve Monte Carlo dayanıklılık analiziyle.
          </p>
          <p><Link to="/firma/laboratuvar">Algoritma laboratuvarına git →</Link></p>
        </section>

        <section className="card stack" aria-label="Depo yönlendirme">
          <h2>Depo yönlendirme</h2>
          <p>
            Üç depo var. Sipariş girildiği anda her depo için <b>depo → adres → depo</b> yolunun maliyeti (o deponun
            araçlarıyla) ve süresi hesaplanır; ikisi birlikte en iyi olan ve <b>yeri olan</b> depo seçilir. Dolu depo
            atlanır. Her depo kendi siparişlerini kendi araçlarıyla dağıtır.
          </p>
        </section>
      </div>
    </>
  );
}
