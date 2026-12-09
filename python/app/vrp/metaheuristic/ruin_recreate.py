"""
Boz ve yeniden kur (ruin & recreate) — SA'nın büyük komşuluk hamlesi.

Rastgele bir durak ve ona yakın birkaç durak rotalarından sökülür, sonra her
biri rastgele sırayla en ucuz olurlu konuma yeniden eklenir. Tek durak
hamlelerinin (relocate, exchange) kaç adımda yapabileceği bir bölge yeniden
düzenlemesini tek hamlede yapar; yakın durakların birlikte sökülmesi, onların
başka bir araca toplu geçmesine izin verir.

Ekleme konumları granülerdir: durak yalnızca önceki ya da sonraki komşusu kendi
yakın komşularından biri olan konumlara denenir; uygun konum yoksa tüm
konumlara bakılır. Hiçbir olurlu konum bulunamazsa hamle yapılmaz (None).
"""

from __future__ import annotations

import random

from ..localsearch.state import Changes, RouteSet
from ..model import DEPOT

MIN_REMOVED = 3
MAX_REMOVED = 8


def random_neighbor(rs: RouteSet, rng: random.Random) -> Changes | None:
    where = {s: k for k, r in enumerate(rs.routes) for s in r}
    if len(where) < 2:
        return None
    seed = rng.choice(sorted(where))
    near = rs.p.near
    cluster = [s for s in near[seed] if s != DEPOT and s in where and s != seed]
    rng.shuffle(cluster)
    q = rng.randint(MIN_REMOVED, MAX_REMOVED) - 1
    removed = [seed, *cluster[:q]]

    gone = set(removed)
    work: dict[int, list[int]] = {}
    for s in removed:
        k = where[s]
        if k not in work:
            work[k] = [x for x in rs.routes[k] if x not in gone]

    rng.shuffle(removed)
    # Değişen rotaların şimdiki farkı; aday değerlendirmede yalnızca eklenen rota hesaplanır.
    shift = {k: _delta_one(rs, k, r) for k, r in work.items()}
    for s in removed:
        best = _cheapest(rs, work, shift, s, near[s])
        if best is None:
            best = _cheapest(rs, work, shift, s, None)
        if best is None:
            return None
        m, route, d = best
        work[m] = route
        shift[m] = d
    return work


def _delta_one(rs: RouteSet, k: int, route: list[int]) -> float:
    d = rs.delta({k: route})
    # Durak çıkarmak olursuzluk yaratmaz sayılır; asimetrik matriste yine de olursa
    # son kontrol (SA'daki tam delta) hamleyi reddeder.
    return 0.0 if d is None else d


def _cheapest(rs: RouteSet, work: dict[int, list[int]], shift: dict[int, float], s: int,
              close: frozenset[int] | None) -> tuple[int, list[int], float] | None:
    best: tuple[float, int, list[int], float] | None = None
    for m in range(len(rs.routes)):
        base = work.get(m, rs.routes[m])
        before = shift.get(m, 0.0)
        for j in range(len(base) + 1):
            if close is not None:
                prev = base[j - 1] if j > 0 else DEPOT
                nxt = base[j] if j < len(base) else DEPOT
                if prev not in close and nxt not in close:
                    continue
            cand = base[:j] + [s] + base[j:]
            d = rs.delta({m: cand})
            if d is not None and (best is None or d - before < best[0]):
                best = (d - before, m, cand, d)
    return None if best is None else (best[1], best[2], best[3])
