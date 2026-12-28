import { useLabResults } from './api';
import type { LabPaired, LabResults } from './api';
import { anyLabel, formatMs, formatNum, formatPct } from './labels';

const RW = 'ROUTEWISE';
const ALNS = 'ALNS';

/** a ile b arasında anlamlı ölçüde iyi olan; ikisi de değilse null. Testler tek yönlüdür: iki yöne de bakılır. */
export function significantWinner(tests: LabPaired[], a: string, b: string): string | null {
  const hit = tests.find((t) => t.candidate === a && t.reference === b && t.significant)
    ?? tests.find((t) => t.candidate === b && t.reference === a && t.significant);
  return hit ? hit.candidate : null;
}

/** "a", "a ve b", "a, b ve c". */
const joinTr = (xs: string[]) => (xs.length < 2 ? xs.join('') : `${xs.slice(0, -1).join(', ')} ve ${xs[xs.length - 1]}`);

/** Ablasyon etiketinden bileşen adı: "Tavlama yok" → "tavlama"; listede "ve" çakışmasın diye "yık-yeniden kur". */
const component = (variant: string) =>
  anyLabel(variant).replace(/ yok$/, '').replace(' ve ', '-').toLocaleLowerCase('tr-TR');

/**
 * Hazır sonuçlardan, hiçbir şey bilmeyen birinin okuyacağı birkaç cümle. Sayılar elle
 * yazılmaz: deney yeniden koşunca cümleler de değişir. Bölümü olmayan cümle atlanır.
 */
export function headlines(data: LabResults): string[] {
  const out: string[] = [];

  const cvrp = data.cvrp;
  const rw = cvrp?.summary[RW];
  const alns = cvrp?.summary[ALNS];
  if (cvrp && rw?.meanGapPct != null && alns?.meanGapPct != null) {
    const w = significantWinner(cvrp.tests, RW, ALNS);
    out.push(`Kapasiteli problemde (CVRP, ${cvrp.instances.length} örnek) RouteWise optimumdan ortalama `
      + `${formatPct(rw.meanGapPct)}, ALNS ${formatPct(alns.meanGapPct)} uzakta; `
      + (w ? `${anyLabel(w)} anlamlı ölçüde daha iyi.` : 'aradaki fark istatistiksel olarak anlamlı değil.'));
    const others = cvrp.tests.filter((t) => t.candidate === RW && t.reference !== ALNS);
    const beaten = others.filter((t) => t.significant).length;
    if (others.length > 0) {
      out.push(beaten === others.length
        ? `RouteWise, ALNS dışındaki ${others.length} yöntemin hepsinden anlamlı ölçüde iyi.`
        : `RouteWise, ALNS dışındaki ${others.length} yöntemin ${beaten} tanesinden anlamlı ölçüde iyi.`);
    }
  }

  const tw = data.vrptw;
  if (tw?.summary[RW] && tw.summary[ALNS]) {
    const w = significantWinner(tw.tests, RW, ALNS);
    const head = `Saat aralıklı problemde (VRPTW, ${tw.instances.length} örnek) `
      + (w ? `${anyLabel(w)} anlamlı ölçüde daha iyi` : 'RouteWise ile ALNS arasında anlamlı fark yok');
    const rx = tw.summary[RW].meanExtraVehicles;
    const ax = tw.summary[ALNS].meanExtraVehicles;
    out.push(rx != null && ax != null
      ? `${head}: en iyi bilinen çözümden ortalama fazla araç RouteWise ${formatNum(rx)}, ALNS ${formatNum(ax)}.`
      : `${head}.`);
  }

  const abl = data.ablation;
  if (abl && abl.tests.length > 0) {
    const vs = abl.tests.filter((t) => t.candidate === 'FULL');
    const helps = vs.filter((t) => t.significant).map((t) => component(t.reference));
    const idle = vs.filter((t) => !t.significant).map((t) => component(t.reference));
    if (helps.length === 0) {
      out.push('Ablasyonda (parça çıkarma deneyi) hiçbir parçanın tek başına anlamlı katkısı görülmedi.');
    } else {
      out.push(`Ablasyon (parça çıkarma deneyi): katkının asıl kaynağı ${joinTr(helps)}`
        + (idle.length > 0 ? `; ${joinTr(idle)} bu örneklerde ölçülebilir fark yaratmıyor.` : '.'));
    }
  }

  const rows = data.robustness?.rows ?? [];
  for (const inst of new Set(rows.map((r) => r.instance))) {
    const ok = rows.filter((r) => r.instance === inst && r.feasible && r.onTimePct != null && r.vehicles != null)
      .sort((a, b) => a.buffer - b.buffer);
    const lo = ok[0];
    const hi = ok[ok.length - 1];
    if (lo && hi && lo.buffer === 0 && hi.buffer > 0) {
      out.push(`Güvenlik payı (tampon) zamanında varışı artırır ama araç ister — ${inst} örneğinde pay `
        + `%0 → %${formatNum(hi.buffer * 100)}: zamanında varış ${formatPct(lo.onTimePct)} → ${formatPct(hi.onTimePct)}, `
        + `araç ${formatNum(lo.vehicles)} → ${formatNum(hi.vehicles)}.`);
      break;
    }
  }

  const exact = data.exact ?? [];
  const dp = exact.reduce<(typeof exact)[number] | undefined>((m, r) => (!m || r.stops > m.stops ? r : m), undefined);
  const dfs = exact.filter((r) => r.dfsMs != null)
    .reduce<(typeof exact)[number] | undefined>((m, r) => (!m || r.stops > m.stops ? r : m), undefined);
  if (dp) {
    out.push(`Held-Karp ${dp.stops} durağın kesin optimumunu ${formatMs(dp.heldKarpMs)} içinde buluyor`
      + (dfs ? `; tüm sıraları denemek (DFS) ${dfs.stops} durakta bile ${formatMs(dfs.dfsMs)} sürüyor.` : '.'));
  }
  return out;
}

/** Sayfanın en üstünde: deneyin sonucu birkaç cümlede. Sonuç yoksa hiçbir şey çizmez. */
export function LabHeadline() {
  const results = useLabResults();
  if (!results.data) return null;
  const items = headlines(results.data);
  if (items.length === 0) return null;
  return (
    <section className="card stack" aria-label="Kısaca sonuç">
      <h2>Kısaca sonuç</h2>
      <ul>
        {items.map((t) => <li key={t}>{t}</li>)}
      </ul>
      <p className="muted">
        Cümleler aşağıdaki hazır deney sonuçlarından hesaplanır; deney yeniden koşunca kendiliğinden güncellenir.
      </p>
    </section>
  );
}
