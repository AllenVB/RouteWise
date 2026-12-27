import { BarMetricChart } from '../comparison/BarMetricChart';
import type { LabBlock, LabPaired, LabResults as Results, LabSummary } from './api';
import { anyLabel, formatMs, formatNum, formatP, formatPct, operatorLabel } from './labels';

/** Özet tablosu: her yöntem, tüm örnekler üzerinden. */
function SummaryTable({ label, summary, vehicles }: {
  label: string; summary: Record<string, LabSummary>; vehicles: boolean;
}) {
  return (
    <div className="table-wrap">
      <table aria-label={label}>
        <thead>
          <tr>
            <th>Yöntem</th><th>Olurlu</th><th>Ort. sapma</th><th>Medyan sapma</th><th>En iyi bilinene eşit</th>
            <th>Yöntemler içinde en iyi</th>
            {vehicles && <><th>Ort. araç</th><th>En iyi bilinenden fazla araç (ort.)</th></>}
            <th>Medyan süre</th>
          </tr>
        </thead>
        <tbody>
          {Object.entries(summary).map(([m, s]) => (
            <tr key={m} className={m === 'ROUTEWISE' || m === 'FULL' ? 'selected' : undefined}>
              <td className="nowrap"><b>{anyLabel(m)}</b></td>
              <td>{s.feasible} / {s.instances}</td>
              <td>{formatPct(s.meanGapPct)}</td>
              <td>{formatPct(s.medianGapPct)}</td>
              <td>{s.atBks}</td>
              <td>{s.best}</td>
              {vehicles && <><td>{formatNum(s.meanVehicles)}</td><td>{formatNum(s.meanExtraVehicles)}</td></>}
              <td>{formatMs(s.medianTimeMs)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <p className="muted">
        Sapma: en iyi bilinenden yüzde kaç uzun yol. Yöntemler içinde en iyi: kaç örnekte en iyi sonucu bu yöntem buldu.
      </p>
    </div>
  );
}

function TestsTable({ label, tests }: { label: string; tests: LabPaired[] }) {
  if (tests.length === 0) return null;
  return (
    <div className="table-wrap">
      <table aria-label={label}>
        <thead>
          <tr>
            <th>Aday</th><th>Karşısında</th><th>n</th><th>Daha iyi / eşit / kötü</th><th>Ort. fark</th>
            <th>Wilcoxon p</th><th>t-testi p</th><th>Sonuç</th>
          </tr>
        </thead>
        <tbody>
          {tests.map((t) => (
            <tr key={`${t.candidate}-${t.reference}`}>
              <td className="nowrap">{anyLabel(t.candidate)}</td>
              <td className="nowrap">{anyLabel(t.reference)}</td>
              <td>{t.n}</td>
              <td>{t.candidateBetter} / {t.ties} / {t.candidateWorse}</td>
              <td>{formatPct(t.meanDiffPct)}</td>
              <td>{formatP(t.wilcoxonP)}</td>
              <td>{formatP(t.tP)}</td>
              <td>{t.significant ? <b>anlamlı ölçüde daha iyi</b> : <span className="muted">fark kanıtlanamadı</span>}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <p className="muted">
        p: gerçekte fark yokken bu kadar fark görme olasılığı (0,05'ten küçükse fark anlamlı). Sonuç tek yönlü okunur: "fark kanıtlanamadı",
        aday daha iyi değil demektir; eşit demek değildir.
      </p>
    </div>
  );
}

/** Örnek başına sapma: her hücre tohumların medyanı. */
function InstanceTable({ label, block, methods }: { label: string; block: LabBlock; methods: string[] }) {
  return (
    <details>
      <summary>Örnek başına sonuçlar ({block.instances.length} örnek)</summary>
      <div className="table-wrap">
        <table aria-label={label}>
          <thead>
            <tr>
              <th>Örnek</th><th>En iyi bilinen</th>
              {methods.map((m) => <th key={m}>{anyLabel(m)}</th>)}
            </tr>
          </thead>
          <tbody>
            {block.instances.map((row) => (
              <tr key={row.instance}>
                <td className="nowrap"><b>{row.instance}</b></td>
                <td className="nowrap">
                  {formatNum(row.bksDistance)}{row.bksVehicles != null && ` · ${row.bksVehicles} araç`}
                  {row.bksOptimal && <span className="muted"> (optimum)</span>}
                </td>
                {methods.map((m) => {
                  const c = row.results[m];
                  if (!c) return <td key={m}>—</td>;
                  if (!c.feasible) return <td key={m} className="muted" title={c.error ?? undefined}>olursuz</td>;
                  return (
                    <td key={m} className="nowrap">
                      {formatPct(c.gapPct)}{c.vehicles != null && <span className="muted"> · {formatNum(c.vehicles)} araç</span>}
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  );
}

function gapChart(title: string, summary: Record<string, LabSummary>) {
  const data = Object.entries(summary)
    .filter(([, s]) => s.meanGapPct != null)
    .map(([m, s]) => ({ name: anyLabel(m), value: s.meanGapPct ?? 0 }));
  return <BarMetricChart title={title} unit="%" data={data} scale="sqrt" />;
}

function WeightsChart({ title, weights }: { title: string; weights: Record<string, number> | undefined }) {
  if (!weights || Object.keys(weights).length === 0) return null;
  const data = Object.entries(weights).map(([k, v]) => ({ name: operatorLabel[k] ?? k, value: v }));
  return <BarMetricChart title={title} unit="" data={data} />;
}

/**
 * Hazır deney paketinin bütün bölümleri. Her bölüm dosyada varsa çizilir; paket kısmi
 * koşturulduysa (--only) eksik bölüm görünmez.
 */
export function LabResults({ data }: { data: Results }) {
  const methods = data.cvrp ? Object.keys(data.cvrp.summary) : [];
  return (
    <>
      <p className="muted">
        Üretildi: {new Date(data.generatedAt).toLocaleString('tr-TR')} · tohumlar {data.seeds.join(', ')} (rastgele
        yöntemlerde her örnek her tohumla, tabloda medyan) · bütçe: tavlama {formatNum(data.budgets.annealIterations)},
        ALNS {formatNum(data.budgets.alnsIterations)}, tabu {formatNum(data.budgets.tabuIterations)} adım.
      </p>

      {data.cvrp && (
        <section className="card stack" aria-label="CVRP sonuçları">
          <h2>CVRPLIB A seti — kapasiteli araç rotalama</h2>
          <p>
            27 örnek, 31–79 müşteri, hepsinin <b>kanıtlı optimumu</b> (daha iyisi olmadığı ispatlı) yayımlanmış. Sapma = (bulunan mesafe − optimum) /
            optimum. Filo: optimumdaki araç sayısı + {data.fleetSlack}.
          </p>
          <SummaryTable label="CVRP özet" summary={data.cvrp.summary} vehicles />
          {gapChart('CVRP — optimumdan ortalama sapma', data.cvrp.summary)}
          <h3>Anlamlılık testleri (fark tesadüf mü? α = 0,05)</h3>
          <TestsTable label="CVRP anlamlılık" tests={data.cvrp.tests} />
          <InstanceTable label="CVRP örnekleri" block={data.cvrp} methods={methods} />
          <WeightsChart title="ALNS — operatörlerin son ağırlığı (CVRP ortalaması)" weights={data.cvrp.alnsWeights} />
        </section>
      )}

      {data.vrptw && (
        <section className="card stack" aria-label="VRPTW sonuçları">
          <h2>Solomon — sert saat aralıklı rotalama (VRPTW)</h2>
          <p>
            56 örnek, 100 müşteri: C (kümelenmiş), R (rastgele), RC (karma); 1 dar, 2 geniş aralık. Literatürde amaç önce
            <b> araç sayısı</b>, sonra mesafedir: burada her araç {formatNum(data.vehicleWeight)} birim mesafe sayılır.
            Sapma yalnız mesafeye bakar: en iyi bilinenden <b>fazla</b> araç kullanan çözüm daha kısa yol gidip eksi
            sapma alabilir, bu yüzden sapmayı araç sütunuyla birlikte okuyun. "En iyi bilinene eşit" sayılması için
            mesafe en iyi bilinenden uzun olmamalı ve araç sayısı ondan fazla olmamalıdır. Yöntemlerin asıl sıralaması
            araç ağırlıklı amaçtır: aşağıdaki testler onu sınar.
          </p>
          <SummaryTable label="VRPTW özet" summary={data.vrptw.summary} vehicles />
          <h3>Anlamlılık testleri (araç ağırlıklı amaç üzerinden)</h3>
          <TestsTable label="VRPTW anlamlılık" tests={data.vrptw.tests} />
          <InstanceTable label="VRPTW örnekleri" block={data.vrptw} methods={Object.keys(data.vrptw.summary)} />
          <WeightsChart title="ALNS — operatörlerin son ağırlığı (VRPTW ortalaması)" weights={data.vrptw.alnsWeights} />
        </section>
      )}

      {data.ablation && (
        <section className="card stack" aria-label="Ablasyon">
          <h2>Ablasyon (parça çıkarma deneyi) — RouteWise'ın hangi parçası ne kazandırıyor</h2>
          <p>
            Aynı 27 CVRP örneğinde RouteWise'ın bir bileşeni kapatılır, kalan her şey aynı kalır. Tam sürüme göre kötüleşme
            o bileşenin katkısıdır; testler "tam sürüm, bileşensiz sürümden daha iyi mi" sorusunu sınar.
          </p>
          <SummaryTable label="Ablasyon özet" summary={data.ablation.summary} vehicles={false} />
          {gapChart('Ablasyon — optimumdan ortalama sapma', data.ablation.summary)}
          <TestsTable label="Ablasyon anlamlılık" tests={data.ablation.tests} />
        </section>
      )}

      {data.fleet && (
        <section className="card stack" aria-label="Filo büyüklüğü">
          <h2>Bulgu: filo büyüklüğünün etkisi</h2>
          <p>
            Aynı CVRP örnekleri, iki filo: optimumdaki araç sayısı + {data.fleetSlack} ve "sınırsız" (müşteri sayısı kadar
            araç). Büyük filo arama alanını büyütür: boş araçlara yapılan hamleler de denenir. Sapma iki filoda
            yakınsa yöntem filo büyüklüğüne duyarsızdır; bedeli süre sütununda görünür.
          </p>
          <div className="table-wrap">
            <table aria-label="Filo karşılaştırması">
              <thead>
                <tr>
                  <th>Yöntem</th><th>Sınırlı filo: ort. sapma</th><th>Sınırsız filo: ort. sapma</th>
                  <th>Sınırlı filo: medyan süre</th><th>Sınırsız filo: medyan süre</th>
                </tr>
              </thead>
              <tbody>
                {Object.keys(data.fleet.limited).map((m) => (
                  <tr key={m}>
                    <td><b>{anyLabel(m)}</b></td>
                    <td>{formatPct(data.fleet?.limited[m]?.meanGapPct)}</td>
                    <td>{formatPct(data.fleet?.unlimited[m]?.meanGapPct)}</td>
                    <td>{formatMs(data.fleet?.limited[m]?.medianTimeMs)}</td>
                    <td>{formatMs(data.fleet?.unlimited[m]?.medianTimeMs)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {data.windows && (
        <section className="card stack" aria-label="Sert ve esnek aralık">
          <h2>Sert ve esnek saat aralığı</h2>
          <p>
            Aynı Solomon örnekleri, RouteWise ile iki modelde: <b>sert</b> (erken gelen bekler, geç kalmak yasak) ve
            RouteWise'ın günlük planlamada kullandığı <b>esnek</b> model (aralığın dışına, erken ya da geç, dakika başı
            ceza; araç beklemez). İki model farklı problemdir: esnek modelde erken varmak da cezalı olduğundan sert
            modelin "erken gel, bekle" çözümü orada ucuz değildir. Esnek model genelde daha az araçla kapatır; bedeli
            uzayan yol ve aralık dışında kalan teslimlerdir.
          </p>
          <div className="table-wrap">
            <table aria-label="Aralık modelleri">
              <thead>
                <tr><th>Örnek</th><th>Model</th><th>Araç</th><th>Mesafe</th><th>Geç kalınan durak</th><th>Aralık dışı toplam süre</th></tr>
              </thead>
              <tbody>
                {data.windows.map((w) => (
                  <tr key={`${w.instance}-${w.model}`}>
                    <td><b>{w.instance}</b></td>
                    <td>{w.model === 'hard' ? 'sert' : 'esnek'}</td>
                    <td>{formatNum(w.vehicles)}</td>
                    <td>{formatNum(w.distance)}</td>
                    <td>{formatNum(w.lateStops)}</td>
                    <td>{w.windowViolation == null ? '—' : `${formatNum(w.windowViolation / 60)} dk`}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {data.robustness && (
        <section className="card stack" aria-label="Dayanıklılık">
          <h2>Monte Carlo dayanıklılık — plan sahada tutar mı</h2>
          <p>
            Plan yapılırken süreler kesin varsayılır; sahada yol süresi (değişim katsayısı: ortalamadan tipik sapma,
            %{formatNum(data.robustness.noise.travelCv * 100)}), teslim süresi (%{formatNum(data.robustness.noise.serviceCv * 100)})
            ve günün genel temposu (%{formatNum(data.robustness.noise.dayCv * 100)}) dalgalanır. Her plan
            {' '}{formatNum(data.robustness.noise.samples)} gün yeniden yürütülür. <b>Tampon</b> (güvenlik payı): plan süreleri (1 + tampon) ile
            yapılır; daha çok araç ve yol pahasına zamanında varış artar.
          </p>
          <div className="table-wrap">
            <table aria-label="Dayanıklılık sonuçları">
              <thead>
                <tr>
                  <th>Örnek</th><th>Tampon</th><th>Araç</th><th>Mesafe</th><th>Zamanında varış</th>
                  <th>Geç teslimli gün</th><th>Mesai aşan gün</th>
                </tr>
              </thead>
              <tbody>
                {data.robustness.rows.map((r) => (
                  <tr key={`${r.instance}-${r.buffer}`}>
                    <td><b>{r.instance}</b></td>
                    <td>%{formatNum(r.buffer * 100)}</td>
                    {r.feasible ? (
                      <>
                        <td>{formatNum(r.vehicles)}</td>
                        <td>{formatNum(r.distance)}</td>
                        <td>{formatPct(r.onTimePct)}</td>
                        <td>{formatPct(r.daysWithLatePct)}</td>
                        <td>{formatPct(r.overtimePct)}</td>
                      </>
                    ) : (
                      <td colSpan={5} className="muted">Bu tamponla plan filoya sığmıyor.</td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {data.exact && (
        <section className="card stack" aria-label="Kesin yöntemler">
          <h2>Kesin yöntemler — DFS ve Held-Karp</h2>
          <p>
            Tek araç, aynı duraklar. İkisi de gerçek optimumu verir (her satırda aynı amaç değeri denetlenir); fark hesap
            süresinde. DFS dal-sınır ile (umutsuz dalları erken keser) sıraları dener, en kötü durumda n! büyür; Held-Karp alt kümeler üzerinden
            (ara sonuçları saklayarak) 2ⁿ·n² adımda biter.
          </p>
          <div className="table-wrap">
            <table aria-label="Kesin yöntem süreleri">
              <thead><tr><th>Durak</th><th>DFS süresi</th><th>DFS düğüm</th><th>Held-Karp süresi</th><th>Held-Karp durum</th></tr></thead>
              <tbody>
                {data.exact.map((r) => (
                  <tr key={r.stops}>
                    <td>{r.stops}</td>
                    <td>{r.dfsMs == null ? <span className="muted">koşmaz (10 üstü)</span> : formatMs(r.dfsMs)}</td>
                    <td>{formatNum(r.dfsExplored)}</td>
                    <td>{formatMs(r.heldKarpMs)}</td>
                    <td>{formatNum(r.heldKarpStates)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}
    </>
  );
}
