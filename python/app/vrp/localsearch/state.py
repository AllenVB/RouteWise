"""
Yerel arama ve SA'nın üzerinde çalıştığı değiştirilebilir çözüm durumu.

Rotalar problemdeki araç sırasıyla hizalıdır: `routes[k]` = `problem.vehicles[k]`
aracının durakları (boş olabilir). Her hamle "değişen rotalar" sözlüğüdür:
{araç indeksi: yeni durak listesi}. Hamle değerlendirmesi yalnızca değişen
rotaları yeniden hesaplar.

**Olurluluk tek yerde denetlenir: `delta()`.** Kapasiteyi ya da çalışma
gününü aşan veya yolu olmayan bacak içeren hamle `None` döner ve hiçbir koşulda
uygulanmaz. Operatörler yalnızca aday üretir; kontrolü unutabilecek bir
operatör yoktur.

Amaç `objective.combine` ile kurulur: süre hedefinde en uzun rota (son dönen araç)
ve adil iş yükü cezası (en uzun - en kısa vardiya) toplanabilir olmadığından rota
süreleri de tutulur ve `delta()` bunları yeni sürelerle yeniden kurar.
"""

from __future__ import annotations

import math

from ..model import Problem, Route, Solution
from ..objective import SPREAD, combine, fairness_goal, fairness_money, makespan_goal, route_duration, route_terms

Changes = dict[int, list[int]]

_EPS_KG = 1e-6
_EPS_S = 1e-6
_EPS_TRY = 1e-6


class RouteSet:
    def __init__(self, problem: Problem, routes: list[list[int]]):
        if len(routes) != len(problem.vehicles):
            raise ValueError("her araç için bir rota (boş olabilir) gerekir")
        self.p = problem
        self.routes = [list(r) for r in routes]
        self.load = [self._load(r) for r in self.routes]
        terms = [route_terms(problem, v, r) for v, r in zip(problem.vehicles, self.routes, strict=True)]
        self.cost = [t[0] for t in terms]
        self.money = [t[1] for t in terms]   # TL, cezasız: fiyat bütçesi bununla denetlenir
        self.dur = [route_duration(problem, r) for r in self.routes]
        self._makespan = makespan_goal(problem)
        self._fair = fairness_goal(problem)

    @classmethod
    def from_solution(cls, problem: Problem, solution: Solution) -> RouteSet:
        by_vehicle = {r.vehicle.id: r.stops for r in solution.routes}
        return cls(problem, [by_vehicle.get(v.id, []) for v in problem.vehicles])

    def _load(self, stops: list[int]) -> float:
        demand = self.p.demand
        return sum(demand[i] for i in stops)

    @property
    def total(self) -> float:
        return combine(self.p, self.cost, self.dur)

    @property
    def money_total(self) -> float:
        return sum(self.money)

    @property
    def price_total(self) -> float:
        """Fiyat bütçesinin ölçtüğü değer: para + adil iş yükü cezası (TL)."""
        return self.money_total + fairness_money(self.p, self.dur)

    def delta(self, changes: Changes) -> float | None:
        """Amaçtaki değişim; olursuz hamle için None."""
        d = 0.0
        new_dur: dict[int, float] = {}
        new_cost: dict[int, float] = {}
        money_d = 0.0
        cap = self.p.max_stops_per_route
        for k, stops in changes.items():
            vehicle = self.p.vehicles[k]
            if self._load(stops) > vehicle.capacity_kg + _EPS_KG:
                return None
            if cap is not None and len(stops) > cap:
                return None      # kuryeye düşen durak sayısı sınırı aşıyor
            c, money = route_terms(self.p, vehicle, stops)
            if not math.isfinite(c):
                return None      # yolu olmayan bacak
            duration = route_duration(self.p, stops)
            limit = self.p.max_duration_s
            if limit is not None and duration > limit + _EPS_S:
                return None      # çalışma gününe sığmıyor
            d += c - self.cost[k]
            money_d += money - self.money[k]
            new_dur[k] = duration
            new_cost[k] = c
        budget = self.p.money_cap
        if budget is not None:
            price_d = money_d
            if self._fair:
                durs = [new_dur.get(k, x) for k, x in enumerate(self.dur)]
                price_d += fairness_money(self.p, durs) - fairness_money(self.p, self.dur)
            if price_d > _EPS_TRY and self.price_total + price_d > budget + _EPS_TRY:
                return None      # fiyat bütçesini aşıyor (bütçe üstündeyse fiyat artamaz)
        if self._fair:
            costs = [new_cost.get(k, x) for k, x in enumerate(self.cost)]
            durs = [new_dur.get(k, x) for k, x in enumerate(self.dur)]
            return combine(self.p, costs, durs) - self.total
        if not self._makespan:
            return d
        old_max = max(self.dur, default=0.0)
        new_max = max((new_dur.get(k, x) for k, x in enumerate(self.dur)), default=0.0)
        return new_max - old_max + SPREAD * d

    def apply(self, changes: Changes) -> None:
        for k, stops in changes.items():
            self.routes[k] = list(stops)
            self.load[k] = self._load(stops)
            self.cost[k], self.money[k] = route_terms(self.p, self.p.vehicles[k], stops)
            self.dur[k] = route_duration(self.p, stops)

    def to_solution(self, algorithm: str, computation_time_ms: float = 0.0) -> Solution:
        return Solution(
            algorithm=algorithm,
            routes=[Route(v, list(r)) for v, r in zip(self.p.vehicles, self.routes, strict=True)],
            computation_time_ms=computation_time_ms,
        )
