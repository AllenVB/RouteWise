import { screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { renderAt, signedInAs } from '../../test/render';
import { server } from '../../test/server';
import { DepotsPage } from './DepotsPage';

const depot = (id: number, name: string, storedKg: number, capacityKg: number, plates: string[]) => ({
  id, name, addressText: `${name} adresi`, lat: 40.35, lon: 27.97, capacityKg, storedKg, storedCount: storedKg > 0 ? 2 : 0,
  occupancyPct: Math.round((1000 * storedKg) / capacityKg) / 10, central: id === 1,
  vehicles: plates.map((plate, i) => ({ id: id * 10 + i, plate, capacityKg: 1000 })),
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
});
