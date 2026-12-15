import { useQuery } from '@tanstack/react-query';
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
