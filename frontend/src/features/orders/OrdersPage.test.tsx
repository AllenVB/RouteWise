import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { todayInDepot } from '../../lib/format';
import { renderAt, signedInAs } from '../../test/render';
import { apiError, server } from '../../test/server';
import { OrdersPage } from './OrdersPage';

const inside = {
  withinServiceArea: true, snappedNodeId: 1902, snapDistanceM: 7.4, reverseGeocoded: 'Cumhuriyet Caddesi',
  distanceToNearestM: 1800, outlier: false, acceptable: true, warnings: [], blockers: [],
};
const outside = {
  withinServiceArea: false, snappedNodeId: null, snapDistanceM: null, reverseGeocoded: null,
  distanceToNearestM: null, outlier: false, acceptable: false, warnings: [],
  blockers: ['Nokta Bandırma hizmet alanının dışında.'],
};
const page = (content: unknown[]) => ({ content, page: 0, size: 200, totalElements: content.length, totalPages: 1 });
const order = (extra: object = {}) => ({
  id: 70, orderNumber: 'BND-2026-00070', recipient: { id: 9, fullName: 'Ayşe Yılmaz' },
  address: { id: 30, text: 'Cumhuriyet Caddesi, Bandırma', verificationStatus: 'DOGRULANDI' },
  weightKg: 4.5, priority: 0, serviceTimeMin: 5, status: 'BEKLEMEDE', postponedTo: null,
  deliveryDate: todayInDepot(), createdAt: '2026-12-09T08:00:00Z', ...extra,
});

describe('OrdersPage', () => {
  let listed: unknown[];

  beforeEach(() => {
    signedInAs('COMPANY');
    listed = [];
    server.use(
      http.get('/api/v1/shipments', () => HttpResponse.json(page(listed))),
      http.get('/api/v1/depots', () => HttpResponse.json([
        { id: 1, name: 'Merkez Depo', addressText: null, lat: 40.35, lon: 27.97, capacityKg: 6000, storedKg: 0,
          storedCount: 0, occupancyPct: 0, central: true, vehicles: [] },
        { id: 3, name: 'Doğu Depo', addressText: null, lat: 40.34, lon: 27.99, capacityKg: 4000, storedKg: 0,
          storedCount: 0, occupancyPct: 0, central: false, vehicles: [] },
      ])),
      http.post('/api/v1/addresses/validate', async ({ request }) => {
        const p = (await request.json()) as { lat: number };
        return HttpResponse.json(p.lat > 40.9 ? outside : inside);
      }),
    );
  });

  async function fill(user: ReturnType<typeof userEvent.setup>) {
    await user.type(await screen.findByLabelText('Müşteri adı'), 'Ayşe Yılmaz');
    await user.type(screen.getByLabelText('Ağırlık (kg)'), '4.5');
  }

  it('should keep confirm disabled until an accepted point is picked', async () => {
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);
    await fill(user);

    expect(screen.getByRole('button', { name: 'Siparişi onayla' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: "Haritada İstanbul'a tıkla" }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Bandırma hizmet alanının dışında');
    expect(screen.getByRole('button', { name: 'Siparişi onayla' })).toBeDisabled();
  });

  it('should save the order with the picked point and list it under its day', async () => {
    let sent: unknown;
    server.use(http.post('/api/v1/orders', async ({ request }) => {
      sent = await request.json();
      listed = [{ ...order(), depotId: 3 }];
      return HttpResponse.json({ ...order(), depotId: 3 }, { status: 201 });
    }));
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);
    await fill(user);
    await user.click(screen.getByRole('button', { name: "Haritada Bandırma'ya tıkla" }));
    expect(await screen.findByText('Adres: Cumhuriyet Caddesi, Bandırma')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Siparişi onayla' }));

    // Sunucu siparişi en uygun depoya yönlendirir; sayfa nereye gittiğini söyler.
    expect(await screen.findByRole('status')).toHaveTextContent('BND-2026-00070 kaydedildi · depo: Doğu Depo');
    expect(sent).toEqual({
      customerName: 'Ayşe Yılmaz', weightKg: 4.5, deliveryDate: todayInDepot(), location: { lat: 40.3521, lon: 27.9767 },
    });
    const table = await screen.findByRole('table');
    expect(within(table).getByText('Ayşe Yılmaz')).toBeInTheDocument();
    expect(within(table).getByText('Doğu Depo')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Bu günün rotasını oluştur/ })).toHaveAttribute('href', `/firma/rota?gun=${todayInDepot()}`);
    // Form temizlenir, gün kalır: arka arkaya aynı güne sipariş girilir.
    expect(screen.getByLabelText('Müşteri adı')).toHaveValue('');
    expect(screen.getByRole('button', { name: 'Siparişi onayla' })).toBeDisabled();
  });

  it('should show validation errors without calling the server', async () => {
    let called = false;
    server.use(http.post('/api/v1/orders', () => { called = true; return HttpResponse.json({}, { status: 201 }); }));
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);
    await user.click(await screen.findByRole('button', { name: "Haritada Bandırma'ya tıkla" }));
    await screen.findByText('Adres: Cumhuriyet Caddesi, Bandırma');

    await user.click(screen.getByRole('button', { name: 'Siparişi onayla' }));

    expect(await screen.findByText('Müşteri adı gerekli.')).toBeInTheDocument();
    expect(screen.getByText('Ağırlık gerekli.')).toBeInTheDocument();
    expect(called).toBe(false);
  });

  it('should show the server error when the order cannot be saved', async () => {
    server.use(http.post('/api/v1/orders', () =>
      HttpResponse.json(apiError('TOO_FAR_FROM_ROAD', 'Nokta yola çok uzak.'), { status: 422 })));
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);
    await fill(user);
    await user.click(screen.getByRole('button', { name: "Haritada Bandırma'ya tıkla" }));
    await screen.findByText('Adres: Cumhuriyet Caddesi, Bandırma');

    await user.click(screen.getByRole('button', { name: 'Siparişi onayla' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Nokta yola çok uzak.');
  });

  it('should send the chosen delivery window with the order', async () => {
    let sent: Record<string, unknown> = {};
    server.use(http.post('/api/v1/orders', async ({ request }) => {
      sent = (await request.json()) as Record<string, unknown>;
      return HttpResponse.json(order({ timeWindowStart: '09:00', timeWindowEnd: '12:00' }), { status: 201 });
    }));
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);
    await fill(user);
    await user.selectOptions(screen.getByLabelText(/Teslimat saati/), 'Sabah 09–12');
    await user.click(screen.getByRole('button', { name: "Haritada Bandırma'ya tıkla" }));
    await screen.findByText('Adres: Cumhuriyet Caddesi, Bandırma');

    await user.click(screen.getByRole('button', { name: 'Siparişi onayla' }));

    await screen.findByRole('status');
    expect(sent).toMatchObject({ timeWindowStart: '09:00', timeWindowEnd: '12:00' });
    expect(screen.getByLabelText(/Teslimat saati/)).toHaveValue('ANY');
  });

  it('should change the window of a waiting order and only show it once dispatched', async () => {
    let put: unknown;
    listed = [order({ timeWindowStart: '09:00:00', timeWindowEnd: '12:00:00' }),
      order({ id: 71, orderNumber: 'BND-2026-00071', status: 'PLANLANDI', timeWindowStart: '15:00', timeWindowEnd: '18:00' })];
    server.use(http.put('/api/v1/shipments/70/time-window', async ({ request }) => {
      put = await request.json();
      return HttpResponse.json(order({ timeWindowStart: '15:00', timeWindowEnd: '18:00' }));
    }));
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);

    const select = await screen.findByRole('combobox', { name: 'BND-2026-00070 teslimat saati' });
    expect(select).toHaveValue('MORNING');
    expect(screen.queryByRole('combobox', { name: 'BND-2026-00071 teslimat saati' })).not.toBeInTheDocument();
    expect(within(screen.getByRole('table')).getByText('15:00–18:00')).toBeInTheDocument();

    await user.selectOptions(select, 'Akşam 15–18');
    await vi.waitFor(() => expect(put).toEqual({ start: '15:00', end: '18:00' }));
  });

  it('should mark full slots of the order\'s depot and day but still let the company choose them', async () => {
    let asked = '';
    listed = [{ ...order(), depotId: 3 }];
    server.use(
      http.get('/api/v1/time-windows/availability', ({ request }) => {
        asked = new URL(request.url).search;
        return HttpResponse.json({
          depotId: 3, date: todayInDepot(), vehicles: 1, stopSeconds: 900, measured: true,
          slots: [{ start: '09:00:00', end: '12:00:00', capacity: 9, booked: 9, full: true },
            { start: '12:00:00', end: '15:00:00', capacity: 9, booked: 0, full: false }],
        });
      }),
    );
    renderAt('/firma/siparisler', <OrdersPage />);

    const select = await screen.findByRole('combobox', { name: 'BND-2026-00070 teslimat saati' });
    const full = await within(select).findByRole('option', { name: 'Sabah 09–12 (dolu)' });
    expect(full).toBeEnabled();
    expect(within(select).getByRole('option', { name: 'Öğle 12–15' })).toBeInTheDocument();
    expect(asked).toBe(`?depotId=3&date=${todayInDepot()}`);
  });

  it('should show why a window was refused', async () => {
    listed = [order()];
    server.use(http.put('/api/v1/shipments/70/time-window', () =>
      HttpResponse.json(apiError('VALIDATION_FAILED', 'Saat aralığı deponun dağıtım saatleri (09:00–17:00) içinde olmalı.'),
        { status: 400 })));
    const user = userEvent.setup();
    renderAt('/firma/siparisler', <OrdersPage />);

    await user.selectOptions(await screen.findByRole('combobox', { name: 'BND-2026-00070 teslimat saati' }), 'Akşam 15–18');

    expect(await screen.findByRole('alert')).toHaveTextContent('09:00–17:00');
  });

  it('should show an empty day', async () => {
    renderAt('/firma/siparisler', <OrdersPage />);
    expect(await screen.findByText('Bu gün için sipariş yok.')).toBeInTheDocument();
  });
});
