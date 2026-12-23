import { useState } from 'react';
import { formatNumber } from '../../lib/format';
import { useEtaAccuracy, type Deviation } from './api';

const pct = (v: number | null) => (v === null ? '—' : `%${formatNumber(v)}`);
const min = (v: number | null) => (v === null ? '—' : `${formatNumber(v)} dk`);
/** İşaretli sapma: artı geç, eksi erken. */
const signed = (v: number | null) => (v === null ? '—' : v === 0 ? '0 dk' : `${v > 0 ? '+' : '−'}${formatNumber(Math.abs(v))} dk`);
const shortDate = (iso: string) => iso.split('-').reverse().join('.');

/**
 * Plan ve gerçek: planlanan saatler ne kadar tuttu. Kuryenin "teslim edildi" dokunuşu
 * teslimin sonudur; plan da aynı ana (ETA + planlanan teslim süresi) çevrilip
 * karşılaştırılır. Gözlenen teslim süreleri bir sonraki planı besler.
 */
export function EtaAccuracyPage() {
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const q = useEtaAccuracy(from, to);
  const d = q.data;

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Plan ve gerçek</h1>
          <p className="muted">Planlanan teslim saatleri ile kuryelerin gerçek teslim anı.</p>
        </div>
        <div className="row" style={{ flexWrap: 'wrap' }}>
          <label>
            Başlangıç
            <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
          </label>
          <label>
            Bitiş
            <input type="date" value={to} onChange={(e) => setTo(e.target.value)} />
          </label>
        </div>
      </div>

      {q.isPending && <div className="empty">Yükleniyor…</div>}
      {q.error && <div role="alert" className="alert danger">{q.error.message}</div>}
      {d && (
        <div className="stack">
          <p className="muted">
            {shortDate(d.from)} – {shortDate(d.to)} · sevk edilmiş planlarda teslim edilen duraklar. ±{d.toleranceMin} dk
            sapma zamanında sayılır.
          </p>
          {d.overall.stops === 0 ? (
            <div className="card empty">Bu aralıkta teslim edilmiş durak yok.</div>
          ) : (
            <>
              <div className="stats" aria-label="Özet">
                <div className="stat"><b>{pct(d.overall.onTimePct)}</b><span>zamanında</span></div>
                <div className="stat"><b>{signed(d.overall.meanMin)}</b><span>ortalama sapma</span></div>
                <div className="stat"><b>{min(d.overall.medianAbsMin)}</b><span>tipik sapma (medyan)</span></div>
                <div className="stat"><b>{pct(d.windows.insidePct)}</b><span>saat aralığına uyum{d.windows.withWindow ? ` (${d.windows.withWindow})` : ''}</span></div>
              </div>

              <section className="card stack" aria-label="Sapma dağılımı">
                <h2 style={{ margin: 0 }}>Sapma</h2>
                <DeviationLine d={d.overall} tolerance={d.toleranceMin} />
                <span className="muted">Durakların %90'ı plandan en fazla {min(d.overall.p90AbsMin)} saptı.</span>
              </section>

              <section className="card stack" aria-label="Kuryeler">
                <h2 style={{ margin: 0 }}>Kurye bazında</h2>
                <div className="table-wrap">
                  <table>
                    <thead><tr><th>Kurye</th><th>Durak</th><th>Zamanında</th><th>Ortalama sapma</th><th>Kapıda geçen süre</th></tr></thead>
                    <tbody>
                      {d.couriers.map((c) => (
                        <tr key={c.courierId ?? 'none'}>
                          <td>{c.courierName ?? 'Atanmamış'}</td>
                          <td>{c.deviation.stops}</td>
                          <td>{pct(c.deviation.onTimePct)}</td>
                          <td>{signed(c.deviation.meanMin)}</td>
                          <td>{min(c.meanObservedServiceMin)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>

              <div className="grid-2">
                <section className="card stack" aria-label="Saatlere göre">
                  <h2 style={{ margin: 0 }}>Gün içinde</h2>
                  <span className="muted">Planlanan varış saatine göre ortalama sapma: gün ilerledikçe gecikme birikiyor mu?</span>
                  <table>
                    <thead><tr><th>Saat</th><th>Durak</th><th>Ortalama sapma</th></tr></thead>
                    <tbody>
                      {d.byHour.map((h) => (
                        <tr key={h.hour}>
                          <td>{String(h.hour).padStart(2, '0')}:00</td>
                          <td>{h.stops}</td>
                          <td>{signed(h.meanMin)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </section>
                <section className="card stack" aria-label="Teslim süresi">
                  <h2 style={{ margin: 0 }}>Kapıda geçen süre</h2>
                  <p>
                    Planlanan ortalama <b>{min(d.meanPlannedServiceMin)}</b>, ölçülen ortalama{' '}
                    <b>{min(d.meanObservedServiceMin)}</b> ({d.observedServiceStops} ölçüm).
                  </p>
                  <span className="muted">
                    Ölçüm, iki ardışık teslim dokunuşu arasından planlanan yol süresi düşülerek yapılır. Bir adreste en az iki
                    ölçüm olunca sonraki planlar o adres için son 10 ölçümün medyanını kullanır.
                  </span>
                </section>
              </div>
            </>
          )}
        </div>
      )}
    </>
  );
}

function DeviationLine({ d, tolerance }: { d: Deviation; tolerance: number }) {
  return (
    <div className="row" style={{ flexWrap: 'wrap', gap: 16 }}>
      <span><b>{d.early}</b> erken (−{tolerance} dk'dan fazla)</span>
      <span><b>{d.onTime}</b> zamanında</span>
      <span><b>{d.late}</b> geç (+{tolerance} dk'dan fazla)</span>
    </div>
  );
}
