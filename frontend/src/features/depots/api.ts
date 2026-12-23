import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { api } from '../../lib/apiClient';

export const depotSchema = z.object({
  id: z.number(),
  name: z.string(),
  addressText: z.string().nullable(),
  lat: z.number(),
  lon: z.number(),
  capacityKg: z.number(),
  /** Depoda bekleyen (henüz araca binmemiş) kargo. */
  storedKg: z.number(),
  storedCount: z.number(),
  occupancyPct: z.number(),
  /** Depo bilgisi olmayan eski kargolar bu depoya sayılır. */
  central: z.boolean(),
  vehicles: z.array(z.object({ id: z.number(), plate: z.string(), capacityKg: z.number() })),
  openingTime: z.string().nullable().optional(),
  closingTime: z.string().nullable().optional(),
  /** Adil iş yükü: kurye başına en fazla durak; null = sınırsız. */
  maxStopsPerRoute: z.number().nullable().optional(),
  /** İş Kanunu md. 68 ara dinlenmesi açık mı; süresi çalışma gününden. */
  breakEnabled: z.boolean().optional(),
  breakMinutes: z.number().optional(),
});
export type Depot = z.infer<typeof depotSchema>;

/** Dağıtım merkezleri, id sırasıyla (ilki merkez). */
export function useDepots() {
  return useQuery({
    queryKey: ['depots'],
    queryFn: () => api('/depots', { schema: z.array(depotSchema) }),
  });
}

/** Siparişin deposu; depo bilgisi olmayan eski kayıtlar merkezdedir. */
export function depotOf(depotId: number | null | undefined, depots: Depot[]): Depot | undefined {
  return depotId == null ? depots.find((d) => d.central) : depots.find((d) => d.id === depotId);
}

export interface WorkloadBody {
  maxStopsPerRoute: number | null;
  breakEnabled: boolean;
}

/** Bir sonraki optimizasyondan itibaren geçerli; sevk edilmiş rotalar değişmez. */
export function useUpdateWorkload(depotId: number) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: WorkloadBody) =>
      api(`/depots/${depotId}/workload`, { method: 'PUT', body, schema: depotSchema }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['depots'] }),
  });
}
