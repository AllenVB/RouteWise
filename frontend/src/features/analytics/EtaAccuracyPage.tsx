import { useState } from 'react';
import { formatDuration, formatKg, formatNumber, formatTry } from '../../lib/format';
import { useDrivenCost, useEtaAccuracy, useTrafficProfile, type Deviation, type DrivenTotals } from './api';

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

      <DrivenCostSection from={from} to={to} />
      <TrafficSection />
    </>
  );
}

const km = (v: number) => `${formatNumber(v)} km`;
const money = (v: number | null) => (v === null ? '—' : formatTry(v));
/** Sürülen − planlanan, işaretli; artı = plandan pahalı/uzun. */
const diffPct = (v: number | null) => (v === null ? '—' : v === 0 ? '%0' : `${v > 0 ? '+' : '−'}%${formatNumber(Math.abs(v))}`);

/**
 * Planlanan ve sürülen: plan rotayı yaparken ne dedi, kurye gerçekte ne sürdü. Sürülen yol
 * kuryenin kapanış sırasından yeniden kurulur (depo → kapanan duraklar → depo); para planla
 * aynı modelle (yakıt + sürücü + aracın günü) hesaplanır.
 */
function DrivenCostSection({ from, to }: { from: string; to: string }) {
  const q = useDrivenCost(from, to);
  const d = q.data;
  return (
    <section className="card stack" aria-label="Planlanan ve sürülen" style={{ marginTop: 16 }}>
      <h2 style={{ margin: 0 }}>Planlanan ve sürülen maliyet</h2>
      {q.isPending && <div className="empty">Yükleniyor…</div>}
      {q.error && <div role="alert" className="alert danger">{q.error.message}</div>}
      {d && (d.planned === null || d.driven === null ? (
        <div className="empty">Bu aralıkta tamamlanmış rota yok.</div>
      ) : (
        <>
          <div className="stats" aria-label="Sürülen özet">
            <div className="stat"><b>{money(d.planned.costTry)} → {money(d.driven.costTry)}</b><span>maliyet ({diffPct(d.costDiffPct)})</span></div>
            <div className="stat"><b>{km(d.planned.distanceKm)} → {km(d.driven.distanceKm)}</b><span>yol ({diffPct(d.distanceDiffPct)})</span></div>
            <div className="stat"><b>{formatKg(d.planned.co2Kg)} → {formatKg(d.driven.co2Kg)}</b><span>tahmini CO₂</span></div>
          </div>
          <div className="table-wrap">
            <table aria-label="Rota bazında sürülen">
              <thead>
                <tr><th>Gün</th><th>Araç</th><th>Durak</th><th>Yeniden rota</th><th>Yol (plan → sürülen)</th><th>Süre (plan → sürülen)</th><th>Maliyet (plan → sürülen)</th></tr>
              </thead>
              <tbody>
                {d.routes.map((r) => (
                  <tr key={r.routeId}>
                    <td className="nowrap">{shortDate(r.planDate)}</td>
                    <td>{r.plate ?? '—'}</td>
                    <td>{r.visitedStops}/{r.plannedStops}{r.postponedStops > 0 ? ` · ${r.postponedStops} ertelendi` : ''}</td>
                    <td>{r.reroutes}</td>
                    <td className="nowrap">{pair(r.planned, r.driven, (t) => km(t.distanceKm))}</td>
                    <td className="nowrap">{pair(r.planned, r.driven, (t) => formatDuration(t.durationS))}</td>
                    <td className="nowrap">{pair(r.planned, r.driven, (t) => money(t.costTry))}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {d.unmeasured > 0 && (
            <span className="muted">{d.unmeasured} tamamlanmış rota ölçülemedi (kapanış yok ya da yol ağında kopuk bacak).</span>
          )}
          <span className="muted">
            Sürülen yol kuryenin kapatma sırasıdır: depo → kapanan duraklar → depo, kendi yol ağımızdan. Süre ilk ve son kapanış
            arası ölçülür; depodan ilk durağa ve son duraktan depoya dönüş serbest akış sayılır. CO₂ yakıttan tahmindir.
          </span>
        </>
      ))}
    </section>
  );
}

/** Trafik çarpanı: 1,38 ile 1,4 arasındaki fark bir saatlik rotada dakikalar eder. */
const factor = new Intl.NumberFormat('tr-TR', { maximumFractionDigits: 2 });
const pair = (a: DrivenTotals, b: DrivenTotals, f: (t: DrivenTotals) => string) => `${f(a)} → ${f(b)}`;

/** Saate göre trafik: kurye kapanışlarından öğrenilen "serbest akışın kaç katı"; planlar bununla yapılır. */
function TrafficSection() {
  const q = useTrafficProfile();
  const p = q.data;
  const learned = p?.hours.filter((h) => h.learned) ?? [];
  return (
    <section className="card stack" aria-label="Saate göre trafik" style={{ marginTop: 16 }}>
      <h2 style={{ margin: 0 }}>Saate göre trafik</h2>
      {q.isPending && <div className="empty">Yükleniyor…</div>}
      {q.error && <div role="alert" className="alert danger">{q.error.message}</div>}
      {p && !p.enabled && <div className="empty">Trafik öğrenmesi kapalı: planlar serbest akış süresiyle yapılıyor.</div>}
      {p && p.enabled && learned.length === 0 && (
        <div className="empty">Henüz yeterli ölçüm yok: planlar serbest akış süresiyle yapılıyor.</div>
      )}
      {p && p.enabled && learned.length > 0 && (
        <table aria-label="Trafik çarpanları">
          <thead><tr><th>Saat</th><th>Ölçüm</th><th>Çarpan</th><th>Kapıda</th></tr></thead>
          <tbody>
            {learned.map((h) => (
              <tr key={h.hour}>
                <td>{String(h.hour).padStart(2, '0')}:00</td>
                <td>{h.observations}</td>
                <td>×{factor.format(h.factor)}</td>
                <td>{h.doorTimeS === null ? '—' : formatDuration(Math.max(0, h.doorTimeS))}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {p && (
        <span className="muted">
          Son {p.lookbackDays} günün ardışık kapanışlarından: aralık = kapıda geçen süre + çarpan × serbest akış yol süresi.
          Az ölçümlü saatler serbest akış (×1) sayılır; çarpan az veride 1'e doğru çekilir. Listelenmeyen saatlerde çarpan 1.
        </span>
      )}
    </section>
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
