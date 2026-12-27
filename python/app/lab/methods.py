"""
Laboratuvar yöntemleri — hepsi aynı girdiyle, aynı olurluluk denetimiyle koşar.

| Yöntem      | Ne                                                    | Tohum |
|-------------|-------------------------------------------------------|-------|
| NAIVE       | geliş sırası, ilk sığan araç                          | –     |
| GREEDY_NN   | en yakın komşu                                        | –     |
| SAVINGS     | Clarke-Wright                                         | –     |
| CLUSTER     | önce kümele (kapasiteli k-medoid), sonra rotala       | –     |
| TABU        | tabu arama, Clarke-Wright'tan başlar*                 | ✓     |
| ALNS        | uyarlamalı büyük komşuluk araması, Clarke-Wright'tan* | ✓     |
| ROUTEWISE   | çoklu başlangıç + yerel arama + SA + boz-kur          | ✓     |

(*) Clarke-Wright olurlu kuramazsa (sıkı sert aralık) sıralı en ucuz eklemeden.
Kurucu yöntemlerin (NAIVE … CLUSTER) kuramadığı örnek "olursuz" olarak raporlanır:
bu da sonuçtur.

Ablasyon varyantları (`ABLATIONS`) RouteWise'ın bir parçasını kapatır.

Bütçe: iterasyon sayısı (süre değil — tekrar üretilebilirlik). `FULL_BUDGET` hazır
sonuçlarda, `QUICK_BUDGET` sayfadan canlı koşuda kullanılır (birkaç saniye). İki
metaheuristiğin bütçesi RouteWise'la yaklaşık aynı hesap süresine denk gelecek
şekilde seçildi; süre her sonuçta ayrıca raporlanır.
"""

from __future__ import annotations

import random
from collections.abc import Callable, Sequence
from dataclasses import dataclass, replace

from ..pathfinding.base import Timer
from ..vrp.construction.cluster import cluster_first
from ..vrp.construction.insertion import insertion_fleet
from ..vrp.construction.naive import naive_fleet
from ..vrp.construction.nearest_neighbor import nearest_neighbor_fleet
from ..vrp.construction.savings import savings
from ..vrp.feasibility import violations
from ..vrp.localsearch.state import RouteSet
from ..vrp.metaheuristic.alns import AlnsParams, AlnsStats, alns
from ..vrp.metaheuristic.simulated_annealing import AnnealParams
from ..vrp.metaheuristic.tabu import TabuParams, tabu_search
from ..vrp.model import InfeasibleError, Problem
from ..vrp.routewise import FULL, Variant, routewise
from ..vrp.solve import _split_reachable

NAIVE, GREEDY_NN, SAVINGS, CLUSTER = "NAIVE", "GREEDY_NN", "SAVINGS", "CLUSTER"
TABU, ALNS, ROUTEWISE = "TABU", "ALNS", "ROUTEWISE"
METHODS = (NAIVE, GREEDY_NN, SAVINGS, CLUSTER, TABU, ALNS, ROUTEWISE)
SEEDED = frozenset({TABU, ALNS, ROUTEWISE})

ABLATIONS: dict[str, Variant] = {
    "FULL": FULL,
    "NO_MULTI_START": replace(FULL, multi_start=False),
    "NO_ANNEAL": replace(FULL, anneal=False),
    "NO_RUIN_RECREATE": replace(FULL, ruin_recreate=False),
    "NO_TWO_OPT_STAR": replace(FULL, two_opt_star=False),
    "NO_VEHICLE_SWAP": replace(FULL, vehicle_swap=False),
    "NO_POLISH": replace(FULL, polish=False),
}


@dataclass(frozen=True)
class Budget:
    name: str
    anneal: AnnealParams
    alns: AlnsParams
    tabu: TabuParams


FULL_BUDGET = Budget("full", AnnealParams(iterations=20_000), AlnsParams(iterations=1_500),
                     TabuParams(iterations=1_200, candidates=120))
QUICK_BUDGET = Budget("quick", AnnealParams(iterations=5_000), AlnsParams(iterations=300),
                      TabuParams(iterations=300, candidates=60))
BUDGETS = {b.name: b for b in (FULL_BUDGET, QUICK_BUDGET)}


@dataclass
class LabRun:
    method: str
    routes: list[list[int]]          # araç sırasıyla hizalı, problem indeksleri
    objective: float
    vehicles: int
    time_ms: float
    seed: int | None
    unassigned: list[int]
    alns: AlnsStats | None = None


def _start(problem: Problem, stops: Sequence[int]) -> RouteSet:
    """Metaheuristiklerin başlangıcı: Clarke-Wright; kuramazsa sıralı en ucuz ekleme."""
    try:
        return RouteSet(problem, savings(problem, stops))
    except InfeasibleError:
        return RouteSet(problem, insertion_fleet(problem, stops))


def _build(method: str, problem: Problem, stops: list[int], seed: int, budget: Budget,
           variant: Variant) -> tuple[list[list[int]], AlnsStats | None]:
    builders: dict[str, Callable[[], list[list[int]]]] = {
        NAIVE: lambda: naive_fleet(problem, stops),
        GREEDY_NN: lambda: nearest_neighbor_fleet(problem, stops),
        SAVINGS: lambda: savings(problem, stops),
        CLUSTER: lambda: cluster_first(problem, stops),
        ROUTEWISE: lambda: routewise(problem, stops, seed, budget.anneal, variant=variant).routes,
    }
    if method == TABU:
        rs = _start(problem, stops)
        tabu_search(rs, random.Random(seed), budget.tabu)
        return rs.routes, None
    if method == ALNS:
        rs = _start(problem, stops)
        stats = alns(rs, random.Random(seed), budget.alns)
        return rs.routes, stats
    if method not in builders:
        raise KeyError(f"bilinmeyen yöntem: {method}")
    return builders[method](), None


def run(problem: Problem, method: str, seed: int = 0, budget: Budget = FULL_BUDGET,
        variant: Variant = FULL) -> LabRun:
    """
    Yöntemi koşar ve olurluluğu bağımsız denetler. Ulaşılamayan ya da tek başına
    bile aralığına/gününe sığmayan duraklar ayrılır (`unassigned`), rotaya girmez.
    """
    stops, unassigned = _split_reachable(problem)
    with Timer() as t:
        routes, stats = _build(method, problem, stops, seed, budget, variant)
    rs = RouteSet(problem, routes)
    sol = rs.to_solution(method, t.ms)
    if found := violations(problem, sol, stops):
        raise RuntimeError(f"{method} olursuz çözüm üretti: {found[:3]}")
    return LabRun(method, [list(r) for r in rs.routes], rs.total, sum(1 for r in rs.routes if r), t.ms,
                  seed if method in SEEDED else None, sorted(unassigned), stats)


__all__ = ["ABLATIONS", "ALNS", "BUDGETS", "CLUSTER", "FULL_BUDGET", "GREEDY_NN", "METHODS", "NAIVE",
           "QUICK_BUDGET", "ROUTEWISE", "SAVINGS", "SEEDED", "TABU", "Budget", "LabRun", "run"]
