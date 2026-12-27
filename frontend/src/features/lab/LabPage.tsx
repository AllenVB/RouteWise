import { ApiError } from '../../lib/apiClient';
import { useLabResults } from './api';
import { LabResults } from './LabResults';
import { LiveRobustness, LiveRun } from './LabLive';

/** Laboratuvardaki teknikler: ne yapar, neden eklendi. Metin koddaki akışla birebir (python/app/lab, app/vrp). */
const TECHNIQUES: { key: string; name: string; what: string; why: string }[] = [
  {
    key: 'A', name: 'Standart test setleri',
    what: 'CVRPLIB Augerat A seti (27 örnek, kanıtlı optimum) ve Solomon VRPTW seti (56 örnek, 100 müşteri). Mesafe kuralı literatürle aynı: CVRP\'de en yakın tamsayıya yuvarlanmış öklid, Solomon\'da gerçek sayı.',
    why: 'Kendi senaryolarımızda "iyi" demek yetmez; herkesin aynı örnekte ölçtüğü sayıya göre ne kadar uzakta olduğumuzu gösterir.',
  },
  {
    key: 'B', name: 'Held-Karp (dinamik programlama)',
    what: 'C(S, j) = min C(S − {j}, k) + c(k, j): her durak alt kümesi ve son durak için en ucuz yol bir kez hesaplanır. 2ⁿ·n² adım; 18 durak yaklaşık yarım saniye. Öncelik cezası yalnızca kümeye bağlı ayrıştığı için o da kesin hesaplanır.',
    why: 'DFS 10 durakta saniyeler sürer; Held-Karp optimum referansını 18 durağa taşır. Saat aralığı, mola ya da trafik amacı sıraya bağlar; o zaman koşmaz ve nedeni yazılır.',
  },
  {
    key: 'C', name: 'Ablasyon ve anlamlılık testi',
    what: 'RouteWise\'ın bileşenleri (çoklu başlangıç, tavlama, yık ve yeniden kur, 2-opt*, araç takası, son cilalama) birer birer kapatılıp aynı örneklerde ölçülür. Karşılaştırmalar eşleştirilmiş Wilcoxon işaretli sıra ve t-testiyle sınanır (α = 0,05).',
    why: 'Her parçanın gerçekten katkı verdiğini, farkın rastlantı olmadığını gösterir.',
  },
  {
    key: 'D', name: 'Monte Carlo dayanıklılık',
    what: 'Plan kesin sürelerle yapılır; sonra yol, teslim ve gün temposu log-normal dalgalanmayla (ortalama 1) 1000 kez yeniden yürütülür. Tampon seçeneği planı (1 + tampon) kat uzun sürelerle kurar.',
    why: 'Optimum plan kâğıt üzerinde en ucuzdur ama sahada en kırılgan olabilir; zamanında varış ile maliyet arasındaki dengeyi sayıyla gösterir.',
  },
  {
    key: 'E', name: 'ALNS (uyarlanır geniş komşuluk araması)',
    what: 'Her adımda 3–30 durak sökülür (rastgele, en pahalı, birbirine yakın ya da bütün bir rota) ve yeniden yerleştirilir (açgözlü ya da pişmanlık-2). İşe yarayan operatörün ağırlığı artar (Ropke ve Pisinger, 2006); kabul tavlama kuralıyla.',
    why: 'Literatürde VRPTW için en güçlü yöntemlerden biri: RouteWise\'ın karşısına ciddi bir rakip koyar.',
  },
  {
    key: 'F', name: 'Tabu arama',
    what: 'Her adımda örneklenmiş komşuların en iyisine geçer, kötüleşse bile; az önce sökülen kenarlar 10–25 adım yasaktır. Yasak hamle yalnızca bilinen en iyiyi geçiyorsa yapılır (aspiration).',
    why: 'Tavlamanın olasılıklı kabulüne karşı hafızaya dayalı bir kaçış mekanizması: iki yerel-arama felsefesini kıyaslar.',
  },
  {
    key: 'G', name: 'Küme önce, rota sonra',
    what: 'Duraklar kapasiteli k-medoid ile araç sayısı kadar kümeye bölünür (pişmanlık sırasıyla atama), her küme en yakın komşu ve yerel aramayla sıralanır.',
    why: 'Klasik iki aşamalı yaklaşım (Fisher ve Jaikumar, 1981 türü): hızlıdır, kümeler arası iyileştirme yapmadığı için nerede kaybettiği görülür.',
  },
  {
    key: 'H', name: 'Sert saat aralığı',
    what: 'Erken gelen araç aralık başını bekler, aralık sonundan sonra varış yasaktır (VRPTW). Günlük planlama esnek modelde kalır: geç kalmak dakika başı cezadır.',
    why: 'Solomon örneklerini literatürdeki tanımıyla çözmek ve esnek modelin "daha az araç ↔ aralık dışı teslim" bedelini ölçmek için.',
  },
  {
    key: 'I', name: 'Sürekli entegrasyon',
    what: 'GitHub Actions her push ve PR\'da backend (gradle check, kapsama kapısı), optimizer (pytest, ruff) ve arayüz (tsc, eslint, vitest) denetimlerini koşar.',
    why: 'Deneylerin üzerine kurulduğu kodun her değişiklikte aynı testlerden geçtiğini garanti eder.',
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
          <p className="muted">RouteWise'ı literatürün standart test setlerinde rakip yöntemlerle karşılaştırır.</p>
        </div>
      </div>

      <div className="stack">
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
