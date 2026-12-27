"""
Monte Carlo dayanıklılık — plan, gerçek günün dalgalanmasına ne kadar dayanır?

Plan, yol ve teslim sürelerini tek bir sayı sayar. Gerçekte ikisi de dalgalanır.
Bu modül aynı planı yüzlerce "gün" boyunca yeniden yürütür; her günde:
  - **günün çarpanı** (bütün yollar birlikte: yağmur, kaza, pazar günü) — log-normal,
  - **bacak gürültüsü** (her yol ayrı: kırmızı ışık, park yeri) — log-normal,
  - **teslim gürültüsü** (kapıda bekleme, imza) — log-normal.
Üçünün de ortalaması 1'dir; değişim katsayısı (CV) dalgalanmanın büyüklüğüdür. Log-
normal seçimi: süre negatif olamaz ve sağa çarpıktır (bazen çok uzar, hiç yarıya inmez).

Planın kuralları yürütmede de geçerlidir: erken varan sert aralıkta bekler, mola
yeri değişmez, sıra değişmez (kurye planı izler). Ölçülenler:
  - zamanında varış oranı (aralıklı duraklarda, aralık sonundan önce varış),
  - en az bir durağa geç kalınan gün oranı,
  - mesai aşımı olasılığı (bir rotanın dönüşü çalışma gününü aşar),
  - son aracın dönüşü: ortalama ve %95'lik dilim.

**Tamponlu planlama.** Planı süreleri (1 + b) ile çarpılmış problemle yapmak, ona
dalgalanmaya karşı pay bırakır; bedeli daha fazla araç ya da mesafedir. `buffered`
bu ödünleşimi ölçer: aynı yöntem, farklı b, aynı simülasyon.

Belirlenimcidir: aynı tohum aynı günleri üretir; numpy ile vektörleştirilmiştir
(1000 gün × 100 durak saniyenin altında).
"""

from __future__ import annotations

import math
from collections.abc import Sequence
from dataclasses import dataclass, replace

import numpy as np

from ..vrp.model import DEPOT, Problem


@dataclass(frozen=True)
class Noise:
    travel_cv: float = 0.25
    service_cv: float = 0.4
    day_cv: float = 0.1
    samples: int = 500


DEFAULT_NOISE = Noise()


@dataclass(frozen=True)
class Robustness:
    samples: int
    windowed_stops: int
    on_time_pct: float | None          # aralıklı durakların zamanında varış yüzdesi
    days_with_late_pct: float | None   # en az bir geç varış olan günlerin yüzdesi
    mean_late_s: float | None          # geç kalınan duraklarda ortalama gecikme
    overtime_pct: float | None         # mesai aşımı olan günlerin yüzdesi (sınır varsa)
    makespan_mean_s: float
    makespan_p95_s: float
    planned_makespan_s: float


def _lognormal(rng: np.random.Generator, cv: float, size: tuple[int, ...]) -> np.ndarray:
    if cv <= 0:
        return np.ones(size)
    sigma2 = math.log(1.0 + cv * cv)
    return rng.lognormal(mean=-sigma2 / 2.0, sigma=math.sqrt(sigma2), size=size)


def simulate(problem: Problem, routes: Sequence[Sequence[int]], noise: Noise = DEFAULT_NOISE,
             seed: int = 0) -> Robustness:
    rng = np.random.default_rng(seed)
    s = noise.samples
    day = _lognormal(rng, noise.day_cv, (s,))
    t, svc = problem.dur_rows, problem.service
    lo, hi = problem.window_lo, problem.window_hi
    hard = problem.hard_windows
    brk_at = problem.break_at_s if problem.has_break else None
    windowed = [i for r in routes for i in r if math.isfinite(hi[i])]

    late_any = np.zeros(s, dtype=bool)
    on_time = np.zeros(s)
    late_total = np.zeros(s)
    late_count = np.zeros(s)
    makespan = np.zeros(s)
    overtime = np.zeros(s, dtype=bool)
    planned = 0.0
    limit = problem.max_duration_s
    for r in routes:
        if not r:
            continue
        legs = _lognormal(rng, noise.travel_cv, (s, len(r) + 1)) * day[:, None]
        work = _lognormal(rng, noise.service_cv, (s, len(r)))
        clock = np.zeros(s)
        taken = np.zeros(s, dtype=bool)
        plan_clock = 0.0
        plan_taken = False
        prev = DEPOT
        for k, i in enumerate(r):
            clock = clock + t[prev][i] * legs[:, k]
            plan_clock += t[prev][i]
            if math.isfinite(hi[i]):
                late = clock > hi[i] + 1e-6
                late_any |= late
                on_time += ~late
                late_total += np.where(late, clock - hi[i], 0.0)
                late_count += late
            if hard:
                clock = np.maximum(clock, lo[i])
                plan_clock = max(plan_clock, lo[i])
            clock = clock + svc[i] * work[:, k]
            plan_clock += svc[i]
            if brk_at is not None:
                due = ~taken & (clock >= brk_at)
                clock = clock + np.where(due, problem.break_s, 0.0)
                taken |= due
                if not plan_taken and plan_clock >= brk_at:
                    plan_clock += problem.break_s
                    plan_taken = True
            prev = i
        clock = clock + t[prev][DEPOT] * legs[:, -1]
        plan_clock += t[prev][DEPOT]
        planned = max(planned, plan_clock)
        makespan = np.maximum(makespan, clock)
        if limit is not None:
            overtime |= clock > limit + 1e-6

    w = len(windowed)
    return Robustness(
        samples=s,
        windowed_stops=w,
        on_time_pct=None if w == 0 else float(on_time.mean() / w * 100.0),
        days_with_late_pct=None if w == 0 else float(late_any.mean() * 100.0),
        mean_late_s=None if w == 0 or late_count.sum() == 0 else float(late_total.sum() / late_count.sum()),
        overtime_pct=None if limit is None else float(overtime.mean() * 100.0),
        makespan_mean_s=float(makespan.mean()),
        makespan_p95_s=float(np.percentile(makespan, 95)),
        planned_makespan_s=planned,
    )


def buffered(problem: Problem, buffer: float) -> Problem:
    """Süreleri (1 + buffer) ile çarpılmış problem: plan dalgalanmaya pay bırakır."""
    if buffer < 0:
        raise ValueError("tampon negatif olamaz")
    if buffer == 0:
        return problem
    stops = tuple(replace(st, service_time_s=st.service_time_s * (1.0 + buffer)) for st in problem.stops)
    return replace(problem, duration=problem.duration * (1.0 + buffer), stops=stops)
