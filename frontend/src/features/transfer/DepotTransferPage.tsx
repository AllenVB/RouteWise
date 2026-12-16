import { useState } from 'react';
import { useSearchParams } from 'react-router';
import { Badge } from '../../components/ui/Badge';
import { ApiError } from '../../lib/apiClient';
import { formatDate, formatDuration, formatNumber, formatTry, formatWhen, shipmentLabel, todayInDepot } from '../../lib/format';
import { depotOf, useDepots } from '../depots/api';
import { useDayOrders } from '../orders/api';
import { useConsolidationPlan, useTransfer, useTransferHistory, type ConsolidationPlan, type Scenario } from './api';

/** Yalnızca depoda bekleyen paket aktarılır; araca yüklenmiş olan aktarılamaz. */
const MOVABLE = new Set(['BEKLEMEDE', 'ERTELENDI']);

/**
 * Depolar arası transfer: paketleri tek depoda toplayıp oradan dağıtmak araç ve sürücü
 * tasarrufu sağlıyorsa önerilir; paketler elle de aktarılabilir.
 */
export function DepotTransferPage() {
  const [params, setParams] = useSearchParams();
  const date = params.get('gun') ?? todayInDepot();
  const [asked, setAsked] = useState(false);
  const plan = useConsolidationPlan(date, asked);
  const transfer = useTransfer();
  const [done, setDone] = useState<string | null>(null);

  function changeDay(d: string) {
    setParams(d ? { gun: d } : {});
    setAsked(false);
    setDone(null);
  }

  function apply(s: Scenario) {
    if (s.targetDepotId === null) return;
    const ids = s.moves.flatMap((m) => m.shipmentIds);
    transfer.mutate({ shipmentIds: ids, toDepotId: s.targetDepotId }, {
      onSuccess: (r) => { setDone(`${r.moved} paket ${r.toDepot} deposuna aktarıldı.`); setAsked(false); },
    });
  }

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Depo transfer</h1>
          <p className="muted">Paketleri depolar arasında aktar; tek depodan dağıtarak araç ve sürücü tasarrufu yap.</p>
        </div>
        <label>
          Gün
          <input type="date" value={date} onChange={(e) => changeDay(e.target.value)} />
        </label>
      </div>

      <div className="stack">
        <section className="card stack" aria-label="Tek depo önerisi">
          <h2>Tek depo önerisi · {formatDate(date)}</h2>
          <p className="muted">
            Günün paketleri için iki düzen RouteWise ile hesaplanır: her depo kendi paketini dağıtır, ya da paketler tek
            depoya aktarılıp oradan dağıtılır. Seçim paket sayısına göre: az pakette süre bol, en ucuzu (genelde tek depo);
            çok pakette gün erken bitmeli, en erken biteni (genelde depolar paralel); arada ikisi birlikte tartılır. Tek
            depoda aktarma seferlerinin maliyeti ve süresi de eklenir.
          </p>
          <div>
            <button type="button" className="primary" disabled={plan.isFetching} onClick={() => { setDone(null); if (asked) void plan.refetch(); else setAsked(true); }}>
              {plan.isFetching ? 'Hesaplanıyor…' : 'Öneriyi hesapla'}
            </button>
          </div>
          {plan.error instanceof ApiError && <div role="alert" className="alert danger">{plan.error.message}</div>}
          {asked && plan.data && !plan.isFetching && <Proposal plan={plan.data} busy={transfer.isPending} onApply={apply} />}
          {done && <div role="status" className="alert ok">{done}</div>}
          {transfer.error instanceof ApiError && <div role="alert" className="alert danger">{transfer.error.message}</div>}
        </section>

        <ManualTransfer date={date} />
        <History />
      </div>
    </>
  );
}

const goalLabel: Record<ConsolidationPlan['goal'], string> = {
  COST: 'En tasarruflu',
  BALANCED: 'Dengeli',
  TIME: 'En hızlı',
};

/** "₺310 tasarruf, 15 dk erken" — negatifler "fazla" / "geç" olarak yazılır. */
function effect(savingTry: number, timeSavedS: number): string {
  const money = savingTry >= 0 ? `${formatTry(savingTry)} tasarruf` : `${formatTry(-savingTry)} fazla maliyet`;
  if (Math.abs(timeSavedS) < 60) return money;
  const time = timeSavedS > 0 ? `${formatDuration(timeSavedS)} erken biter` : `${formatDuration(-timeSavedS)} geç biter`;
  return `${money}, ${time}`;
}

function Proposal({ plan, busy, onApply }: { plan: ConsolidationPlan; busy: boolean; onApply: (s: Scenario) => void }) {
  if (plan.shipmentCount === 0) return <div className="empty">Bu gün depoda bekleyen paket yok.</div>;
  if (plan.consolidated.length === 0) {
    return <div className="alert info">Bu günün paketleri zaten tek depoda; aktarılacak bir şey yok.</div>;
  }
  const rows = [plan.current, ...plan.consolidated];
  const recommended = plan.consolidated.find((s) => s.targetDepotId === plan.recommendedDepotId);
  return (
    <>
      <div className="strategy" aria-label="Günün stratejisi">
        <b>{goalLabel[plan.goal]}</b> · {plan.shipmentCount} paket — {plan.reason}
      </div>
      {recommended ? (
        <div className="alert ok" role="status">
          Öneri: {recommended.label} — {effect(plan.savingTry, plan.timeSavedS)}
          {' '}({plan.current.vehicleCount} → {recommended.vehicleCount} araç).
        </div>
      ) : (
        <div className="alert info" role="status">Mevcut düzen korunuyor; aktarma önerilmiyor.</div>
      )}
      <div className="table-wrap">
        <table aria-label="Senaryolar">
          <thead>
            <tr><th>Düzen</th><th>Araç</th><th>Dağıtım</th><th>Aktarma</th><th>Toplam</th><th>Bitiş</th><th /></tr>
          </thead>
          <tbody>
            {rows.map((s) => {
              const isRec = s === recommended;
              const gain = plan.current.totalCostTry - s.totalCostTry;
              return (
                <tr key={s.targetDepotId ?? 'current'} className={isRec ? 'selected' : undefined}>
                  <td>
                    {isRec ? <b>{s.label}</b> : s.label}
                    {s.moves.length > 0 && (
                      <div className="muted">
                        {s.moves.map((m) => `${m.fromDepot}: ${m.shipmentIds.length} paket, ${m.trips} sefer`).join(' · ')}
                      </div>
                    )}
                    {s.note && <div className="field-error">{s.note}</div>}
                  </td>
                  <td>{s.vehicleCount}</td>
                  <td className="nowrap">{formatTry(s.deliveryCostTry)}</td>
                  <td className="nowrap">{s.targetDepotId === null ? '—' : formatTry(s.transferCostTry)}</td>
                  <td className="nowrap">
                    <b>{formatTry(s.totalCostTry)}</b>
                    {s.targetDepotId !== null && s.feasible && (
                      <div className={gain >= 0 ? 'muted' : 'field-error'}>{gain >= 0 ? `−${formatTry(gain)}` : `+${formatTry(-gain)}`}</div>
                    )}
                  </td>
                  <td className="nowrap">{formatDuration(s.finishS)}</td>
                  <td>
                    {s.targetDepotId !== null && s.feasible && s.moves.length > 0 && (
                      <button type="button" className={isRec ? 'primary' : ''} disabled={busy} onClick={() => onApply(s)}>
                        Aktar
                      </button>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </>
  );
}

function ManualTransfer({ date }: { date: string }) {
  const depots = useDepots();
  const list = depots.data ?? [];
  const orders = useDayOrders(date);
  const transfer = useTransfer();
  const [from, setFrom] = useState<number | null>(null);
  const [to, setTo] = useState<number | null>(null);
  const [picked, setPicked] = useState<Set<number>>(new Set());
  const [done, setDone] = useState<string | null>(null);

  const source = from ?? list[0]?.id ?? null;
  const target = to ?? list.find((d) => d.id !== source)?.id ?? null;
  const waiting = (orders.data ?? []).filter((s) => MOVABLE.has(s.status) && depotOf(s.depotId, list)?.id === source);
  const pickedIds = waiting.filter((s) => picked.has(s.id)).map((s) => s.id);

  function toggle(id: number) {
    const next = new Set(picked);
    if (next.has(id)) next.delete(id); else next.add(id);
    setPicked(next);
  }

  function send() {
    if (target === null || pickedIds.length === 0) return;
    setDone(null);
    transfer.mutate({ shipmentIds: pickedIds, toDepotId: target }, {
      onSuccess: (r) => { setDone(`${r.moved} paket ${r.toDepot} deposuna aktarıldı.`); setPicked(new Set()); },
    });
  }

  return (
    <section className="card stack" aria-label="Elle aktarım">
      <h2>Elle aktarım</h2>
      <div className="row" style={{ alignItems: 'flex-end' }}>
        <label style={{ flex: 1 }}>
          Kaynak depo
          <select value={source ?? ''} onChange={(e) => { setFrom(Number(e.target.value)); setPicked(new Set()); }}>
            {list.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
          </select>
        </label>
        <label style={{ flex: 1 }}>
          Hedef depo
          <select value={target ?? ''} onChange={(e) => setTo(Number(e.target.value))}>
            {list.filter((d) => d.id !== source).map((d) => (
              <option key={d.id} value={d.id}>{d.name} · %{formatNumber(d.occupancyPct)} dolu</option>
            ))}
          </select>
        </label>
        <button type="button" className="primary" disabled={pickedIds.length === 0 || transfer.isPending} onClick={send}>
          {pickedIds.length > 0 ? `${pickedIds.length} paketi aktar` : 'Paket seç'}
        </button>
      </div>
      {waiting.length === 0 ? (
        <div className="empty">{formatDate(date)} için bu depoda bekleyen paket yok.</div>
      ) : (
        <div className="table-wrap">
          <table aria-label="Depodaki paketler">
            <thead><tr><th /><th>Sipariş no</th><th>Müşteri</th><th>Adres</th><th>Ağırlık</th><th>Durum</th></tr></thead>
            <tbody>
              {waiting.map((s) => (
                <tr key={s.id}>
                  <td><input type="checkbox" aria-label={`${s.orderNumber} seç`} checked={picked.has(s.id)} onChange={() => toggle(s.id)} /></td>
                  <td className="nowrap"><b>{s.orderNumber}</b></td>
                  <td>{s.recipient.fullName ?? '—'}</td>
                  <td>{s.address.text ?? '—'}</td>
                  <td className="nowrap">{formatNumber(s.weightKg)} kg</td>
                  <td><Badge {...shipmentLabel[s.status]} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {done && <div role="status" className="alert ok">{done}</div>}
      {transfer.error instanceof ApiError && <div role="alert" className="alert danger">{transfer.error.message}</div>}
    </section>
  );
}

function History() {
  const history = useTransferHistory();
  const depots = useDepots();
  const name = (id: number) => depots.data?.find((d) => d.id === id)?.name ?? `#${id}`;
  return (
    <section className="card stack" aria-label="Transfer geçmişi">
      <h2>Transfer geçmişi</h2>
      {history.data?.length === 0 && <div className="empty">Henüz transfer yok.</div>}
      {history.data && history.data.length > 0 && (
        <div className="table-wrap">
          <table aria-label="Geçmiş">
            <thead><tr><th>Ne zaman</th><th>Sipariş no</th><th>Nereden</th><th>Nereye</th></tr></thead>
            <tbody>
              {history.data.map((t) => (
                <tr key={t.id}>
                  <td className="nowrap">{formatWhen(t.transferredAt)}</td>
                  <td className="nowrap">{t.orderNumber ?? `#${t.shipmentId}`}</td>
                  <td>{name(t.fromDepotId)}</td>
                  <td>{name(t.toDepotId)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
