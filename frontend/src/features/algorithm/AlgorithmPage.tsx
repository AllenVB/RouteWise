import { Link } from 'react-router';

/** Karşılaştırılan yöntemler: ne yapar, nerede kalır — tek cümle. */
const RIVALS: { name: string; does: string; limit: string }[] = [
  { name: 'Rastgele rota (geliş sırası)', does: 'Siparişleri girildiği sırayla dizer.', limit: 'Hiç optimizasyon yok; kıyas tabanı.' },
  { name: 'En yakın komşu', does: 'Hep en yakın noktaya gider.', limit: 'Sona pahalı dönüşler kalır.' },
  { name: 'Clarke-Wright', does: 'Yakın noktaları aynı turda birleştirir.', limit: 'Kurduğunu bir daha düzeltmez.' },
];

/** RouteWise'ın kullandığı hamleler. */
const MOVES: { name: string; what: string }[] = [
  { name: '2-opt', what: 'Kesişen iki yolu düzeltir.' },
  { name: 'Relocate / Or-opt', what: 'Bir ya da birkaç durağı başka yere ya da araca taşır.' },
  { name: 'Exchange', what: 'İki durağın yerini değiştirir.' },
  { name: '2-opt*', what: 'İki aracın rotalarının sonlarını takas eder.' },
  { name: 'Araç takası', what: 'Rotayı daha ucuz araca verir.' },
  { name: 'Yık ve yeniden kur', what: 'Birkaç yakın durağı söküp en ucuz yerlere geri koyar.' },
];

/**
 * Algoritma mantığı: RouteWise neyi, nasıl ve diğer yöntemlerden farklı olarak ne yapar.
 * Kısa ve sunuma uygun; ayrıntı python/app/vrp/routewise.py'de.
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
          <p>Günün siparişlerini araçlara dağıtmak ve her aracın durak sırasını bulmak; araç kapasitesi ve 9 saatlik mesai aşılmaz.</p>
          <p className="muted">Maliyet = yakıt + sürücü ücreti + araç günlük gideri. Mesafeler gerçek Bandırma yollarından.</p>
        </section>

        <section className="card stack" aria-label="RouteWise nasıl çalışır">
          <h2>RouteWise nasıl çalışır</h2>
          <ol className="steps">
            <li><b>Başla:</b> üç rakibin çözümünü kurar, en iyisini seçer.</li>
            <li><b>İyileştir:</b> aşağıdaki hamleleri işe yaradıkça uygular.</li>
            <li><b>Tuzaktan çık:</b> tavlama, arada bir kötü hamleyi de kabul edip daha iyisini arar.</li>
            <li><b>Cilala:</b> en iyi çözüme son bir kez hamleleri uygular.</li>
          </ol>
          <p className="muted">Hamleler — her biri kapasite ve mesai kuralına uyar:</p>
          <div className="table-wrap">
            <table aria-label="Hamleler">
              <thead><tr><th>Hamle</th><th>Ne yapar</th></tr></thead>
              <tbody>{MOVES.map((m) => <tr key={m.name}><td className="nowrap"><b>{m.name}</b></td><td>{m.what}</td></tr>)}</tbody>
            </table>
          </div>
        </section>

        <section className="card stack" aria-label="Diğerlerinden farkı">
          <h2>Diğer yöntemlerden farkı</h2>
          <p className="muted">Rakipler tek seferde kurar; RouteWise onların çözümünden başlayıp iyileştirir.</p>
          <div className="table-wrap">
            <table aria-label="Karşılaştırılan yöntemler">
              <thead><tr><th>Yöntem</th><th>Ne yapar</th><th>Zayıf yanı</th></tr></thead>
              <tbody>
                {RIVALS.map((r) => <tr key={r.name}><td><b>{r.name}</b></td><td>{r.does}</td><td>{r.limit}</td></tr>)}
                <tr className="selected">
                  <td><b>RouteWise</b></td>
                  <td>Üç çözümden başlar, hamlelerle ve tavlamayla iyileştirir.</td>
                  <td>Birkaç saniye hesap süresi.</td>
                </tr>
              </tbody>
            </table>
          </div>
          <ul className="facts">
            <li><b>Asla geride kalmaz:</b> rakiplerin çözümünden başladığı için en kötü ihtimalle onlara eşittir.</li>
            <li><b>Gerçek maliyete bakar:</b> mesafe değil; yakıt, sürücü ve araç giderini birlikte küçültür.</li>
          </ul>
        </section>

        <section className="card stack" aria-label="Otomatik strateji">
          <h2>Otomatik strateji</h2>
          <ul className="facts">
            <li><b>5'ten az kargo → en tasarruflu:</b> en düşük maliyet.</li>
            <li><b>5 ve daha fazla kargo → fiyat / performans, fiyat öncelikli:</b> %1 maliyet %2 süreye denk; arada kalınca ucuz olan seçilir.</li>
            <li><b>Fiyat bütçesi:</b> önce en ucuz rota bulunur; süre ve teslimat saatleri fiyat en fazla %2 artarak iyileştirilir. RouteWise karşılaştırılan yöntemlerin en ucuzundan pahalı çıkmaz.</li>
            <li><b>En hızlı</b> kendiliğinden seçilmez; yalnızca sunucu ayarıyla (<code>fast-above</code>) açılır.</li>
          </ul>
        </section>

        <section className="card stack" aria-label="Kesin yöntemler ve laboratuvar">
          <h2>Kesin yöntemler ve laboratuvar</h2>
          <p>
            Küçük turlarda kesin en iyi çözümle ölçülür (DFS 10, Held-Karp 18 durağa kadar). Büyük problemlerde
            RouteWise, literatürün hazır problemlerinde güçlü rakiplerle yarışır.
          </p>
          <p><Link to="/firma/laboratuvar">Algoritma laboratuvarına git →</Link></p>
        </section>

        <section className="card stack" aria-label="Depo yönlendirme">
          <h2>Depo yönlendirme</h2>
          <p>Sipariş girilince en ucuz ve en hızlı ulaşan, <b>yeri olan</b> depoya gider; her depo kendi araçlarıyla dağıtır.</p>
        </section>
      </div>
    </>
  );
}
