"""
Saate göre trafik: bir bacak, başladığı saatin çarpanıyla uzar.

Vaatler:
  - çarpan yoksa ya da hepsi 1 ise sonuç serbest akışla birebir aynı (bugünkü davranış)
  - saat, rotanın çıkış anından (yerel gece yarısından saniye) bulunur; gün dönünce sarar
  - varış saatleri, bacak süreleri ve rota süresi aynı kuralla hesaplanır, birbirini tutar
  - kesin arama trafikte de kesin: bütün sıraların en ucuzunu bulur
  - çalışma günü sınırı trafikli süreye göre denetlenir
  - API trafikli bacak süresini ve öğrenme için serbest akış süresini birlikte döner
"""

from __future__ import annotations

import itertools
from dataclasses import replace

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.vrp.exhaustive import exhaustive_tour
from app.vrp.feasibility import violations
from app.vrp.objective import (
    arrival_offsets,
    leg_times,
    route_duration,
    route_objective,
    walk,
)
from app.vrp.solve import Algorithm, solve

from .test_optimize_api import istek
from .test_workload_windows import FAST, on_line

HOUR = 3600.0
FLAT = tuple([1.0] * 24)


def rush(hour: int, factor: float) -> tuple[float, ...]:
    """Yalnızca `hour` saatinde `factor`, diğer saatler serbest akış."""
    return tuple(factor if h == hour else 1.0 for h in range(24))


class TestFactor:

    def test_hour_is_counted_from_the_departure_time_of_day(self):
        p = on_line([100], traffic=rush(9, 2.0), day_start_s=8 * HOUR)

        assert p.factor_at(0) == 1.0                 # 08:00
        assert p.factor_at(HOUR - 1) == 1.0          # 08:59:59
        assert p.factor_at(HOUR) == 2.0              # 09:00
        assert p.factor_at(2 * HOUR) == 1.0          # 10:00

    def test_hour_wraps_after_midnight(self):
        p = on_line([100], traffic=rush(0, 3.0), day_start_s=23.5 * HOUR)

        assert p.factor_at(0) == 1.0
        assert p.factor_at(0.5 * HOUR) == 3.0        # 00:00 ertesi gün

    def test_without_traffic_the_factor_is_one_and_fast_paths_stay(self):
        p = on_line([100])

        assert p.factor_at(5 * HOUR) == 1.0
        assert p.travel_s(0, 1, 5 * HOUR) == 100.0
        assert not p.timed

    def test_traffic_makes_the_problem_timed(self):
        assert on_line([100], traffic=FLAT).timed


class TestTiming:

    def test_leg_uses_the_factor_of_the_hour_it_starts_in(self):
        # 08:00 çıkış; 1@3000 m (1 m/s => 3000 s, 08:50'ye kadar), 2@3600 m.
        # 1->2 bacağı 08:50'de başlar (saat 8) — 09:00'daki yoğunluk ona dokunmaz.
        # 2'ye 09:00'da varılır; dönüş 09:00'da başlar ve iki kat sürer.
        p = on_line([3000, 3600], service_s=0, traffic=rush(9, 2.0), day_start_s=8 * HOUR)

        assert leg_times(p, [1, 2]) == [3000.0, 600.0, 7200.0]
        assert arrival_offsets(p, [1, 2]) == [3000.0, 3600.0]
        assert route_duration(p, [1, 2]) == 3600.0 + 7200.0

    def test_service_and_break_shift_the_hour_of_the_next_leg(self):
        # 1@100: 08:01:40'ta varış; 30 dk teslim + 30 dk mola => 2'ye bacak 09:01:40'ta başlar.
        p = on_line([100, 200], service_s=1800, traffic=rush(9, 2.0), day_start_s=8 * HOUR,
                    break_at_s=100, break_s=1800)

        legs = leg_times(p, [1, 2])

        assert legs[0] == 100.0
        assert legs[1] == 200.0          # 100 m, iki katı
        assert arrival_offsets(p, [1, 2])[1] == 100 + 1800 + 1800 + 200

    def test_legs_arrivals_and_duration_agree(self):
        p = on_line([500, 1500, 2500, 4000], service_s=300, day_start_s=8.7 * HOUR,
                    traffic=tuple(1.0 + 0.1 * (h % 5) for h in range(24)), break_at_s=2000, break_s=900)
        order = [3, 1, 4, 2]

        legs = leg_times(p, order)
        w = walk(p, order)

        assert sum(legs) + 4 * 300 + w.break_s == pytest.approx(w.clock_s)
        assert route_duration(p, order) == pytest.approx(w.clock_s)

    @pytest.mark.parametrize("algorithm", list(Algorithm))
    def test_flat_traffic_changes_nothing(self, algorithm):
        base = on_line([300, 900, 1200, 2500, 4000], service_s=120)
        flat = replace(base, traffic=FLAT, day_start_s=9 * HOUR)

        a = solve(base, algorithm, seed=7, anneal=FAST)
        b = solve(flat, algorithm, seed=7, anneal=FAST)

        assert [r.stops for r in a.result.routes] == [r.stops for r in b.result.routes]
        route = a.result.routes[0]
        assert route_objective(flat, route.vehicle, route.stops) == pytest.approx(
            route_objective(base, route.vehicle, route.stops))


class TestSearch:

    def test_exact_search_finds_the_cheapest_order_under_traffic(self):
        # Yoğun saat ortadaki bacakları pahalılaştırır: en iyi sıra serbest akıştakinden farklı olabilir.
        p = on_line([700, 1800, 2600, 3900, 5200], service_s=400, day_start_s=8.5 * HOUR,
                    traffic=tuple(2.5 if h in (9, 10) else 1.0 for h in range(24)))
        v = p.vehicles[0]

        best = min(itertools.permutations(range(1, 6)), key=lambda o: route_objective(p, v, o))
        found = exhaustive_tour(p, v, range(1, 6))

        assert found.objective == pytest.approx(route_objective(p, v, best))

    @pytest.mark.parametrize("seed", range(8))
    def test_exact_search_stays_exact_when_the_break_moves_legs_out_of_rush_hour(self, seed):
        # 08:30 çıkış; 09:00-10:00 üç kat yavaş, sabah erken saatler boş (0,5). Mola bir bacağı
        # yoğun saatten çıkarabilir: önek saati molayı saymasa kesme en iyi sırayı atabilirdi.
        import random
        rnd = random.Random(seed)
        xs = sorted(rnd.uniform(200, 3000) for _ in range(5))
        factors = tuple(3.0 if h == 9 else 0.5 if h < 9 else 1.0 for h in range(24))
        p = on_line(xs, service_s=300, day_start_s=8.5 * HOUR, traffic=factors,
                    break_at_s=rnd.uniform(600, 2400), break_s=1800)
        v = p.vehicles[0]

        best = min(itertools.permutations(range(1, 6)), key=lambda o: route_objective(p, v, o))
        found = exhaustive_tour(p, v, range(1, 6))

        assert found.objective == pytest.approx(route_objective(p, v, best))

    @pytest.mark.parametrize("algorithm", list(Algorithm))
    def test_workday_limit_is_checked_with_traffic(self, algorithm):
        # İki durak (1000 m, 1050 m), 500 s teslim. Tek araçla serbest akışta 2100 + 1000 = 3100 s
        # sınıra (5000 s) sığar; her yer iki kat yavaşsa 4200 + 1000 = 5200 s sığmaz: ikinci araç gerekir.
        free = on_line([1000, 1050], service_s=500, max_duration_s=5000)
        free = replace(free, vehicles=(*free.vehicles, replace(free.vehicles[0], id=2)))
        jammed = replace(free, traffic=tuple(2.0 for _ in range(24)), day_start_s=9 * HOUR)

        assert route_duration(free, [1, 2]) == 3100.0
        assert route_duration(jammed, [1, 2]) == 5200.0
        out = solve(jammed, algorithm, seed=1, anneal=FAST)

        assert violations(jammed, out.result, [1, 2]) == []
        assert all(route_duration(jammed, r.stops) <= 5000 for r in out.result.routes)


client = TestClient(app)


class TestApi:

    def test_returns_timed_and_free_flow_legs(self):
        # Matris: 100 m = 10 s. 08:00 çıkış, 08:00-09:00 arası iki kat.
        cevap = client.post("/internal/optimize", json=istek(
            trafficFactors=list(rush(8, 2.0)), departureSecondOfDay=8 * HOUR))

        assert cevap.status_code == 200
        ilk = cevap.json()["result"]["routes"][0]["stops"][0]
        assert ilk["durationFromPrevS"] == pytest.approx(2 * ilk["freeFlowFromPrevS"])

    def test_without_traffic_both_durations_match(self):
        cevap = client.post("/internal/optimize", json=istek())

        for durak in cevap.json()["result"]["routes"][0]["stops"]:
            assert durak["durationFromPrevS"] == durak["freeFlowFromPrevS"]

    @pytest.mark.parametrize("degisen", [
        {"trafficFactors": [1.0] * 23, "departureSecondOfDay": 0},
        {"trafficFactors": [1.0] * 23 + [9.0], "departureSecondOfDay": 0},
        {"trafficFactors": [1.0] * 23 + [0.1], "departureSecondOfDay": 0},
        {"trafficFactors": [1.0] * 24},
        {"trafficFactors": [1.0] * 24, "departureSecondOfDay": 86_400},
    ])
    def test_rejects_malformed_traffic(self, degisen):
        assert client.post("/internal/optimize", json=istek(**degisen)).status_code == 422
