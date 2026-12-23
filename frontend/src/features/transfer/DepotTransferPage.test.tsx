import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { renderAt, signedInAs } from '../../test/render';
import { apiError, server } from '../../test/server';
import { DepotTransferPage } from './DepotTransferPage';

const DAY = '2026-12-20';
const depot = (id: number, name: string, central: boolean) => ({
  id, name, addressText: null, lat: 40.35, lon: 27.97, capacityKg: 5000, storedKg: 10, storedCount: 2,
  occupancyPct: 0.2, central, vehicles: [{ id, plate: `10 ABC 00${id}`, capacityKg: 1000 }],
});
const order = (id: number, depotId: number | null, status = 'BEKLEMEDE') => ({
  id, orderNumber: `BND-2026-0800${id}`, recipient: { id, fullName: `Müşteri ${id}` },
  address: { id, text: `Adres ${id}`, verificationStatus: 'DOGRULANDI' }, weightKg: 5, priority: 0, serviceTimeMin: 5,
  status, postponedTo: null, deliveryDate: DAY, createdAt: '2026-12-19T08:00:00Z', depotId,
});
const scenario = (targetDepotId: number | null, label: string, total: number, vehicles: number, moves: unknown[] = []) => ({
  targetDepotId, label, deliveryCostTry: total - (targetDepotId ? 48.76 : 0), transferCostTry: targetDepotId ? 48.76 : 0,
  totalCostTry: total, durationS: 3600, finishS: targetDepotId ? 2100 : 1200, vehicleCount: vehicles, depotsUsed: targetDepotId ? 1 : 2, feasible: true,
  note: null, moves,
});
const page = (content: unknown[]) => ({ content, page: 0, size: 200, totalElements: content.length, totalPages: 1 });

describe('DepotTransferPage', () => {
  let sent: unknown[];

  beforeEach(() => {
    signedInAs('COMPANY');
    sent = [];
    server.use(
      http.get('/api/v1/depots', () => HttpResponse.json([depot(1, 'Merkez Depo', true), depot(3, 'Doğu Depo', false)])),
      http.get('/api/v1/shipments', () => HttpResponse.json(page([order(1, null), order(2, 1, 'PLANLANDI'), order(3, 3)]))),
      http.get('/api/v1/depot-transfers', () => HttpResponse.json([
        { id: 9, shipmentId: 7, orderNumber: 'BND-2026-00007', fromDepotId: 3, toDepotId: 1, transferredAt: '2026-12-19T09:00:00Z' },
      ])),
      http.get('/api/v1/depot-transfers/plan', () => HttpResponse.json({
        date: DAY, shipmentCount: 3, goal: 'COST', reason: '3 paket az: süre bol, en ucuz düzen seçildi.', timeSavedS: -900,
        current: scenario(null, 'Her depo kendi siparişini dağıtır', 530, 2),
        consolidated: [
          scenario(1, 'Hepsi Merkez Depo üzerinden', 328.76, 1,
            [{ fromDepotId: 3, fromDepot: 'Doğu Depo', shipmentIds: [3], weightKg: 5, trips: 1, costTry: 48.76, leadS: 300 }]),
          { ...scenario(3, 'Hepsi Doğu Depo üzerinden', 0, 1), feasible: false, note: 'Doğu Depo deposunda yer yok' },
        ],
        recommendedDepotId: 1, savingTry: 201.24,
      })),
      http.post('/api/v1/depot-transfers', async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json({ moved: 1, toDepotId: 1, toDepot: 'Merkez Depo' });
      }),
    );
  });

  it('should recommend delivering from one depot and apply it with one click', async () => {
    const user = userEvent.setup();
    renderAt('/firma/depo-transfer', <DepotTransferPage />, [], `/firma/depo-transfer?gun=${DAY}`);

    await user.click(screen.getByRole('button', { name: 'Öneriyi hesapla' }));

    expect(await screen.findByText(/Öneri: Hepsi Merkez Depo üzerinden/)).toHaveTextContent('15 dk geç biter');
    expect(screen.getByText(/Öneri:/)).toHaveTextContent('2 → 1 araç');
    expect(screen.getByLabelText('Günün stratejisi')).toHaveTextContent('En tasarruflu · 3 paket');
    const table = screen.getByRole('table', { name: 'Senaryolar' });
    expect(within(table).getByText('Doğu Depo deposunda yer yok')).toBeInTheDocument();
    expect(within(table).getAllByRole('button', { name: 'Aktar' })).toHaveLength(1);   // uygun olmayan senaryo aktarılamaz

    await user.click(within(table).getByRole('button', { name: 'Aktar' }));

    expect(await screen.findByText('1 paket Merkez Depo deposuna aktarıldı.')).toBeInTheDocument();
    expect(sent).toEqual([{ shipmentIds: [3], toDepotId: 1 }]);
  });

  it('should move only picked waiting parcels by hand', async () => {
    const user = userEvent.setup();
    renderAt('/firma/depo-transfer', <DepotTransferPage />, [], `/firma/depo-transfer?gun=${DAY}`);

    const manual = screen.getByRole('region', { name: 'Elle aktarım' });
    // Merkez: depo bilgisi olmayan eski kayıt listelenir, araca yüklenmiş olan listelenmez.
    await within(manual).findByText('BND-2026-08001');
    expect(within(manual).queryByText('BND-2026-08002')).not.toBeInTheDocument();
    expect(within(manual).getByRole('button', { name: 'Paket seç' })).toBeDisabled();

    await user.click(within(manual).getByRole('checkbox', { name: 'BND-2026-08001 seç' }));
    await user.click(within(manual).getByRole('button', { name: '1 paketi aktar' }));

    expect(await within(manual).findByRole('status')).toHaveTextContent('aktarıldı');
    expect(sent).toEqual([{ shipmentIds: [1], toDepotId: 3 }]);
  });

  it('should show the server refusal and the transfer history', async () => {
    server.use(http.post('/api/v1/depot-transfers', () =>
      HttpResponse.json(apiError('DEPOT_FULL', 'Doğu Depo deposunda bu kadar paket için yer yok.'), { status: 409 })));
    const user = userEvent.setup();
    renderAt('/firma/depo-transfer', <DepotTransferPage />, [], `/firma/depo-transfer?gun=${DAY}`);

    expect(await screen.findByText('BND-2026-00007')).toBeInTheDocument();
    const manual = screen.getByRole('region', { name: 'Elle aktarım' });
    await user.click(await within(manual).findByRole('checkbox', { name: 'BND-2026-08001 seç' }));
    await user.click(within(manual).getByRole('button', { name: '1 paketi aktar' }));

    expect(await within(manual).findByRole('alert')).toHaveTextContent('yer yok');
  });

  it('should keep the depots in parallel on a busy day', async () => {
    server.use(http.get('/api/v1/depot-transfers/plan', () => HttpResponse.json({
      date: DAY, shipmentCount: 12, goal: 'TIME',
      reason: '12 paket çok: depolar paralel dağıtınca gün daha erken bitiyor; aktarma önerilmiyor.',
      current: scenario(null, 'Her depo kendi siparişini dağıtır', 900, 2),
      consolidated: [scenario(1, 'Hepsi Merkez Depo üzerinden', 700, 1)],
      recommendedDepotId: null, savingTry: 0, timeSavedS: 0,
    })));
    const user = userEvent.setup();
    renderAt('/firma/depo-transfer', <DepotTransferPage />, [], `/firma/depo-transfer?gun=${DAY}`);

    await user.click(screen.getByRole('button', { name: 'Öneriyi hesapla' }));

    expect(await screen.findByLabelText('Günün stratejisi')).toHaveTextContent('En hızlı · 12 paket');
    expect(screen.getByText('Mevcut düzen korunuyor; aktarma önerilmiyor.')).toBeInTheDocument();
  });
});
