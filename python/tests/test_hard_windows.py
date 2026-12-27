"""
Sert zaman aralığı (VRPTW): erken varan bekler, geç varmak olursuzdur.

Esnek aralık (günlük planlama) davranışı `test_workload_windows.py`'dedir; burada
sert modelin her katmanda aynı kuralı uyguladığı sabitlenir: amaç fonksiyonu,
olurluluk denetimi, kurucular, kesin arama ve çözücü.
"""

from __future__ import annotations

import itertools
import math
import random
from dataclasses import replace

import pytest

from app.vrp.exhaustive import exhaustive_tour
from app.vrp.feasibility import violations
from app.vrp.model import InfeasibleError, Route, Solution, Vehicle
from app.vrp.objective import arrival_offsets, late_stops, route_duration, route_objective, walk
from app.vrp.solve import WINDOW_UNREACHABLE, Algorithm, solve
from tests.test_workload_windows import on_line


def hard(xs, windows, **kw):
    return replace(on_line(xs, windows=windows, **kw), hard_windows=True)


class TestWalk:

    def test_early_arrival_waits_until_window_opens(self):
        # 1@100 aralık [300, 500]: 100'de varır, 300'e kadar bekler, 50 s teslim, 100 s dönüş.
        p = hard([100], {1: (300, 500)}, service_s=50)

        assert arrival_offsets(p, [1]) == pytest.approx([300])
        assert route_duration(p, [1]) == pytest.approx(300 + 50 + 100)
        assert walk(p, [1]).window_violation_s == 0.0      # sert modelde bekleme ceza değildir

    def test_waiting_is_paid_driver_time(self):
        p = hard([100], {1: (300, 500)})
        plain = replace(p, stops=tuple(replace(s, window_start_s=None) for s in p.stops))

        assert route_objective(p, p.vehicles[0], [1]) > route_objective(plain, plain.vehicles[0], [1])

    def test_late_arrival_makes_route_infeasible(self):
        p = hard([100, 200], {2: (None, 150)})

        assert math.isinf(route_objective(p, p.vehicles[0], [1, 2]))
        assert late_stops(p, [1, 2]) == [2]
        assert late_stops(p, [2, 1]) == [2]                 # depodan doğrudan bile 200 > 150
        assert math.isinf(route_objective(p, p.vehicles[0], [2]))

    def test_soft_model_keeps_penalty_semantics(self):
        p = on_line([100], windows={1: (300, 500)}, service_s=50)

        assert walk(p, [1]).window_violation_s == pytest.approx(200)   # erken: ceza, bekleme yok
        assert route_duration(p, [1]) == pytest.approx(100 + 50 + 100)
        assert late_stops(p, [1]) == []


class TestFeasibility:

    def test_violation_lists_late_stops(self):
        p = hard([100, 200], {1: (None, 50)})
        sol = Solution("X", [Route(p.vehicles[0], [1, 2])])

        found = violations(p, sol, [1, 2])

        assert any("gec kalinan" in f and "[1]" in f for f in found)

    def test_on_time_route_has_no_violation(self):
        p = hard([100, 200], {1: (None, 150), 2: (250, 400)})

        assert violations(p, Solution("X", [Route(p.vehicles[0], [1, 2])]), [1, 2]) == []


class TestSolve:

    def test_stop_late_even_alone_is_reported_not_routed(self):
        p = hard([100, 200], {2: (None, 150)})

        out = solve(p, Algorithm.SAVINGS)

        assert out.unassigned == {2: WINDOW_UNREACHABLE}
        assert [r.stops for r in out.result.routes if r.stops] == [[1]]

    @pytest.mark.parametrize("algorithm", list(Algorithm))
    def test_every_algorithm_respects_hard_windows(self, algorithm):
        # İki araç; aralıklar sıkı: yanlış sıra geç kalır. solve olursuzluğu kendisi de denetler.
        rng = random.Random(4)
        xs = [rng.uniform(100, 2000) for _ in range(9)]
        windows = {i: (rng.uniform(0, 1500), None) for i in range(1, 10)}
        windows.update({i: (lo, lo + 900) for i, (lo, _) in windows.items()})
        p = replace(hard(xs, windows, service_s=60),
                    vehicles=(Vehicle(1, 100.0, 10.0), Vehicle(2, 100.0, 10.0), Vehicle(3, 100.0, 10.0)))

        out = solve(p, algorithm, seed=1)

        routed = [i for r in out.result.routes for i in r.stops]
        assert sorted(routed + list(out.unassigned)) == list(range(1, 10))
        for r in out.result.routes:
            assert late_stops(p, r.stops) == []


class TestExact:

    @pytest.mark.parametrize("seed", range(6))
    def test_exact_search_is_optimal_under_hard_windows(self, seed):
        rng = random.Random(seed)
        xs = [rng.uniform(100, 1500) for _ in range(6)]
        windows = {i: (rng.uniform(0, 1500), None) for i in range(1, 7)}
        windows = {i: (lo, lo + rng.uniform(400, 2500)) for i, (lo, _) in windows.items()}
        p = hard(xs, windows, service_s=60)
        v = p.vehicles[0]

        orders = [o for o in itertools.permutations(range(1, 7)) if not late_stops(p, o)]
        if not orders:
            with pytest.raises(InfeasibleError):
                exhaustive_tour(p, v, range(1, 7))
            return
        best = min(route_objective(p, v, o) for o in orders)

        found = exhaustive_tour(p, v, range(1, 7))

        assert found.objective == pytest.approx(best)
        assert late_stops(p, found.stops) == []
