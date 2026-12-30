"""
Fiyat önceliği: RouteWise saat aralığı ve öncelik cezası uğruna pahalı rota seçmez.

Vaatler:
  - RouteWise'ın fiyatı (para + adil iş yükü cezası) hiçbir karşılaştırılan yöntemden yüksek değildir
  - bütçe hamle düzeyinde denetlenir: bütçeyi aşan hamle reddedilir, bütçe üstündeki çözüm
    fiyatını düşüren hamleyi yapabilir
  - `route_terms` parası `route_cost.money_try` ile birebir aynıdır
  - süre hedefinde ve cezasız maliyet hedefinde iki adımlı arama çalışmaz
"""

from __future__ import annotations

from dataclasses import replace

import numpy as np
import pytest

from app.vrp.localsearch.state import RouteSet
from app.vrp.metaheuristic.simulated_annealing import AnnealParams
from app.vrp.model import CostParams, Problem
from app.vrp.objective import route_cost, route_terms
from app.vrp.routewise import _price_first
from app.vrp.solve import Algorithm, solve

from .test_cvrp import euclid
from .test_workload_windows import on_line

FAST = AnnealParams(iterations=2000)
# Demo günündeki gibi: saat aralığı dışında kalınan her saat ₺120.
WINDOWED = CostParams(fuel_price_per_l=44.0, driver_cost_per_hour=150.0, priority_penalty=2.5,
                      time_window_penalty=120.0, fairness_penalty=50.0)
RIVALS = (Algorithm.NAIVE, Algorithm.GREEDY_NN, Algorithm.SAVINGS)


def windowed(seed: int, n: int = 24) -> Problem:
    """Durakların üçte birinde bir saatlik aralık; iki geniş araç (tek araç en ucuzu)."""
    p = euclid(900 + seed, n, [10_000.0, 10_000.0], costs=WINDOWED)
    rng = np.random.default_rng(seed)
    stops = []
    for s in p.stops:
        if rng.random() < 1 / 3:
            start = float(rng.uniform(0, 4 * 3600))
            s = replace(s, window_start_s=start, window_end_s=start + 3600)
        stops.append(s)
    return replace(p, stops=tuple(stops))


def price(p: Problem, routes: list[list[int]]) -> float:
    return RouteSet(p, routes).price_total


@pytest.mark.parametrize("goal", ["COST", "BALANCED"])
@pytest.mark.parametrize("seed", range(4))
def test_routewise_is_never_pricier_than_a_compared_method(seed, goal):
    p = windowed(seed).with_goal(goal)

    rw = solve(p, Algorithm.ROUTEWISE, seed=seed, anneal=FAST).result
    cheapest_rival = min(price(p, [r.stops for r in solve(p, alg).result.routes]) for alg in RIVALS)

    assert price(p, [r.stops for r in rw.routes]) <= cheapest_rival + 1e-6


class TestBudgetedMoves:

    def test_move_above_budget_is_refused(self):
        p = on_line([100, 200, 300])
        best = RouteSet(p, [[1, 2, 3]])
        budgeted = RouteSet(replace(p, money_cap=best.money_total), [[1, 2, 3]])

        assert best.delta({0: [2, 1, 3]}) is not None
        assert budgeted.delta({0: [2, 1, 3]}) is None

    def test_over_budget_solution_may_get_cheaper(self):
        p = on_line([100, 200, 300])
        cheap = RouteSet(p, [[1, 2, 3]]).money_total
        rs = RouteSet(replace(p, money_cap=cheap - 1.0), [[2, 1, 3]])

        d = rs.delta({0: [1, 2, 3]})

        assert d is not None and d < 0
        rs.apply({0: [1, 2, 3]})
        assert rs.delta({0: [2, 1, 3]}) is None      # hâlâ bütçe üstünde: fiyat artamaz


@pytest.mark.parametrize("seed", range(3))
def test_route_terms_money_matches_route_cost(seed):
    p = windowed(seed)
    routes = [r.stops for r in solve(p, Algorithm.SAVINGS).result.routes]

    for v, stops in zip(p.vehicles, routes, strict=True):
        assert route_terms(p, v, stops)[1] == pytest.approx(route_cost(p, v, stops).money_try)


def test_two_step_search_runs_only_when_something_besides_price_is_weighed():
    p = windowed(0)
    plain = replace(p, costs=replace(WINDOWED, time_window_penalty=0.0, priority_penalty=0.0))

    assert _price_first(p.with_goal("COST"))
    assert _price_first(p.with_goal("BALANCED"))
    assert _price_first(plain.with_goal("BALANCED"))
    assert not _price_first(plain.with_goal("COST"))
    assert not _price_first(p.with_goal("TIME"))
    assert not _price_first(replace(p, costs=None))
