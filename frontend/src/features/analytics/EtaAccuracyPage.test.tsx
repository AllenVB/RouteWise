import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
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

const totals = (extra: object = {}) => ({ distanceKm: 40, durationS: 18000, fuelL: 4, costTry: 1200, co2Kg: 10.46, ...extra });
const driven = (extra: object = {}) => ({
  from: '2026-11-23', to: '2026-12-23', unmeasured: 1,
  planned: totals(), driven: totals({ distanceKm: 44.5, costTry: 1290.5, co2Kg: 11.64 }),
  costDiffPct: 7.5, distanceDiffPct: 11.3,
  routes: [{
    routeId: 7, planDate: '2026-12-21', plate: '10 ABC 001', plannedStops: 12, visitedStops: 11, postponedStops: 1,
    reroutes: 2, planned: totals(), driven: totals({ distanceKm: 44.5, durationS: 19800, costTry: 1290.5 }),
  }],
  ...extra,
});
const hour = (h: number, extra: object = {}) => ({
  hour: h, observations: 0, slope: null, doorTimeS: null, factor: 1, learned: false, ...extra,
});
const traffic = (learned: Record<number, object> = {}, enabled = true) => ({
  enabled, lookbackDays: 60,
  hours: Array.from({ length: 24 }, (_, h) => hour(h, learned[h] ?? {})),
});

describe('EtaAccuracyPage', () => {
  beforeEach(() => {
    signedInAs('COMPANY');
    server.use(
      http.get('/api/v1/analytics/driven-cost', () => HttpResponse.json(driven({ planned: null, driven: null, routes: [], unmeasured: 0 }))),
      http.get('/api/v1/analytics/traffic-profile', () => HttpResponse.json(traffic())),
    );
  });

  describe('planned vs driven cost', () => {
    it('should compare totals and list each completed route', async () => {
      server.use(
        http.get('/api/v1/analytics/eta-accuracy', () => HttpResponse.json(report())),
        http.get('/api/v1/analytics/driven-cost', () => HttpResponse.json(driven())),
      );
      renderAt('/firma/plan-gercek', <EtaAccuracyPage />);

      const section = await screen.findByRole('region', { name: 'Planlanan ve sürülen' });
      const summary = await within(section).findByLabelText('Sürülen özet');
      expect(summary).toHaveTextContent('maliyet (+%7,5)');
      expect(summary).toHaveTextContent('40 km → 44,5 km');
      expect(summary).toHaveTextContent('10,5 kg → 11,6 kg');
      const row = within(section).getByText('10 ABC 001').closest('tr');
      expect(row).toHaveTextContent('21.12.2026');
      expect(row).toHaveTextContent('11/12 · 1 ertelendi');
      expect(row).toHaveTextContent('5 sa 0 dk → 5 sa 30 dk');
      expect(within(section).getByText(/1 tamamlanmış rota ölçülemedi/)).toBeInTheDocument();
    });

    it('should say when nothing was completed and ask for the chosen range', async () => {
      const asked: string[] = [];
      server.use(
        http.get('/api/v1/analytics/eta-accuracy', () => HttpResponse.json(report())),
        http.get('/api/v1/analytics/driven-cost', ({ request }) => {
          asked.push(new URL(request.url).search);
          return HttpResponse.json(driven({ planned: null, driven: null, routes: [], unmeasured: 0 }));
        }),
      );
      const user = userEvent.setup();
      renderAt('/firma/plan-gercek', <EtaAccuracyPage />);

      expect(await screen.findByText('Bu aralıkta tamamlanmış rota yok.')).toBeInTheDocument();
      await user.type(screen.getByLabelText('Bitiş'), '2026-12-20');
      await vi.waitFor(() => expect(asked.at(-1)).toBe('?to=2026-12-20'));
    });
  });

  describe('traffic by hour', () => {
    it('should list the learned hours only', async () => {
      server.use(
        http.get('/api/v1/analytics/eta-accuracy', () => HttpResponse.json(report())),
        http.get('/api/v1/analytics/traffic-profile', () => HttpResponse.json(traffic({
          8: { observations: 42, slope: 1.6, doorTimeS: 150, factor: 1.38, learned: true },
          17: { observations: 15, slope: 2.1, doorTimeS: -20, factor: 1.4, learned: true },
        }))),
      );
      renderAt('/firma/plan-gercek', <EtaAccuracyPage />);

      const table = await screen.findByRole('table', { name: 'Trafik çarpanları' });
      expect(within(table).getAllByRole('row')).toHaveLength(3);
      expect(within(table).getByText('08:00').closest('tr')).toHaveTextContent('42×1,38');
      expect(screen.getByText(/Son 60 günün ardışık kapanışlarından/)).toBeInTheDocument();
    });

    it('should explain free flow when nothing is learned yet or learning is off', async () => {
      server.use(http.get('/api/v1/analytics/eta-accuracy', () => HttpResponse.json(report())));
      const first = renderAt('/firma/plan-gercek', <EtaAccuracyPage />);
      expect(await screen.findByText(/Henüz yeterli ölçüm yok/)).toBeInTheDocument();
      first.unmount();

      server.use(http.get('/api/v1/analytics/traffic-profile', () => HttpResponse.json(traffic({}, false))));
      renderAt('/firma/plan-gercek', <EtaAccuracyPage />);
      expect(await screen.findByText(/Trafik öğrenmesi kapalı/)).toBeInTheDocument();
    });
  });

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
