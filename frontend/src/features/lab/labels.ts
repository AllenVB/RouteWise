import type { LabMethod } from './api';

export const methodLabel: Record<LabMethod, string> = {
  NAIVE: 'Geliş sırası',
  GREEDY_NN: 'En yakın komşu',
  SAVINGS: 'Clarke-Wright',
  CLUSTER: 'Küme önce, rota sonra',
  TABU: 'Tabu arama',
  ALNS: 'ALNS',
  ROUTEWISE: 'RouteWise',
};

/** Ablasyon: RouteWise'ın bileşenleri birer birer kapatılır. */
export const variantLabel: Record<string, string> = {
  FULL: 'Tam RouteWise',
  NO_MULTI_START: 'Çoklu başlangıç yok',
  NO_ANNEAL: 'Tavlama yok',
  NO_RUIN_RECREATE: 'Yık ve yeniden kur yok',
  NO_TWO_OPT_STAR: '2-opt* yok',
  NO_VEHICLE_SWAP: 'Araç takası yok',
  NO_POLISH: 'Son cilalama yok',
};

export const operatorLabel: Record<string, string> = {
  random: 'Yık: rastgele',
  worst: 'Yık: en pahalı',
  related: 'Yık: ilişkili (Shaw)',
  route: 'Yık: bütün rota',
  greedy: 'Onar: açgözlü',
  regret2: 'Onar: pişmanlık-2',
};

export const anyLabel = (key: string) =>
  (methodLabel as Record<string, string>)[key] ?? variantLabel[key] ?? key;

const pct2 = new Intl.NumberFormat('tr-TR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const n1 = new Intl.NumberFormat('tr-TR', { maximumFractionDigits: 1 });

/** Sapma ve oranlar: "%1,25". */
export const formatPct = (v: number | null | undefined) => (v == null ? '—' : `%${pct2.format(v)}`);
export const formatNum = (v: number | null | undefined) => (v == null ? '—' : n1.format(v));
export const formatMs = (v: number | null | undefined) =>
  v == null ? '—' : v >= 1000 ? `${n1.format(v / 1000)} sn` : `${n1.format(v)} ms`;
/** p-değeri: çok küçükse "< 0,0001". */
export const formatP = (p: number) => (p < 0.0001 ? '< 0,0001' : p.toLocaleString('tr-TR', { maximumFractionDigits: 4 }));
