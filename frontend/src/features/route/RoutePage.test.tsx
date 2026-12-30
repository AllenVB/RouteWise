import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { renderAt, signedInAs } from '../../test/render';
import { apiError, server } from '../../test/server';
import { RoutePage, summaryText, verdicts } from './RoutePage';

const DAY = '2026-12-10';
const plan = { id: 3, date: DAY, status: 'TASLAK', createdAt: '2026-12-09T07:00:00Z' };
const depot = (id: number, name: string, central: boolean) => ({
  id, name, addressText: null, lat: 40.35, lon: 27.97, capacityKg: 5000, storedKg: 0, storedCount: 0, occupancyPct: 0,
  central, vehicles: [{ id, plate: `10 ABC 00${id}`, capacityKg: 1000 }],
});
const page = (content: unknown[]) => ({ content, page: 0, size: 200, totalElements: content.length, totalPages: 1 });
const orders = [1, 2].map((id) => ({
  id, orderNumber: `BND-2026-0000${id}`, recipient: { id, fullName: `Müşteri ${id}` },
  address: { id, text: `Adres ${id}`, verificationStatus: 'DOGRULANDI' }, weightKg: 3, priority: 0, serviceTimeMin: 5,
  status: 'BEKLEMEDE', postponedTo: null, deliveryDate: DAY, createdAt: '2026-12-09T08:00:00Z',
}));

/** Algoritma başına koşu: maliyet ve süre tabloda karşılaştırılır. */
function result(algorithm: string, runId: number, cost: number, durationS: number, distanceM: number) {
  return {
    runId, algorithm, isApplied: true, totalDistanceM: distanceM, totalDurationS: durationS, totalFuelL: 2,
    totalCostTry: cost, priorityPenalty: 0, vehicleCount: 1, computationTimeMs: 10, randomSeed: null,
    baseline: null, baselineError: null, savingsPct: null, distanceSavingsPct: null,
    routes: [{ id: runId, vehicleId: 2, courierId: null, stopCount: 2 }], excluded: [],
  };
}
const RESULTS: Record<string, ReturnType<typeof result>> = {
  NAIVE: result('NAIVE', 40, 1000, 7200, 40000),
  GREEDY_NN: result('GREEDY_NN', 41, 800, 6000, 30000),
  SAVINGS: result('SAVINGS', 42, 760, 5700, 28000),
  ROUTEWISE: result('ROUTEWISE', 43, 700, 5400, 25000),
};
const summary = (r: ReturnType<typeof result>, isApplied: boolean) => ({
  runId: r.runId, algorithm: r.algorithm, isApplied, isBaseline: false, totalDistanceM: r.totalDistanceM,
  totalDurationS: r.totalDurationS, totalCostTry: r.totalCostTry, vehicleCount: r.vehicleCount,
  totalCo2Kg: r.totalFuelL * 2.615,
});
const detail = (runId: number, order: number[]) => ({
  run: { runId, planId: 3, algorithm: runId === 40 ? 'NAIVE' : 'ROUTEWISE', isApplied: true, isBaseline: false, totalDistanceM: 1, totalDurationS: 1,
    totalCostTry: 1, totalFuelL: 1, randomSeed: null },
  depot: { name: 'Bandırma Şube', lat: 40.3521, lon: 27.9767 },
  routes: [{
    id: runId, vehicleId: 2, plate: '10 ABC 002', totalDistanceM: 14000, totalDurationS: 2400, totalLoadKg: 6,
    totalFuelL: 1.6, totalCostTry: 420.5, co2Kg: 4.18,
    stops: order.map((n, i) => ({ id: n, sequenceNo: i + 1, shipmentId: n, orderNumber: `BND-2026-0000${n}`,
      addressText: `Adres ${n}`, lat: 40.35 + n / 100, lon: 27.97, distanceFromPrevM: 900, durationFromPrevS: 90, eta: null,
      status: 'BEKLEMEDE', recipientName: null, recipientPhone: null, actualArrival: null, failureReason: null })),
    geometry: { type: 'LineString', coordinates: [[27.9767, 40.3521], [27.97, 40.36], [27.9767, 40.3521]] },
  }],
  geometryAvailable: true,
});

describe('RoutePage', () => {
  let asked: string[];
  let opened: boolean;
  /** Sunucudaki koşular, yeniden eskiye; son optimize edilen uygulanır. */
  let saved: object[];
  let bodies: object[];
  /** Sunucunun "siparişler değişti mi" cevabı. */
  let freshness: { changed: boolean; added: number; removed: number };

  beforeEach(() => {
    freshness = { changed: false, added: 0, removed: 0 };
    signedInAs('COMPANY');
    asked = [];
    opened = false;
    saved = [];
    bodies = [];
    server.use(
      http.get('/api/v1/depots', () => HttpResponse.json([depot(1, 'Merkez Depo', true)])),
      http.get('/api/v1/plans/goal-policy', () => HttpResponse.json({ economyBelow: 5, fastAbove: null, costPriority: 2 })),
      http.get('/api/v1/shipments', () => HttpResponse.json(page(orders))),
      http.get('/api/v1/plans', () => (opened ? HttpResponse.json(plan)
        : HttpResponse.json(apiError('NOT_FOUND', 'Bu günün planı bulunamadı.'), { status: 404 }))),
      http.post('/api/v1/plans', () => { opened = true; return HttpResponse.json(plan, { status: 201 }); }),
      http.get('/api/v1/plans/3/runs', () => HttpResponse.json(saved)),
      http.get('/api/v1/plans/3/freshness', () => HttpResponse.json(freshness)),
      http.post('/api/v1/plans/3/optimize', async ({ request }) => {
        const body = (await request.json()) as { algorithm: string };
        bodies.push(body);
        const { algorithm } = body;
        asked.push(algorithm);
        const r = RESULTS[algorithm]!;
        saved = [summary(r, true), ...saved.map((x) => ({ ...x, isApplied: false }))];
        return HttpResponse.json(r);
      }),
      http.get('/api/v1/runs/40', () => HttpResponse.json(detail(40, [2, 1]))),
      http.get('/api/v1/runs/43', () => HttpResponse.json(detail(43, [1, 2]))),
    );
  });

  it('should build the random route first, then optimize and compare every method against RouteWise', async () => {
    const user = userEvent.setup();
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    expect(await screen.findByText(/2 sipariş/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '2. Optimize et' })).toBeDisabled();
    expect(screen.queryByRole('list', { name: 'RouteWise başlangıç rotasına göre' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '1. Rota oluştur' }));
    expect(await screen.findByText('Rastgele rota (geliş sırası)')).toBeInTheDocument();
    expect(opened).toBe(true);
    expect(asked).toEqual(['NAIVE']);
    await expect.poll(() => screen.getByTestId('map-markers').textContent).toBe('D,1,2');

    await user.click(screen.getByRole('button', { name: '2. Optimize et' }));

    const table = await screen.findByRole('table', { name: 'Karşılaştırma tablosu' });
    // RouteWise en son koşar: günün uygulanan rotası o olur.
    expect(asked).toEqual(['NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE']);
    expect(within(table).getByText('Clarke-Wright').closest('tr')).toHaveTextContent('Clarke-Wright₺7601 sa 35 dk28,0 km1');
    // Tek cümle: en yakın rakip (en ucuz diğer yöntem) ve rastgele rota.
    expect(screen.getByText(/En ucuz rota RouteWise'ın/)).toHaveTextContent(
      "En ucuz rota RouteWise'ın (₺700): Clarke-Wright'tan ₺60 (%7,9), rastgele rotadan ₺300 (%30) ucuz. Süresi de en kısa.");
    expect(screen.getByLabelText('Durak sırası')).toHaveTextContent('Adres 1Adres 2');
    // Hedef yalnızca RouteWise'a gider; sunucu günün kargo sayısına göre seçer.
    expect(bodies.slice(1)).toEqual([{ algorithm: 'GREEDY_NN' }, { algorithm: 'SAVINGS' }, { algorithm: 'ROUTEWISE', goal: 'AUTO' }]);
    // Optimize et'in hemen altında: başlangıç rotasına göre kazanılan ölçüler yeşil.
    const boxes = within(screen.getByRole('list', { name: 'RouteWise başlangıç rotasına göre' })).getAllByRole('listitem');
    expect(boxes[0]).toHaveClass('better');
    expect(boxes[0]).toHaveTextContent('Maliyet');
    expect(boxes[0]).toHaveTextContent('daha az (%30)');
  });

  describe('advantage boxes', () => {
    it('should put gains in green, losses in red and ties in grey, gains first', async () => {
      opened = true;
      // RouteWise bir araç fazla kullanıp maliyet, mesafe ve süre kazanıyor; yakıt (CO₂) aynı.
      saved = [{ ...summary(RESULTS.ROUTEWISE!, true), vehicleCount: 2, makespanS: 3000 },
        { ...summary(RESULTS.NAIVE!, false), makespanS: 3000 }];
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      const boxes = within(await screen.findByRole('list', { name: 'RouteWise başlangıç rotasına göre' })).getAllByRole('listitem');

      expect(boxes.map((b) => b.className.replace('verdict ', ''))).toEqual(['better', 'better', 'better', 'worse', 'same']);
      expect(boxes.map((b) => b.querySelector('b')?.textContent)).toEqual(['✓ Maliyet', '✓ Mesafe', '✓ Süre', '✗ Araç', 'CO₂']);
      expect(boxes[1]).toHaveTextContent('15,0 km daha kısa (%37,5)');
      expect(boxes[2]).toHaveTextContent('30 dk daha kısa (%25)');
      expect(boxes[3]).toHaveTextContent('1 araç daha fazla');
      expect(boxes[4]).toHaveTextContent('aynı (5,2 kg)');
    });

    it('should not show the boxes before optimizing', async () => {
      opened = true;
      saved = [summary(RESULTS.NAIVE!, true)];
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      expect(await screen.findByText('Rastgele rota (geliş sırası)')).toBeInTheDocument();
      expect(screen.queryByRole('list', { name: 'RouteWise başlangıç rotasına göre' })).not.toBeInTheDocument();
    });

    it('should skip a missing measure and an unchanged vehicle count, and treat a tiny difference as a tie', () => {
      const base = { ...summary(RESULTS.NAIVE!, false), algorithm: 'NAIVE' as const, totalCostTry: null, totalCo2Kg: 5 };
      const rw = { ...summary(RESULTS.ROUTEWISE!, true), algorithm: 'ROUTEWISE' as const, totalDistanceM: 39995, totalCo2Kg: 5.2 };

      const out = verdicts(rw, base);

      expect(out.map((v) => v.label)).toEqual(['Süre', 'CO₂', 'Mesafe']);
      expect(out.map((v) => v.verdict)).toEqual(['better', 'worse', 'same']);
      expect(out[1]!.text).toBe('0,2 kg daha fazla (%4)');
    });
  });

  describe('time windows in the comparison', () => {
    const fit = (stops: number, outside: number, offMinutes: number) => ({ stops, outside, offMinutes });

    it('should show how many stops miss their window, in the table and the boxes', async () => {
      opened = true;
      saved = [
        { ...summary(RESULTS.ROUTEWISE!, true), windows: fit(9, 6, 961) },
        { ...summary(RESULTS.SAVINGS!, false), windows: fit(9, 7, 1573) },
        { ...summary(RESULTS.NAIVE!, false), windows: fit(9, 8, 2000) },
      ];
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      const table = await screen.findByRole('table', { name: 'Karşılaştırma tablosu' });
      expect(within(table).getByRole('columnheader', { name: 'Saat aralığı dışı' })).toBeInTheDocument();
      expect(within(table).getByText('RouteWise').closest('tr')).toHaveTextContent('6/9 durak');
      expect(within(table).getByText('Clarke-Wright').closest('tr')).toHaveTextContent('7/9 durak');
      // Başlangıç rotasına göre kutularda da: 2 durak daha az aralık dışı.
      const boxes = within(screen.getByRole('list', { name: 'RouteWise başlangıç rotasına göre' })).getAllByRole('listitem');
      expect(boxes.find((b) => b.textContent?.includes('Saat aralığı dışı'))).toHaveTextContent('2 durak daha az');
    });

    it('should hide the column when no order has a time window', async () => {
      opened = true;
      saved = ['ROUTEWISE', 'SAVINGS', 'GREEDY_NN', 'NAIVE'].map((a, i) => ({ ...summary(RESULTS[a]!, i === 0), windows: fit(0, 0, 0) }));
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      const table = await screen.findByRole('table', { name: 'Karşılaştırma tablosu' });
      expect(within(table).queryByRole('columnheader', { name: 'Saat aralığı dışı' })).not.toBeInTheDocument();
      expect(screen.queryByText(/Saat aralığı dışı/)).not.toBeInTheDocument();
    });

  });

  describe('orders changed after the route was built', () => {
    it('should warn and re-optimize on request when orders were added or transferred away', async () => {
      const user = userEvent.setup();
      opened = true;
      saved = ['ROUTEWISE', 'SAVINGS', 'GREEDY_NN', 'NAIVE'].map((a, i) => summary(RESULTS[a]!, i === 0));
      freshness = { changed: true, added: 2, removed: 1 };
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      const banner = await screen.findByRole('status', { name: 'Siparişler değişti' });
      expect(banner).toHaveTextContent('2 yeni sipariş eklendi; 1 sipariş bu depodan çıktı');
      freshness = { changed: false, added: 0, removed: 0 };
      await user.click(within(banner).getByRole('button', { name: 'Rotayı güncelle ve yeniden optimize et' }));

      // Başlangıç rotası da yeni siparişlerle kurulur: kutular aynı kümeyi kıyaslar.
      await expect.poll(() => asked).toEqual(['NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE']);
      await expect.poll(() => screen.queryByRole('status', { name: 'Siparişler değişti' })).toBeNull();
    });

    it('should rebuild the starting route too when optimize is pressed after a change', async () => {
      const user = userEvent.setup();
      opened = true;
      saved = ['ROUTEWISE', 'SAVINGS', 'GREEDY_NN', 'NAIVE'].map((a, i) => summary(RESULTS[a]!, i === 0));
      freshness = { changed: true, added: 1, removed: 0 };
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      await screen.findByRole('status', { name: 'Siparişler değişti' });
      await user.click(screen.getByRole('button', { name: '2. Optimize et' }));

      await expect.poll(() => asked).toEqual(['NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE']);
    });

    it('should rebuild only the starting route when the day was not optimized yet', async () => {
      const user = userEvent.setup();
      opened = true;
      saved = [summary(RESULTS.NAIVE!, true)];
      freshness = { changed: true, added: 1, removed: 0 };
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      const banner = await screen.findByRole('status', { name: 'Siparişler değişti' });
      expect(banner).toHaveTextContent('1 yeni sipariş eklendi.');
      await user.click(within(banner).getByRole('button', { name: 'Rotayı güncelle' }));

      await expect.poll(() => asked).toEqual(['NAIVE']);
    });

    it('should not ask about a dispatched day', async () => {
      opened = true;
      saved = [summary(RESULTS.ROUTEWISE!, true)];
      freshness = { changed: true, added: 1, removed: 0 };
      let askedFreshness = false;
      server.use(
        http.get('/api/v1/plans', () => HttpResponse.json({ ...plan, status: 'SEVK_EDILDI' })),
        http.get('/api/v1/plans/3/freshness', () => { askedFreshness = true; return HttpResponse.json(freshness); }),
      );
      renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

      expect(await screen.findByText(/kuryelere gönderildi/)).toBeInTheDocument();
      expect(screen.queryByRole('status', { name: 'Siparişler değişti' })).not.toBeInTheDocument();
      expect(askedFreshness).toBe(false);
    });
  });

  it('should route each depot separately with only the orders sent to it', async () => {
    const planDepots: (string | null)[] = [];
    const opens: unknown[] = [];
    server.use(
      http.get('/api/v1/depots', () => HttpResponse.json([depot(1, 'Merkez Depo', true), depot(2, 'Doğu Depo', false)])),
      // Eski kayıt (depo yok) merkezde sayılır; ikinci sipariş doğu deposuna yönlendirilmiş.
      http.get('/api/v1/shipments', () => HttpResponse.json(page([orders[0], { ...orders[1]!, depotId: 2 }]))),
      http.get('/api/v1/plans', ({ request }) => {
        planDepots.push(new URL(request.url).searchParams.get('depotId'));
        return HttpResponse.json(apiError('NOT_FOUND', 'Bu günün planı bulunamadı.'), { status: 404 });
      }),
      http.post('/api/v1/plans', async ({ request }) => {
        opens.push(await request.json());
        return HttpResponse.json({ ...plan, depotId: 2 }, { status: 201 });
      }),
    );
    const user = userEvent.setup();
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    const tabs = await screen.findByRole('group', { name: 'Depo' });
    expect(await within(tabs).findByRole('button', { name: 'Merkez Depo 1' })).toHaveAttribute('aria-pressed', 'true');
    await user.click(within(tabs).getByRole('button', { name: 'Doğu Depo 1' }));

    expect(await screen.findByText(/Doğu Depo/, { selector: 'p' })).toHaveTextContent('1 sipariş');
    expect(planDepots).toContain('2');
    await user.click(screen.getByRole('button', { name: '1. Rota oluştur' }));
    await screen.findByText('Rastgele rota (geliş sırası)');
    expect(opens).toEqual([{ date: DAY, depotId: 2 }]);
  });

  it.each([
    [2, 'En tasarruflu', 'az kargo'],
    [7, 'Fiyat / performans', 'önce fiyat'],
    [14, 'Fiyat / performans', 'önce fiyat'],
])('should show the strategy for %i orders from the server thresholds', async (count, title, why) => {
    const many = Array.from({ length: count }, (_, i) => ({ ...orders[0]!, id: 100 + i, orderNumber: `BND-${i}` }));
    server.use(http.get('/api/v1/shipments', () => HttpResponse.json(page(many))));
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    const box = await screen.findByLabelText('Günün stratejisi');
    expect(box).toHaveTextContent(title);
    expect(box).toHaveTextContent(why);
    expect(box).not.toHaveTextContent('En hızlı');
  });

  it('should pick the fastest goal only when the server sets an upper threshold', async () => {
    server.use(
      http.get('/api/v1/plans/goal-policy', () => HttpResponse.json({ economyBelow: 5, fastAbove: 10, costPriority: 2 })),
      http.get('/api/v1/shipments', () => HttpResponse.json(page(
        Array.from({ length: 14 }, (_, i) => ({ ...orders[0]!, id: 100 + i, orderNumber: `BND-${i}` }))))),
    );
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    const box = await screen.findByLabelText('Günün stratejisi');
    expect(box).toHaveTextContent('En hızlı');
  });

  it('should show the goal the server actually used after optimizing', async () => {
    opened = true;
    saved = [summary(RESULTS.NAIVE!, true)];
    server.use(http.post('/api/v1/plans/3/optimize', async ({ request }) => {
      const body = (await request.json()) as { algorithm: string };
      bodies.push(body);
      const r = RESULTS[body.algorithm]!;
      saved = [summary(r, true), ...saved.map((x) => ({ ...x, isApplied: false }))];
      return HttpResponse.json({ ...r, goal: body.algorithm === 'ROUTEWISE' ? 'TIME' : null });
    }));
    const user = userEvent.setup();
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);
    expect(await screen.findByLabelText('Günün stratejisi')).toHaveTextContent('En tasarruflu');   // 2 sipariş

    await user.click(screen.getByRole('button', { name: '2. Optimize et' }));

    await screen.findByRole('table', { name: 'Karşılaştırma tablosu' });
    expect(screen.getByLabelText('Günün stratejisi')).toHaveTextContent('En hızlı');
  });

  describe('summary sentence', () => {
    const run = (algorithm: string, cost: number, durationS: number) =>
      ({ ...summary({ ...RESULTS[algorithm]!, totalCostTry: cost, totalDurationS: durationS }, algorithm === 'ROUTEWISE'), algorithm }) as never;

    it('should compare RouteWise with the cheapest other method and the random route', () => {
      const text = summaryText(run('ROUTEWISE', 856, 11280), [run('NAIVE', 1111, 13860), run('GREEDY_NN', 903, 11520), run('SAVINGS', 877, 11300)]);

      expect(text).toBe("En ucuz rota RouteWise'ın (₺856): Clarke-Wright'tan ₺21 (%2,4), rastgele rotadan ₺255 (%23) ucuz. Süresi de en kısa.");
    });

    it('should say a tie and leave out the time when another method is faster', () => {
      const text = summaryText(run('ROUTEWISE', 760, 5700), [run('NAIVE', 1000, 7200), run('SAVINGS', 760.2, 5100)]);

      expect(text).toBe("En ucuz rota RouteWise'ın (₺760): rastgele rotadan ₺240 (%24) ucuz; Clarke-Wright ile aynı fiyat.");
    });

    it('should not claim the lowest cost when another method is cheaper', () => {
      expect(summaryText(run('ROUTEWISE', 700, 5400), [run('SAVINGS', 650, 5700)])).toBe(
        "Bugün hız seçildi: süre en kısa RouteWise'ın, ama daha ucuz bir yöntem var.");
      expect(summaryText(run('ROUTEWISE', 700, 5400), [run('SAVINGS', 650, 5100)])).toBeNull();
    });
  });

  it('should show the saved comparison after a reload', async () => {
    opened = true;
    saved = ['ROUTEWISE', 'SAVINGS', 'GREEDY_NN', 'NAIVE'].map((a, i) => summary(RESULTS[a]!, i === 0));
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    expect(await screen.findByRole('table', { name: 'Karşılaştırma tablosu' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '2. Optimize et' })).toBeEnabled();
    expect(asked).toEqual([]);
  });

  it('should show the estimated CO₂ of the shown run and of each route', async () => {
    opened = true;
    saved = ['ROUTEWISE', 'SAVINGS', 'GREEDY_NN', 'NAIVE'].map((a, i) => summary(RESULTS[a]!, i === 0));
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    expect(await within(await screen.findByLabelText('Sonuç')).findByText('tahmini CO₂')).toBeInTheDocument();
    expect(await screen.findByText(/4,2 kg CO₂/)).toBeInTheDocument();
  });

  it('should say there is nothing to route on an empty day', async () => {
    server.use(http.get('/api/v1/shipments', () => HttpResponse.json(page([]))));
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    expect(await screen.findByText(/Bu gün bu depoya yönlendirilmiş sipariş yok/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '1. Rota oluştur' })).toBeDisabled();
  });

  it('should not recompute a dispatched day', async () => {
    opened = true;
    saved = [summary(RESULTS.ROUTEWISE!, true)];
    server.use(http.get('/api/v1/plans', () => HttpResponse.json({ ...plan, status: 'SEVK_EDILDI' })));
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);

    expect(await screen.findByText(/kuryelere gönderildi/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '1. Rota oluştur' })).not.toBeInTheDocument();
  });

  it('should show why the route could not be built', async () => {
    server.use(http.post('/api/v1/plans/3/optimize', () =>
      HttpResponse.json(apiError('NO_FEASIBLE_SOLUTION', 'Rotaya alınabilecek sipariş yok.'), { status: 409 })));
    const user = userEvent.setup();
    renderAt('/firma/rota', <RoutePage />, [], `/firma/rota?gun=${DAY}`);
    await screen.findByText(/2 sipariş/);

    await user.click(screen.getByRole('button', { name: '1. Rota oluştur' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Rotaya alınabilecek sipariş yok.');
  });
});
