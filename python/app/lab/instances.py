"""
Standart test örneklerini okur ve çözücünün `Problem`'ine çevirir.

İki aile:
  - **CVRP** (CVRPLIB, Augerat A seti): kapasite kısıtı, amaç toplam mesafe. Mesafe
    TSPLIB EUC_2D kuralıyla tamsayıya yuvarlanır (en iyi bilinen değerler bu kuralla).
    Filo, en iyi bilinen çözümün araç sayısından bir fazladır (örnek adındaki "k" + 1);
    amaç yalnızca mesafedir — literatürdeki karşılaştırma budur. Sınırsız filo
    (müşteri sayısı kadar araç) yerel aramanın rastgele hamlelerinin çoğunu boş
    araçlara harcatır; bu etki laboratuvarda ayrıca ölçülür (`FLEET_SLACK`).
  - **VRPTW** (Solomon): kapasite + **sert** zaman aralığı + depo kapanış saati. Yol
    süresi mesafeye eşittir. Literatürün amacı hiyerarşiktir (önce araç sayısı, sonra
    mesafe); burada araç başına `VEHICLE_WEIGHT` birim sabit gider olarak modellenir,
    yani bir araç azaltmak en fazla bu kadar mesafeye değer.

Koordinatlar yanıtta da döner: laboratuvar sayfası rotaları düzlemde çizer.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from functools import cache
from pathlib import Path

import numpy as np

from ..vrp.model import CostParams, Problem, Stop, Vehicle

DATA = Path(__file__).parent / "data"
CVRP = "CVRP"
VRPTW = "VRPTW"
# Solomon: araç başına sabit gider (mesafe birimi). Örneklerde bir rotanın mesafesi
# ~50-250 birimdir; 1000, "önce araç sayısı" önceliğini yaklaşık olarak kurar.
VEHICLE_WEIGHT = 1000.0
# CVRP filosu: en iyi bilinen araç sayısı + FLEET_SLACK.
FLEET_SLACK = 1
# Mesafe birimi başına "yakıt": amaç = mesafe (+ VRPTW'de araç gideri).
_PER_UNIT = CostParams(fuel_price_per_l=1.0, driver_cost_per_hour=0.0)
_FUEL_FOR_UNIT = 100_000.0       # L/100 km; maliyet = mesafe × bu / 100 000 × fiyat = mesafe


@dataclass(frozen=True)
class Instance:
    name: str
    family: str                     # CVRP | VRPTW
    customers: int
    capacity: float
    coords: tuple[tuple[float, float], ...]    # 0 depo, 1..n müşteri
    demand: tuple[float, ...]
    bks_distance: float
    bks_vehicles: int | None
    bks_optimal: bool               # en iyi bilinen kanıtlı optimum mu
    # VRPTW
    ready: tuple[float, ...] = ()
    due: tuple[float, ...] = ()
    service: tuple[float, ...] = ()
    fleet: int | None = None

    @property
    def group(self) -> str:
        """Örnek grubu: CVRP'de "A", Solomon'da C1, C2, R1, R2, RC1, RC2."""
        if self.family == CVRP:
            return self.name.split("-")[0]
        return re.match(r"[a-z]+\d", self.name).group(0).upper()  # type: ignore[union-attr]


def _euclid(coords: tuple[tuple[float, float], ...], rounded: bool) -> np.ndarray:
    xy = np.array(coords, dtype=float)
    diff = xy[:, None, :] - xy[None, :, :]
    d = np.sqrt((diff ** 2).sum(axis=2))
    return np.floor(d + 0.5) if rounded else d


def _parse_vrp(text: str) -> tuple[str, float, list[tuple[float, float]], list[float]]:
    name = re.search(r"NAME\s*:\s*(\S+)", text).group(1)  # type: ignore[union-attr]
    capacity = float(re.search(r"CAPACITY\s*:\s*(\d+)", text).group(1))  # type: ignore[union-attr]
    coord_block = text.split("NODE_COORD_SECTION")[1].split("DEMAND_SECTION")[0]
    demand_block = text.split("DEMAND_SECTION")[1].split("DEPOT_SECTION")[0]
    coords = [(float(x), float(y)) for _, x, y in (ln.split() for ln in coord_block.strip().splitlines())]
    demand = [float(q) for _, q in (ln.split() for ln in demand_block.strip().splitlines())]
    depot = int(text.split("DEPOT_SECTION")[1].split()[0])
    if depot != 1:
        raise ValueError(f"{name}: depo 1. düğüm olmalı, {depot} geldi")
    return name, capacity, coords, demand


def _parse_sol(text: str) -> tuple[float, int]:
    cost = float(re.search(r"Cost\s+([\d.]+)", text).group(1))  # type: ignore[union-attr]
    routes = len(re.findall(r"^Route", text, re.M))
    return cost, routes


def _parse_solomon(text: str) -> tuple[str, int, float, list[list[float]]]:
    lines = [ln.split() for ln in text.strip().splitlines() if ln.strip()]
    name = lines[0][0].lower()
    i = next(k for k, ln in enumerate(lines) if ln[0] == "NUMBER")
    fleet, capacity = int(lines[i + 1][0]), float(lines[i + 1][1])
    rows = [list(map(float, ln)) for ln in lines if ln[0].isdigit() and len(ln) == 7]
    return name, fleet, capacity, rows


@cache
def catalog() -> tuple[Instance, ...]:
    """Bütün örnekler, aile ve ad sırasıyla."""
    out: list[Instance] = []
    for vrp in sorted((DATA / "cvrp").glob("*.vrp"), key=lambda p: _natural(p.stem)):
        name, capacity, coords, demand = _parse_vrp(vrp.read_text())
        cost, routes = _parse_sol(vrp.with_suffix(".sol").read_text())
        out.append(Instance(name, CVRP, len(coords) - 1, capacity, tuple(coords), tuple(demand),
                            cost, routes, True))
    bks = json.loads((DATA / "solomon" / "bks.json").read_text())
    for txt in sorted((DATA / "solomon").glob("*.txt"), key=lambda p: _natural(p.stem)):
        name, fleet, capacity, rows = _parse_solomon(txt.read_text())
        b = bks[name]
        out.append(Instance(
            name, VRPTW, len(rows) - 1, capacity,
            tuple((r[1], r[2]) for r in rows), tuple(r[3] for r in rows),
            float(b["distance"]), int(b["vehicles"]), False,
            ready=tuple(r[4] for r in rows), due=tuple(r[5] for r in rows),
            service=tuple(r[6] for r in rows), fleet=fleet))
    return tuple(out)


def _natural(name: str) -> tuple:
    return tuple(int(t) if t.isdigit() else t for t in re.split(r"(\d+)", name.lower()))


def get(name: str) -> Instance:
    for inst in catalog():
        if inst.name.lower() == name.lower():
            return inst
    raise KeyError(f"bilinmeyen örnek: {name}")


def to_problem(inst: Instance, hard_windows: bool = True, fleet: int | None = None) -> Problem:
    """
    Örnekten çözücü problemi. `hard_windows=False` Solomon'u esnek aralıkla kurar
    (aralık dışı varış ceza yazar) — sert ve esnek modelin karşılaştırması için.
    `fleet`: araç sayısı; verilmezse CVRP'de en iyi bilinen + FLEET_SLACK, Solomon'da
    örneğin kendi filosu (25).
    """
    n = inst.customers
    if inst.family == CVRP:
        d = _euclid(inst.coords, rounded=True)
        stops = tuple(Stop(id=i, node_id=i, demand_kg=inst.demand[i]) for i in range(1, n + 1))
        size = fleet or (inst.bks_vehicles or n) + FLEET_SLACK
        vehicles = tuple(Vehicle(id=k + 1, capacity_kg=inst.capacity) for k in range(size))
        return Problem(depot_node_id=0, stops=stops, vehicles=vehicles, distance=d, duration=d.copy())

    d = _euclid(inst.coords, rounded=False)
    stops = tuple(
        Stop(id=i, node_id=i, demand_kg=inst.demand[i], service_time_s=inst.service[i],
             window_start_s=inst.ready[i], window_end_s=inst.due[i])
        for i in range(1, n + 1))
    vehicles = tuple(Vehicle(id=k + 1, capacity_kg=inst.capacity, fuel_l_per_100km=_FUEL_FOR_UNIT,
                             fixed_cost_per_day=VEHICLE_WEIGHT)
                     for k in range(fleet or inst.fleet or n))
    costs = _PER_UNIT if hard_windows else CostParams(
        fuel_price_per_l=1.0, driver_cost_per_hour=0.0, time_window_penalty=VEHICLE_WEIGHT * 3600.0 / 60.0)
    return Problem(depot_node_id=0, stops=stops, vehicles=vehicles, distance=d, duration=d.copy(),
                   costs=costs, max_duration_s=inst.due[0], hard_windows=hard_windows)


def distance_of(inst: Instance, routes: list[list[int]]) -> float:
    """Rotaların literatür ölçüsüyle mesafesi (örneğin kendi yuvarlama kuralıyla)."""
    d = _euclid(inst.coords, rounded=inst.family == CVRP)
    total = 0.0
    for r in routes:
        if r:
            path = [0, *r, 0]
            total += float(sum(d[a, b] for a, b in zip(path, path[1:], strict=False)))
    return total


def gap_pct(value: float, reference: float) -> float:
    return 0.0 if reference == 0 else (value - reference) / reference * 100.0
