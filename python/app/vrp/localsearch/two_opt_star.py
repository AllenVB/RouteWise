"""
2-opt* — iki rotanın kuyruklarını değiştir.

    a: depo … a[i-1] | a[i] … depo        a': depo … a[i-1] b[j] … depo
    b: depo … b[j-1] | b[j] … depo   →    b': depo … b[j-1] a[i] … depo

Rotalar birbirini kestiğinde kesişimi açar; relocate ve exchange'in tek durakla
yapamadığı büyük yük aktarımını tek hamlede yapar. Kuyruklar yön değiştirmez:
asimetrik matriste (tek yönlü sokaklar) sürüş yönü korunur.

Tam tarama granülerdir: yalnızca yeni oluşan bağlantı (a[i-1] → b[j]) yakın
komşular arasındaysa denenir.
"""

from __future__ import annotations

import random
from collections.abc import Iterator

from ..model import DEPOT
from .state import Changes, RouteSet


def cross(rs: RouteSet, k: int, i: int, m: int, j: int) -> Changes | None:
    a, b = rs.routes[k], rs.routes[m]
    na, nb = a[:i] + b[j:], b[:j] + a[i:]
    if (na, nb) == (a, b) or (na, nb) == (b, a):
        return None        # değişiklik yok ya da düpedüz araç takası (o ayrı operatör)
    return {k: na, m: nb}


def neighbors(rs: RouteSet) -> Iterator[Changes]:
    routes = rs.routes
    near = rs.p.near
    for k, a in enumerate(routes):
        for m, b in enumerate(routes):
            if m == k or not (a or b):
                continue
            for i in range(len(a) + 1):
                prev = a[i - 1] if i > 0 else DEPOT
                close = near[prev] if prev != DEPOT else None
                for j in range(len(b) + 1):
                    if close is not None and j < len(b) and b[j] not in close:
                        continue
                    ch = cross(rs, k, i, m, j)
                    if ch is not None:
                        yield ch


def random_neighbor(rs: RouteSet, rng: random.Random) -> Changes | None:
    n = len(rs.routes)
    if n < 2:
        return None
    k, m = rng.sample(range(n), 2)
    a, b = rs.routes[k], rs.routes[m]
    if not (a or b):
        return None
    return cross(rs, k, rng.randint(0, len(a)), m, rng.randint(0, len(b)))
