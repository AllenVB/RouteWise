import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { api, ApiError } from '../../lib/apiClient';
import { algorithmSchema, dispatchResultSchema, optimizeResponseSchema, planSchema, runDetailSchema, type Algorithm } from '../../types/api';

const runSummarySchema = z.object({
  runId: z.number(),
  algorithm: algorithmSchema,
  isApplied: z.boolean(),
  isBaseline: z.boolean(),
  totalDistanceM: z.number(),
  totalDurationS: z.number(),
  totalCostTry: z.number().nullable(),
  vehicleCount: z.number(),
  /** Tahmini CO₂, kg (yakıt × katsayı). */
  totalCo2Kg: z.number().nullable().optional(),
  /** Gün ne zaman biter: en uzun rota (son dönen araç), saniye. */
  makespanS: z.number().nullable().optional(),
  /** Saat aralıklı durak sayısı, aralık dışında varılan ve toplam sapma (dk), planlanan varışa göre. */
  windows: z.object({ stops: z.number(), outside: z.number(), offMinutes: z.number() }).nullable().optional(),
});
export type RunSummary = z.infer<typeof runSummarySchema>;

const freshnessSchema = z.object({ changed: z.boolean(), added: z.number(), removed: z.number() });
export type Freshness = z.infer<typeof freshnessSchema>;

/**
 * Uygulanan koşudan bu yana günün siparişleri değişti mi (eklenen, aktarılan). `ordersVersion`
 * sipariş listesi her yenilendiğinde değişir: sipariş girilince ya da aktarılınca yeniden sorulur.
 */
export function usePlanFreshness(planId: number | undefined, ordersVersion: number) {
  return useQuery({
    queryKey: ['plan', planId, 'freshness', ordersVersion],
    queryFn: () => api(`/plans/${planId}/freshness`, { schema: freshnessSchema }),
    enabled: planId !== undefined,
  });
}

/** Planın tüm koşuları, yeniden eskiye. */
export function usePlanRuns(planId: number | undefined) {
  return useQuery({
    queryKey: ['plan', planId, 'runs'],
    queryFn: () => api(`/plans/${planId}/runs`, { schema: z.array(runSummarySchema) }),
    enabled: planId !== undefined,
  });
}

/** Plan önbellek anahtarı: depo verilmezse merkez deponun planı. */
export const planKey = (date: string, depotId?: number) => (depotId === undefined ? ['plan', date] : ['plan', date, depotId]);

/**
 * Günün (depo verilirse o deponun) planı; yoksa `null` — 404 burada hata değil,
 * "henüz açılmadı" demektir.
 */
export function usePlanForDate(date: string, depotId?: number, enabled = true) {
  return useQuery({
    queryKey: planKey(date, depotId),
    enabled,
    queryFn: async () => {
      try {
        const depot = depotId === undefined ? '' : `&depotId=${depotId}`;
        return await api(`/plans?date=${date}${depot}`, { schema: planSchema });
      } catch (e) {
        if (e instanceof ApiError && e.status === 404) return null;
        throw e;
      }
    },
  });
}

export function useOpenPlan() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (date: string) => api('/plans', { method: 'POST', body: { date }, schema: planSchema }),
    // Ekranın dinlediği anahtar istenen tarihtir; yanıttaki tarihe güvenmek
    // ikisi bir gün bile ayrışırsa (saat dilimi, test verisi) ekranı günceller gibi
    // görünüp güncellemez.
    onSuccess: (plan, date) => qc.setQueryData(['plan', date], plan),
  });
}

/** Planın uygulanan koşusu — sayfa yenilense de son optimizasyon görünsün. */
export function useAppliedRunId(planId: number | undefined) {
  return useQuery({
    queryKey: ['plan', planId, 'runs'],
    queryFn: () => api(`/plans/${planId}/runs`, { schema: z.array(runSummarySchema) }),
    enabled: planId !== undefined,
    select: (runs) => runs.find((r) => r.isApplied)?.runId ?? null,
  });
}

export interface OptimizeBody {
  algorithm: Algorithm;
  /** Yalnızca ROUTEWISE: yalnızca yeni kargo alan rotalar değişir. */
  warmStartFromRunId?: number;
}

export function useOptimize(planId: number | undefined) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: OptimizeBody) =>
      api(`/plans/${planId}/optimize`, { method: 'POST', body, schema: optimizeResponseSchema }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['plan', planId, 'runs'] }),
  });
}

export function useRunDetail(runId: number | null | undefined) {
  return useQuery({
    queryKey: ['run', runId],
    queryFn: () => api(`/runs/${runId}`, { schema: runDetailSchema }),
    enabled: typeof runId === 'number',
    staleTime: Infinity,   // koşular yazıldıktan sonra değişmez
  });
}

/** Geri alınamaz: plan kilitlenir, kargolar PLANLANDI olur. */
export function useDispatch(planId: number | undefined, date: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: () => api(`/plans/${planId}/dispatch`, { method: 'POST', schema: dispatchResultSchema }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['plan', date] }),
  });
}

/** fastAbove null: en hızlı hedef kendiliğinden seçilmez. costPriority: %1 maliyet = costPriority % süre. */
const goalPolicySchema = z.object({ economyBelow: z.number(), fastAbove: z.number().nullable(), costPriority: z.number() });
export type GoalPolicy = z.infer<typeof goalPolicySchema>;

/** Otomatik hedefin eşikleri (sunucu ayarı). */
export function useGoalPolicy() {
  return useQuery({
    queryKey: ['goal-policy'],
    queryFn: () => api('/plans/goal-policy', { schema: goalPolicySchema }),
    staleTime: Infinity,
  });
}
