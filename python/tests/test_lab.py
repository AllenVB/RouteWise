"""
Algoritma laboratuvarı: test setleri, yeni yöntemler (ALNS, tabu, kümeleme), ablasyon,
Monte Carlo dayanıklılık, deney özeti ve uçlar.
"""

from __future__ import annotations

import random

import numpy as np
import pytest
from fastapi.testclient import TestClient

import app.api.lab as lab_api
from app.lab import instances as I
from app.lab import suite
from app.lab.methods import ABLATIONS, METHODS, Budget, run
from app.lab.robustness import Noise, buffered, simulate
from app.main import app
from app.vrp.construction.cluster import cluster_count, cluster_first, k_medoids
from app.vrp.construction.insertion import insertion_fleet
from app.vrp.construction.savings import savings
from app.vrp.feasibility import violations
from app.vrp.localsearch.state import RouteSet
from app.vrp.metaheuristic.alns import DESTROY, REPAIR, AlnsParams, alns
from app.vrp.metaheuristic.simulated_annealing import AnnealParams
from app.vrp.metaheuristic.tabu import TabuParams, tabu_search
from app.vrp.routewise import FULL, routewise

client = TestClient(app)
TINY = Budget("tiny", AnnealParams(iterations=600), AlnsParams(iterations=60), TabuParams(iterations=60, candidates=30))


@pytest.fixture(scope="module")
def a32():
    inst = I.get("A-n32-k5")
    return inst, I.to_problem(inst)


def _stops(p):
    return list(range(1, p.size + 1))


class TestInstances:

    def test_catalog_has_both_sets(self):
        cat = I.catalog()

        assert sum(i.family == I.CVRP for i in cat) == 27
        assert sum(i.family == I.VRPTW for i in cat) == 56
        assert {i.group for i in cat if i.family == I.VRPTW} == {"C1", "C2", "R1", "R2", "RC1", "RC2"}

    def test_published_optimum_reproduces_with_our_distance_rule(self):
        # .sol dosyasındaki rotalar bizim mesafe kuralımızla aynı maliyeti vermeli: EUC_2D doğru.
        inst = I.get("A-n32-k5")
        text = (I.DATA / "cvrp" / "A-n32-k5.sol").read_text()
        routes = [list(map(int, ln.split(":")[1].split())) for ln in text.splitlines() if ln.startswith("Route")]

        assert I.distance_of(inst, routes) == pytest.approx(784.0)
        assert inst.bks_optimal and inst.bks_vehicles == 5

    def test_cvrp_problem(self, a32):
        inst, p = a32

        assert p.size == 31 and len(p.vehicles) == 5 + I.FLEET_SLACK
        assert p.costs is None and not p.hard_windows
        assert p.distance[0, 1] == round(np.hypot(96 - 82, 44 - 76))     # EUC_2D: en yakın tamsayı

    def test_solomon_problem(self):
        inst = I.get("c101")
        p = I.to_problem(inst)

        assert inst.customers == 100 and inst.fleet == 25 and inst.capacity == 200
        assert p.hard_windows and p.max_duration_s == inst.due[0]
        assert p.stop(1).window_start_s == inst.ready[1] and p.stop(1).service_time_s == 90
        assert not I.to_problem(inst, hard_windows=False).hard_windows

    def test_unknown_instance(self):
        with pytest.raises(KeyError):
            I.get("nope")


class TestNewMethods:

    @pytest.mark.parametrize("method", METHODS)
    def test_every_method_is_feasible_on_cvrp(self, a32, method):
        inst, p = a32

        r = run(p, method, seed=1, budget=TINY)

        assert sorted(i for route in r.routes for i in route) == _stops(p)
        assert r.vehicles >= 5
        assert I.distance_of(inst, r.routes) >= inst.bks_distance - 1e-6     # optimumun altına inilemez

    @pytest.mark.parametrize("method", ["TABU", "ALNS", "ROUTEWISE"])
    def test_seeded_methods_are_deterministic(self, a32, method):
        _, p = a32

        assert run(p, method, 7, TINY).routes == run(p, method, 7, TINY).routes

    def test_alns_and_tabu_never_worse_than_their_start(self, a32):
        _, p = a32
        start = RouteSet(p, savings(p, _stops(p))).total
        for improve in (lambda rs: alns(rs, random.Random(1), AlnsParams(iterations=80)),
                        lambda rs: tabu_search(rs, random.Random(1), TabuParams(iterations=80, candidates=30))):
            rs = RouteSet(p, savings(p, _stops(p)))
            improve(rs)
            assert rs.total <= start + 1e-9
            assert violations(p, rs.to_solution("X"), _stops(p)) == []

    def test_alns_adapts_operator_weights(self, a32):
        _, p = a32
        rs = RouteSet(p, savings(p, _stops(p)))

        stats = alns(rs, random.Random(2), AlnsParams(iterations=200, segment=50))

        assert set(stats.destroy_weights) == set(DESTROY) and set(stats.repair_weights) == set(REPAIR)
        assert sum(stats.destroy_used.values()) == 200
        assert len({round(w, 6) for w in stats.destroy_weights.values()}) > 1    # ağırlıklar ayrıştı

    @pytest.mark.parametrize("destroy", list(DESTROY))
    def test_each_destroy_operator_returns_served_stops(self, a32, destroy):
        _, p = a32
        rs = RouteSet(p, savings(p, _stops(p)))

        removed = DESTROY[destroy](rs, 5, random.Random(3))

        assert removed and len(set(removed)) == len(removed)
        assert set(removed) <= set(_stops(p))

    def test_cluster_respects_capacity_and_vehicle_count(self, a32):
        _, p = a32

        k = cluster_count(p, _stops(p))
        groups = k_medoids(p, _stops(p), k)

        assert k == 5     # 410 kg / 100 kg
        assert sorted(i for g in groups for i in g) == _stops(p)
        routes = cluster_first(p, _stops(p))
        assert violations(p, RouteSet(p, routes).to_solution("C"), _stops(p)) == []

    def test_insertion_fleet_builds_tight_vrptw(self):
        p = I.to_problem(I.get("r101"))
        stops = _stops(p)

        routes = insertion_fleet(p, stops)

        assert violations(p, RouteSet(p, routes).to_solution("I"), stops) == []


class TestAblation:

    def test_full_variant_is_the_default_routewise(self, a32):
        _, p = a32

        a = routewise(p, _stops(p), 3, AnnealParams(iterations=500)).routes
        b = routewise(p, _stops(p), 3, AnnealParams(iterations=500), variant=FULL).routes

        assert a == b

    def test_variants_switch_operators_off(self):
        no_star, no_swap, no_rr = ABLATIONS["NO_TWO_OPT_STAR"], ABLATIONS["NO_VEHICLE_SWAP"], ABLATIONS["NO_RUIN_RECREATE"]

        assert not any(op.__module__.endswith("two_opt_star") for op in no_star.local_operators())
        assert not any(op.__module__.endswith("vehicle_swap") for op in no_swap.anneal_operators())
        assert not any(op.__module__.endswith("ruin_recreate") for op in no_rr.anneal_operators())
        assert len(FULL.anneal_operators()) == 7 and len(FULL.local_operators()) == 6

    @pytest.mark.parametrize("variant", list(ABLATIONS))
    def test_every_variant_is_feasible(self, a32, variant):
        _, p = a32

        r = run(p, "ROUTEWISE", 1, TINY, ABLATIONS[variant])

        assert sorted(i for route in r.routes for i in route) == _stops(p)


class TestRobustness:

    def test_without_noise_the_plan_runs_as_planned(self):
        p = I.to_problem(I.get("c101"))
        r = run(p, "SAVINGS")

        rob = simulate(p, r.routes, Noise(0.0, 0.0, 0.0, samples=50))

        assert rob.on_time_pct == pytest.approx(100.0)      # olurlu sert plan: hepsi zamanında
        assert rob.days_with_late_pct == 0.0 and rob.overtime_pct == 0.0
        assert rob.makespan_mean_s == pytest.approx(rob.planned_makespan_s)

    def test_noise_causes_lateness_and_is_reproducible(self):
        p = I.to_problem(I.get("c101"))
        r = run(p, "SAVINGS")

        a = simulate(p, r.routes, Noise(samples=200), seed=4)

        assert a.on_time_pct < 100.0 and a.makespan_p95_s > a.makespan_mean_s
        assert a == simulate(p, r.routes, Noise(samples=200), seed=4)

    def test_cvrp_has_no_windows_or_workday(self, a32):
        _, p = a32

        rob = simulate(p, run(p, "SAVINGS").routes, Noise(samples=50))

        assert rob.on_time_pct is None and rob.overtime_pct is None and rob.windowed_stops == 0

    def test_buffer_scales_times_only(self, a32):
        _, p = a32

        b = buffered(p, 0.2)

        assert np.allclose(b.duration, p.duration * 1.2) and np.array_equal(b.distance, p.distance)
        assert buffered(p, 0.0) is p
        with pytest.raises(ValueError):
            buffered(p, -0.1)


class TestSuite:

    def test_summary_tests_and_gaps(self):
        rows = []
        for name, gaps in (("A-n32-k5", (0, 2, 5)), ("A-n33-k5", (1, 1, 9)), ("A-n33-k6", (0, 3, 4))):
            bks = I.get(name).bks_distance
            for m, g in zip(("ROUTEWISE", "ALNS", "SAVINGS"), gaps, strict=True):
                d = bks * (1 + g / 100)
                rows.append({"instance": name, "method": m, "feasible": True, "objective": d, "distance": d,
                             "vehicles": 5, "timeMs": 1.0})

        out = suite._summarize(rows, "method", ["ROUTEWISE", "ALNS", "SAVINGS"], "ROUTEWISE")

        s = out["summary"]["ROUTEWISE"]
        assert s["atBks"] == 2 and s["best"] == 3 and s["meanGapPct"] == pytest.approx(1 / 3)
        assert {(t["candidate"], t["reference"]) for t in out["tests"]} >= {("ROUTEWISE", "SAVINGS")}
        assert out["instances"][0]["results"]["SAVINGS"]["gapPct"] == pytest.approx(5.0)

    def test_at_bks_requires_no_more_vehicles_than_bks(self):
        inst = I.get("r201")
        short = inst.bks_distance * 0.9
        rows = [
            {"instance": "r201", "method": "ROUTEWISE", "feasible": True, "objective": short + 8000,
             "distance": short, "vehicles": inst.bks_vehicles + 4, "timeMs": 1.0},
            {"instance": "r201", "method": "ALNS", "feasible": True, "objective": inst.bks_distance + 4000,
             "distance": inst.bks_distance, "vehicles": inst.bks_vehicles, "timeMs": 1.0},
        ]

        s = suite._summarize(rows, "method", ["ROUTEWISE", "ALNS"], None)["summary"]

        assert s["ROUTEWISE"]["atBks"] == 0 and s["ROUTEWISE"]["meanExtraVehicles"] == pytest.approx(4)
        assert s["ROUTEWISE"]["meanGapPct"] == pytest.approx(-10)
        assert s["ALNS"]["atBks"] == 1 and s["ALNS"]["meanExtraVehicles"] == pytest.approx(0)

    def test_infeasible_rows_are_kept(self):
        rows = [{"instance": "r101", "method": "NAIVE", "feasible": False, "error": "x"}]

        out = suite._summarize(rows, "method", ["NAIVE"], None)

        assert out["instances"][0]["results"]["NAIVE"] == {"feasible": False, "error": "x"}
        assert out["summary"]["NAIVE"]["feasible"] == 0

    def test_tasks_and_cache(self, tmp_path):
        specs = [{"kind": "solve", "instance": "A-n32-k5", "method": "SAVINGS", "seed": 0, "budget": "quick"},
                 {"kind": "robust", "instance": "c101", "buffer": 0.0, "seed": 1, "budget": "quick"}]
        cache = tmp_path / "c.jsonl"

        first = suite._run_all(specs, 1, cache)
        again = suite._run_all(specs, 1, cache)

        assert first == again and first[0]["feasible"] and first[1]["on_time_pct"] > 0
        assert len(cache.read_text().splitlines()) == 2

    def test_camel_case_keeps_data_keys(self):
        out = suite.camel({"on_time_pct": 1, "GREEDY_NN": {"mean_diff_pct": 2}, "A-n32-k5": [{"wilcoxon_p": 3}]})

        assert out == {"onTimePct": 1, "GREEDY_NN": {"meanDiffPct": 2}, "A-n32-k5": [{"wilcoxonP": 3}]}

    def test_exact_methods_agree(self):
        rows = suite._exact()

        assert [r["stops"] for r in rows] == list(range(5, 19))
        assert all("dfsMs" in r for r in rows if r["stops"] <= 10)


class TestApi:

    def test_instances(self):
        r = client.get("/internal/lab/instances")

        assert r.status_code == 200 and len(r.json()) == 83
        assert r.json()[0] == {"name": "A-n32-k5", "family": "CVRP", "group": "A", "customers": 31,
                               "capacity": 100.0, "bksDistance": 784.0, "bksVehicles": 5, "bksOptimal": True}

    def test_solve(self, monkeypatch):
        monkeypatch.setattr(lab_api, "QUICK_BUDGET", TINY)

        r = client.post("/internal/lab/solve", json={"instance": "A-n32-k5", "method": "ALNS", "seed": 3})

        b = r.json()
        assert r.status_code == 200 and b["feasible"] and b["budget"] == "tiny"
        assert b["gapPct"] >= 0 and len(b["coords"]) == 32 and b["operatorWeights"]
        assert sorted(i for route in b["routes"] for i in route) == list(range(1, 32))

    def test_soft_solomon_reports_late_stops(self, monkeypatch):
        monkeypatch.setattr(lab_api, "QUICK_BUDGET", TINY)

        b = client.post("/internal/lab/solve", json={"instance": "c101", "method": "SAVINGS",
                                                      "hardWindows": False}).json()

        assert b["feasible"] and b["lateStops"] is not None

    def test_infeasible_is_a_result_not_an_error(self):
        b = client.post("/internal/lab/solve", json={"instance": "r101", "method": "NAIVE"}).json()

        assert b["feasible"] is False and "sığmıyor" in b["error"] and b["routes"] == []

    def test_robustness(self, monkeypatch):
        monkeypatch.setattr(lab_api, "QUICK_BUDGET", TINY)

        r = client.post("/internal/lab/robustness", json={"instance": "c101", "method": "SAVINGS", "samples": 100})

        b = r.json()
        assert r.status_code == 200 and b["feasible"] and 0 <= b["onTimePct"] <= 100 and b["samples"] == 100

    @pytest.mark.parametrize(("path", "body"), [
        ("/internal/lab/solve", {"instance": "zzz", "method": "ALNS"}),
        ("/internal/lab/robustness", {"instance": "zzz"}),
    ])
    def test_unknown_instance_is_404(self, path, body):
        r = client.post(path, json=body)

        assert r.status_code == 404 and r.json()["detail"]["code"] == "LAB_INSTANCE_NOT_FOUND"

    def test_validation(self):
        assert client.post("/internal/lab/solve", json={"instance": "c101", "method": "X"}).status_code == 422
        assert client.post("/internal/lab/robustness", json={"instance": "c101", "buffer": 0.9}).status_code == 422

    def test_results_missing_and_present(self, tmp_path, monkeypatch):
        monkeypatch.setattr(lab_api, "RESULTS", tmp_path / "none.json")
        assert client.get("/internal/lab/results").status_code == 404

        f = tmp_path / "r.json"
        f.write_text('{"budget": "full"}', encoding="utf-8")
        monkeypatch.setattr(lab_api, "RESULTS", f)
        r = client.get("/internal/lab/results")
        assert r.status_code == 200 and r.json() == {"budget": "full"}


def test_vrptw_objective_is_distance_plus_vehicle_weight():
    inst = I.get("c101")
    p = I.to_problem(inst)

    r = run(p, "SAVINGS")

    assert r.objective == pytest.approx(I.distance_of(inst, r.routes) + I.VEHICLE_WEIGHT * r.vehicles)
