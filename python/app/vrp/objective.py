"""
Rota ve çözüm metrikleri.

Faz 2'de amaç toplam mesafedir. Araç başına TL maliyet (yakıt, sürücü, sabit
gider, öncelik cezası) Faz 3'te bu modüle eklenir. Metrikler tek yerde
hesaplanır ki optimize çözüm ile baseline aynı terazide tartılsın.
"""

from __future__ import annotations

import math
from collections.abc import Sequence
from dataclasses import dataclass
from itertools import pairwise

from .model import DEPOT, Problem, Route, Solution, Vehicle


@dataclass(frozen=True)
class Leg:
    to: int                   # problem indeksi; DEPOT = depoya dönüş
    distance_m: float
    duration_s: float


@dataclass(frozen=True)
class RouteMetrics:
    legs: tuple[Leg, ...]     # depo -> ilk durak, ..., son durak -> depo
    distance_m: float
    travel_s: float
    service_s: float
    load_kg: float

    @property
    def duration_s(self) -> float:
        return self.travel_s + self.service_s


EMPTY = RouteMetrics(legs=(), distance_m=0.0, travel_s=0.0, service_s=0.0, load_kg=0.0)


def route_metrics(problem: Problem, route: Route) -> RouteMetrics:
    if not route.stops:
        return EMPTY   # boş rota depodan çıkmaz
    path = [DEPOT, *route.stops, DEPOT]
    legs = tuple(
        Leg(b, float(problem.distance[a, b]), float(problem.duration[a, b]))
        for a, b in pairwise(path)
    )
    return RouteMetrics(
        legs=legs,
        distance_m=sum(leg.distance_m for leg in legs),
        travel_s=sum(leg.duration_s for leg in legs),
        service_s=sum(problem.stop(i).service_time_s for i in route.stops),
        load_kg=sum(problem.stop(i).demand_kg for i in route.stops),
    )


def total_distance(problem: Problem, solution: Solution) -> float:
    return sum(route_metrics(problem, r).distance_m for r in solution.routes)


# --- Faz 3: maliyet modeli (mimari §9) ---
#
# Raporlanan TL maliyet = yakıt + sürücü + araç sabit gideri.
# Optimize edilen amaç = TL maliyet + öncelik cezası.
#
# Öncelik cezası para değildir: zaman penceresi kapsam dışı olduğundan "ihlal"
# yoktur; bunun yerine yüksek öncelikli kargonun geç varması cezalandırılır:
#     ceza = katsayı × Σ öncelik_i × varış_saati_i
# Varış, depodan çıkıştan o durağa ulaşana kadar geçen süredir (servis hariç).


@dataclass(frozen=True)
class RouteCost:
    distance_m: float
    duration_s: float
    fuel_l: float
    fuel_try: float
    driver_try: float
    fixed_try: float
    penalty: float
    # Zaman aralığı cezası (para değildir) ve aralık dışında geçen toplam süre.
    window_penalty: float = 0.0
    window_violation_s: float = 0.0
    break_s: float = 0.0

    @property
    def money_try(self) -> float:
        return self.fuel_try + self.driver_try + self.fixed_try

    @property
    def objective(self) -> float:
        return self.money_try + self.penalty + self.window_penalty


@dataclass(frozen=True)
class Walk:
    """Bir rotanın tek geçişte ölçülen değerleri — bütün metrikler buradan türer."""

    distance_m: float
    clock_s: float            # depodan çıkıştan depoya dönüşe, mola dahil
    weighted: float           # Σ öncelik × varış saniyesi
    window_violation_s: float  # Σ aralık dışında kalınan süre (erken + geç)
    break_s: float            # alınan mola (0 ya da problem.break_s)

    @property
    def paid_s(self) -> float:
        """Ücretlendirilen süre: ara dinlenme çalışma süresinden sayılmaz."""
        return self.clock_s - self.break_s


_ZERO = Walk(0.0, 0.0, 0.0, 0.0, 0.0)


def after_service(problem: Problem, done: float, taken: bool) -> tuple[float, bool]:
    """
    Teslim bitişinden sonra: mola zamanı geldiyse ve henüz alınmadıysa mola eklenir.

    Kurucular rotayı sona ekleyerek kurduğu için saati kendileri tutar; aynı kuralı
    buradan alırlar ki mola her yerde aynı yerde alınsın.
    """
    if not taken and problem.has_break and done >= problem.break_at_s:  # type: ignore[operator]
        return done + problem.break_s, True
    return done, taken


# Sert aralıkta saniye toplamlarının kayan nokta gürültüsü geç sayılmasın.
_LATE_EPS_S = 1e-6


def service_start(problem: Problem, i: int, arrival: float) -> float:
    """Teslimin başladığı an: sert aralıkta erken varan aralık başını bekler."""
    if problem.hard_windows:
        lo = problem.window_lo[i]
        if arrival < lo:
            return lo
    return arrival


def on_time(problem: Problem, i: int, arrival: float) -> bool:
    """Sert aralıkta aralık sonundan sonra varılmamış mı; esnek aralıkta her zaman evet."""
    return not problem.hard_windows or arrival <= problem.window_hi[i] + _LATE_EPS_S


def walk(problem: Problem, stops: Sequence[int]) -> Walk:
    """
    Boş rota depodan çıkmaz: her şey sıfır.

    Sert aralıkta geç kalınan rota olursuzdur: mesafe ve süre sonsuz döner, böylece
    `route_objective` de sonsuz olur ve `RouteSet.delta` hamleyi reddeder — olurluluk
    yine tek yerde denetlenir.
    """
    if not stops:
        return _ZERO
    d, t, svc, prio = problem.dist_rows, problem.dur_rows, problem.service, problem.priority
    dist = clock = weighted = 0.0
    prev = DEPOT
    if not problem.timed:
        # Sıcak yol: aralık ve mola yoksa ek kontrol yok.
        for i in stops:
            dist += d[prev][i]
            clock += t[prev][i]
            weighted += prio[i] * clock
            clock += svc[i]
            prev = i
        return Walk(dist + d[prev][DEPOT], clock + t[prev][DEPOT], weighted, 0.0, 0.0)

    lo, hi = problem.window_lo, problem.window_hi
    brk_at = problem.break_at_s if problem.has_break else None
    brk = problem.break_s
    tr, day0 = problem.traffic, problem.day_start_s
    hard = problem.hard_windows
    taken = 0.0
    off = 0.0
    for i in stops:
        dist += d[prev][i]
        # Trafik: bacak, başladığı saatin çarpanıyla uzar (satır içi: sıcak yol).
        clock += t[prev][i] if tr is None else t[prev][i] * tr[int((day0 + clock) // 3600) % 24]
        if hard:
            if clock > hi[i] + _LATE_EPS_S:
                return Walk(math.inf, math.inf, weighted, off, taken)
            if clock < lo[i]:
                clock = lo[i]          # erken varan bekler
        elif clock < lo[i]:
            off += lo[i] - clock
        elif clock > hi[i]:
            off += clock - hi[i]
        weighted += prio[i] * clock
        clock += svc[i]
        if brk_at is not None and not taken and clock >= brk_at:
            clock += brk
            taken = brk
        prev = i
    back = t[prev][DEPOT] if tr is None else t[prev][DEPOT] * tr[int((day0 + clock) // 3600) % 24]
    return Walk(dist + d[prev][DEPOT], clock + back, weighted, off, taken)


def route_cost(problem: Problem, vehicle: Vehicle, stops: Sequence[int]) -> RouteCost:
    """Tek rotanın maliyet kırılımı. Boş rota depodan çıkmaz: her şey sıfır."""
    if not stops:
        return RouteCost(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    w = walk(problem, stops)
    c = problem.costs
    if c is None:
        return RouteCost(w.distance_m, w.clock_s, 0.0, 0.0, 0.0, 0.0, 0.0,
                         window_violation_s=w.window_violation_s, break_s=w.break_s)
    fuel_l = w.distance_m / 1000.0 * vehicle.fuel_l_per_100km / 100.0
    return RouteCost(
        distance_m=w.distance_m,
        duration_s=w.clock_s,
        fuel_l=fuel_l,
        fuel_try=fuel_l * c.fuel_price_per_l,
        driver_try=w.paid_s / 3600.0 * c.driver_cost_per_hour,
        fixed_try=vehicle.fixed_cost_per_day,
        penalty=c.priority_penalty * w.weighted / 3600.0,
        window_penalty=c.time_window_penalty * w.window_violation_s / 3600.0,
        window_violation_s=w.window_violation_s,
        break_s=w.break_s,
    )


def route_duration(problem: Problem, stops: Sequence[int]) -> float:
    """Depodan çıkıştan depoya dönüşe: yol + teslim süreleri + mola. Boş rota 0."""
    if not stops:
        return 0.0
    if not problem.has_break and not problem.has_traffic and not problem.waits:
        # Esnek zaman aralığı süreyi değiştirmez (bekleme yok); sıcak yol.
        t, svc = problem.dur_rows, problem.service
        clock = 0.0
        prev = DEPOT
        for i in stops:
            clock += t[prev][i] + svc[i]
            prev = i
        return clock + t[prev][DEPOT]
    return walk(problem, stops).clock_s


def arrival_offsets(problem: Problem, stops: Sequence[int]) -> list[float]:
    """
    Her durağa depodan çıkıştan kaç saniye sonra varılır (teslim süresi öncesi).

    ETA'nın temelidir: backend bunu planın günü ve deponun açılış saatiyle
    birleştirir. Önceki durakların teslim süreleri ve alınan mola dahildir.
    """
    svc = problem.service
    clock = 0.0
    taken = False
    prev = DEPOT
    out: list[float] = []
    for i in stops:
        # Sert aralıkta varış saati teslimin başladığı andır (erken gelen bekler).
        clock = service_start(problem, i, clock + problem.travel_s(prev, i, clock))
        out.append(clock)
        clock, taken = after_service(problem, clock + svc[i], taken)
        prev = i
    return out


def break_after(problem: Problem, stops: Sequence[int]) -> int | None:
    """Molanın alındığı durağın rotadaki konumu (0'dan); mola yoksa None."""
    if not problem.has_break:
        return None
    svc = problem.service
    clock = 0.0
    prev = DEPOT
    for k, i in enumerate(stops):
        clock = service_start(problem, i, clock + problem.travel_s(prev, i, clock)) + svc[i]
        if clock >= problem.break_at_s:  # type: ignore[operator]
            return k
        prev = i
    return None


def leg_times(problem: Problem, stops: Sequence[int]) -> list[float]:
    """
    Her bacağın yol süresi, trafik çarpanıyla: depo -> ilk durak, ..., son durak -> depo.

    Çarpan bacağın başladığı ana göre seçildiğinden önceki teslim ve mola süreleri de
    hesaba girer; trafik yoksa matristeki serbest akış süreleriyle aynıdır.
    """
    if not stops:
        return []
    svc = problem.service
    clock = 0.0
    taken = False
    prev = DEPOT
    out: list[float] = []
    for i in stops:
        leg = problem.travel_s(prev, i, clock)
        out.append(leg)
        clock, taken = after_service(problem, service_start(problem, i, clock + leg) + svc[i], taken)
        prev = i
    out.append(problem.travel_s(prev, DEPOT, clock))
    return out


def late_stops(problem: Problem, stops: Sequence[int]) -> list[int]:
    """Sert aralıkta aralık sonundan sonra varılan duraklar; esnek aralıkta hep boş."""
    if not problem.hard_windows:
        return []
    svc = problem.service
    clock = 0.0
    taken = False
    prev = DEPOT
    late: list[int] = []
    for i in stops:
        arrival = clock + problem.travel_s(prev, i, clock)
        if not on_time(problem, i, arrival):
            late.append(i)
        clock, taken = after_service(problem, service_start(problem, i, arrival) + svc[i], taken)
        prev = i
    return late


def window_offset(problem: Problem, i: int, arrival_s: float) -> float | None:
    """Varışın aralığa göre yeri: negatif erken, pozitif geç, 0 içinde; aralık yoksa None."""
    s = problem.stop(i)
    if s.window_start_s is None and s.window_end_s is None:
        return None
    if s.window_start_s is not None and arrival_s < s.window_start_s:
        return arrival_s - s.window_start_s
    if s.window_end_s is not None and arrival_s > s.window_end_s:
        return arrival_s - s.window_end_s
    return 0.0


COST = "COST"
TIME = "TIME"
BALANCED = "BALANCED"
# Süre hedefi = son aracın dönüşü + SPREAD × toplam araç süresi + SECONDS_PER_TL × para.
# Asıl amaç gün ne zaman biter; diğer iki terim gereksiz harcamayı frenler:
# - SPREAD 0.1: bitişi 1 dk öne çekmek için en fazla 10 dk fazladan sürücü süresi;
# - SECONDS_PER_TL 1.2: her TL, bitişi 1.2 sn öne çekmeli. Günlük gideri ₺250 olan bir
#   araç ancak günü ~5 dk erken bitiriyorsa çıkar ("araç kendini ödesin").
SPREAD = 0.1
SECONDS_PER_TL = 1.2
# Dengeli (fiyat/performans) hedefte maliyetin süreye göre ağırlığı: %1 maliyet = %2 süre.
# Arada kalınca ucuz olan seçilir: süre en fazla iki katı oranda uzuyorsa daha ucuz rota
# kabul edilir (%5 ucuzluk için %10'a kadar uzama). Müşteriye görünen ilk ölçü maliyettir.
COST_PRIORITY = 2.0


def makespan_goal(problem: Problem) -> bool:
    """Süre hedefi rotaların toplamına değil en uzun rotaya (son dönen araç) bakar."""
    return problem.goal == TIME


def fairness_goal(problem: Problem) -> bool:
    """Adil iş yükü cezası açık mı: rota toplamına ayrışmaz, `combine` kurar."""
    return problem.costs is not None and problem.costs.fairness_penalty > 0


def workload_spread(durations: Sequence[float]) -> float:
    """Yola çıkan kuryeler arasında en uzun ve en kısa vardiyanın farkı (saniye)."""
    used = [x for x in durations if x > 0]
    return max(used) - min(used) if len(used) >= 2 else 0.0


def fairness_money(problem: Problem, durations: Sequence[float]) -> float:
    """Adil iş yükü cezası (TL karşılığı; para değildir)."""
    if not fairness_goal(problem):
        return 0.0
    return problem.costs.fairness_penalty * workload_spread(durations) / 3600.0  # type: ignore[union-attr]


def combine(problem: Problem, route_objectives: Sequence[float], durations: Sequence[float]) -> float:
    """
    Çözümün amacı. Maliyet ve dengeli hedefte rota amaçlarının toplamı; süre hedefinde
    en uzun rota süresi + SPREAD × rota amaçlarının toplamı. Adil iş yükü cezası her
    hedefte o hedefin birimine çevrilip eklenir.
    """
    total = sum(route_objectives)
    fair = fairness_money(problem, durations)
    if makespan_goal(problem):
        return max(durations, default=0.0) + SPREAD * total + SECONDS_PER_TL * fair
    if problem.goal == BALANCED and problem.balance is not None:
        return total + fair / problem.balance[0]
    return total + fair


def route_objective(problem: Problem, vehicle: Vehicle, stops: Sequence[int]) -> float:
    """Algoritmaların küçülttüğü değer; bkz. `route_terms`."""
    return route_terms(problem, vehicle, stops)[0]


def route_terms(problem: Problem, vehicle: Vehicle, stops: Sequence[int]) -> tuple[float, float]:
    """
    (amaç, para) — tek geçişten. Para = yakıt + sürücü + sabit gider (TL), cezasız;
    fiyat bütçesi bununla denetlenir. Maliyet modeli yoksa para 0.

    Amaç: algoritmaların küçülttüğü değer. Maliyet modeli yoksa mesafe (Faz 2).

    Boş rota 0'dır: kullanılmayan araç ne yakıt ne sabit gider yazar. Bu yüzden
    iki rotayı birleştirmek bir aracın sabit giderini kazandırır.

    Zaman aralığı cezası her hedefte paraya eklenir: müşteriye söz verilen saat
    hızlı ya da ucuz dağıtım uğruna sessizce bozulmasın.
    """
    # route_cost ile aynı hesap, ara nesne üretmeden: yerel arama ve SA bunu
    # yüz binlerce kez çağırır. İkisinin eşitliği testte sabitlenmiştir.
    if not stops:
        return 0.0, 0.0
    w = walk(problem, stops)
    dist, clock = w.distance_m, w.clock_s
    c = problem.costs
    if c is None:
        return (clock if problem.goal == TIME else (
            clock / problem.balance[1] if problem.goal == BALANCED and problem.balance is not None else dist)), 0.0
    money = (dist * vehicle.fuel_l_per_100km / 100_000.0 * c.fuel_price_per_l
             + w.paid_s * c.driver_cost_per_hour / 3600.0 + vehicle.fixed_cost_per_day)
    base = money + c.time_window_penalty * w.window_violation_s / 3600.0
    if problem.goal == BALANCED and problem.balance is not None:
        cost_ref, time_ref = problem.balance
        return (base + c.priority_penalty * w.weighted / 3600.0) / cost_ref + clock / time_ref, money
    if problem.goal == TIME:
        # Süre hedefinin rota payı: rota süresi + paranın süre karşılığı (SPREAD ile
        # çarpılınca SECONDS_PER_TL olur). Asıl amaç (son dönen araç) `combine` ile kurulur.
        return clock + SECONDS_PER_TL / SPREAD * base, money
    return base + c.priority_penalty * w.weighted / 3600.0, money


def solution_objective(problem: Problem, solution: Solution) -> float:
    return combine(problem,
                   [route_objective(problem, r.vehicle, r.stops) for r in solution.routes],
                   [route_duration(problem, r.stops) for r in solution.routes])
