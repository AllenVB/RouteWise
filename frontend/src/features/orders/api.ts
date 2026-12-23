import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../lib/apiClient';
import { pageSchema, shipmentSchema } from '../../types/api';

/** O günün siparişleri, en yeni üstte. Günde yüzlerce sipariş beklenmez; tek sayfa yeter. */
export function useDayOrders(date: string) {
  const params = new URLSearchParams({ date, page: '0', size: '200', sort: 'createdAt,desc' });
  return useQuery({
    queryKey: ['shipments', 'day', date],
    queryFn: () => api(`/shipments?${params}`, { schema: pageSchema(shipmentSchema) }),
    select: (p) => p.content,
  });
}

export interface OrderBody {
  customerName: string;
  phone?: string;
  weightKg: number;
  deliveryDate: string;
  location: { lat: number; lon: number };
  addressNote?: string;
  timeWindowStart?: string;
  timeWindowEnd?: string;
}

export function useCreateOrder() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: OrderBody) => api('/orders', { method: 'POST', body, schema: shipmentSchema }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['shipments'] }),
  });
}
