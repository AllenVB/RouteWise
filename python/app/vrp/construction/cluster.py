"""
Önce kümele, sonra rotala (cluster-first, route-second; Fisher ve Jaikumar, 1981 fikri).

Problem iki küçük probleme bölünür:
  1. **Kümeleme** — duraklar araç sayısı kadar kümeye ayrılır. Kapasiteli k-medoid:
     her kümenin merkezi gerçek bir duraktır (medoid), durak kendisine en yakın ve
     yükü hâlâ sığan merkeze atanır. Atama sırası "pişmanlığa" göredir: en yakın ile
     ikinci en yakın merkezi arasındaki fark büyük olan durak önce yerleşir, çünkü
     sonra kalırsa uzak bir kümeye düşer. Merkezler küme içi uzaklık toplamını en
     küçükleyen durağa taşınır; atama değişmeyene kadar (en fazla 10 tur).
  2. **Rotalama** — her küme ayrı bir tur problemidir: en yakın komşuyla kurulur,
     rota içi yerel aramayla (2-opt, relocate, Or-opt) düzeltilir.

Neden ayrı bir yöntem: kümeleme rotalardan bağımsız yapıldığı için çok büyük
örneklerde hızlıdır ve kuryelere "bölge" verir; bedeli, küme sınırındaki durakların
yanlış kümede kalabilmesidir (araçlar arası hamle yoktur). Karşılaştırmada
RouteWise'ın araçlar arası hamlelerinin ne kazandırdığını gösterir.

Uzaklık ölçüsü matristen gelir (iki yönün ortalaması): koordinat gerekmez, gerçek
yol ağında da çalışır. Çalışma gününe ya da sert aralığa sığmayan rotanın sondaki
durakları sökülüp en ucuz olurlu konuma eklenir.
"""

from __future__ import annotations

import math
from collections.abc import Sequence

from ..localsearch import or_opt, relocate, two_opt
from ..localsearch.search import local_search
from ..localsearch.state import RouteSet
from ..model import DEPOT, Problem
from .insertion import insert_cheapest
from .nearest_neighbor import nearest_neighbor
from .savings import assign

MAX_ROUNDS = 10


def _sym(problem: Problem) -> list[list[float]]:
    d = problem.dist_rows
    n = problem.size + 1
    return [[(d[i][j] + d[j][i]) / 2.0 for j in range(n)] for i in range(n)]


def cluster_count(problem: Problem, stops: Sequence[int]) -> int:
    """Gereken en az araç: yük / en büyük kapasite (yukarı yuvarlanır), filo ile sınırlı."""
    cap = max(v.capacity_kg for v in problem.vehicles)
    load = sum(problem.demand[i] for i in stops)
    k = max(1, math.ceil(load / cap - 1e-9))
    if problem.max_stops_per_route is not None:
        k = max(k, math.ceil(len(stops) / problem.max_stops_per_route))
    return min(k, len(problem.vehicles), max(1, len(stops)))


def _assign(problem: Problem, d: list[list[float]], stops: Sequence[int], centers: list[int],
            cap: float) -> list[list[int]]:
    demand = problem.demand
    load = [0.0] * len(centers)
    groups: list[list[int]] = [[] for _ in centers]

    def regret(s: int) -> float:
        ranked = sorted(d[s][c] for c in centers)
        return ranked[1] - ranked[0] if len(ranked) > 1 else 0.0

    for s in sorted(stops, key=lambda x: (-regret(x), x)):
        order = sorted(range(len(centers)), key=lambda c: (d[s][centers[c]], c))
        slot = next((c for c in order if load[c] + demand[s] <= cap + 1e-6), order[0])
        groups[slot].append(s)
        load[slot] += demand[s]
    return groups


def k_medoids(problem: Problem, stops: Sequence[int], k: int) -> list[list[int]]:
    """Kapasiteli k-medoid kümeleri (belirlenimci)."""
    d = _sym(problem)
    stops = list(stops)
    cap = max(v.capacity_kg for v in problem.vehicles)
    # Başlangıç merkezleri: depodan en uzak durak, sonra seçilenlere en uzak olan (farthest-first).
    centers = [max(stops, key=lambda s: (d[DEPOT][s], -s))]
    while len(centers) < k:
        centers.append(max((s for s in stops if s not in centers),
                           key=lambda s: (min(d[s][c] for c in centers), -s)))
    groups = _assign(problem, d, stops, centers, cap)
    for _ in range(MAX_ROUNDS):
        moved = [min(g, key=lambda m, g=g: (sum(d[m][x] for x in g), m)) if g else c
                 for g, c in zip(groups, centers, strict=True)]
        if moved == centers:
            break
        centers = moved
        regrouped = _assign(problem, d, stops, centers, cap)
        if regrouped == groups:
            break
        groups = regrouped
    return [g for g in groups if g]


def _intra(op):
    def neighbors(rs: RouteSet):
        return (c for c in op(rs) if len(c) == 1)
    return neighbors


INTRA_ROUTE = (_intra(two_opt.neighbors), _intra(relocate.neighbors), _intra(or_opt.neighbors))


def cluster_first(problem: Problem, stops: Sequence[int]) -> list[list[int]]:
    stops = list(stops)
    if not stops:
        return [[] for _ in problem.vehicles]
    groups = k_medoids(problem, stops, cluster_count(problem, stops))
    tours = [nearest_neighbor(problem, g, problem.vehicles[0]).stops for g in groups]
    aligned = assign(problem, tours)              # en ağır küme en büyük araca
    rs = RouteSet(problem, aligned)
    leftovers: list[int] = []
    empty = RouteSet(problem, [[] for _ in problem.vehicles])
    for k, route in enumerate(rs.routes):
        # Süreye ya da sert aralığa sığmayan rotanın sonundan durak sök.
        trimmed = list(route)
        while trimmed and empty.delta({k: trimmed}) is None:
            leftovers.append(trimmed.pop())
        if trimmed != route:
            rs.apply({k: trimmed})
    local_search(rs, INTRA_ROUTE)
    for s in sorted(leftovers, key=lambda x: (-problem.demand[x], x)):
        insert_cheapest(rs, s)
    local_search(rs, INTRA_ROUTE)
    return rs.routes
