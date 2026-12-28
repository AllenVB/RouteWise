"""
RouteWise — projenin kendi algoritması (mimari §8).

    Clarke-Wright, en yakın komşu, geliş sırası  →  her biri yerel arama  →  en iyisi
    →  simulated annealing (tohumlanmış)  →  yerel arama (cilalama)

Karşılaştırılan yöntemlerin çözümleri başlangıç olarak kullanıldığından ve
sonraki adımlar yalnızca iyileştirdiğinden RouteWise hiçbirinden pahalı çıkmaz.

Hamleler: 2-opt, relocate, exchange, Or-opt, 2-opt* (kuyruk takası), araç takası
(karışık filoda rotayı ekonomik araca geçirme); SA ayrıca boz ve yeniden kur
kullanır. Karışık filolu 80 duraklı örneklerde son üçü maliyeti ortalama ~%1,4
düşürdü (aynı iterasyon bütçesi).

Sıcak başlangıç (önceki uygulanan koşu verilirse) bilerek **az** iyileştirir:
önceki duraklar kendi araçlarında ve sıralarında kalır, yeni duraklar en ucuz
olurlu konuma eklenir ve yerel arama yalnızca yeni durak alan rotalarda, rota
içinde çalışır. SA çalışmaz. Kuryenin elindeki rotanın kararlılığı, birkaç
yüz metrelik kazançtan değerlidir; tam yeniden optimizasyon isteyen sıcak
başlangıç göndermez. (İlk sürüm SA'yı düşük sıcaklıkla çalıştırıyordu: tek kargo
eklenince önceki rotanın yalnızca ~%45'i korunuyordu.)

Her aşama aynı `RouteSet` üzerinde çalışır; olurluluk tek yerde (`delta`)
denetlendiği için hiçbir aşama olursuz çözüme geçemez.
"""

from __future__ import annotations

import random
from collections.abc import Iterator, Sequence
from dataclasses import dataclass

from .construction.insertion import insert_cheapest, insertion_fleet
from .construction.naive import naive_fleet
from .construction.nearest_neighbor import nearest_neighbor_fleet
from .construction.savings import savings
from .localsearch import or_opt, relocate, two_opt
from .localsearch.search import OPERATORS, Neighborhood, local_search
from .localsearch.state import Changes, RouteSet
from .metaheuristic import ruin_recreate
from .metaheuristic.simulated_annealing import RANDOM_OPERATORS, AnnealParams, RandomMove, anneal
from .model import InfeasibleError, Problem
from .objective import COST_PRIORITY, route_duration


@dataclass(frozen=True)
class Variant:
    """
    RouteWise'ın parçaları — ablasyon deneyi her birini ayrı kapatıp katkısını ölçer.
    Varsayılan değerler tam RouteWise'dır; günlük planlama hep onu kullanır.
    """

    multi_start: bool = True             # False: yalnızca Clarke-Wright'tan başla
    anneal: bool = True                  # False: yalnızca yerel arama
    ruin_recreate: bool = True           # SA'nın büyük komşuluk hamlesi
    two_opt_star: bool = True            # araçlar arası kuyruk takası (yerel arama + SA)
    vehicle_swap: bool = True            # rotayı başka araca geçirme (yerel arama + SA)
    polish: bool = True                  # SA sonrası son yerel arama

    def local_operators(self) -> tuple[Neighborhood, ...]:
        return tuple(op for op in OPERATORS if self._keeps(op))

    def anneal_operators(self) -> tuple[RandomMove, ...]:
        return tuple(op for op in RANDOM_OPERATORS
                     if self._keeps(op) and (self.ruin_recreate or op is not ruin_recreate.random_neighbor))

    def _keeps(self, op: object) -> bool:
        module = getattr(op, "__module__", "")
        if not self.two_opt_star and module.endswith(".two_opt_star"):
            return False
        return self.vehicle_swap or not module.endswith(".vehicle_swap")


FULL = Variant()


def routewise(
    problem: Problem,
    stops: Sequence[int],
    seed: int,
    params: AnnealParams = AnnealParams(),
    warm_start: Sequence[Sequence[int]] | None = None,
    variant: Variant = FULL,
) -> RouteSet:
    if warm_start is not None:
        rs, touched = _from_warm_start(problem, stops, warm_start)
        local_search(rs, _within(touched))
        return rs

    if problem.goal == "BALANCED":
        problem = problem.with_goal("BALANCED", _balance_refs(problem, stops))
    ls_ops = variant.local_operators()
    rs = _best_start(problem, stops, variant.multi_start, ls_ops)
    if variant.anneal:
        anneal(rs, random.Random(seed), params, operators=variant.anneal_operators())
    if variant.polish:
        local_search(rs, ls_ops)
    return rs


def _balance_refs(problem: Problem, stops: Sequence[int]) -> tuple[float, float]:
    """
    Dengeli hedefin ölçeği: rakip yöntemlerin en düşük maliyeti ve en kısa süresi.
    Böylece amaç "rakiplerin en iyisine göre yüzde" cinsindendir. Fiyat önceliklidir:
    süre referansı COST_PRIORITY ile büyütülür, %1 maliyet %2 süreye denk gelir; %2
    daha uzun süre, %1'den fazla maliyet kazandırıyorsa kabul edilir.
    """
    as_compared = problem.with_goal("COST")
    costs: list[float] = []
    times: list[float] = []
    for routes in _compared_starts(as_compared, stops):
        rs = RouteSet(as_compared, routes)
        costs.append(rs.total)
        times.append(sum(route_duration(as_compared, r) for r in routes))
    cost_ref, time_ref = min(costs, default=1.0), min(times, default=1.0)
    return max(cost_ref, 1e-9), max(time_ref * COST_PRIORITY, 1e-9)


def _compared_starts(as_compared: Problem, stops: Sequence[int]) -> Iterator[list[list[int]]]:
    """Karşılaştırılan kurucuların olurlu çözümleri (maliyet hedefiyle, karşılaştırma koşularıyla aynı)."""
    empty = RouteSet(as_compared, [[] for _ in as_compared.vehicles])
    for build in (savings, nearest_neighbor_fleet, naive_fleet):
        try:
            routes = build(as_compared, stops)
        except InfeasibleError:
            continue
        if any(r and empty.delta({k: r}) is None for k, r in enumerate(routes)):
            continue
        yield routes


def _best_start(problem: Problem, stops: Sequence[int], multi_start: bool = True,
                operators: tuple[Neighborhood, ...] = OPERATORS) -> RouteSet:
    """
    Çok başlangıçlı kurulum: karşılaştırılan her kurucu çözüm (Clarke-Wright, en
    yakın komşu, geliş sırası) yerel aramayla iyileştirilir, en düşük amaçlı olan
    seçilir. Yerel arama ve SA yalnızca iyileştirdiği / en iyiyi tuttuğu için
    RouteWise'ın sonucu bu yöntemlerin hiçbirinden kötü olamaz.

    Olursuz kurulan başlangıç (ör. sıkı çalışma gününde geliş sırası) atlanır;
    Clarke-Wright her zaman olurludur ve ilk adaydır.
    """
    # Kurucular karşılaştırma koşularıyla birebir aynı olsun: onlar hep maliyet hedefiyle kurulur.
    best: RouteSet | None = None
    for routes in _compared_starts(problem.with_goal("COST"), stops):
        rs = RouteSet(problem, routes)
        local_search(rs, operators)
        if best is None or rs.total < best.total - 1e-9:
            best = rs
        if not multi_start:
            break                 # ablasyon: yalnızca ilk aday (Clarke-Wright)
    if best is None:
        # Karşılaştırılan kurucuların hiçbiri olurlu değil (ör. sıkı sert aralık): sıralı
        # en ucuz ekleme dener; o da kuramazsa girdi bu filoyla çözülemez.
        rs = RouteSet(problem, insertion_fleet(problem, stops))
        local_search(rs, operators)
        best = rs
    return best


def _within(touched: set[int]) -> tuple[Neighborhood, ...]:
    """Yalnızca dokunulan rotaların içinde kalan hamleler."""

    def restrict(op: Neighborhood) -> Neighborhood:
        def neighbors(rs: RouteSet) -> Iterator[Changes]:
            return (c for c in op(rs) if len(c) == 1 and next(iter(c)) in touched)
        return neighbors

    return tuple(restrict(op) for op in (two_opt.neighbors, relocate.neighbors, or_opt.neighbors))


def _from_warm_start(problem: Problem, stops: Sequence[int],
                     previous: Sequence[Sequence[int]]) -> tuple[RouteSet, set[int]]:
    """
    Önceki rotalardan devam: artık planlanmayan duraklar düşer, yeniler eklenir.

    Önceki çözüm bugün olursuz olabilir (ör. bir kargonun ağırlığı arttı): olursuz
    kalan rota boşaltılır ve durakları en ucuz konuma yeniden eklenir.

    Döner: çözüm ve değişen rotaların araç indeksleri.
    """
    wanted = set(stops)
    seen: set[int] = set()
    kept: list[list[int]] = []
    for r in previous:
        route: list[int] = []
        for i in r:
            # Bozuk girdide aynı durak iki rotada olabilir: ilk görülen kalır.
            if i in wanted and i not in seen:
                seen.add(i)
                route.append(i)
        kept.append(route)

    empty = RouteSet(problem, [[] for _ in problem.vehicles])
    routes: list[list[int]] = []
    displaced: list[int] = []
    touched: set[int] = set()
    for k, r in enumerate(kept):
        if r and empty.delta({k: r}) is None:
            displaced.extend(r)
            routes.append([])
            touched.add(k)
        else:
            routes.append(r)

    rs = RouteSet(problem, routes)
    for i in [*displaced, *(i for i in stops if i not in seen)]:
        before = [list(r) for r in rs.routes]
        insert_cheapest(rs, i)
        touched |= {k for k, r in enumerate(rs.routes) if r != before[k]}
    return rs, touched
