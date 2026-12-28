import { describe, expect, it } from 'vitest';
import type { LabPaired, LabResults, LabSummary } from './api';
import { headlines, significantWinner } from './LabHeadline';

const test = (candidate: string, reference: string, significant: boolean): LabPaired => ({
  candidate, reference, n: 10, candidateBetter: 5, ties: 0, candidateWorse: 5, meanDiffPct: -1,
  wilcoxonP: significant ? 0.001 : 0.5, tP: significant ? 0.001 : 0.5, significant,
});
const summary = (meanGapPct: number, meanExtraVehicles?: number): LabSummary => ({
  feasible: 10, instances: 10, meanGapPct, medianGapPct: meanGapPct, atBks: 0, best: 0, meanVehicles: 5,
  meanExtraVehicles, medianTimeMs: 1000,
});
const base: LabResults = {
  generatedAt: '2026-12-27T10:00:00+00:00', budget: 'full', seeds: [1],
  budgets: { annealIterations: 1, alnsIterations: 1, tabuIterations: 1, tabuCandidates: 1 },
  vehicleWeight: 1000, fleetSlack: 1,
};
const block = (tests: LabPaired[], rw: LabSummary, alns: LabSummary) =>
  ({ instances: [], summary: { ROUTEWISE: rw, ALNS: alns }, tests });

describe('significantWinner', () => {
  it('should look at both directions of the one-sided tests', () => {
    const tests = [test('ALNS', 'ROUTEWISE', true), test('ROUTEWISE', 'ALNS', false)];

    expect(significantWinner(tests, 'ROUTEWISE', 'ALNS')).toBe('ALNS');
    expect(significantWinner(tests, 'ALNS', 'ROUTEWISE')).toBe('ALNS');
    expect(significantWinner([test('ALNS', 'ROUTEWISE', false)], 'ROUTEWISE', 'ALNS')).toBeNull();
  });
});

describe('headlines', () => {
  it('should say nothing when no section is present', () => {
    expect(headlines(base)).toEqual([]);
  });

  it('should name the significant winner and the extra vehicles on VRPTW', () => {
    const data = { ...base, vrptw: block([test('ALNS', 'ROUTEWISE', true)], summary(0.3, 1.7), summary(1.6, 0.6)) };

    expect(headlines(data)).toEqual([
      'Saat aralıklı problemde (VRPTW, 0 örnek) ALNS anlamlı ölçüde daha iyi: en iyi bilinen çözümden ortalama fazla araç RouteWise 1,7, ALNS 0,6.',
    ]);
  });

  it('should count how many baselines RouteWise beats when not all of them', () => {
    const tests = [test('ROUTEWISE', 'SAVINGS', true), test('ROUTEWISE', 'TABU', false), test('ROUTEWISE', 'ALNS', true)];

    const out = headlines({ ...base, cvrp: block(tests, summary(1), summary(2)) });

    expect(out[0]).toContain('RouteWise anlamlı ölçüde daha iyi.');
    expect(out[1]).toBe('RouteWise, ALNS dışındaki 2 yöntemin 1 tanesinden anlamlı ölçüde iyi.');
  });

  it('should list helping and idle components of the ablation', () => {
    const ablation = {
      instances: [], summary: {},
      tests: [test('FULL', 'NO_ANNEAL', true), test('FULL', 'NO_RUIN_RECREATE', true),
        test('FULL', 'NO_POLISH', false), test('FULL', 'NO_TWO_OPT_STAR', false), test('FULL', 'NO_VEHICLE_SWAP', false)],
    };

    expect(headlines({ ...base, ablation })).toEqual([
      'Ablasyon (parça çıkarma deneyi): katkının asıl kaynağı tavlama ve yık-yeniden kur; '
        + 'son cilalama, 2-opt* ve araç takası bu örneklerde ölçülebilir fark yaratmıyor.',
    ]);
    expect(headlines({ ...base, ablation: { ...ablation, tests: [test('FULL', 'NO_ANNEAL', false)] } }))
      .toEqual(['Ablasyonda (parça çıkarma deneyi) hiçbir parçanın tek başına anlamlı katkısı görülmedi.']);
  });

  it('should take the first instance that has both no buffer and a larger feasible buffer', () => {
    const row = (instance: string, buffer: number, onTimePct: number, vehicles: number, feasible = true) =>
      ({ instance, buffer, feasible, onTimePct, vehicles });
    const robustness = {
      noise: { travelCv: 0.25, serviceCv: 0.4, dayCv: 0.1, samples: 1000 },
      rows: [row('r101', 0, 88, 20), row('r101', 0.3, 0, 0, false),
        row('c101', 0.3, 95, 18), row('c101', 0, 67.7, 10), row('c101', 0.1, 84, 14)],
    };

    expect(headlines({ ...base, robustness })).toEqual([
      'Güvenlik payı (tampon) zamanında varışı artırır ama araç ister — c101 örneğinde pay %0 → %30: '
        + 'zamanında varış %67,70 → %95,00, araç 10 → 18.',
    ]);
  });
});
