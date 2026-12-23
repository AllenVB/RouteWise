import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { renderAt, signedInAs } from '../../test/render';
import { apiError, server } from '../../test/server';
import { EtaAccuracyPage } from './EtaAccuracyPage';

const deviation = (extra: object = {}) => ({
  stops: 40, onTime: 30, early: 4, late: 6, onTimePct: 75, meanMin: 3.5, medianAbsMin: 6, p90AbsMin: 22, ...extra,
});
const report = (extra: object = {}) => ({
  from: '2026-11-23', to: '2026-12-23', toleranceMin: 15, overall: deviation(),
  couriers: [
    { courierId: 1, courierName: 'Ali Kurye', deviation: deviation({ stops: 25, onTimePct: 80, meanMin: -2 }), meanObservedServiceMin: 4.5 },
    { courierId: null, courierName: null, deviation: deviation({ stops: 15 }), meanObservedServiceMin: null },
  ],
  byHour: [{ hour: 9, stops: 12, meanMin: 0 }, { hour: 14, stops: 8, meanMin: 11.5 }],
  windows: { withWindow: 10, inside: 8, insidePct: 80 },
  observedServiceStops: 22, meanObservedServiceMin: 4.5, meanPlannedServiceMin: 5,
  ...extra,
});

describe('EtaAccuracyPage', () => {
  beforeEach(() => signedInAs('COMPANY'));

  it('should summarise how well the plan held', async () => {
    server.use(http.get('/api/v1/analytics/eta-accuracy', () => HttpResponse.json(report())));
    renderAt('/firma/plan-gercek', <EtaAccuracyPage />);

    const summary = await screen.findByLabelText('Özet');
    expect(summary).toHaveTextContent('%75zamanında');
    expect(summary).toHaveTextContent('+3,5 dk');
    expect(summary).toHaveTextContent('%80saat aralığına uyum (10)');
    expect(screen.getByText(/23.11.2026 – 23.12.2026/)).toBeInTheDocument();

    const couriers = screen.getByRole('region', { name: 'Kuryeler' });
    const ali = within(couriers).getByText('Ali Kurye').closest('tr');
    expect(ali).toHaveTextContent('−2 dk');
    expect(ali).toHaveTextContent('4,5 dk');
    expect(within(couriers).getByText('Atanmamış')).toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: 'Saatlere göre' })).getByText('14:00').closest('tr'))
      .toHaveTextContent('+11,5 dk');
  });

  it('should ask the server for the chosen range', async () => {
    const asked: string[] = [];
    server.use(http.get('/api/v1/analytics/eta-accuracy', ({ request }) => {
      asked.push(new URL(request.url).search);
      return HttpResponse.json(report());
    }));
    const user = userEvent.setup();
    renderAt('/firma/plan-gercek', <EtaAccuracyPage />);
    await screen.findByLabelText('Özet');

    await user.type(screen.getByLabelText('Başlangıç'), '2026-12-01');

    await screen.findByLabelText('Özet');
    expect(asked.at(-1)).toBe('?from=2026-12-01');
  });

  it('should show an empty range and server errors', async () => {
    server.use(http.get('/api/v1/analytics/eta-accuracy', ({ request }) =>
      new URL(request.url).searchParams.has('from')
        ? HttpResponse.json(apiError('VALIDATION_FAILED', 'Başlangıç tarihi bitişten sonra olamaz.'), { status: 400 })
        : HttpResponse.json(report({ overall: deviation({ stops: 0, onTimePct: null }), couriers: [], byHour: [] }))));
    const user = userEvent.setup();
    renderAt('/firma/plan-gercek', <EtaAccuracyPage />);

    expect(await screen.findByText('Bu aralıkta teslim edilmiş durak yok.')).toBeInTheDocument();
    await user.type(screen.getByLabelText('Başlangıç'), '2027-01-01');
    expect(await screen.findByRole('alert')).toHaveTextContent('Başlangıç tarihi bitişten sonra olamaz.');
  });
});
