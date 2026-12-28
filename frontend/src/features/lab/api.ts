import { useMutation, useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { api } from '../../lib/apiClient';

// Algoritma laboratuvarı: standart test setleri (CVRPLIB A, Solomon), hazır deney
// sonuçları ve tek örnekte canlı koşu. Sunucu: /lab/* (yalnızca firma).

export const labMethodSchema = z.enum(['NAIVE', 'GREEDY_NN', 'SAVINGS', 'CLUSTER', 'TABU', 'ALNS', 'ROUTEWISE']);
export type LabMethod = z.infer<typeof labMethodSchema>;
export const LAB_METHODS = labMethodSchema.options;

export const labInstanceSchema = z.object({
  name: z.string(),
  family: z.enum(['CVRP', 'VRPTW']),
  group: z.string(),
  customers: z.number(),
  capacity: z.number(),
  bksDistance: z.number(),
  bksVehicles: z.number().nullable(),
  bksOptimal: z.boolean(),
});
export type LabInstance = z.infer<typeof labInstanceSchema>;

// --- Hazır sonuçlar (python -m app.lab.suite) ---------------------------------

/** Bir örnekte bir yöntemin tohumlar üzerinden medyanı; olurlu çözüm yoksa yalnızca hata. */
const cellSchema = z.object({
  feasible: z.boolean(),
  error: z.string().nullish(),
  objective: z.number().optional(),
  distance: z.number().optional(),
  distanceMin: z.number().optional(),
  distanceMax: z.number().optional(),
  gapPct: z.number().optional(),
  vehicles: z.number().optional(),
  timeMs: z.number().optional(),
  runs: z.number().optional(),
});
export type LabCell = z.infer<typeof cellSchema>;

const summarySchema = z.object({
  feasible: z.number(),
  instances: z.number(),
  meanGapPct: z.number().nullable(),
  medianGapPct: z.number().nullable(),
  atBks: z.number(),
  best: z.number(),
  meanVehicles: z.number().nullable(),
  // Ortalama araç farkı (çözüm − en iyi bilinen); eski sonuç dosyalarında yok.
  meanExtraVehicles: z.number().nullable().optional(),
  medianTimeMs: z.number().nullable(),
});
export type LabSummary = z.infer<typeof summarySchema>;

const pairedSchema = z.object({
  candidate: z.string(),
  reference: z.string(),
  n: z.number(),
  candidateBetter: z.number(),
  ties: z.number(),
  candidateWorse: z.number(),
  meanDiffPct: z.number(),
  wilcoxonP: z.number(),
  tP: z.number(),
  significant: z.boolean(),
  note: z.string().nullish(),
});
export type LabPaired = z.infer<typeof pairedSchema>;

const blockSchema = z.object({
  instances: z.array(z.object({
    instance: z.string(),
    group: z.string(),
    customers: z.number(),
    bksDistance: z.number(),
    bksVehicles: z.number().nullable(),
    bksOptimal: z.boolean(),
    results: z.record(z.string(), cellSchema),
  })),
  summary: z.record(z.string(), summarySchema),
  tests: z.array(pairedSchema),
  alnsWeights: z.record(z.string(), z.number()).optional(),
});
export type LabBlock = z.infer<typeof blockSchema>;

const robustRowSchema = z.object({
  instance: z.string(),
  buffer: z.number(),
  feasible: z.boolean(),
  error: z.string().nullish(),
  distance: z.number().optional(),
  vehicles: z.number().optional(),
  onTimePct: z.number().nullish(),
  daysWithLatePct: z.number().nullish(),
  meanLateS: z.number().nullish(),
  overtimePct: z.number().nullish(),
  makespanMeanS: z.number().optional(),
  makespanP95S: z.number().optional(),
  plannedMakespanS: z.number().optional(),
});
export type LabRobustRow = z.infer<typeof robustRowSchema>;

export const labResultsSchema = z.object({
  generatedAt: z.string(),
  budget: z.string(),
  seeds: z.array(z.number()),
  budgets: z.object({
    annealIterations: z.number(),
    alnsIterations: z.number(),
    tabuIterations: z.number(),
    tabuCandidates: z.number(),
  }),
  vehicleWeight: z.number(),
  fleetSlack: z.number(),
  cvrp: blockSchema.optional(),
  vrptw: blockSchema.optional(),
  ablation: blockSchema.optional(),
  fleet: z.object({
    limited: z.record(z.string(), summarySchema),
    unlimited: z.record(z.string(), summarySchema),
  }).optional(),
  windows: z.array(z.object({
    instance: z.string(),
    model: z.enum(['hard', 'soft']),
    distance: z.number().nullable(),
    vehicles: z.number().nullable(),
    lateStops: z.number().nullable(),
    windowViolation: z.number().nullable(),
    bksDistance: z.number(),
    bksVehicles: z.number().nullable(),
  })).optional(),
  robustness: z.object({
    noise: z.object({ travelCv: z.number(), serviceCv: z.number(), dayCv: z.number(), samples: z.number() }),
    rows: z.array(robustRowSchema),
  }).optional(),
  exact: z.array(z.object({
    stops: z.number(),
    heldKarpMs: z.number(),
    heldKarpStates: z.number(),
    objective: z.number(),
    dfsMs: z.number().optional(),
    dfsExplored: z.number().optional(),
  })).optional(),
});
export type LabResults = z.infer<typeof labResultsSchema>;

// --- Canlı koşu -----------------------------------------------------------------

export const labSolveResultSchema = z.object({
  instance: z.string(),
  family: z.string(),
  method: z.string(),
  seed: z.number().nullable(),
  budget: z.string(),
  feasible: z.boolean(),
  error: z.string().nullable(),
  distance: z.number().nullable(),
  gapPct: z.number().nullable(),
  vehicles: z.number().nullable(),
  objective: z.number().nullable(),
  computationTimeMs: z.number().nullable(),
  lateStops: z.number().nullable(),
  bksDistance: z.number(),
  bksVehicles: z.number().nullable(),
  bksOptimal: z.boolean(),
  coords: z.array(z.tuple([z.number(), z.number()])),
  routes: z.array(z.array(z.number())),
  operatorWeights: z.record(z.string(), z.number()).nullable(),
});
export type LabSolveResult = z.infer<typeof labSolveResultSchema>;

export interface LabSolveBody {
  instance: string;
  method: LabMethod;
  seed: number;
  hardWindows: boolean;
}

export const labRobustnessResultSchema = z.object({
  instance: z.string(),
  method: z.string(),
  buffer: z.number(),
  feasible: z.boolean(),
  error: z.string().nullable(),
  distance: z.number().nullable(),
  vehicles: z.number().nullable(),
  samples: z.number(),
  windowedStops: z.number().nullable(),
  onTimePct: z.number().nullable(),
  daysWithLatePct: z.number().nullable(),
  meanLateS: z.number().nullable(),
  overtimePct: z.number().nullable(),
  makespanMeanS: z.number().nullable(),
  makespanP95S: z.number().nullable(),
  plannedMakespanS: z.number().nullable(),
});
export type LabRobustnessResult = z.infer<typeof labRobustnessResultSchema>;

export interface LabRobustnessBody {
  instance: string;
  method: LabMethod;
  buffer: number;
  samples: number;
}

export function useLabInstances() {
  return useQuery({
    queryKey: ['lab', 'instances'],
    queryFn: () => api('/lab/instances', { schema: z.array(labInstanceSchema) }),
    staleTime: Infinity,
  });
}

/** Sonuç dosyası henüz üretilmediyse sunucu 404 döner; sayfa bunu boş durum olarak gösterir. */
export function useLabResults() {
  return useQuery({
    queryKey: ['lab', 'results'],
    queryFn: () => api('/lab/results', { schema: labResultsSchema }),
    staleTime: Infinity,
    retry: false,
  });
}

export function useLabSolve() {
  return useMutation({
    mutationFn: (body: LabSolveBody) => api('/lab/solve', { method: 'POST', body, schema: labSolveResultSchema }),
  });
}

export function useLabRobustness() {
  return useMutation({
    mutationFn: (body: LabRobustnessBody) =>
      api('/lab/robustness', { method: 'POST', body, schema: labRobustnessResultSchema }),
  });
}
