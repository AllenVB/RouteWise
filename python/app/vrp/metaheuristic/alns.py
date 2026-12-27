"""
ALNS — uyarlamalı büyük komşuluk araması (Ropke ve Pisinger, 2006).

Her adımda çözümün bir parçası sökülür (destroy) ve yeniden kurulur (repair). Kaç
operatör olduğu değil, **hangisinin seçileceği** yöntemin özüdür: her operatörün bir
ağırlığı vardır, rulet tekerleğiyle seçilir. Bir segment (varsayılan 100 adım)
boyunca operatörler başarılarına göre puan toplar:
  - yeni genel en iyi:  σ1 = 33
  - mevcuttan iyi:      σ2 = 9
  - kötü ama kabul:     σ3 = 13   (çeşitlilik de ödüllenir)
Segment sonunda ağırlık = (1 − r) · ağırlık + r · puan / kullanım (r = 0,1).
Böylece arama, bu problemde işe yarayan operatöre kendiliğinden kayar.

Kabul: benzetimli tavlama ölçütü (Ropke-Pisinger): başlangıç sıcaklığı, başlangıç
çözümünden %5 kötü bir çözümün %50 olasılıkla kabul edileceği yerdir; son
sıcaklık başlangıcın binde biri.

Destroy operatörleri:
  - rastgele: q rastgele durak
  - en kötü: çıkarıldığında amacı en çok düşüren duraklar (rastgeleleştirilmiş, p = 3)
  - ilişkili (Shaw): bir durak ve ona en yakın duraklar — birlikte başka araca geçebilsinler
  - rota: bütün bir rota — araç sayısını azaltmanın tek hamlelik yolu
Repair operatörleri:
  - açgözlü: duraklar rastgele sırayla en ucuz olurlu konuma
  - pişmanlık-2 (regret-2): en iyi ile ikinci en iyi rotası arasındaki farkı en büyük
    olan durak önce yerleşir — "şimdi yerleşmezse pahalıya patlayacak" olan

Olurluluk yine `RouteSet.delta` ile denetlenir; söküm sonrası kurulamayan aday
atılır. Belirlenimcidir: tüm rastgelelik tek tohumdan, bütçe iterasyon sayısıdır.
"""

from __future__ import annotations

import math
import random
from collections.abc import Callable
from dataclasses import dataclass, field

from ..localsearch.state import RouteSet
from ..model import DEPOT

SIGMA_BEST, SIGMA_BETTER, SIGMA_ACCEPTED = 33.0, 9.0, 13.0
REACTION = 0.1
WORSE_PCT = 0.05            # başlangıç sıcaklığı: %5 kötü çözüm %50 olasılıkla kabul
END_RATIO = 1e-3
WORST_P = 3.0               # en kötü söküm: rastgeleleştirme üssü (büyük = daha açgözlü)


@dataclass(frozen=True)
class AlnsParams:
    iterations: int = 1_500
    segment: int = 100
    min_removed: int = 3
    max_removed_ratio: float = 0.2
    max_removed: int = 30


DEFAULT_PARAMS = AlnsParams()


@dataclass
class AlnsStats:
    """Operatörlerin son ağırlıkları ve kullanım sayıları — "uyarlama" görünür olsun."""

    destroy_weights: dict[str, float] = field(default_factory=dict)
    repair_weights: dict[str, float] = field(default_factory=dict)
    destroy_used: dict[str, int] = field(default_factory=dict)
    repair_used: dict[str, int] = field(default_factory=dict)
    improvements: int = 0


Destroy = Callable[[RouteSet, int, random.Random], list[int]]
Repair = Callable[[RouteSet, list[int], random.Random], bool]


def _remove(rs: RouteSet, removed: list[int]) -> bool:
    gone = set(removed)
    changes = {k: [x for x in r if x not in gone] for k, r in enumerate(rs.routes) if gone.intersection(r)}
    if rs.delta(changes) is None:
        return False          # trafik ya da asimetride söküm bile olursuz olabilir
    rs.apply(changes)
    return True


def destroy_random(rs: RouteSet, q: int, rng: random.Random) -> list[int]:
    served = [s for r in rs.routes for s in r]
    return rng.sample(served, min(q, len(served)))


def destroy_worst(rs: RouteSet, q: int, rng: random.Random) -> list[int]:
    saving: list[tuple[float, int]] = []
    for k, r in enumerate(rs.routes):
        for i, s in enumerate(r):
            d = rs.delta({k: r[:i] + r[i + 1:]})
            if d is not None:
                saving.append((d, s))          # en negatif = çıkarınca en çok kazandıran
    saving.sort()
    chosen: list[int] = []
    pool = [s for _, s in saving]
    while pool and len(chosen) < q:
        j = int(rng.random() ** WORST_P * len(pool))
        chosen.append(pool.pop(j))
    return chosen


def destroy_related(rs: RouteSet, q: int, rng: random.Random) -> list[int]:
    served = [s for r in rs.routes for s in r]
    if not served:
        return []
    seed = rng.choice(served)
    d = rs.p.dist_rows
    by_closeness = sorted((s for s in served if s != seed), key=lambda s: (d[seed][s] + d[s][seed], s))
    return [seed, *by_closeness[:q - 1]]


def destroy_route(rs: RouteSet, q: int, rng: random.Random) -> list[int]:
    used = [k for k, r in enumerate(rs.routes) if r]
    if not used:
        return []
    del q   # rota bütün olarak sökülür
    return list(rs.routes[rng.choice(used)])


def _positions(rs: RouteSet, s: int) -> list[tuple[float, int, int]]:
    """Durağın olurlu ekleme konumları (amaç farkı, araç, konum): önce granüler, yoksa hepsi."""
    near = rs.p.near[s]
    for close in (near, None):
        found: list[tuple[float, int, int]] = []
        for k, r in enumerate(rs.routes):
            for j in range(len(r) + 1):
                if close is not None:
                    prev = r[j - 1] if j > 0 else DEPOT
                    nxt = r[j] if j < len(r) else DEPOT
                    if prev not in close and nxt not in close:
                        continue
                d = rs.delta({k: r[:j] + [s] + r[j:]})
                if d is not None:
                    found.append((d, k, j))
        if found:
            return found
    return []


def _insert(rs: RouteSet, s: int, k: int, j: int) -> None:
    r = rs.routes[k]
    rs.apply({k: r[:j] + [s] + r[j:]})


def repair_greedy(rs: RouteSet, removed: list[int], rng: random.Random) -> bool:
    order = list(removed)
    rng.shuffle(order)
    for s in order:
        found = _positions(rs, s)
        if not found:
            return False
        d, k, j = min(found)
        _insert(rs, s, k, j)
    return True


def repair_regret(rs: RouteSet, removed: list[int], rng: random.Random) -> bool:
    del rng   # belirlenimci; imza diğer onarımlarla aynı
    left = list(removed)
    while left:
        pick: tuple[float, float, int, int, int] | None = None
        for s in left:
            found = _positions(rs, s)
            if not found:
                return False
            best_per_route: dict[int, tuple[float, int]] = {}
            for d, k, j in found:
                if k not in best_per_route or d < best_per_route[k][0]:
                    best_per_route[k] = (d, j)
            ranked = sorted((d, k, j) for k, (d, j) in best_per_route.items())
            regret = ranked[1][0] - ranked[0][0] if len(ranked) > 1 else math.inf
            d0, k0, j0 = ranked[0]
            # En büyük pişmanlık önce; eşitlikte ucuz olan, sonra küçük kimlik (belirlenimci).
            key = (-regret, d0, s, k0, j0)
            if pick is None or key < pick:
                pick = key
        assert pick is not None
        _, _, s, k, j = pick
        _insert(rs, s, k, j)
        left.remove(s)
    return True


DESTROY: dict[str, Destroy] = {
    "random": destroy_random,
    "worst": destroy_worst,
    "related": destroy_related,
    "route": destroy_route,
}
REPAIR: dict[str, Repair] = {
    "greedy": repair_greedy,
    "regret2": repair_regret,
}


def _roulette(weights: dict[str, float], rng: random.Random) -> str:
    total = sum(weights.values())
    x = rng.random() * total
    for name, w in weights.items():
        x -= w
        if x <= 0:
            return name
    return next(reversed(weights))


def alns(rs: RouteSet, rng: random.Random, params: AlnsParams = DEFAULT_PARAMS) -> AlnsStats:
    """`rs`'i yerinde bulunan en iyi çözüme getirir."""
    stats = AlnsStats(
        destroy_weights=dict.fromkeys(DESTROY, 1.0), repair_weights=dict.fromkeys(REPAIR, 1.0),
        destroy_used=dict.fromkeys(DESTROY, 0), repair_used=dict.fromkeys(REPAIR, 0))
    n = sum(len(r) for r in rs.routes)
    if n < 2 or params.iterations <= 0:
        return stats
    q_max = max(params.min_removed, min(params.max_removed, int(n * params.max_removed_ratio)))
    q_min = min(params.min_removed, q_max)

    current = [list(r) for r in rs.routes]
    current_total = rs.total
    best = [list(r) for r in current]
    best_total = current_total
    t0 = -WORSE_PCT * abs(current_total) / math.log(0.5) if current_total else 1.0
    alpha = END_RATIO ** (1.0 / params.iterations)
    temperature = t0

    score_d = dict.fromkeys(DESTROY, 0.0)
    score_r = dict.fromkeys(REPAIR, 0.0)
    used_d = dict.fromkeys(DESTROY, 0)
    used_r = dict.fromkeys(REPAIR, 0)

    for it in range(1, params.iterations + 1):
        temperature *= alpha
        dname = _roulette(stats.destroy_weights, rng)
        rname = _roulette(stats.repair_weights, rng)
        used_d[dname] += 1
        used_r[rname] += 1
        stats.destroy_used[dname] += 1
        stats.repair_used[rname] += 1

        cand = RouteSet(rs.p, current)
        removed = DESTROY[dname](cand, rng.randint(q_min, q_max), rng)
        ok = bool(removed) and _remove(cand, removed) and REPAIR[rname](cand, removed, rng)
        if ok:
            total = cand.total
            gained = 0.0
            if total < best_total - 1e-9:
                best_total, best = total, [list(r) for r in cand.routes]
                gained = SIGMA_BEST
                stats.improvements += 1
            elif total < current_total - 1e-9:
                gained = SIGMA_BETTER
            elif rng.random() < math.exp(-(total - current_total) / temperature):
                gained = SIGMA_ACCEPTED
            if gained:
                current, current_total = [list(r) for r in cand.routes], total
            score_d[dname] += gained
            score_r[rname] += gained

        if it % params.segment == 0:
            for weights, score, used in ((stats.destroy_weights, score_d, used_d),
                                         (stats.repair_weights, score_r, used_r)):
                for name in weights:
                    if used[name]:
                        weights[name] = (1 - REACTION) * weights[name] + REACTION * score[name] / used[name]
                    # Hiç puan almayan operatör de ölmesin: küçük bir taban ağırlık.
                    weights[name] = max(weights[name], 0.05)
                    score[name] = 0.0
                    used[name] = 0

    rs.apply(dict(enumerate(best)))
    return stats
