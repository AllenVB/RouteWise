import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { api } from '../../lib/apiClient';
import {
  pageSchema,
  recipientAddressSchema,
  recipientSummarySchema,
  shipmentSchema,
  timeWindowAvailabilitySchema,
  type ShipmentStatus,
} from '../../types/api';

export interface ShipmentFilter {
  status?: ShipmentStatus;
  q?: string;
  page: number;
}

export function useShipments(f: ShipmentFilter) {
  const params = new URLSearchParams({ page: String(f.page), size: '25', sort: 'createdAt,desc' });
  if (f.status) params.set('status', f.status);
  if (f.q?.trim()) params.set('q', f.q.trim());
  return useQuery({
    queryKey: ['shipments', f],
    queryFn: () => api(`/shipments?${params}`, { schema: pageSchema(shipmentSchema) }),
    placeholderData: keepPreviousData,
  });
}

export function useDeleteShipment() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api(`/shipments/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['shipments'] }),
  });
}

export function useRecipientSearch(q: string) {
  return useQuery({
    queryKey: ['recipients', q],
    queryFn: () =>
      api(`/recipients?${new URLSearchParams({ q, size: '10' })}`, { schema: pageSchema(recipientSummarySchema) }),
    placeholderData: keepPreviousData,
  });
}

export function useRecipientAddresses(recipientId: number | null) {
  return useQuery({
    queryKey: ['recipients', recipientId, 'addresses'],
    queryFn: () => api(`/recipients/${recipientId}/addresses`, { schema: z.array(recipientAddressSchema) }),
    enabled: recipientId !== null,
  });
}

export interface CreateShipmentBody {
  recipientId: number;
  addressId: number;
  weightKg: number;
  priority: number;
  serviceTimeMin: number;
}

export function useCreateShipment() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateShipmentBody) =>
      api('/shipments', { method: 'POST', body, schema: shipmentSchema }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['shipments'] }),
  });
}

/** Saat aralığını koyar; ikisi de null ise kaldırır. Kargo kuryeye verildiyse 409. */
export function useSetTimeWindow() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, start, end }: { id: number; start: string | null; end: string | null }) =>
      api(`/shipments/${id}/time-window`, { method: 'PUT', body: { start, end }, schema: shipmentSchema }),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['shipments'] });
      void qc.invalidateQueries({ queryKey: ['time-windows'] });
    },
  });
}

/** Deponun o günkü aralık doluluğu; firma dolu aralığı yine de atayabilir. Depo yoksa merkez depo. */
export function useTimeWindowAvailability(depotId: number | null | undefined, date: string | null | undefined) {
  const p = new URLSearchParams();
  if (depotId != null) p.set('depotId', String(depotId));
  if (date) p.set('date', date);
  return useQuery({
    queryKey: ['time-windows', depotId ?? null, date ?? null],
    queryFn: () => api(`/time-windows/availability?${p}`, { schema: timeWindowAvailabilitySchema }),
    enabled: !!date,
    staleTime: 60_000,
  });
}
