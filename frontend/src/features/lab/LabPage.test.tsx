import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { renderAt, signedInAs } from '../../test/render';
import { apiError, server } from '../../test/server';
import { LabPage } from './LabPage';

const instances = [
  { name: 'A-n32-k5', family: 'CVRP', group: 'A', customers: 31, capacity: 100, bksDistance: 784, bksVehicles: 5, bksOptimal: true },
  { name: 'c101', family: 'VRPTW', group: 'C1', customers: 100, capacity: 200, bksDistance: 828.94, bksVehicles: 10, bksOptimal: false },
];

const summary = (meanGapPct: number | null, best: number, extra: object = {}) => ({
  feasible: meanGapPct == null ? 0 : 2, instances: 2, meanGapPct, medianGapPct: meanGapPct, atBks: best, best,
  meanVehicles: 5.5, medianTimeMs: 2500, ...extra,
});
const cell = (gapPct: number) => ({ feasible: true, objective: 800, distance: 800, distanceMin: 790, distanceMax: 810,
  gapPct, vehicles: 5, timeMs: 1200, runs: 3 });
const paired = (candidate: string, reference: string, significant: boolean, wilcoxonP: number) => ({
  candidate, reference, n: 27, candidateBetter: 25, ties: 1, candidateWorse: 1, meanDiff: -40, medianDiff: -30,
  meanDiffPct: -5.2, wilcoxonStatistic: 3, wilcoxonP, tStatistic: -6, tP: 0.0002, significant, note: null,
});

const results = {
  generatedAt: '2026-12-27T10:00:00+00:00',
  budget: 'full',
  seeds: [1, 2, 3],
  budgets: { annealIterations: 20000, alnsIterations: 1500, tabuIterations: 1200, tabuCandidates: 120 },
  vehicleWeight: 1000,
  fleetSlack: 1,
  cvrp: {
    instances: [
      { instance: 'A-n32-k5', group: 'A', customers: 31, bksDistance: 784, bksVehicles: 5, bksOptimal: true,
        results: { SAVINGS: cell(6.12), ALNS: cell(0), ROUTEWISE: cell(0) } },
      { instance: 'A-n33-k5', group: 'A', customers: 32, bksDistance: 661, bksVehicles: 5, bksOptimal: true,
        results: { SAVINGS: { feasible: false, error: 'x' }, ALNS: cell(1.3), ROUTEWISE: cell(0.5) } },
    ],
    summary: { SAVINGS: summary(6.12, 0), ALNS: summary(0.65, 1), ROUTEWISE: summary(0.25, 2, { meanExtraVehicles: 1.5 }) },
    tests: [paired('ROUTEWISE', 'SAVINGS', true, 0.00001), paired('ALNS', 'ROUTEWISE', false, 0.43)],
    alnsWeights: { random: 1.1, worst: 2.5, related: 1.4, route: 0.6, greedy: 1.9, regret2: 2.2 },
  },
  ablation: {
    instances: [],
    summary: { FULL: summary(0.25, 2), NO_ANNEAL: summary(2.1, 0) },
    tests: [paired('FULL', 'NO_ANNEAL', true, 0.0003)],
  },
  fleet: { limited: { ROUTEWISE: summary(0.25, 2) }, unlimited: { ROUTEWISE: summary(4.8, 0) } },
  windows: [
    { instance: 'r101', model: 'hard', distance: 1682, vehicles: 20, lateStops: 0, windowViolation: 0, bksDistance: 1650.8, bksVehicles: 19 },
    { instance: 'r101', model: 'soft', distance: 1490, vehicles: 15, lateStops: 23, windowViolation: 3600, bksDistance: 1650.8, bksVehicles: 19 },
  ],
  robustness: {
    noise: { travelCv: 0.25, serviceCv: 0.4, dayCv: 0.1, samples: 1000 },
    rows: [
      { instance: 'r101', buffer: 0, feasible: true, distance: 1682, vehicles: 20, onTimePct: 91.2, daysWithLatePct: 99.1,
        meanLateS: 400, overtimePct: 0, makespanMeanS: 200, makespanP95S: 220, plannedMakespanS: 190 },
      { instance: 'r101', buffer: 0.3, feasible: false, error: 'InfeasibleError: sığmıyor' },
    ],
  },
  exact: [
    { stops: 10, heldKarpMs: 2.1, heldKarpStates: 5120, objective: 300, dfsMs: 1384, dfsExplored: 250000 },
    { stops: 18, heldKarpMs: 510, heldKarpStates: 2359296, objective: 420 },
  ],
};

const solved = {
  instance: 'A-n32-k5', family: 'CVRP', method: 'ALNS', seed: 7, budget: 'quick', feasible: true, error: null,
  distance: 790, gapPct: 0.77, vehicles: 5, objective: 790, computationTimeMs: 1850, lateStops: null,
  bksDistance: 784, bksVehicles: 5, bksOptimal: true,
  coords: [[50, 50], [10, 10], [90, 10], [90, 90]], routes: [[1, 2], [3]],
  operatorWeights: { random: 1.2, regret2: 2.4 },
};

describe('LabPage', () => {
  beforeEach(() => {
    signedInAs('COMPANY');
    server.use(http.get('/api/v1/lab/instances', () => HttpResponse.json(instances)));
  });

  it('should explain every technique and say how to produce missing results', async () => {
    server.use(http.get('/api/v1/lab/results', () =>
      HttpResponse.json(apiError('NOT_FOUND', 'Hazır laboratuvar sonucu bulunamadı.'), { status: 404 })));
    renderAt('/firma/laboratuvar', <LabPage />);

    expect(screen.getByRole('heading', { name: 'Algoritma laboratuvarı' })).toBeInTheDocument();
    const rows = within(screen.getByRole('table', { name: 'Teknikler' })).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getAllByRole('cell')[0]?.textContent)).toEqual(['A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I']);
    expect(rows[1]).toHaveTextContent('Held-Karp');
    expect(await screen.findByText(/Hazır deney sonucu henüz üretilmemiş/)).toHaveTextContent('python -m app.lab.suite');
  });

  it('should show any other results error as it is', async () => {
    server.use(http.get('/api/v1/lab/results', () =>
      HttpResponse.json(apiError('OPTIMIZER_UNAVAILABLE', 'Rota hesaplama servisine ulaşılamadı.'), { status: 502 })));
    renderAt('/firma/laboratuvar', <LabPage />);

    expect(await screen.findByText('Rota hesaplama servisine ulaşılamadı.')).toBeInTheDocument();
  });

  it('should show the benchmark tables, tests, ablation, fleet, windows, robustness and exact timings', async () => {
    server.use(http.get('/api/v1/lab/results', () => HttpResponse.json(results)));
    renderAt('/firma/laboratuvar', <LabPage />);

    const cvrp = within(await screen.findByRole('table', { name: 'CVRP özet' })).getAllByRole('row').slice(1);
    expect(cvrp).toHaveLength(3);
    expect(cvrp[2]).toHaveTextContent('RouteWise2 / 2%0,25%0,2522');
    expect(cvrp[2]).toHaveClass('selected');
    expect(cvrp[2]).toHaveTextContent('5,51,5');
    expect(cvrp[0]).toHaveTextContent('5,5—');
    const tests = within(screen.getByRole('table', { name: 'CVRP anlamlılık' })).getAllByRole('row').slice(1);
    expect(tests[0]).toHaveTextContent('< 0,0001');
    expect(tests[0]).toHaveTextContent('anlamlı ölçüde daha iyi');
    expect(tests[1]).toHaveTextContent('fark kanıtlanamadı');
    const perInstance = within(screen.getByRole('table', { name: 'CVRP örnekleri' })).getAllByRole('row');
    expect(perInstance[2]).toHaveTextContent('olursuz');
    expect(perInstance[1]).toHaveTextContent('784 · 5 araç (optimum)');
    expect(screen.getByRole('figure', { name: 'ALNS — operatörlerin son ağırlığı (CVRP ortalaması)' })).toHaveTextContent('Onar: pişmanlık-2');

    expect(screen.queryByRole('region', { name: 'VRPTW sonuçları' })).not.toBeInTheDocument();
    expect(within(screen.getByRole('table', { name: 'Ablasyon özet' })).getAllByRole('row')[2]).toHaveTextContent('Tavlama yok');
    expect(screen.getByRole('table', { name: 'Filo karşılaştırması' })).toHaveTextContent('RouteWise%0,25%4,802,5 sn2,5 sn');
    const windows = within(screen.getByRole('table', { name: 'Aralık modelleri' })).getAllByRole('row');
    expect(windows[2]).toHaveTextContent('r101esnek151.4902360 dk');
    const robust = within(screen.getByRole('table', { name: 'Dayanıklılık sonuçları' })).getAllByRole('row');
    expect(robust[1]).toHaveTextContent('%91,20');
    expect(robust[2]).toHaveTextContent('Bu tamponla plan filoya sığmıyor.');
    const exact = within(screen.getByRole('table', { name: 'Kesin yöntem süreleri' })).getAllByRole('row');
    expect(exact[1]).toHaveTextContent('1,4 sn');
    expect(exact[2]).toHaveTextContent('koşmaz (10 üstü)');
    expect(exact[2]).toHaveTextContent('510 ms');
  });

  it('should open with a plain-language summary computed from the results', async () => {
    server.use(http.get('/api/v1/lab/results', () => HttpResponse.json(results)));
    renderAt('/firma/laboratuvar', <LabPage />);

    const box = await screen.findByRole('region', { name: 'Kısaca sonuç' });
    const items = within(box).getAllByRole('listitem').map((li) => li.textContent);
    expect(items[0]).toBe('Kapasiteli problemde (CVRP, 2 örnek) RouteWise optimumdan ortalama %0,25, ALNS %0,65 uzakta; '
      + 'aradaki fark istatistiksel olarak anlamlı değil.');
    expect(items[1]).toBe('RouteWise, ALNS dışındaki 1 yöntemin hepsinden anlamlı ölçüde iyi.');
    expect(items[2]).toBe('Ablasyon (parça çıkarma deneyi): katkının asıl kaynağı tavlama.');
    expect(items[3]).toBe('Held-Karp 18 durağın kesin optimumunu 510 ms içinde buluyor; tüm sıraları denemek (DFS) 10 durakta bile 1,4 sn sürüyor.');
    expect(items).toHaveLength(4);
  });

  it('should run one instance live and draw its routes', async () => {
    server.use(http.get('/api/v1/lab/results', () => HttpResponse.json(results)));
    let sent: unknown;
    server.use(http.post('/api/v1/lab/solve', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json(solved);
    }));
    const user = userEvent.setup();
    renderAt('/firma/laboratuvar', <LabPage />);
    const live = screen.getByRole('region', { name: 'Canlı koşu' });

    await within(live).findByRole('option', { name: 'A-n32-k5 · 31 müşteri' });
    expect(within(live).queryByLabelText('Sert saat aralığı')).not.toBeInTheDocument();
    await user.selectOptions(within(live).getByLabelText('Yöntem'), 'ALNS');
    await user.clear(within(live).getByLabelText('Tohum'));
    await user.type(within(live).getByLabelText('Tohum'), '7');
    await user.click(within(live).getByRole('button', { name: 'Koştur' }));

    const out = await within(live).findByRole('status', { name: 'Koşu sonucu' });
    expect(sent).toEqual({ instance: 'A-n32-k5', method: 'ALNS', seed: 7, hardWindows: true });
    expect(out).toHaveTextContent('%0,77Optimumdan sapma');
    expect(out).toHaveTextContent('790 / 784Mesafe');
    expect(out).toHaveTextContent('1,9 snSüre');
    expect(within(out).getByRole('table', { name: 'ALNS operatör ağırlıkları' })).toHaveTextContent('Onar: pişmanlık-22,4');
    const sketch = within(live).getByRole('img', { name: 'A-n32-k5 rotaları: 2 araç' });
    expect(sketch.querySelectorAll('polyline')).toHaveLength(2);
    expect(sketch.querySelectorAll('circle')).toHaveLength(3);
  });

  it('should offer soft windows on Solomon and report an infeasible or failed run', async () => {
    server.use(http.get('/api/v1/lab/results', () => HttpResponse.json(results)));
    const bodies: unknown[] = [];
    let fail = false;
    server.use(http.post('/api/v1/lab/solve', async ({ request }) => {
      bodies.push(await request.json());
      if (fail) return HttpResponse.json(apiError('OPTIMIZER_TIMEOUT', 'Rota hesaplaması zaman aşımına uğradı.'), { status: 504 });
      return HttpResponse.json({ ...solved, instance: 'c101', family: 'VRPTW', method: 'NAIVE', feasible: false,
        error: 'Müşteriler 25 araca sığmıyor.', routes: [] });
    }));
    const user = userEvent.setup();
    renderAt('/firma/laboratuvar', <LabPage />);
    const live = screen.getByRole('region', { name: 'Canlı koşu' });

    await within(live).findByRole('option', { name: 'c101 · C1' });
    await user.selectOptions(within(live).getByLabelText('Örnek'), 'c101');
    await user.selectOptions(within(live).getByLabelText('Yöntem'), 'NAIVE');
    await user.click(within(live).getByLabelText('Sert saat aralığı'));
    await user.click(within(live).getByRole('button', { name: 'Koştur' }));

    expect(await within(live).findByRole('status')).toHaveTextContent('Geliş sırası olurlu çözüm kuramadı: Müşteriler 25 araca sığmıyor.');
    expect(bodies[0]).toEqual({ instance: 'c101', method: 'NAIVE', seed: 1, hardWindows: false });

    fail = true;
    await user.click(within(live).getByRole('button', { name: 'Koştur' }));
    expect(await within(live).findByText('Rota hesaplaması zaman aşımına uğradı.')).toBeInTheDocument();
  });

  it('should simulate a buffered plan', async () => {
    server.use(http.get('/api/v1/lab/results', () => HttpResponse.json(results)));
    let sent: unknown;
    let feasible = true;
    server.use(http.post('/api/v1/lab/robustness', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json({
        instance: 'c101', method: 'ROUTEWISE', buffer: 0.2, feasible, error: feasible ? null : 'sığmıyor', distance: 900,
        vehicles: 11, samples: 1000, windowedStops: 100, onTimePct: 99.5, daysWithLatePct: 30, meanLateS: 180,
        overtimePct: 0, makespanMeanS: 3000, makespanP95S: 3300, plannedMakespanS: 2900,
      });
    }));
    const user = userEvent.setup();
    renderAt('/firma/laboratuvar', <LabPage />);
    const live = screen.getByRole('region', { name: 'Canlı dayanıklılık' });

    await within(live).findByRole('option', { name: 'c101 · C1' });
    await user.selectOptions(within(live).getByLabelText('Tampon'), '0.2');
    await user.click(within(live).getByRole('button', { name: 'Simüle et' }));

    const out = await within(live).findByRole('status', { name: 'Dayanıklılık sonucu' });
    expect(sent).toEqual({ instance: 'c101', method: 'ROUTEWISE', buffer: 0.2, samples: 1000 });
    expect(out).toHaveTextContent('%99,50Zamanında varış');
    expect(out).toHaveTextContent('3 dkOrt. gecikme');

    feasible = false;
    await user.click(within(live).getByRole('button', { name: 'Simüle et' }));
    expect(await within(live).findByText('Bu tamponla plan kurulamadı: sığmıyor')).toBeInTheDocument();
  });
});
