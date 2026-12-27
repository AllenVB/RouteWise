"""
HELD_KARP — tek araç için kesin optimum tur, dinamik programlama (Held-Karp, 1962).

Durum (S, j): depodan çıkıp S kümesindeki durakların hepsini gezip j'de biten en
ucuz yol. Geçiş: C(S, j) = min_k C(S − {j}, k) + c(k, j). Sonuç
min_j C(tümü, j) + c(j, depo). Durum sayısı 2^n · n, iş n² · 2^n: kesin aramanın
(DFS, n! sıra) aksine sıra sayısıyla değil küme sayısıyla büyür. Böylece kanıtlı
optimum 10 duraktan 18 durağa çıkar (2^18 · 18 ≈ 4,7 milyon durum, numpy ile
saniyeler).

**Ne zaman geçerlidir.** Dinamik programlama, (S, j) durumunun gelecekteki
maliyetinin oraya hangi sırayla gelindiğine bağlı olmamasına dayanır.

Öncelik cezası (Σ öncelik × varış saati) ilk bakışta sıraya bağlıdır ama kümeye
ayrışır: k'den j'ye giden bacak ve k'deki teslim, **henüz ziyaret edilmemiş bütün
durakların** varışını aynı süre kadar geciktirir. Ziyaret edilmemişler S'nin
tümleyenidir, yani yalnızca kümeye bağlıdır:
    ceza katkısı = katsayı × (t(k, j) + teslim(k)) × Σ_{i ∉ S − {j}} öncelik_i
Böylece öncelikli kargolu turlar da kesin çözülür.

Zaman aralığı, mola ve trafik ise bacağın süresini ya da cezasını **saate** bağlar;
saat kümeden değil sıradan çıkar. Bunlardan biri varsa yöntem uygulanmaz ve sebebi
söylenir; yanlış bir "optimum" raporlamaktansa hiç raporlamamak doğrudur.

Çalışma günü sınırı: süre de bacak toplamıdır ama amaçla aynı şey değildir. Bulunan
optimum sınıra sığıyorsa sınırlı problemin de optimumudur (daha geniş kümenin
en iyisi kısıtı sağlıyor). Sığmıyorsa sınırlı optimum bu yöntemle kanıtlanamaz;
yine sebebiyle raporlanır.
"""

from __future__ import annotations

import math
from collections.abc import Sequence
from dataclasses import dataclass

import numpy as np

from .model import DEPOT, InfeasibleError, Problem, Vehicle
from .objective import COST, SECONDS_PER_TL, SPREAD, TIME, route_duration, route_objective

MAX_STOPS = 18


@dataclass
class DpTour:
    stops: list[int]          # problem indeksleri, ziyaret sırasıyla
    objective: float
    states: int               # doldurulan (küme, son durak) durumu


def not_applicable(problem: Problem, vehicle: Vehicle, stops: Sequence[int]) -> str | None:
    """Yöntem bu girdide kesin değilse sebebi; uygulanabiliyorsa None."""
    if len(stops) > MAX_STOPS:
        return f"{len(stops)} durak; dinamik programlama en fazla {MAX_STOPS} durakta koşar."
    if problem.has_windows:
        return "Zaman aralığı varış saatine bağlı; amaç bacak toplamı değil."
    if problem.has_break:
        return "Mola varış saatine bağlı; amaç bacak toplamı değil."
    if problem.has_traffic:
        return "Trafik çarpanı bacağın başladığı saate bağlı; amaç bacak toplamı değil."
    if problem.goal not in (COST, TIME):
        return "Dengeli hedefin ölçeği rakip çözümlerden gelir; tek başına bacak toplamı değil."
    return None


def _edge_costs(problem: Problem, vehicle: Vehicle, idx: list[int]) -> np.ndarray:
    """Bacak maliyeti (küme dışı sabitler hariç): idx[0] depo, sonra duraklar."""
    d = problem.distance[np.ix_(idx, idx)]
    t = problem.duration[np.ix_(idx, idx)]
    c = problem.costs
    if c is None:
        return t.copy() if problem.goal == TIME else d.copy()
    per_m = vehicle.fuel_l_per_100km / 100_000.0 * c.fuel_price_per_l
    per_s = c.driver_cost_per_hour / 3600.0
    if problem.goal == TIME:
        # route_objective'in süre hedefi rota payı: süre + paranın süre karşılığı.
        k = SECONDS_PER_TL / SPREAD
        return t + k * (per_m * d + per_s * t)
    return per_m * d + per_s * t


def held_karp_tour(problem: Problem, vehicle: Vehicle, stops: Sequence[int]) -> DpTour:
    """
    InfeasibleError: kargolar araca sığmıyor, hiçbir sıra yol bulamıyor ya da
    optimum çalışma gününe sığmıyor (sınırlı optimum bu yöntemle kanıtlanamaz).
    ValueError: yöntem bu girdide kesin değil (bkz. `not_applicable`).
    """
    stops = list(stops)
    why = not_applicable(problem, vehicle, stops)
    if why is not None:
        raise ValueError(why)
    if sum(problem.demand[i] for i in stops) > vehicle.capacity_kg + 1e-6:
        raise InfeasibleError("Kargolar tek araca sığmıyor; kesin tur hesaplanamaz.")
    cap = problem.max_stops_per_route
    if cap is not None and len(stops) > cap:
        raise InfeasibleError(f"Kurye başına en fazla {cap} durak; {len(stops)} durak tek tura sığmaz.")
    if not stops:
        return DpTour([], 0.0, 0)

    n = len(stops)
    idx = [DEPOT, *stops]
    cost = _edge_costs(problem, vehicle, idx)
    full = (1 << n) - 1
    masks = np.arange(1 << n, dtype=np.int64)
    popcount = np.zeros(1 << n, dtype=np.int64)
    prio = np.array([problem.priority[i] for i in stops], dtype=float)
    visited_prio = np.zeros(1 << n)           # kümedeki durakların öncelik toplamı
    for b in range(n):
        bit = (masks >> b) & 1
        popcount += bit
        visited_prio += bit * prio[b]
    total_prio = float(prio.sum())

    # Öncelik cezası: bacak + kalkılan duraktaki teslim, ziyaret edilmemişlerin hepsini geciktirir.
    c = problem.costs
    per_wait = c.priority_penalty / 3600.0 if c is not None and problem.goal == COST else 0.0
    t = problem.duration[np.ix_(idx, idx)]
    svc = np.array([problem.service[i] for i in stops])
    delay_into = t[1:, 1:] + svc[:, None]     # k'de teslim + k'den j'ye yol

    dp = np.full((1 << n, n), np.inf)
    parent = np.full((1 << n, n), -1, dtype=np.int8)
    for j in range(n):
        dp[1 << j, j] = cost[0, j + 1] + per_wait * t[0, j + 1] * total_prio

    into = cost[1:, 1:]               # into[k, j]: k durağından j durağına
    for size in range(2, n + 1):
        layer = masks[popcount == size]
        for j in range(n):
            sel = layer[((layer >> j) & 1) == 1]
            prev = sel ^ (1 << j)
            cand = dp[prev] + into[:, j][None, :]
            if per_wait:
                waiting = total_prio - visited_prio[prev]        # j dahil ziyaret edilmemişler
                cand = cand + per_wait * delay_into[:, j][None, :] * waiting[:, None]
            # j'den j'ye geçiş yok: önceki kümede j bulunmaz, dp[prev, j] zaten sonsuzdur.
            best = np.argmin(cand, axis=1)
            dp[sel, j] = cand[np.arange(len(sel)), best]
            parent[sel, j] = best

    closing = dp[full] + cost[1:, 0]
    last = int(np.argmin(closing))
    if not math.isfinite(float(closing[last])):
        raise InfeasibleError("Bu kargoların hiçbir sırası sürülebilir değil.")

    order: list[int] = []
    mask, j = full, last
    while j >= 0:
        order.append(stops[j])
        k = int(parent[mask, j])
        mask ^= 1 << j
        j = k
    order.reverse()

    limit = problem.max_duration_s
    if limit is not None and route_duration(problem, order) > limit + 1e-6:
        raise InfeasibleError(
            "Bağımsız optimum çalışma gününe sığmıyor; sınırlı optimum dinamik programlamayla kanıtlanamaz.")
    return DpTour(order, route_objective(problem, vehicle, order), int(np.isfinite(dp).sum()))
