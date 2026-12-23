import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderAt, signedInAs } from '../../test/render';
import { apiError, server } from '../../test/server';
import { DepotsPage } from './DepotsPage';

const depot = (id: number, name: string, storedKg: number, capacityKg: number, plates: string[]) => ({
  id, name, addressText: `${name} adresi`, lat: 40.35, lon: 27.97, capacityKg, storedKg, storedCount: storedKg > 0 ? 2 : 0,
  occupancyPct: Math.round((1000 * storedKg) / capacityKg) / 10, central: id === 1,
  vehicles: plates.map((plate, i) => ({ id: id * 10 + i, plate, capacityKg: 1000 })),
  openingTime: '09:00', closingTime: '18:00', maxStopsPerRoute: id === 2 ? 25 : null, breakEnabled: true, breakMinutes: 60,
});

describe('DepotsPage', () => {
  beforeEach(() => {
    signedInAs('COMPANY');
    server.use(http.get('/api/v1/depots', () => HttpResponse.json([
      depot(1, 'Merkez Depo', 1500, 6000, ['10 ABC 001', '10 ABC 002']),
      depot(2, 'Batı Depo', 3600, 4000, ['10 ABC 003']),
      depot(3, 'Doğu Depo', 0, 4000, []),
    ])));
  });

  it('should show each depot with occupancy, waiting cargo and vehicles', async () => {
    renderAt('/firma/depolar', <DepotsPage />);

    const central = await screen.findByRole('region', { name: 'Merkez Depo' });
    expect(central).toHaveTextContent('merkez');
    expect(central).toHaveTextContent('%25');
    expect(central).toHaveTextContent('2 kargo bekliyor');
    expect(within(central).getByText(/10 ABC 002/)).toBeInTheDocument();
    expect(screen.getByRole('meter', { name: 'Merkez Depo doluluk' })).toHaveAttribute('aria-valuenow', '25');

    const totals = screen.getByLabelText('Toplam');
    expect(totals).toHaveTextContent('3depo');
    expect(totals).toHaveTextContent('4');   // bekleyen kargo
  });

  it('should flag a nearly full depot and one that cannot take orders', async () => {
    renderAt('/firma/depolar', <DepotsPage />);

    expect(await screen.findByRole('meter', { name: 'Batı Depo doluluk' })).toHaveClass('high');
    expect(screen.getByRole('meter', { name: 'Merkez Depo doluluk' })).not.toHaveClass('high');
    expect(within(screen.getByRole('region', { name: 'Doğu Depo' })).getByText(/Araç yok/)).toBeInTheDocument();
  });

  it('should save the stop cap and break of a depot', async () => {
    let sent: unknown;
    server.use(http.put('/api/v1/depots/1/workload', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json({ ...depot(1, 'Merkez Depo', 1500, 6000, []), maxStopsPerRoute: 30, breakEnabled: false });
    }));
    const user = userEvent.setup();
    renderAt('/firma/depolar', <DepotsPage />);

    const form = await screen.findByRole('form', { name: 'Merkez Depo iş yükü' });
    expect(within(form).getByText(/60 dk, günün ortasında/)).toBeInTheDocument();
    const cap = within(form).getByLabelText(/Kurye başına en fazla durak/);
    expect(cap).toHaveValue(null);
    await user.type(cap, '30');
    await user.click(within(form).getByRole('checkbox'));
    await user.click(within(form).getByRole('button', { name: 'Kaydet' }));

    await vi.waitFor(() => expect(sent).toEqual({ maxStopsPerRoute: 30, breakEnabled: false }));
  });

  it('should clear the cap back to unlimited', async () => {
    let sent: unknown;
    server.use(http.put('/api/v1/depots/2/workload', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json(depot(2, 'Batı Depo', 3600, 4000, []));
    }));
    const user = userEvent.setup();
    renderAt('/firma/depolar', <DepotsPage />);

    const form = await screen.findByRole('form', { name: 'Batı Depo iş yükü' });
    const cap = within(form).getByLabelText(/Kurye başına en fazla durak/);
    expect(cap).toHaveValue(25);
    await user.clear(cap);
    await user.click(within(form).getByRole('button', { name: 'Kaydet' }));

    await vi.waitFor(() => expect(sent).toEqual({ maxStopsPerRoute: null, breakEnabled: true }));
  });

  it('should reject a zero cap without calling the server and show server errors', async () => {
    let calls = 0;
    server.use(http.put('/api/v1/depots/1/workload', () => {
      calls++;
      return HttpResponse.json(apiError('VALIDATION_FAILED', 'Durak sınırı en fazla 299 olabilir.'), { status: 400 });
    }));
    const user = userEvent.setup();
    renderAt('/firma/depolar', <DepotsPage />);
    const form = await screen.findByRole('form', { name: 'Merkez Depo iş yükü' });
    const cap = within(form).getByLabelText(/Kurye başına en fazla durak/);

    await user.type(cap, '0');
    await user.click(within(form).getByRole('button', { name: 'Kaydet' }));
    expect(await within(form).findByText('En az 1 olmalı.')).toBeInTheDocument();
    expect(calls).toBe(0);

    await user.clear(cap);
    await user.type(cap, '12');
    await user.click(within(form).getByRole('button', { name: 'Kaydet' }));
    expect(await within(form).findByRole('alert')).toHaveTextContent('en fazla 299');
  });
});
