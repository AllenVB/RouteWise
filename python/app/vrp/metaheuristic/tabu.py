"""
Tabu arama (Glover, 1986) — RouteWise'a rakip ikinci bir metaheuristik.

Tavlamanın (SA) aksine rastgele kabul yoktur: her adımda aday komşuların **en iyisine**
geçilir, kötüleştirse bile. Yerel optimumdan böyle çıkılır. Geri dönüp aynı yerel
optimuma düşmemek için yakın geçmiş yasaklanır (tabu listesi).

Tabu niteliği kenar tabanlıdır: bir hamlenin rotalardan **çıkardığı** kenarlar
(ardışık iki nokta, depo dahil) `tenure` adım boyunca geri eklenemez. Kenar, hamle
türünden bağımsız ortak dildir: 2-opt, relocate, exchange, Or-opt, 2-opt* ve araç
takası hep bazı kenarları çıkarıp bazılarını ekler.

Aspirasyon: tabu bir hamle şimdiye kadarki en iyi çözümden daha iyi bir çözüme
götürüyorsa yasak delinir.

Aday listesi: tam komşuluk her adımda binlerce hamledir; her adımda operatörlerden
`candidates` rastgele komşu örneklenir (aday listesi stratejisi, Glover). Tabu
süresi her adımda [tenure_min, tenure_max] aralığından çekilir; sabit süre
döngülere açıktır.

Olurluluk yine `RouteSet.delta` ile denetlenir. Belirlenimcidir: tek tohum,
iterasyon bütçesi.
"""

from __future__ import annotations

import random
from dataclasses import dataclass

from ..localsearch import exchange, or_opt, relocate, two_opt, two_opt_star, vehicle_swap
from ..localsearch.state import Changes, RouteSet
from ..model import DEPOT

MOVES = (
    two_opt.random_neighbor,
    relocate.random_neighbor,
    exchange.random_neighbor,
    or_opt.random_neighbor,
    two_opt_star.random_neighbor,
    vehicle_swap.random_neighbor,
)

Edge = tuple[int, int, int]          # (araç, önceki, sonraki): araç takasında kenar araca bağlı


@dataclass(frozen=True)
class TabuParams:
    iterations: int = 1_200
    candidates: int = 120
    tenure_min: int = 10
    tenure_max: int = 25


DEFAULT_PARAMS = TabuParams()


@dataclass
class TabuStats:
    moves: int = 0
    aspirations: int = 0
    improvements: int = 0


def _edges(k: int, route: list[int]) -> set[Edge]:
    if not route:
        return set()
    path = [DEPOT, *route, DEPOT]
    return {(k, a, b) for a, b in zip(path, path[1:], strict=False)}


def tabu_search(rs: RouteSet, rng: random.Random, params: TabuParams = DEFAULT_PARAMS) -> TabuStats:
    """`rs`'i yerinde bulunan en iyi çözüme getirir."""
    stats = TabuStats()
    if sum(len(r) for r in rs.routes) < 2:
        return stats
    tabu: dict[Edge, int] = {}       # kenar -> yasağın bittiği adım
    best = [list(r) for r in rs.routes]
    best_total = rs.total

    for it in range(params.iterations):
        pick: tuple[float, Changes, set[Edge], bool] | None = None
        for _ in range(params.candidates):
            changes = rng.choice(MOVES)(rs, rng)
            if not changes:
                continue
            d = rs.delta(changes)
            if d is None:
                continue
            old = set().union(*(_edges(k, rs.routes[k]) for k in changes))
            new = set().union(*(_edges(k, r) for k, r in changes.items()))
            added = new - old
            is_tabu = any(tabu.get(e, -1) > it for e in added)
            aspiration = is_tabu and rs.total + d < best_total - 1e-9
            if is_tabu and not aspiration:
                continue
            if pick is None or d < pick[0]:
                pick = (d, changes, old - new, aspiration)
        if pick is None:
            continue
        _, changes, removed, aspiration = pick
        rs.apply(changes)
        stats.moves += 1
        stats.aspirations += aspiration
        until = it + rng.randint(params.tenure_min, params.tenure_max)
        for e in removed:
            tabu[e] = until
        if rs.total < best_total - 1e-9:
            best_total = rs.total
            best = [list(r) for r in rs.routes]
            stats.improvements += 1

    rs.apply(dict(enumerate(best)))
    return stats
