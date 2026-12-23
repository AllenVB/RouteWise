"""
Kurye iş yükü ve esnek zaman aralığı: mola, durak sınırı, adil iş yükü, zaman aralığı cezası.

Vaatler:
  - mola (İş Kanunu md. 68) süreye ve ETA'ya eklenir, sürücü ücretine eklenmez
  - durak sınırı ve molalı çalışma günü sert kısıttır: hiçbir algoritma aşamaz
  - adil iş yükü cezası kuryeler arası vardiya farkını küçültür; delta toplamla tutarlı
  - zaman aralığı cezası esnektir: rotayı olursuz yapmaz, sırayı aralığa doğru çeker
"""

from __future__ import annotations

from dataclasses import replace

import numpy as np
import pytest

from app.vrp.construction.naive import naive_fleet
from app.vrp.construction.nearest_neighbor import nearest_neighbor_fleet
from app.vrp.construction.savings import savings
from app.vrp.exhaustive import exhaustive_tour
from app.vrp.feasibility import violations
from app.vrp.localsearch.state import RouteSet
from app.vrp.metaheuristic.simulated_annealing import AnnealParams
from app.vrp.model import CostParams, InfeasibleError, Problem, Stop, Vehicle
from app.vrp.objective import (
    arrival_offsets,
    break_after,
    route_cost,
    route_duration,
    route_objective,
    window_offset,
    workload_spread,
)
from app.vrp.solve import Algorithm, solve

from .test_cvrp import COSTS, euclid, stops_of

FAST = AnnealParams(iterations=2000)


def on_line(xs: list[float], *, service_s: float = 0.0, costs: CostParams | None = COSTS,
            windows: dict[int, tuple[float | None, float | None]] | None = None, **kw) -> Problem:
    """Depo x=0; mesafe metre, süre saniye = mesafe (1 m/s) — elle hesaplanabilsin diye."""
    pts = [0.0, *xs]
    d = np.array([[abs(a - b) for b in pts] for a in pts])
    w = windows or {}
    stops = tuple(Stop(id=100 + i, node_id=i, demand_kg=1.0, service_time_s=service_s,
                       window_start_s=w.get(i, (None, None))[0], window_end_s=w.get(i, (None, None))[1])
                  for i in range(1, len(xs) + 1))
    return Problem(0, stops, (Vehicle(1, 100.0, fuel_l_per_100km=10.0),), d, d.copy(), costs=costs, **kw)


# --- mola ---

class TestBreak:

    def test_break_follows_first_stop_finishing_after_break_time(self):
        # 1@100, 2@200, 3@300; 50 s servis. Teslim bitişleri: 150, 300, 450.
        p = on_line([100, 200, 300], service_s=50, break_at_s=250, break_s=600)
        r = [1, 2, 3]

        assert break_after(p, r) == 1                      # 2. durak 300 s'de bitiyor (>= 250)
        assert arrival_offsets(p, r) == pytest.approx([100, 250, 1000])  # 300 + 600 mola + 100 yol
        assert route_duration(p, r) == pytest.approx(1000 + 50 + 300)     # son servis + dönüş

    def test_break_is_not_paid(self):
        rested = on_line([100, 200, 300], service_s=50, break_at_s=250, break_s=600)
        plain = replace(rested, break_at_s=None, break_s=0.0)
        r = [1, 2, 3]

        with_break, without = route_cost(rested, rested.vehicles[0], r), route_cost(plain, plain.vehicles[0], r)

        assert with_break.duration_s == pytest.approx(without.duration_s + 600)
        assert with_break.break_s == pytest.approx(600)
        assert with_break.driver_try == pytest.approx(without.driver_try)

    def test_no_break_when_route_ends_before_break_time(self):
        p = on_line([100, 200], break_at_s=10_000, break_s=600)
        assert break_after(p, [1, 2]) is None
        assert route_duration(p, [1, 2]) == pytest.approx(400)

    @pytest.mark.parametrize("seed", range(4))
    @pytest.mark.parametrize("build", [naive_fleet, nearest_neighbor_fleet, savings])
    def test_constructors_keep_the_break_inside_the_workday(self, build, seed):
        # 2 saatlik gün, 1. saatin sonunda 30 dk mola: molayı saymayan kurucu günü taşırır.
        p = replace(euclid(seed, 18, [400.0] * 6), max_duration_s=7200.0, break_at_s=3600.0, break_s=1800.0)

        routes = build(p, stops_of(p))

        assert violations(p, RouteSet(p, routes).to_solution("T"), stops_of(p)) == []

    def test_stop_that_cannot_fit_with_its_break_is_reported(self):
        # 1@100: tek başına 200 s, molayla 260 s > 250 s gün. 2@10: 20 s, molaya kalmadan döner.
        p = on_line([100, 10], break_at_s=50, break_s=60, max_duration_s=250)
        out = solve(p, Algorithm.SAVINGS)
        assert out.unassigned == {1: "EXCEEDS_WORKDAY"}
        assert out.result.routes[0].stops == [2]


# --- durak sınırı ---

class TestStopCap:

    @pytest.mark.parametrize("algorithm", list(Algorithm))
    def test_no_route_exceeds_the_cap(self, algorithm):
        p = replace(euclid(7, 24, [2000.0, 2000.0, 2000.0, 2000.0]), max_stops_per_route=7)

        out = solve(p, algorithm, seed=1, anneal=FAST)

        assert max(len(r.stops) for r in out.result.routes) <= 7
        assert sorted(i for r in out.result.routes for i in r.stops) == stops_of(p)

    def test_more_stops_than_the_fleet_may_carry_is_an_explicit_error(self):
        p = replace(euclid(7, 10, [2000.0, 2000.0]), max_stops_per_route=4)
        with pytest.raises(InfeasibleError, match="en fazla 4 durak"):
            solve(p, Algorithm.ROUTEWISE, seed=1, anneal=FAST)

    def test_delta_rejects_a_move_past_the_cap(self):
        p = replace(euclid(7, 6, [2000.0, 2000.0]), max_stops_per_route=3)
        rs = RouteSet(p, [[1, 2, 3], [4, 5, 6]])
        assert rs.delta({0: [1, 2, 3, 4], 1: [5, 6]}) is None


# --- adil iş yükü ---

def fair_costs(weight: float) -> CostParams:
    return replace(COSTS, priority_penalty=0.0, fairness_penalty=weight)


class TestFairness:

    def test_spread_ignores_vehicles_that_stay_at_the_depot(self):
        assert workload_spread([3600.0, 0.0, 1800.0]) == pytest.approx(1800.0)
        assert workload_spread([3600.0, 0.0]) == 0.0

    @pytest.mark.parametrize("goal", ["COST", "TIME", "BALANCED"])
    def test_delta_matches_total(self, goal):
        p = euclid(21, 12, [10_000.0, 10_000.0], costs=fair_costs(500.0)).with_goal(
            goal, (1000.0, 10_000.0) if goal == "BALANCED" else None)
        stops = stops_of(p)
        rs = RouteSet(p, [stops[:8], stops[8:]])
        for changes in ({0: stops[:4], 1: stops[4:]}, {0: stops[:10], 1: stops[10:]}, {1: stops[8:][::-1]}):
            d = rs.delta(changes)
            before = rs.total
            rs.apply(changes)
            assert d == pytest.approx(rs.total - before)

    @pytest.mark.parametrize("seed", range(4))
    def test_penalty_narrows_the_gap_between_couriers(self, seed):
        # Kapasite iki aracı zorunlu kılar; adalet cezası yükü kuryeler arasında dengeler.
        def spread(weight: float) -> float:
            p = euclid(600 + seed, 20, [300.0, 300.0], demand=(20.0, 25.0), costs=fair_costs(weight))
            out = solve(p, Algorithm.ROUTEWISE, seed=seed, anneal=FAST)
            return workload_spread([route_duration(p, r.stops) for r in out.result.routes])

        assert spread(5000.0) <= spread(0.0) + 1e-6

    def test_penalty_is_not_money(self):
        p = euclid(3, 10, [300.0, 300.0], demand=(20.0, 25.0), costs=fair_costs(5000.0))
        out = solve(p, Algorithm.SAVINGS)
        money = sum(route_cost(p, r.vehicle, r.stops).money_try for r in out.result.routes)
        plain = replace(p, costs=fair_costs(0.0))
        assert money == pytest.approx(sum(route_cost(plain, r.vehicle, r.stops).money_try
                                          for r in out.result.routes))


# --- esnek zaman aralığı ---

WINDOWED = replace(COSTS, priority_penalty=0.0, time_window_penalty=100_000.0)


class TestTimeWindows:

    def test_offset_sign(self):
        p = on_line([100], windows={1: (200.0, 300.0)})
        assert window_offset(p, 1, 150.0) == pytest.approx(-50.0)
        assert window_offset(p, 1, 250.0) == 0.0
        assert window_offset(p, 1, 360.0) == pytest.approx(60.0)
        assert window_offset(on_line([100]), 1, 1.0) is None

    def test_window_penalty_is_in_the_objective_not_in_money(self):
        p = on_line([100, 200], costs=WINDOWED, windows={1: (None, 50.0)})   # 1'e 100 s'de varılır: 50 s geç
        c = route_cost(p, p.vehicles[0], [1, 2])
        assert c.window_violation_s == pytest.approx(50.0)
        assert c.window_penalty == pytest.approx(100_000.0 * 50 / 3600)
        assert c.objective == pytest.approx(c.money_try + c.window_penalty)

    @pytest.mark.parametrize("seed", range(5))
    def test_fast_objective_equals_cost_breakdown_with_windows_and_break(self, seed):
        rng = np.random.default_rng(seed)
        base = euclid(seed, 12, [500.0], costs=replace(COSTS, time_window_penalty=300.0))
        stops = tuple(replace(s, window_start_s=float(rng.uniform(0, 3000)), window_end_s=float(rng.uniform(3000, 9000)))
                      if k % 2 else s for k, s in enumerate(base.stops))
        p = replace(base, stops=stops, break_at_s=2500.0, break_s=1800.0)
        r = list(rng.permutation(range(1, 13)))
        assert route_objective(p, p.vehicles[0], r) == pytest.approx(route_cost(p, p.vehicles[0], r).objective)

    def test_late_window_pushes_its_stop_to_the_end(self):
        """
        1@100, 2@200, 3@300 aynı yönde. 1'in alıcısı ancak 450. saniyeden sonra evde:
        RouteWise 1'i sona bırakır ve aralık tutar; mesafe değişmez (geri dönüş yolunda).
        """
        p = on_line([100, 200, 300], costs=WINDOWED, windows={1: (450.0, None)})

        route = solve(p, Algorithm.ROUTEWISE, seed=1, anneal=FAST).result.routes[0].stops

        assert route[-1] == 1
        assert window_offset(p, 1, arrival_offsets(p, route)[-1]) == 0.0
        assert route_cost(p, p.vehicles[0], route).distance_m == pytest.approx(600)

    def test_exhaustive_optimum_honours_windows(self):
        p = on_line([100, 200, 300], costs=WINDOWED, windows={1: (450.0, None)})
        tour = exhaustive_tour(p, p.vehicles[0], [1, 2, 3])
        assert tour.stops[-1] == 1
        assert tour.objective == pytest.approx(route_objective(p, p.vehicles[0], tour.stops))

    @pytest.mark.parametrize("seed", range(4))
    def test_routewise_never_worse_than_compared_methods_with_windows(self, seed):
        rng = np.random.default_rng(seed)
        base = euclid(900 + seed, 16, [400.0, 400.0], costs=replace(COSTS, time_window_penalty=500.0))
        stops = tuple(replace(s, window_start_s=float(lo), window_end_s=float(lo + 5400))
                      for s, lo in zip(base.stops, rng.uniform(0, 7200, size=16), strict=True))
        p = replace(base, stops=stops)
        best_rival = min(RouteSet(p, b(p.with_goal("COST"), stops_of(p))).total
                         for b in (savings, nearest_neighbor_fleet, naive_fleet))

        rw = solve(p, Algorithm.ROUTEWISE, seed=seed, anneal=FAST).result

        assert RouteSet.from_solution(p, rw).total <= best_rival + 1e-6
