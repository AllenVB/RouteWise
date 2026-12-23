import { formatDuration } from '../../lib/format';
import { windowLabel, windowOffsetText } from '../../lib/timeWindow';
import type { StopDetail } from '../../types/api';
import { Badge } from './Badge';

/**
 * Durağın teslimat saati aralığı ve planlanan varışın ona göre yeri. Aralık esnek:
 * dışında kalan varış rotayı bozmaz, ama kuryenin ve firmanın görmesi gerekir.
 */
export function StopWindow({ stop }: { stop: Pick<StopDetail, 'timeWindowStart' | 'timeWindowEnd' | 'windowOffsetMin'> }) {
  const label = windowLabel(stop.timeWindowStart, stop.timeWindowEnd);
  if (!label) return null;
  const off = stop.windowOffsetMin;
  const text = off == null || off === 0 ? label : `${label} · ${windowOffsetText(off)}`;
  // Boşluk metin değil kenar payı: adres metni aralık olmadığında olduğu gibi kalır.
  return (
    <span style={{ marginLeft: 6 }}>
      <Badge text={text} tone={off == null || off === 0 ? 'ok' : 'warn'} />
    </span>
  );
}

/**
 * Durak adresten uzakta kapatıldıysa firmaya uyarı. "Adreste yok" anlaşmazlığında
 * bakılacak ilk yer; yakın kapanış ya da konumsuz kapanış için bir şey göstermez.
 */
export function CloseDistance({ stop }: { stop: Pick<StopDetail, 'closedDistanceM' | 'closedFarFromAddress'> }) {
  if (stop.closedFarFromAddress !== true || stop.closedDistanceM == null) return null;
  return (
    <span style={{ marginLeft: 6 }}>
      <Badge text={`Adresten ${formatMeters(stop.closedDistanceM)} uzakta kapatıldı`} tone="warn" />
    </span>
  );
}

function formatMeters(m: number): string {
  return m >= 1000 ? `${(m / 1000).toFixed(1).replace('.', ',')} km` : `${m} m`;
}

/** Yasal mola satırı: planlanan duraktan sonra. */
export function BreakNote({ durationS }: { durationS: number | null | undefined }) {
  return <span className="muted">☕ Mola · {formatDuration(durationS ?? 0)}</span>;
}

/** Mola bu duraktan sonra mı? Rota molasız ya da süresizse hayır. */
export function breakAfter(route: { breakAfterSeq?: number | null; breakDurationS?: number | null }, seq: number) {
  return route.breakAfterSeq === seq && (route.breakDurationS ?? 0) > 0;
}
