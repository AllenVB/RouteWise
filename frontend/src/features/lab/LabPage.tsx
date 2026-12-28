import { ApiError } from '../../lib/apiClient';
import { useLabResults } from './api';
import { LabHeadline } from './LabHeadline';
import { LabResults } from './LabResults';
import { LiveRobustness, LiveRun } from './LabLive';

/** Laboratuvardaki teknikler: ne yapar, neden eklendi. Metin koddaki akışla birebir (python/app/lab, app/vrp). */
const TECHNIQUES: { key: string; name: string; what: string; why: string }[] = [
  {
    key: 'A', name: 'Standart test setleri',
    what: 'CVRPLIB Augerat A seti (27 örnek, kanıtlı optimum) ve Solomon VRPTW seti (saat aralıklı; 56 örnek, 100 müşteri). Mesafe kuralı literatürle aynı: CVRP\'de en yakın tamsayıya yuvarlanmış öklid (kuş uçuşu), Solomon\'da gerçek sayı.',
    why: 'Kendi senaryolarımızda "iyi" demek yetmez; herkesin aynı örnekte ölçtüğü sayıya göre ne kadar uzakta olduğumuzu gösterir.',
  },
  {
    key: 'B', name: 'Held-Karp (dinamik programlama)',
    what: 'C(S, j) = min C(S − {j}, k) + c(k, j) (S: gidilen duraklar, j: son durak): her alt küme için en ucuz yol bir kez hesaplanıp saklanır. 2ⁿ·n² adım (her yeni durakta iki katı); 18 durak yaklaşık yarım saniye. Öncelik cezası (acil kargonun bekleme bedeli) yalnızca kümeye bağlı ayrıştığı için o da kesin hesaplanır.',
    why: 'DFS (sıraları tek tek dener) 10 durakta saniyeler sürer; Held-Karp optimum referansını 18 durağa taşır. Saat aralığı, mola ya da trafik amacı sıraya bağlar; o zaman koşmaz ve nedeni yazılır.',
  },
  {
    key: 'C', name: 'Ablasyon ve anlamlılık testi',
    what: 'RouteWise\'ın bileşenleri — çoklu başlangıç (birkaç farklı ilk çözüm), tavlama (kötü hamleyi de bazen kabul eder), yık ve yeniden kur (birkaç durağı söküp yeniden yerleştirir), 2-opt* (iki rotanın kuyruğunu takas eder), araç takası, son cilalama (sondaki küçük düzeltmeler) — birer birer kapatılıp aynı örneklerde ölçülür. Karşılaştırmalar eşleştirilmiş Wilcoxon işaretli sıra ve t-testiyle (fark tesadüf mü?) sınanır (α = 0,05: %5 yanılma payı).',
    why: 'Her parçanın gerçekten katkı verdiğini, farkın rastlantı olmadığını gösterir.',
  },
  {
    key: 'D', name: 'Monte Carlo dayanıklılık',
    what: 'Plan kesin sürelerle yapılır; sonra yol, teslim ve gün temposu log-normal dalgalanmayla (ortalama 1; süre negatif olmaz, gecikme daha olası) 1000 kez yeniden yürütülür. Tampon (güvenlik payı) seçeneği planı (1 + tampon) kat uzun sürelerle kurar.',
    why: 'Optimum plan kâğıt üzerinde en ucuzdur ama sahada en kırılgan olabilir; zamanında varış ile maliyet arasındaki dengeyi sayıyla gösterir.',
  },
  {
    key: 'E', name: 'ALNS (uyarlanır geniş komşuluk araması)',
    what: 'Her adımda 3–30 durak sökülür (rastgele, en pahalı, birbirine yakın ya da bütün bir rota) ve yeniden yerleştirilir: açgözlü (en ucuz yere) ya da pişmanlık-2 (seçeneği daralan önce). İşe yarayan operatörün ağırlığı artar (Ropke ve Pisinger, 2006); kabul tavlama kuralıyla (kötü sonuç da bazen kabul).',
    why: 'Literatürde VRPTW için en güçlü yöntemlerden biri: RouteWise\'ın karşısına ciddi bir rakip koyar.',
  },
  {
    key: 'F', name: 'Tabu arama',
    what: 'Her adımda örneklenmiş komşuların (rastgele küçük değişiklikler) en iyisine geçer, kötüleşse bile; az önce sökülen kenarlar 10–25 adım yasaktır. Yasak hamle yalnızca bilinen en iyiyi geçiyorsa yapılır (aspiration: istisna kuralı).',
    why: 'Tavlamanın olasılıklı kabulüne karşı hafızaya dayalı bir kaçış mekanizması: iki yerel-arama felsefesini kıyaslar.',
  },
  {
    key: 'G', name: 'Küme önce, rota sonra',
    what: 'Duraklar kapasiteli k-medoid ile (merkezi gerçek bir durak olan gruplama) araç sayısı kadar kümeye bölünür (önce gidecek yeri az olan atanır), her küme en yakın komşu ve yerel aramayla sıralanır.',
    why: 'Klasik iki aşamalı yaklaşım (Fisher ve Jaikumar, 1981 türü): hızlıdır, kümeler arası iyileştirme yapmadığı için nerede kaybettiği görülür.',
  },
  {
    key: 'H', name: 'Sert saat aralığı',
    what: 'Erken gelen araç aralık başını bekler, aralık sonundan sonra varış yasaktır (VRPTW). Günlük planlama esnek modelde kalır: aralık dışına (erken ya da geç) çıkmak dakika başı cezadır, araç beklemez.',
    why: 'Solomon örneklerini literatürdeki tanımıyla çözmek ve esnek modelin "daha az araç ↔ aralık dışı teslim" bedelini ölçmek için.',
  },
  {
    key: 'I', name: 'Sürekli entegrasyon',
    what: 'GitHub Actions (otomatik test sunucusu) her push ve PR\'da backend (gradle check, kapsama kapısı: testlerin kodu yeterince denemesi), optimizer (pytest, ruff) ve arayüz (tsc, eslint, vitest) denetimlerini koşar.',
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
