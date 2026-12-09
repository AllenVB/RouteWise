"""
Araç takası — iki aracın rotalarını olduğu gibi değiştir (biri boş olabilir).

Filo karışıktır: araçların yakıt tüketimi ve günlük sabit gideri farklıdır. Bir
rotayı daha ekonomik araca geçirmek, durak durak taşımayla yerel aramada
yapılamaz: ara adımda iki araç birden kullanılır ve fazladan sabit gider
yazar, hamle kötüleşme görünür. Takas bunu tek adımda yapar. Kapasite ve
çalışma günü `RouteSet.delta` içinde denetlenir.
"""

from __future__ import annotations

import random
from collections.abc import Iterator

from .state import Changes, RouteSet


def neighbors(rs: RouteSet) -> Iterator[Changes]:
    routes = rs.routes
    for k in range(len(routes)):
        for m in range(k + 1, len(routes)):
            if routes[k] or routes[m]:
                yield {k: list(routes[m]), m: list(routes[k])}


def random_neighbor(rs: RouteSet, rng: random.Random) -> Changes | None:
    n = len(rs.routes)
    if n < 2:
        return None
    k, m = rng.sample(range(n), 2)
    if not rs.routes[k] and not rs.routes[m]:
        return None
    return {k: list(rs.routes[m]), m: list(rs.routes[k])}
