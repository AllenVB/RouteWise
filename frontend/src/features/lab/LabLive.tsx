import { useState } from 'react';
import { routeColor } from '../../lib/format';
import { LAB_METHODS, type LabInstance, type LabMethod, type LabSolveResult, useLabInstances, useLabRobustness, useLabSolve } from './api';
import { formatMs, formatNum, formatPct, methodLabel, operatorLabel } from './labels';

const SIZE = 360;
const PAD = 12;

/** Örneğin düzlem koordinatlarında rota çizimi: depo kare, müşteriler nokta, her araç bir renk. */
export function RouteSketch({ result }: { result: LabSolveResult }) {
  const xs = result.coords.map((c) => c[0]);
  const ys = result.coords.map((c) => c[1]);
  const minX = Math.min(...xs);
  const minY = Math.min(...ys);
  const span = Math.max(Math.max(...xs) - minX, Math.max(...ys) - minY, 1);
  const k = (SIZE - 2 * PAD) / span;
  // SVG'de y aşağı büyür; koordinat düzleminde yukarı.
  const at = (i: number): [number, number] => {
    const c = result.coords[i] ?? [minX, minY];
    return [PAD + (c[0] - minX) * k, SIZE - PAD - (c[1] - minY) * k];
  };
  const [dx, dy] = at(0);
  return (
    <svg viewBox={`0 0 ${SIZE} ${SIZE}`} width="100%" style={{ maxWidth: SIZE, background: 'var(--bg)', borderRadius: 6 }}
      role="img" aria-label={`${result.instance} rotaları: ${result.routes.length} araç`}>
      {result.routes.map((route, v) => (
        <polyline key={v} fill="none" stroke={routeColor(v)} strokeWidth={1.6} strokeLinejoin="round"
          points={[0, ...route, 0].map((i) => at(i).join(',')).join(' ')} />
      ))}
      {result.coords.slice(1).map((_, i) => {
        const [x, y] = at(i + 1);
        return <circle key={i} cx={x} cy={y} r={2.2} fill="#334155" />;
      })}
      <rect x={dx - 5} y={dy - 5} width={10} height={10} fill="#b91c1c" />
    </svg>
  );
}

function InstanceSelect({ instances, value, onChange }: {
  instances: LabInstance[]; value: string; onChange: (name: string) => void;
}) {
  return (
    <label>
      Örnek
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        <optgroup label="CVRPLIB A (CVRP)">
          {instances.filter((i) => i.family === 'CVRP').map((i) => (
            <option key={i.name} value={i.name}>{i.name} · {i.customers} müşteri</option>
          ))}
        </optgroup>
        <optgroup label="Solomon (VRPTW)">
          {instances.filter((i) => i.family === 'VRPTW').map((i) => (
            <option key={i.name} value={i.name}>{i.name} · {i.group}</option>
          ))}
        </optgroup>
      </select>
    </label>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return <div className="stat"><b>{value}</b><span>{label}</span></div>;
}

/** Tek örnek, tek yöntem, hızlı bütçe: sonuç birkaç saniyede gelir. */
export function LiveRun() {
  const instances = useLabInstances();
  const solve = useLabSolve();
  const [instance, setInstance] = useState('A-n32-k5');
  const [method, setMethod] = useState<LabMethod>('ROUTEWISE');
  const [seed, setSeed] = useState(1);
  const [hard, setHard] = useState(true);
  const picked = instances.data?.find((i) => i.name === instance);
  const r = solve.data;

  return (
    <section className="card stack" aria-label="Canlı koşu">
      <h2>Canlı koşu</h2>
      <p className="muted">
        Bir örnek ve yöntem seç; hızlı bütçeyle (tam deneyin yaklaşık dörtte biri) şimdi koşar. Rastgele yöntemlerde
        (tabu, ALNS, RouteWise) tohum (rastgeleliğin başlangıç sayısı) değişince sonuç da değişir.
      </p>
      {instances.isError && <div className="alert danger">Örnek listesi alınamadı.</div>}
      <div className="row" style={{ flexWrap: 'wrap' }}>
        <InstanceSelect instances={instances.data ?? []} value={instance} onChange={(n) => { setInstance(n); solve.reset(); }} />
        <label>
          Yöntem
          <select value={method} onChange={(e) => setMethod(e.target.value as LabMethod)}>
            {LAB_METHODS.map((m) => <option key={m} value={m}>{methodLabel[m]}</option>)}
          </select>
        </label>
        <label>
          Tohum
          <input type="number" min={0} value={seed} onChange={(e) => setSeed(Math.max(0, Number(e.target.value) || 0))} />
        </label>
        {picked?.family === 'VRPTW' && (
          <label className="row">
            <input type="checkbox" checked={hard} onChange={(e) => setHard(e.target.checked)} />
            Sert saat aralığı
          </label>
        )}
        <button type="button" className="primary" disabled={!picked || solve.isPending}
          onClick={() => solve.mutate({ instance, method, seed, hardWindows: hard })}>
          {solve.isPending ? 'Koşuyor…' : 'Koştur'}
        </button>
      </div>
      {solve.isError && <div className="alert danger">{solve.error.message}</div>}
      {r && !r.feasible && (
        <div role="status" className="alert warn">{methodLabel[r.method as LabMethod] ?? r.method} olurlu çözüm kuramadı: {r.error}</div>
      )}
      {r?.feasible && (
        <div className="grid-2">
          <div className="stack" role="status" aria-label="Koşu sonucu">
            <div className="stats">
              <Stat label={r.bksOptimal ? 'Optimumdan sapma' : 'En iyi bilinenden sapma'} value={formatPct(r.gapPct)} />
              <Stat label="Mesafe" value={`${formatNum(r.distance)} / ${formatNum(r.bksDistance)}`} />
              <Stat label="Araç" value={`${formatNum(r.vehicles)}${r.bksVehicles != null ? ` / ${r.bksVehicles}` : ''}`} />
              <Stat label="Süre" value={formatMs(r.computationTimeMs)} />
              {r.lateStops != null && <Stat label="Aralık dışı durak" value={formatNum(r.lateStops)} />}
            </div>
            {r.operatorWeights && (
              <div className="table-wrap">
                <table aria-label="ALNS operatör ağırlıkları">
                  <thead><tr><th>Operatör</th><th>Son ağırlık</th></tr></thead>
                  <tbody>
                    {Object.entries(r.operatorWeights).map(([k, w]) => (
                      <tr key={k}><td>{operatorLabel[k] ?? k}</td><td>{w.toLocaleString('tr-TR', { maximumFractionDigits: 2 })}</td></tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
          <RouteSketch result={r} />
        </div>
      )}
    </section>
  );
}

const BUFFERS = [0, 0.1, 0.2, 0.3];

/** Planı kur, sonra gürültülü günlerle yeniden yürüt. */
export function LiveRobustness() {
  const instances = useLabInstances();
  const run = useLabRobustness();
  const [instance, setInstance] = useState('c101');
  const [buffer, setBuffer] = useState(0);
  const r = run.data;

  return (
    <section className="card stack" aria-label="Canlı dayanıklılık">
      <h2>Canlı dayanıklılık denemesi</h2>
      <p className="muted">RouteWise planı seçilen tamponla (güvenlik payı) kurulur, sonra 1000 gürültülü günde yürütülür.</p>
      <div className="row" style={{ flexWrap: 'wrap' }}>
        <InstanceSelect instances={instances.data ?? []} value={instance} onChange={(n) => { setInstance(n); run.reset(); }} />
        <label>
          Tampon
          <select value={buffer} onChange={(e) => setBuffer(Number(e.target.value))}>
            {BUFFERS.map((b) => <option key={b} value={b}>%{b * 100}</option>)}
          </select>
        </label>
        <button type="button" className="primary" disabled={run.isPending}
          onClick={() => run.mutate({ instance, method: 'ROUTEWISE', buffer, samples: 1000 })}>
          {run.isPending ? 'Simüle ediliyor…' : 'Simüle et'}
        </button>
      </div>
      {run.isError && <div className="alert danger">{run.error.message}</div>}
      {r && !r.feasible && <div role="status" className="alert warn">Bu tamponla plan kurulamadı: {r.error}</div>}
      {r?.feasible && (
        <div className="stats" role="status" aria-label="Dayanıklılık sonucu">
          <Stat label="Araç" value={formatNum(r.vehicles)} />
          <Stat label="Zamanında varış" value={formatPct(r.onTimePct)} />
          <Stat label="Geç teslimli gün" value={formatPct(r.daysWithLatePct)} />
          <Stat label="Mesai aşan gün" value={formatPct(r.overtimePct)} />
          <Stat label="Ort. gecikme (geç kalınan durakta)" value={r.meanLateS == null ? '—' : `${formatNum(r.meanLateS / 60)} dk`} />
        </div>
      )}
    </section>
  );
}
