"""
Naive baseline — duraklar geliş sırasıyla, ilk sığan araca.

Listeyi yukarıdan aşağı okuyan bir dispatcher'ı temsil eder: her kargoyu, sırası
gelen ilk araca (araç listesi sırasıyla) yükü ve süresi sığdığı sürece koyar; araç
içinde ziyaret sırası da geliş sırasıdır. Bu sırayla hiçbir araca sığmayan kargoyu
dispatcher atmaz, uygun bir boşluğa koyar: en ucuz olurlu konuma eklenir. (Sıkı
çalışma gününde geliş sırası zikzak çizdirir; bu tamir olmadan baseline çöker ve
her koşuda hesaplandığı için asıl optimizasyonu da düşürürdü.) Her koşuda optimize çözümle birlikte hesaplanır;
tasarruf yüzdesi buna göre ölçülür. Bu yüzden "geliş sırası" anlamlı olmalıdır:
backend kargoları oluşturulma sırasıyla gönderir.
"""

from __future__ import annotations

from collections.abc import Sequence

from ..localsearch.state import RouteSet
from ..model import DEPOT, Problem, Route, Vehicle
from ..objective import after_service, on_time, service_start
from .insertion import insert_cheapest


def naive(problem: Problem, stops: Sequence[int], vehicle: Vehicle) -> Route:
    """Tek araç: geliş sırası olduğu gibi (Faz 2 imzası)."""
    del problem   # sıralama girdiden bağımsız; imza diğer kurucularla aynı kalsın
    return Route(vehicle=vehicle, stops=list(stops))


def naive_fleet(problem: Problem, stops: Sequence[int]) -> list[list[int]]:
    """Araç sırasıyla hizalı rotalar; yükü ve süresi sığan ilk araç."""
    routes: list[list[int]] = [[] for _ in problem.vehicles]
    load = [0.0] * len(problem.vehicles)
    clock = [0.0] * len(problem.vehicles)       # son durakta teslim bitişi (dönüş hariç, mola dahil)
    rested = [False] * len(problem.vehicles)
    demand, svc = problem.demand, problem.service
    limit = problem.max_duration_s
    cap = problem.max_stops_per_route
    leftovers: list[int] = []
    for i in stops:
        for k, v in enumerate(problem.vehicles):
            if cap is not None and len(routes[k]) >= cap:
                continue
            last = routes[k][-1] if routes[k] else DEPOT
            arrival = clock[k] + problem.travel_s(last, i, clock[k])
            arrive_done, took = after_service(problem, service_start(problem, i, arrival) + svc[i], rested[k])
            fits_time = on_time(problem, i, arrival) and (
                limit is None or arrive_done + problem.travel_s(i, DEPOT, arrive_done) <= limit + 1e-6)
            if load[k] + demand[i] <= v.capacity_kg + 1e-6 and fits_time:
                routes[k].append(i)
                load[k] += demand[i]
                clock[k] = arrive_done
                rested[k] = took
                break
        else:
            leftovers.append(i)

    if not leftovers:
        return routes
    rs = RouteSet(problem, routes)
    for i in leftovers:
        insert_cheapest(rs, i)
    return rs.routes
