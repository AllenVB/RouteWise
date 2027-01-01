import { ApiError } from '../../lib/apiClient';
import { useLabResults } from './api';
import { LabHeadline } from './LabHeadline';
import { LabResults } from './LabResults';
import { LiveRobustness, LiveRun } from './LabLive';

/** Laboratuvardaki teknikler: ne yapar, neden eklendi — tek cümle (python/app/lab, app/vrp). */
const TECHNIQUES: { key: string; name: string; what: string; why: string }[] = [
  {
    key: 'A', name: 'Standart test setleri',
    what: 'Herkesin kullandığı hazır problemler: CVRPLIB A (27) ve Solomon (56, saat aralıklı).',
    why: 'Sonucu kendi örneklerimizle değil, bilinen en iyi çözümlerle kıyaslamak için.',
  },
  {
    key: 'B', name: 'Held-Karp',
    what: 'Ara sonuçları saklayarak tek aracın kesin en iyi sırasını bulur.',
    why: 'Kesin cevabı 10 duraktan 18 durağa taşır; diğer yöntemler buna göre ölçülür.',
  },
  {
    key: 'C', name: 'Parça çıkarma ve anlamlılık testi',
    what: 'RouteWise\'ın parçaları tek tek kapatılır; fark Wilcoxon ve t-testiyle sınanır.',
    why: 'Her parçanın gerçekten işe yaradığını ve farkın şans olmadığını gösterir.',
  },
  {
    key: 'D', name: 'Monte Carlo dayanıklılık',
    what: 'Plan, trafik ve teslim süreleri dalgalanarak 1000 kez yeniden yürütülür.',
    why: 'Kâğıttaki en iyi planın sahada ne kadar tuttuğunu gösterir.',
  },
  {
    key: 'E', name: 'ALNS',
    what: 'Her adımda birkaç durak söküp yeniden yerleştirir; işe yarayan yolu daha sık seçer.',
    why: 'Literatürün en güçlü yöntemlerinden: RouteWise\'a ciddi bir rakip.',
  },
  {
    key: 'F', name: 'Tabu arama',
    what: 'Hep en iyi komşuya geçer; az önce yapılan değişikliği bir süre yasaklar.',
    why: 'Tavlamanın şansa dayalı kaçışına karşı hafızaya dayalı bir yöntem.',
  },
  {
    key: 'G', name: 'Küme önce, rota sonra',
    what: 'Önce durakları araçlara gruplar, sonra her grubun sırasını çıkarır.',
    why: 'Hızlı klasik yaklaşım; gruplar arası iyileştirme yapmadığı için kaybı görülür.',
  },
  {
    key: 'H', name: 'Sert saat aralığı',
    what: 'Geç kalmak yasak, erken gelen bekler (günlük planlama esnek modeli kullanır).',
    why: 'Solomon problemlerini literatürdeki tanımıyla çözmek için.',
  },
  {
    key: 'I', name: 'Sürekli entegrasyon',
    what: 'Her değişiklikte backend, optimizer ve arayüz testleri GitHub\'da otomatik koşar.',
    why: 'Deneylerin dayandığı kodun her zaman testten geçtiğini garanti eder.',
  },
];

function Results() {
  const results = useLabResults();
  if (results.isPending) return <p className="muted">Sonuçlar yükleniyor…</p>;
  if (results.isError) {
    const missing = results.error instanceof ApiError && results.error.status === 404;
    return (
      <div className="alert info">
        {missing
          ? <>Hazır deney sonucu henüz üretilmemiş. Optimizer kapsayıcısında <code>python -m app.lab.suite</code> komutu tam paketi koşturur.</>
          : results.error.message}
      </div>
    );
  }
  return <LabResults data={results.data} />;
}

/** Algoritma laboratuvarı: teknikler, standart test setlerinde karşılaştırma ve canlı koşu. */
export function LabPage() {
  return (
    <>
      <div className="page-head">
        <div>
          <h1>Algoritma laboratuvarı</h1>
          <p className="muted">RouteWise'ı herkesin kullandığı hazır problemlerde rakip yöntemlerle kıyaslar.</p>
        </div>
      </div>

      <div className="stack">
        <LabHeadline />
        <section className="card stack" aria-label="Teknikler">
          <h2>Eklenen teknikler</h2>
          <div className="table-wrap">
            <table aria-label="Teknikler">
              <thead><tr><th></th><th>Teknik</th><th>Ne yapar</th><th>Neden</th></tr></thead>
              <tbody>
                {TECHNIQUES.map((t) => (
                  <tr key={t.key}>
                    <td><b>{t.key}</b></td>
                    <td className="nowrap"><b>{t.name}</b></td>
                    <td>{t.what}</td>
                    <td>{t.why}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>

        <Results />
        <LiveRun />
        <LiveRobustness />
      </div>
    </>
  );
}
