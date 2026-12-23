import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { api } from '../../lib/apiClient';

const moveSchema = z.object({
  fromDepotId: z.number(),
  fromDepot: z.string(),
  shipmentIds: z.array(z.number()),
  weightKg: z.number(),
  trips: z.number(),
  costTry: z.number(),
  leadS: z.number(),
});

const scenarioSchema = z.object({
  /** null: her depo kendi paketini dağıtır (bugünkü düzen). */
  targetDepotId: z.number().nullable(),
  label: z.string(),
  deliveryCostTry: z.number(),
  transferCostTry: z.number(),
  totalCostTry: z.number(),
  durationS: z.number(),
  /** Günün dağıtımı ne zaman biter: aktarma + en uzun rota. */
  finishS: z.number(),
  vehicleCount: z.number(),
  depotsUsed: z.number(),
  feasible: z.boolean(),
  note: z.string().nullable(),
  moves: z.array(moveSchema),
});
export type Scenario = z.infer<typeof scenarioSchema>;

const planSchema = z.object({
  date: z.string(),
  shipmentCount: z.number(),
  goal: z.enum(['COST', 'TIME', 'BALANCED']),
  current: scenarioSchema,
  consolidated: z.array(scenarioSchema),
  recommendedDepotId: z.number().nullable(),
  savingTry: z.number(),
  timeSavedS: z.number(),
  reason: z.string(),
});
export type ConsolidationPlan = z.infer<typeof planSchema>;

const transferViewSchema = z.object({
  id: z.number(),
  shipmentId: z.number(),
  orderNumber: z.string().nullable(),
  fromDepotId: z.number(),
  toDepotId: z.number(),
  transferredAt: z.string(),
});

/** Günün tek depo önerisi — sunucu RouteWise ile hesaplar, birkaç saniye sürebilir; elle istenir. */
export function useConsolidationPlan(date: string, enabled: boolean) {
  return useQuery({
    queryKey: ['depot-transfers', 'plan', date],
    queryFn: () => api(`/depot-transfers/plan?date=${date}`, { schema: planSchema }),
    enabled,
    staleTime: 0,
  });
}

export function useTransferHistory() {
  return useQuery({
    queryKey: ['depot-transfers', 'history'],
    queryFn: () => api('/depot-transfers', { schema: z.array(transferViewSchema) }),
  });
}

export function useTransfer() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: { shipmentIds: number[]; toDepotId: number }) =>
      api('/depot-transfers', {
        method: 'POST',
        body,
        schema: z.object({ moved: z.number(), toDepotId: z.number(), toDepot: z.string() }),
      }),
    onSuccess: async () => {
      await Promise.all([
        qc.invalidateQueries({ queryKey: ['depot-transfers'] }),
        qc.invalidateQueries({ queryKey: ['depots'] }),
        qc.invalidateQueries({ queryKey: ['shipments'] }),
      ]);
    },
  });
}
