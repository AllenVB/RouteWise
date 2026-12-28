import { useMemo } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useSearchParams } from 'react-router';
import { MapView, type LngLat, type MapLine, type MapMarker } from '../../components/map/MapView';
import { breakAfter, BreakNote, CloseDistance, StopWindow } from '../../components/ui/StopWindow';
import { api, ApiError } from '../../lib/apiClient';
import {
  excludedReasonLabel,
  formatDate,
  formatDuration,
  formatKg,
  formatKm,
  formatNumber,
  formatTry,
  routeColor,
  todayInDepot,
} from '../../lib/format';
import { optimizeResponseSchema, planSchema, type Algorithm, type OptimizeResponse, type RunDetail } from '../../types/api';
import { useDayOrders } from '../orders/api';
import { depotOf, useDepots, type Depot } from '../depots/api';
import {
  planKey, useGoalPolicy, usePlanForDate, usePlanFreshness, usePlanRuns, useRunDetail, type Freshness, type GoalPolicy,
  type RunSummary,
} from '../planning/api';

/** Tabloda ve haritada gösterilen adlar; "rastgele" başlangıç rotası siparişlerin geliş sırasıdır. */
export const strategyLabel: Record<string, string> = {
  NAIVE: 'Rastgele rota (geliş sırası)',
  GREEDY_NN: 'En yakın komşu',
  SAVINGS: 'Clarke-Wright',
  ROUTEWISE: 'RouteWise',
};

/** Karşılaştırma sırası: RouteWise en son koşar, böylece günün uygulanan rotası o olur. */
const COMPARED: Algorithm[] = ['GREEDY_NN', 'SAVINGS', 'ROUTEWISE'];
const TABLE_ORDER: Algorithm[] = ['NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE'];

/** RouteWise'ın küçülttüğü ölçü; diğer yöntemler bundan etkilenmez. */
export type Goal = 'COST' | 'TIME' | 'BALANCED';

export const strategyText: Record<Goal, { title: string; why: string }> = {
  COST: { title: 'En tasarruflu', why: 'Az kargo var: öncelik en düşük maliyet.' },
  BALANCED: { title: 'Fiyat / performans', why: 'Fiyat öncelikli: maliyet ve süre birlikte tartılır, arada kalınca ucuz olan seçilir.' },
  TIME: { title: 'En hızlı', why: 'Çok kargo var: öncelik hepsini gününde dağıtmak; iş araçlara bölünür, gün en erken biter (ek araç kendini ödüyorsa).' },
};

/** Sunucudaki kuralın aynısı — yalnızca hesaplamadan önce göstermek için; asıl karar sunucuda. */
export function expectedGoal(count: number, policy: GoalPolicy): Goal {
  if (policy.fastAbove !== null && count > policy.fastAbove) return 'TIME';
  if (count < policy.economyBelow) return 'COST';
  return 'BALANCED';
}

/** Her yöntemin en yeni koşusu; yalnızca son adım "Optimize et" ise (uygulanan koşu RouteWise). */
function comparedRuns(runs: RunSummary[]): RunSummary[] | null {
  const applied = runs.find((r) => r.isApplied);
  if (applied?.algorithm !== 'ROUTEWISE') return null;
  const rows = TABLE_ORDER.map((a) => runs.find((r) => r.algorithm === a))
    .filter((r): r is RunSummary => r !== undefined);
  return rows.length > 1 ? rows : null;
}

/**
 * Gün ve depo seç → "Rota oluştur" siparişleri geliş sırasıyla (optimizasyonsuz) dağıtır →
 * "Optimize et" diğer yöntemleri ve RouteWise'ı aynı siparişlerde koşturur; harita
 * RouteWise'ı gösterir, alttaki tablolar ne kadar maliyet ve süre kazandırdığını.
 * Sonuçlar planın kayıtlı koşularından okunur: sayfa yenilenince de görünür.
 * Her depo kendisine yönlendirilmiş siparişleri kendi araçlarıyla dağıtır; planı da ayrıdır.
 */
export function RoutePage() {
  const [params, setParams] = useSearchParams();
  const date = params.get('gun') ?? todayInDepot();
  const policy = useGoalPolicy();
  const depots = useDepots();
  const depotList = useMemo(() => depots.data ?? [], [depots.data]);
  const asked = Number(params.get('depo'));
  const depot = depotList.find((d) => d.id === asked) ?? depotList[0];
  const depotId = depot?.id;

  const plan = usePlanForDate(date, depotId, depotId !== undefined);
  const dayOrders = useDayOrders(date);
  const ordersOf = (d: Depot) => (dayOrders.data ?? []).filter((s) => depotOf(s.depotId, depotList)?.id === d.id);
  const orders = { isPending: dayOrders.isPending || depots.isPending, data: depot ? ordersOf(depot) : undefined };
  const runs = usePlanRuns(plan.data?.id);
  const locked = plan.data != null && plan.data.status !== 'TASLAK';

  const qc = useQueryClient();
  const run = useMutation({
    mutationFn: async (algorithms: Algorithm[]) => {
      // Plan yoksa açılır; aynı gün için tekrar açmak mevcut planı döndürür.
      let p = plan.data;
      if (!p) {
        p = await api('/plans', { method: 'POST', body: { date, depotId }, schema: planSchema });
        qc.setQueryData(planKey(date, depotId), p);
      }
      let last: OptimizeResponse | undefined;
      for (const algorithm of algorithms) {
        last = await api(`/plans/${p.id}/optimize`, {
          method: 'POST',
          // Hedefi sunucu günün kargo sayısına göre seçer.
          body: algorithm === 'ROUTEWISE' ? { algorithm, goal: 'AUTO' } : { algorithm },
          schema: optimizeResponseSchema,
        });
      }
      await Promise.all([
        qc.invalidateQueries({ queryKey: ['plan', p.id, 'runs'] }),
        qc.invalidateQueries({ queryKey: ['plan', p.id, 'freshness'] }),
      ]);
      return last;
    },
  });

  const all = runs.data ?? [];
  const applied = all.find((r) => r.isApplied);
  const naive = all.find((r) => r.algorithm === 'NAIVE');
  const compared = comparedRuns(all);
  const detail = useRunDetail(applied?.runId);
  const { markers, lines } = useMemo(() => drawing(detail.data), [detail.data]);
  const orderCount = orders.data?.length ?? 0;
  const built = all.length > 0;
  const excluded = run.data?.excluded ?? [];
  // Rota kurulduktan sonra sipariş girildi ya da başka depoya aktarıldıysa harita eskidir.
  const freshness = usePlanFreshness(built && !locked ? plan.data?.id : undefined, dayOrders.dataUpdatedAt);
  const optimized = applied?.algorithm === 'ROUTEWISE';
  // Siparişler değiştiyse başlangıç rotası da yeniden kurulur: RouteWise eski bir geliş
  // sırasıyla (başka sipariş kümesiyle) kıyaslanmasın.
  const stale = freshness.data?.changed === true;
  const optimize = () => run.mutate(stale ? ['NAIVE', ...COMPARED] : COMPARED);
  const rebuild = () => (optimized ? optimize() : run.mutate(['NAIVE']));

  function choose(next: { gun?: string; depo?: number }) {
    const gun = next.gun ?? date;
    const depo = next.depo ?? depotId;
    setParams({ ...(gun ? { gun } : {}), ...(depo !== undefined ? { depo: String(depo) } : {}) });
    run.reset();
  }

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Rota</h1>
          <p className="muted">Gün ve depo seç, rotayı oluştur, sonra optimize et.</p>
        </div>
        <label>
          Gün
          <input type="date" value={date} onChange={(e) => choose({ gun: e.target.value })} />
        </label>
      </div>

      {depotList.length > 1 && (
        <div className="depot-tabs" role="group" aria-label="Depo">
          {depotList.map((d) => (
            <button key={d.id} type="button" aria-pressed={d.id === depotId} className={d.id === depotId ? 'primary' : ''}
              onClick={() => choose({ depo: d.id })}>
              {d.name} <span className="count">{ordersOf(d).length}</span>
            </button>
          ))}
        </div>
      )}

      <div className="grid-2">
        <section className="card stack" aria-label="Adımlar">
          <p>
            <b>{formatDate(date)}</b>{depot && <> · {depot.name}</>} · {orders.isPending ? 'siparişler yükleniyor…' : `${orderCount} sipariş`}
            {depot && <span className="muted"> · {depot.vehicles.length} araç</span>}
          </p>
          {locked && (
            <div className="alert info">Bu günün rotası kuryelere gönderildi; yeniden hesaplanamaz. Haritada gönderilen rota görünüyor.</div>
          )}
          {!locked && (
            <div className="stack">
              <button type="button" className={built ? '' : 'primary'} disabled={run.isPending || orderCount === 0}
                onClick={() => run.mutate(['NAIVE'])}>
                1. Rota oluştur
              </button>
              {policy.data && orderCount > 0 && (
                <Strategy goal={run.data?.goal ?? expectedGoal(orderCount, policy.data)} policy={policy.data} />
              )}
              <button type="button" className={built ? 'primary' : ''} disabled={run.isPending || !built}
                onClick={optimize}>
                2. Optimize et
              </button>
              {run.isPending && <span className="muted" role="status">Hesaplanıyor…</span>}
              {freshness.data && stale && !run.isPending && (
                <Stale freshness={freshness.data} optimized={optimized} onRebuild={rebuild} />
              )}
              {orderCount === 0 && !orders.isPending && (
                <p className="muted">Bu gün bu depoya yönlendirilmiş sipariş yok. Siparişler, girilirken en uygun depoya otomatik yönlendirilir.</p>
              )}
            </div>
          )}
          {optimized && naive && <Verdicts rw={applied} base={naive} />}
          {run.error instanceof ApiError && <div role="alert" className="alert danger">{run.error.message}</div>}

          {applied && <Headline shown={applied} naive={naive} />}
          {excluded.length > 0 && (
            <div className="alert warn">
              {excluded.length} sipariş rotaya alınamadı:
              <ul>
                {excluded.map((e) => (
                  <li key={e.shipmentId}>{e.orderNumber ?? `#${e.shipmentId}`} — {excludedReasonLabel[e.reason] ?? e.reason}</li>
                ))}
              </ul>
            </div>
          )}
          {detail.data && <StopOrder detail={detail.data} />}
        </section>

        <section className="card stack" aria-label="Harita">
          <MapView markers={markers.length > 0 ? markers : depotPins(depotList, depotId)} lines={lines} height={520} />
        </section>
      </div>

      {compared && <Comparison rows={compared} costPriority={policy.data?.costPriority} />}
    </>
  );
}

/** Rota kurulduktan sonra siparişler değişti: harita eski; son adım yeniden koşulur. */
function Stale({ freshness, optimized, onRebuild }: { freshness: Freshness; optimized: boolean; onRebuild: () => void }) {
  const parts = [
    freshness.added > 0 ? `${freshness.added} yeni sipariş eklendi` : null,
    freshness.removed > 0 ? `${freshness.removed} sipariş bu depodan çıktı (aktarıldı, silindi ya da ertelendi)` : null,
  ].filter((p): p is string => p !== null);
  return (
    <div className="alert warn" role="status" aria-label="Siparişler değişti">
      <b>Rota oluşturulduktan sonra siparişler değişti:</b> {parts.join('; ')}. Haritadaki rota eski siparişlere göre.
      <div className="row-action">
        <button type="button" className="primary" onClick={onRebuild}>
          {optimized ? 'Rotayı güncelle ve yeniden optimize et' : 'Rotayı güncelle'}
        </button>
      </div>
    </div>
  );
}

export type Verdict = 'better' | 'worse' | 'same';
export interface VerdictItem { label: string; verdict: Verdict; text: string }

/** Bir ölçü: küçüğü iyidir; `eps` altındaki fark "aynı" sayılır. */
interface Measure {
  label: string;
  value: (r: RunSummary) => number | null | undefined;
  eps: number;
  format: (v: number) => string;
  less: string;
  more: string;
  /** Yüzde de yazılsın mı (araç sayısında anlamsız). */
  pct: boolean;
}

const MEASURES: Measure[] = [
  { label: 'Maliyet', value: (r) => r.totalCostTry, eps: 0.5, format: formatTry, less: 'daha az', more: 'daha fazla', pct: true },
  { label: 'Mesafe', value: (r) => r.totalDistanceM, eps: 10, format: formatKm, less: 'daha kısa', more: 'daha uzun', pct: true },
  { label: 'Toplam süre', value: (r) => r.totalDurationS, eps: 30, format: formatDuration, less: 'daha kısa', more: 'daha uzun', pct: true },
  { label: 'Günün bitişi', value: (r) => r.makespanS, eps: 30, format: formatDuration, less: 'daha erken', more: 'daha geç', pct: false },
  { label: 'Araç sayısı', value: (r) => r.vehicleCount, eps: 0, format: (v) => `${formatNumber(v)} araç`, less: 'daha az', more: 'daha fazla', pct: false },
  { label: 'CO₂', value: (r) => r.totalCo2Kg, eps: 0.05, format: formatKg, less: 'daha az', more: 'daha fazla', pct: true },
  {
    label: 'Saat aralığı dışı',
    value: (r) => (r.windows && r.windows.stops > 0 ? r.windows.outside : null),
    eps: 0, format: (v) => `${formatNumber(v)} durak`, less: 'daha az', more: 'daha fazla', pct: false,
  },
];

/**
 * RouteWise'ın başlangıç rotasına (geliş sırası) göre her ölçüdeki farkı: iyiyse avantaj,
 * kötüyse dezavantaj, eşikten küçükse aynı. Değeri olmayan ölçü atlanır.
 */
export function verdicts(rw: RunSummary, base: RunSummary): VerdictItem[] {
  const out: VerdictItem[] = [];
  for (const m of MEASURES) {
    const a = m.value(base);
    const b = m.value(rw);
    if (a == null || b == null) continue;
    const gain = a - b;
    if (Math.abs(gain) <= m.eps) {
      out.push({ label: m.label, verdict: 'same', text: `aynı (${m.format(b)})` });
      continue;
    }
    const share = m.pct && a > 0 ? ` (%${formatNumber(Math.round((1000 * Math.abs(gain)) / a) / 10)})` : '';
    out.push(gain > 0
      ? { label: m.label, verdict: 'better', text: `${m.format(gain)} ${m.less}${share}` }
      : { label: m.label, verdict: 'worse', text: `${m.format(-gain)} ${m.more}${share}` });
  }
  const rank: Record<Verdict, number> = { better: 0, worse: 1, same: 2 };
  return out.sort((x, y) => rank[x.verdict] - rank[y.verdict]);
}

/** "Optimize et"in hemen altında: RouteWise neyi kazandırdı (yeşil), neyden verdi (kırmızı). */
function Verdicts({ rw, base }: { rw: RunSummary; base: RunSummary }) {
  const items = verdicts(rw, base);
  if (items.length === 0) return null;
  return (
    <div className="stack" style={{ gap: 6 }}>
      <span className="muted">RouteWise, başlangıç rotasına (geliş sırası) göre:</span>
      <ul className="verdicts" aria-label="RouteWise başlangıç rotasına göre">
        {items.map((i) => (
          <li key={i.label} className={`verdict ${i.verdict}`}>
            <b>{i.verdict === 'better' ? '✓ ' : i.verdict === 'worse' ? '✗ ' : ''}{i.label}</b>
            {i.text}
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Günün stratejisi ve kural: kargo sayısı eşiklere göre hedefi belirler. */
function Strategy({ goal, policy }: { goal: Goal; policy: GoalPolicy }) {
  const t = strategyText[goal];
  return (
    <div className="strategy" aria-label="Günün stratejisi">
      <div><span className="muted">Günün stratejisi:</span> <b>{t.title}</b></div>
      <div className="muted">{t.why}</div>
      <div className="muted rule">
        {policy.fastAbove === null
          ? <>Kargo sayısı &lt; {policy.economyBelow}: en tasarruflu · {policy.economyBelow} ve üstü: fiyat/performans (%1 maliyet = %{formatNumber(policy.costPriority)} süre)</>
          : <>Kargo sayısı &lt; {policy.economyBelow}: en tasarruflu · {policy.economyBelow}–{policy.fastAbove}: fiyat/performans · &gt; {policy.fastAbove}: en hızlı</>}
      </div>
    </div>
  );
}

function Headline({ shown, naive }: { shown: RunSummary; naive: RunSummary | undefined }) {
  const isRw = shown.algorithm === 'ROUTEWISE';
  return (
    <div className="stats" aria-label="Sonuç">
      <div className="stat"><b>{strategyLabel[shown.algorithm]}</b><span>haritadaki rota</span></div>
      <div className="stat"><b>{shown.totalCostTry === null ? '—' : formatTry(shown.totalCostTry)}</b><span>maliyet</span></div>
      <div className="stat"><b>{formatDuration(shown.totalDurationS)}</b><span>toplam süre · {shown.vehicleCount} araç</span></div>
      {shown.totalCo2Kg != null && (
        <div className="stat"><b>{formatKg(shown.totalCo2Kg)}</b><span>tahmini CO₂</span></div>
      )}
      {isRw && naive && naive.totalCostTry !== null && shown.totalCostTry !== null && (
        <div className="stat">
          <b>{formatTry(naive.totalCostTry - shown.totalCostTry)} · {signedDuration(naive.totalDurationS - shown.totalDurationS)}</b>
          <span>rastgele rotaya göre tasarruf</span>
        </div>
      )}
    </div>
  );
}

const pct = (gain: number, of: number) => (of > 0 ? ` (%${formatNumber((100 * gain) / of)})` : '');
const signedDuration = (s: number) => (s >= 0 ? formatDuration(s) : `−${formatDuration(-s)}`);

/** İki tablo: maliyet ve süre; her satırda RouteWise'ın o yönteme göre kazancı. */
/** `costPriority` yüklenmediyse fiyat/performans cümlesi gösterilmez. */
function Comparison({ rows, costPriority }: { rows: RunSummary[]; costPriority: number | undefined }) {
  const rw = rows.find((r) => r.algorithm === 'ROUTEWISE') as RunSummary;
  const others = rows.filter((r) => r !== rw);
  const costs = rows.map((r) => r.totalCostTry).filter((c): c is number => c !== null);
  const cheapest = rw.totalCostTry !== null && costs.every((c) => rw.totalCostTry! <= c + 0.005);
  const fastest = rows.every((r) => rw.totalDurationS <= r.totalDurationS);
  const finish = (r: RunSummary) => r.makespanS ?? null;
  const earliest = !fastest && others.length > 0 && rows.every((r) => finish(r) !== null)
    && others.every((r) => finish(rw)! <= finish(r)!);
  // Fiyat/performans: her ölçü rakiplerin en iyisine göre yüzde, maliyet `costPriority` kat ağırlıklı
  // (optimizer'la aynı tartı); toplamı en küçük olan en iyi.
  const rivalCost = Math.min(...others.map((r) => r.totalCostTry ?? Infinity));
  const rivalTime = Math.min(...others.map((r) => r.totalDurationS));
  const weight = costPriority ?? 1;
  const score = (r: RunSummary) => (r.totalCostTry ?? Infinity) / rivalCost + r.totalDurationS / (weight * rivalTime);
  const bestBalanced = costPriority !== undefined && others.length > 0 && Number.isFinite(rivalCost) && rivalTime > 0
    && others.every((r) => score(rw) <= score(r) + 1e-9);
  const costOf = (r: RunSummary) => (r.totalCostTry === null ? '—' : formatTry(r.totalCostTry));
  // Saat aralığı cezası para değildir: tabloda görünmez. Aralıklı sipariş varsa ayrı sütunda gösterilir.
  const windowed = rows.some((r) => (r.windows?.stops ?? 0) > 0);
  const fitOf = (r: RunSummary) => (r.windows && r.windows.stops > 0
    ? `${r.windows.outside}/${r.windows.stops} durak${r.windows.outside > 0 ? ` · ${formatDuration(r.windows.offMinutes * 60)}` : ''}`
    : '—');
  const keptMore = windowKeepers(rw, others);
  const name = (r: RunSummary) => (r === rw ? <b>{strategyLabel[r.algorithm]}</b> : strategyLabel[r.algorithm]);
  const sorted = [...others, rw];

  return (
    <section className="card stack" aria-label="Karşılaştırma" style={{ marginTop: 16 }}>
      <h2 style={{ margin: 0 }}>RouteWise diğer yöntemlere göre ne kazandırdı?</h2>
      <p className="muted">Aynı gün, aynı siparişler, aynı araçlar. Maliyet: yakıt + sürücü + araç günlük gideri. CO₂: yakıttan tahmin (dizel, 2,615 kg/L).</p>
      {cheapest && (
        <div className="alert ok" role="status">
          En düşük maliyet RouteWise'ın: {costOf(rw)} — karşılaştırılan {others.length} yöntemin hepsinden ucuz ya da eşit.
        </div>
      )}
      {fastest && (
        <div className="alert ok" role="status">
          En kısa süre RouteWise'ın: {formatDuration(rw.totalDurationS)} — karşılaştırılan {others.length} yöntemin hepsinden kısa ya da eşit.
        </div>
      )}
      {earliest && (
        <div className="alert ok" role="status">
          Gün en erken RouteWise'la biter: son araç {formatDuration(finish(rw)!)} sonra dönüyor — karşılaştırılan {others.length} yöntemin hepsinden erken ya da eşit.
        </div>
      )}
      {!(cheapest && fastest) && bestBalanced && (
        <div className="alert ok" role="status">
          Fiyat öncelikli değerlendirmede (%1 maliyet = %{formatNumber(weight)} süre) en iyi sonuç RouteWise'ın.
        </div>
      )}

      <h3 style={{ margin: '8px 0 0' }}>Maliyet tablosu</h3>
      <div className="table-wrap">
        <table aria-label="Maliyet tablosu">
          <thead>
            <tr>
              <th>Yöntem</th><th>Mesafe</th><th>Araç</th><th>CO₂</th>{windowed && <th>Saat aralığı dışı</th>}<th>Maliyet</th>
              <th>RouteWise'ın maliyet tasarrufu</th>
            </tr>
          </thead>
          <tbody>
            {sorted.map((r) => {
              const gain = r.totalCostTry !== null && rw.totalCostTry !== null ? r.totalCostTry - rw.totalCostTry : null;
              return (
                <tr key={r.algorithm} className={r === rw ? 'selected' : undefined}>
                  <td>{name(r)}</td>
                  <td className="nowrap">{formatKm(r.totalDistanceM)}</td>
                  <td>{r.vehicleCount}</td>
                  <td className="nowrap">{r.totalCo2Kg == null ? '—' : formatKg(r.totalCo2Kg)}</td>
                  {windowed && <td className="nowrap">{fitOf(r)}</td>}
                  <td className="nowrap">{costOf(r)}</td>
                  <td className="nowrap">{r === rw || gain === null ? '—' : gain >= 0 ? `${formatTry(gain)}${pct(gain, r.totalCostTry ?? 0)}` : `−${formatTry(-gain)}`}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      {windowed && (
        <p className="muted">
          Saat aralığı dışı: müşteriye söz verilen saat aralığından erken ya da geç varılan durak / aralıklı durak sayısı ve
          toplam sapma. Aralık dışı varışın cezası para değildir, maliyete yazılmaz.
        </p>
      )}
      {keptMore.length > 0 && (
        <div className="alert info" role="status">
          {keptMore.map((r) => strategyLabel[r.algorithm]).join(', ')} RouteWise'tan ucuz, ama müşteriye söz verilen saat aralığını
          daha çok bozuyor. RouteWise aradaki farkı saatlere uymak için ödüyor.
        </div>
      )}

      <h3 style={{ margin: '8px 0 0' }}>Süre tablosu</h3>
      <div className="table-wrap">
        <table aria-label="Süre tablosu">
          <thead>
            <tr><th>Yöntem</th><th>Toplam süre</th><th>Bitiş</th><th>RouteWise'ın süre kazancı</th></tr>
          </thead>
          <tbody>
            {sorted.map((r) => {
              const gain = r.totalDurationS - rw.totalDurationS;
              return (
                <tr key={r.algorithm} className={r === rw ? 'selected' : undefined}>
                  <td>{name(r)}</td>
                  <td className="nowrap">{formatDuration(r.totalDurationS)}</td>
                  <td className="nowrap">{finish(r) === null ? '—' : formatDuration(finish(r)!)}</td>
                  <td className="nowrap">{r === rw ? '—' : `${signedDuration(gain)}${gain > 0 ? pct(gain, r.totalDurationS) : ''}`}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <p className="muted">
        Süre: araçların yolda ve teslimatta geçirdiği toplam süre. Bitiş: son aracın depoya dönüşü (gün ne zaman biter). RouteWise günün stratejisinde tüm yöntemleri geçer: az
        kargoda maliyette, diğer günlerde fiyat öncelikli tartıda (maliyet ve süre rakiplerin en iyisine göre yüzde; %1 maliyet = %{formatNumber(weight)} süre,
        arada kalınca ucuz olan seçilir). Diğer ölçüde de çoğunlukla öndedir, ama güçlü bir yöntem o ölçüde daha iyi olabilir; tablo bunu
        olduğu gibi gösterir. Negatif değer RouteWise'ın o ölçüde geride kaldığını gösterir.
      </p>
    </section>
  );
}

/**
 * RouteWise'tan ucuz ama saat aralığını daha çok bozan yöntemler (daha çok aralık dışı durak,
 * ya da aynı sayıda durakla daha büyük sapma): maliyet farkının sebebi tabloda görünsün.
 */
export function windowKeepers(rw: RunSummary, others: RunSummary[]): RunSummary[] {
  const mine = rw.windows;
  if (!mine || mine.stops === 0 || rw.totalCostTry === null) return [];
  return others.filter((r) => {
    const w = r.windows;
    if (!w || r.totalCostTry === null || r.totalCostTry >= rw.totalCostTry! - 0.005) return false;
    return w.outside > mine.outside || (w.outside === mine.outside && w.offMinutes > mine.offMinutes);
  });
}

/** Araç başına durak sırası — haritadaki numaralarla aynı. */
function StopOrder({ detail }: { detail: RunDetail }) {
  return (
    <div className="stack" aria-label="Durak sırası">
      {detail.routes.map((route, idx) => (
        <div key={route.id}>
          <b style={{ color: routeColor(idx) }}>{route.plate ?? `Araç ${route.vehicleId}`}</b>
          <span className="muted">
            {' '}· {route.stops.length} durak · {formatKm(route.totalDistanceM)}
            {route.co2Kg != null && <> · {formatKg(route.co2Kg)} CO₂</>}
          </span>
          <ol style={{ margin: '4px 0 0', paddingLeft: 20 }}>
            {route.stops.map((s) => (
              <li key={s.id}>
                {s.addressText ?? s.orderNumber}<StopWindow stop={s} /><CloseDistance stop={s} />
                {breakAfter(route, s.sequenceNo) && <><br /><BreakNote durationS={route.breakDurationS} /></>}
              </li>
            ))}
          </ol>
        </div>
      ))}
    </div>
  );
}

/** Rota yokken depolar: seçili depo vurgulu. */
function depotPins(depots: Depot[], selected: number | undefined): MapMarker[] {
  return depots.map((d) => ({
    id: `depot-${d.id}`, lat: d.lat, lon: d.lon, label: d.name.charAt(0),
    tone: d.id === selected ? 'depot' : 'pending', title: d.name,
  }));
}

function drawing(d: RunDetail | undefined): { markers: MapMarker[]; lines: MapLine[] } {
  if (!d) return { markers: [], lines: [] };
  const markers: MapMarker[] = [{ id: 'depot', lat: d.depot.lat, lon: d.depot.lon, label: 'D', tone: 'depot', title: d.depot.name }];
  const lines: MapLine[] = [];
  d.routes.forEach((route, idx) => {
    const color = routeColor(idx);
    for (const s of route.stops) {
      if (s.lat === null || s.lon === null) continue;
      markers.push({ id: s.id, lat: s.lat, lon: s.lon, label: String(s.sequenceNo), color, title: s.addressText ?? undefined });
    }
    if (route.geometry) lines.push({ id: route.id, coordinates: route.geometry.coordinates as LngLat[], color });
  });
  return { markers, lines };
}
