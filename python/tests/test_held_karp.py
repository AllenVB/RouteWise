"""Held-Karp dinamik programlama: kesin aramayla aynı optimum, daha büyük n, açık uygulanamazlık."""

from __future__ import annotations

import dataclasses
import itertools
import math
import random

import numpy as np
import pytest

from app.vrp.exhaustive import exhaustive_tour
from app.vrp.held_karp import MAX_STOPS, held_karp_tour, not_applicable
from app.vrp.model import CostParams, InfeasibleError, Problem, Stop, Vehicle
from app.vrp.objective import route_objective


def random_problem(n: int, seed: int, *, priority_penalty: float = 2.5, goal: str = "COST",
                   priced: bool = True) -> Problem:
    rng = random.Random(seed)
    pts = [(rng.uniform(0, 5000), rng.uniform(0, 5000)) for _ in range(n + 1)]
    # Asimetrik: tek yönlü sokakları taklit eden yön farkı.
    d = np.array([[math.dist(a, b) + (rng.uniform(0, 400) if i != j else 0.0) for j, b in enumerate(pts)]
                  for i, a in enumerate(pts)])
    stops = tuple(Stop(id=i, node_id=i, demand_kg=1.0, service_time_s=rng.choice([0.0, 60.0, 300.0]),
                       priority=rng.choice([0, 0, 1, 2, 3])) for i in range(1, n + 1))
    return Problem(0, stops, (Vehicle(1, 100.0, 9.0, 250.0),), d, d / 8.0,
                   costs=CostParams(44.0, 150.0, priority_penalty) if priced else None, goal=goal)


class TestOptimality:

    @pytest.mark.parametrize("seed", range(25))
    def test_matches_exhaustive_search_with_priorities(self, seed):
        p = random_problem(random.Random(seed).randint(2, 9), seed, priority_penalty=[0.0, 2.5, 200.0][seed % 3])
        stops = list(range(1, p.size + 1))

        dp = held_karp_tour(p, p.vehicles[0], stops)
        ex = exhaustive_tour(p, p.vehicles[0], stops)

        assert dp.objective == pytest.approx(ex.objective)
        assert sorted(dp.stops) == stops
        assert dp.objective == pytest.approx(route_objective(p, p.vehicles[0], dp.stops))

    @pytest.mark.parametrize(("goal", "priced"), [("TIME", True), ("COST", False), ("TIME", False)])
    def test_other_additive_goals(self, goal, priced):
        p = random_problem(8, 3, goal=goal, priced=priced)
        stops = list(range(1, 9))

        assert held_karp_tour(p, p.vehicles[0], stops).objective == pytest.approx(
            exhaustive_tour(p, p.vehicles[0], stops).objective)

    def test_solves_beyond_exhaustive_limit(self):
        p = random_problem(16, 9)

        dp = held_karp_tour(p, p.vehicles[0], range(1, 17))

        assert sorted(dp.stops) == list(range(1, 17))
        assert dp.states > 2 ** 16
        # Optimum: hiçbir tek komşu takası iyileştiremez.
        best = route_objective(p, p.vehicles[0], dp.stops)
        for i in range(15):
            s = list(dp.stops)
            s[i], s[i + 1] = s[i + 1], s[i]
            assert route_objective(p, p.vehicles[0], s) >= best - 1e-6

    def test_empty_tour(self):
        assert held_karp_tour(random_problem(3, 1), Vehicle(1, 10.0), []).stops == []


class TestApplicability:

    @pytest.mark.parametrize(("change", "reason"), [
        (dict(break_at_s=100.0, break_s=600.0), "Mola"),
        (dict(traffic=tuple([1.5] * 24)), "Trafik"),
        (dict(goal="BALANCED"), "Dengeli"),
    ])
    def test_time_dependent_objective_is_refused(self, change, reason):
        p = dataclasses.replace(random_problem(5, 1), **change)

        assert reason in not_applicable(p, p.vehicles[0], range(1, 6))
        with pytest.raises(ValueError, match=reason):
            held_karp_tour(p, p.vehicles[0], range(1, 6))

    def test_windows_are_refused(self):
        p = random_problem(4, 1)
        p = dataclasses.replace(p, stops=tuple(dataclasses.replace(s, window_end_s=900.0) for s in p.stops))

        assert "aralığı" in not_applicable(p, p.vehicles[0], range(1, 5))

    def test_too_many_stops(self):
        p = random_problem(MAX_STOPS + 1, 1)

        assert f"{MAX_STOPS + 1} durak" in not_applicable(p, p.vehicles[0], range(1, MAX_STOPS + 2))

    def test_capacity_and_workday(self):
        p = random_problem(5, 2)

        with pytest.raises(InfeasibleError, match="sığmıyor"):
            held_karp_tour(p, Vehicle(1, 2.0), range(1, 6))
        with pytest.raises(InfeasibleError, match="çalışma gününe"):
            held_karp_tour(dataclasses.replace(p, max_duration_s=10.0), p.vehicles[0], range(1, 6))
        with pytest.raises(InfeasibleError, match="Kurye başına"):
            held_karp_tour(dataclasses.replace(p, max_stops_per_route=3), p.vehicles[0], range(1, 6))


class TestExhaustiveGoals:
    """
    Held-Karp ile çapraz denetim, kesin aramanın süre hedefinde yanlış fonksiyonu
    (maliyeti) küçülttüğünü ortaya çıkardı. Kaba kuvvetle her hedef sabitlenir.
    """

    @pytest.mark.parametrize("goal", ["COST", "TIME", "BALANCED"])
    @pytest.mark.parametrize("priced", [True, False])
    @pytest.mark.parametrize("seed", range(4))
    def test_exhaustive_is_optimal_for_every_goal(self, goal, priced, seed):
        p = random_problem(6, seed, goal=goal, priced=priced)
        if goal == "BALANCED":
            p = dataclasses.replace(p, balance=(1000.0, 5000.0))
        v = p.vehicles[0]

        best = min(route_objective(p, v, o) for o in itertools.permutations(range(1, 7)))

        assert exhaustive_tour(p, v, range(1, 7)).objective == pytest.approx(best)
