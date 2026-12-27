"""
En ucuz ekleme — bir durağı, amacı en az artıran olurlu konuma yerleştirir.

Kurucuların ortak tamiri (bir rotaya sığmayan durak) ve sıcak başlangıcın
temelidir: yeni gelen kargo mevcut rotaları dağıtmadan en ucuz yere girer.
"""

from __future__ import annotations

from collections.abc import Sequence

from ..localsearch.state import RouteSet
from ..model import DEPOT, InfeasibleError, Problem


def insert_cheapest(rs: RouteSet, stop: int) -> None:
    best: tuple[float, int, int] | None = None
    for k, route in enumerate(rs.routes):
        for j in range(len(route) + 1):
            d = rs.delta({k: route[:j] + [stop] + route[j:]})
            if d is not None and (best is None or d < best[0]):
                best = (d, k, j)
    if best is None:
        s = rs.p.stop(stop)
        raise InfeasibleError(
            f"Kargo {s.id} ({s.demand_kg:.2f} kg) hiçbir araca sığmıyor: filonun kalan "
            "kapasitesi ya da çalışma süresi yetersiz.")
    _, k, j = best
    route = rs.routes[k]
    rs.apply({k: route[:j] + [stop] + route[j:]})


def insertion_fleet(problem: Problem, stops: Sequence[int]) -> list[list[int]]:
    """
    Sıralı en ucuz ekleme: boş filodan başlar, her durak en ucuz olurlu konuma girer;
    boş araç da adaydır, yani yeni rota ancak gerektiğinde (ya da ucuzsa) açılır.

    Sıra: sert aralıkta aralığı en erken kapanan önce (sıkışık olanlar yer bulsun);
    yoksa depodan en uzak önce (uzak noktalar rotaların iskeletini kursun).
    Kurucuların sıkı zaman aralığında olurlu çözüm kuramadığı yerde çalışır.
    """
    d = problem.dist_rows
    if problem.hard_windows and problem.has_windows:
        hi = problem.window_hi
        order = sorted(stops, key=lambda i: (hi[i], -(d[DEPOT][i] + d[i][DEPOT]), i))
    else:
        order = sorted(stops, key=lambda i: (-(d[DEPOT][i] + d[i][DEPOT]), i))
    rs = RouteSet(problem, [[] for _ in problem.vehicles])
    for i in order:
        insert_cheapest(rs, i)
    return rs.routes
