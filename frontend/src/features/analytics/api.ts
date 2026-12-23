import { useMutation, useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { api, apiFile, saveFile } from '../../lib/apiClient';

export const periodSchema = z.enum(['WEEK', 'MONTH', 'YEAR']);
export type Period = z.infer<typeof periodSchema>;

const bucketSchema = z.object({
  start: z.string(),
  end: z.string(),
  plans: z.number(),
  shipments: z.number(),
  optimizedCostTry: z.number(),
  baselineCostTry: z.number(),
  savingsTry: z.number(),
  /** Ağırlıklı: (Σ naive − Σ uygulanan) / Σ naive. */
  savingsPct: z.number().nullable(),
  optimizedDistanceM: z.number(),
  baselineDistanceM: z.number(),
  distanceSavingsPct: z.number().nullable(),
});
export type Bucket = z.infer<typeof bucketSchema>;

export const savingsSchema = z.object({
  period: periodSchema,
  from: z.string(),
  to: z.string(),
  result: z.object({ period: periodSchema, buckets: z.array(bucketSchema), total: bucketSchema.nullable() }),
});
export type Savings = z.infer<typeof savingsSchema>;

export interface Range {
  period: Period;
  /** Boşsa sunucu varsayılanı: bugüne kadar 12 hafta / 12 ay / 5 yıl. */
  from: string;
  to: string;
}

function query(r: Range, extra: Record<string, string> = {}) {
  const p = new URLSearchParams({ period: r.period, ...extra });
  if (r.from) p.set('from', r.from);
  if (r.to) p.set('to', r.to);
  return p.toString();
}

export function useSavings(r: Range) {
  return useQuery({
    queryKey: ['savings', r],
    queryFn: () => api(`/analytics/savings?${query(r)}`, { schema: savingsSchema }),
  });
}

export type Format = 'XLSX' | 'PDF' | 'THESIS';

const extension: Record<Format, string> = { XLSX: 'xlsx', PDF: 'pdf', THESIS: 'zip' };

/** Raporu indirir ve tarayıcıya kaydettirir; dosya adı sunucudan. */
export function useDownloadReport() {
  return useMutation({
    mutationFn: async ({ range, format }: { range: Range; format: Format }) => {
      const { blob, filename } = await apiFile(`/analytics/export?${query(range, { format })}`,
        `routewise-${format === 'THESIS' ? 'tez' : 'rapor'}.${extension[format]}`);
      saveFile(blob, filename);
      return filename;
    },
  });
}

const deviationSchema = z.object({
  stops: z.number(),
  onTime: z.number(),
  early: z.number(),
  late: z.number(),
  onTimePct: z.number().nullable(),
  /** İşaretli ortalama, dk: artı = plandan geç. */
  meanMin: z.number().nullable(),
  medianAbsMin: z.number().nullable(),
  p90AbsMin: z.number().nullable(),
});
export type Deviation = z.infer<typeof deviationSchema>;

export const etaAccuracySchema = z.object({
  from: z.string(),
  to: z.string(),
  toleranceMin: z.number(),
  overall: deviationSchema,
  couriers: z.array(z.object({
    courierId: z.number().nullable(),
    courierName: z.string().nullable(),
    deviation: deviationSchema,
    meanObservedServiceMin: z.number().nullable(),
  })),
  byHour: z.array(z.object({ hour: z.number(), stops: z.number(), meanMin: z.number() })),
  windows: z.object({ withWindow: z.number(), inside: z.number(), insidePct: z.number().nullable() }),
  observedServiceStops: z.number(),
  meanObservedServiceMin: z.number().nullable(),
  meanPlannedServiceMin: z.number().nullable(),
});
export type EtaAccuracy = z.infer<typeof etaAccuracySchema>;

/** Plan ve gerçek: boş tarih sunucu varsayılanı (son 30 gün). */
export function useEtaAccuracy(from: string, to: string) {
  const p = new URLSearchParams();
  if (from) p.set('from', from);
  if (to) p.set('to', to);
  return useQuery({
    queryKey: ['eta-accuracy', from, to],
    queryFn: () => api(`/analytics/eta-accuracy?${p}`, { schema: etaAccuracySchema }),
  });
}
