"""
VRP veri yapıları — problem girdisi ve çözüm.

Problem içinde her şey **problem indeksiyle** konuşur: 0 depo, 1..n duraklar
(istekteki sırayla). Matris backend'den düğüm kimliği sırasıyla gelir; burada
bir kez problem indeksine çevrilir. Böylece algoritmalar düğüm kimliği aramakla
uğraşmaz ve aynı düğüme düşen iki kargo (aynı apartman) doğal olarak aralarında
0 m olan iki ayrı durak olur.

Ulaşılamaz çift `inf` ile temsil edilir, büyük bir sayıyla değil
(bkz. `matrix/builder.py:_json_safe`).

Yolda yeniden rotalama (Faz 5): araç depodan değil kuryenin son kapattığı
duraktan çıkar ama yine depoya döner. Bunun için 0 indeksi iki yüzlüdür:
satırı (0 -> x) başlangıç düğümünden, sütunu (x -> 0) depodan okunur. Matris
zaten asimetrik desteklendiğinden algoritmaların hiçbiri değişmez.
"""

from __future__ import annotations

import math
from collections.abc import Sequence
from dataclasses import dataclass, field, replace
from functools import cached_property
from typing import ClassVar

import numpy as np

DEPOT = 0


class InfeasibleError(Exception):
    """Sert kısıtlar bu girdiyle karşılanamıyor — istemci akışı değiştirmeli."""


@dataclass(frozen=True)
class Stop:
    id: int                   # backend'deki kargo kimliği — yanıtta geri döner
    node_id: int
    demand_kg: float
    service_time_s: float = 0.0
    priority: int = 0
    # Zaman aralığı: rotanın çıkışından saniye. Varsayılan esnektir (soft): dışında
    # varmak amaç fonksiyonuna ceza yazar, rotayı olursuz yapmaz. Problem sert
    # aralık isterse (`hard_windows`) erken varan bekler, geç varmak olursuzdur.
    # None = sınır yok.
    window_start_s: float | None = None
    window_end_s: float | None = None


@dataclass(frozen=True)
class Vehicle:
    id: int
    capacity_kg: float
    fuel_l_per_100km: float = 0.0
    fixed_cost_per_day: float = 0.0


@dataclass(frozen=True)
class CostParams:
    """
    Maliyet modeli parametreleri — backend'deki `cost_parameters` satırı.

    Kod değişmeden fiyat değişince sonuç değişsin diye her istekte gelir
    (mimari §9).
    """

    fuel_price_per_l: float
    driver_cost_per_hour: float
    priority_penalty: float = 0.0
    # TL / saat: zaman aralığının dışında kalınan her saat (erken ya da geç).
    time_window_penalty: float = 0.0
    # TL / saat: kuryeler arası iş yükü farkı (en uzun - en kısa vardiya).
    fairness_penalty: float = 0.0


@dataclass(frozen=True)
class Problem:
    depot_node_id: int
    stops: tuple[Stop, ...]
    vehicles: tuple[Vehicle, ...]
    distance: np.ndarray      # float64[n+1, n+1] — metre, inf = yol yok
    duration: np.ndarray      # float64[n+1, n+1] — saniye
    # None: maliyet modeli yok, amaç toplam mesafedir (Faz 2 davranışı).
    costs: CostParams | None = None
    # Çalışma günü: rota süresi (yol + teslim + depoya dönüş) bunu aşamaz. None: sınır yok.
    max_duration_s: float | None = None
    # Araçların yola çıktığı düğüm; None ise depo. Dönüş her zaman depoya.
    start_node_id: int | None = None
    # RouteWise'ın küçülttüğü şey: COST = TL maliyet (+ öncelik cezası), TIME = toplam
    # rota süresi (eşitlikte ucuz olan), BALANCED = ikisi birlikte. Diğer algoritmalar
    # hedeften etkilenmez.
    goal: str = "COST"
    # BALANCED için ölçek: (maliyet, süre) referansları. Amaç maliyet/ref_maliyet +
    # süre/ref_süre olur. RouteWise süre referansını rakiplerin en kısa süresinin
    # COST_PRIORITY katı alır: %1 maliyet = %2 süre (fiyat öncelikli).
    balance: tuple[float, float] | None = None
    # Adil iş yükü: bir kuryenin alabileceği en fazla durak (sert kısıt). None: sınır yok.
    max_stops_per_route: int | None = None
    # Mola (İş Kanunu md. 68): teslim bitişi `break_at_s`'e ulaşan ilk duraktan sonra
    # `break_s` saniye mola. Süreye ve ETA'ya eklenir, sürücü ücretine eklenmez
    # (ara dinlenme çalışma süresinden sayılmaz). None/0: mola yok.
    break_at_s: float | None = None
    break_s: float = 0.0
    # Saate göre trafik (geçmiş teslimatlardan öğrenilmiş): günün her saati (0-23) için
    # serbest akış süresinin çarpanı. Bir bacak, başladığı saatin çarpanıyla uzar.
    # None: serbest akış — bugünkü davranış, hızlı yollar aynen kalır.
    traffic: tuple[float, ...] | None = None
    # Rotanın çıkış anı, yerel gece yarısından saniye: saat 0 burada başlar, çarpanın
    # saatini bulmak için. Trafik yoksa kullanılmaz.
    day_start_s: float = 0.0
    # Sert zaman aralığı (VRPTW): aralık başından önce varan araç bekler (bekleme
    # süreye ve sürücü ücretine yazılır), aralık sonundan sonra varmak olursuzdur.
    # False: esnek aralık (ceza) — günlük planlamanın davranışı.
    hard_windows: bool = False
    # Fiyat bütçesi (TL): çözümün fiyatı (para = yakıt + sürücü + sabit gider, artı adil
    # iş yükü cezası; saat aralığı ve öncelik cezası hariç) bunu aşamaz. Bütçenin
    # üstündeki çözüm yalnızca fiyatını artırmayan hamle yapabilir; böylece arama
    # bütçeye iner ve bir daha çıkmaz. None: bütçe yok.
    money_cap: float | None = None

    def with_goal(self, goal: str, balance: tuple[float, float] | None = None) -> Problem:
        if goal == self.goal and balance == self.balance:
            return self
        return replace(self, goal=goal, balance=balance)

    @property
    def size(self) -> int:
        """Durak sayısı (depo hariç)."""
        return len(self.stops)

    def stop(self, index: int) -> Stop:
        """Problem indeksinden (1..n) durağa."""
        # Açık sınır kontrolü: stop(0) aksi halde stops[-1]'i, yani son durağı
        # sessizce döndürür ve depo bir kargo gibi yük taşır görünür.
        if not 1 <= index <= len(self.stops):
            raise IndexError(f"durak indeksi 1..{len(self.stops)} olmalı, {index} geldi")
        return self.stops[index - 1]

    # --- sıcak yol: yerel arama ve SA amaç fonksiyonunu çok kez çağırır ---
    # numpy skalerine Python döngüsünden erişmek düz listeden belirgin yavaştır.

    @cached_property
    def dist_rows(self) -> list[list[float]]:
        return self.distance.tolist()

    @cached_property
    def dur_rows(self) -> list[list[float]]:
        return self.duration.tolist()

    @cached_property
    def demand(self) -> list[float]:
        """Problem indeksiyle; 0 (depo) için 0."""
        return [0.0, *(s.demand_kg for s in self.stops)]

    @cached_property
    def service(self) -> list[float]:
        return [0.0, *(s.service_time_s for s in self.stops)]

    @cached_property
    def priority(self) -> list[int]:
        return [0, *(s.priority for s in self.stops)]

    @cached_property
    def window_lo(self) -> list[float]:
        """Problem indeksiyle aralık başı; sınırsız -inf."""
        return [-math.inf, *(-math.inf if s.window_start_s is None else s.window_start_s for s in self.stops)]

    @cached_property
    def window_hi(self) -> list[float]:
        return [math.inf, *(math.inf if s.window_end_s is None else s.window_end_s for s in self.stops)]

    @cached_property
    def has_windows(self) -> bool:
        return any(s.window_start_s is not None or s.window_end_s is not None for s in self.stops)

    @property
    def has_break(self) -> bool:
        return self.break_at_s is not None and self.break_s > 0

    @property
    def has_traffic(self) -> bool:
        return self.traffic is not None

    @cached_property
    def timed(self) -> bool:
        """Varış saatine bağlı bir şey var mı (aralık, mola, trafik): hızlı yol kullanılamaz."""
        return self.has_windows or self.has_break or self.has_traffic

    @cached_property
    def waits(self) -> bool:
        """Sert aralıkta erken varış beklemesi rota süresini değiştirir."""
        return self.hard_windows and self.has_windows

    def factor_at(self, clock: float) -> float:
        """Çıkıştan `clock` saniye sonra başlayan bacağın trafik çarpanı; trafik yoksa 1."""
        if self.traffic is None:
            return 1.0
        return self.traffic[int((self.day_start_s + clock) // 3600) % 24]

    def travel_s(self, a: int, b: int, clock: float) -> float:
        """a'dan b'ye, çıkıştan `clock` saniye sonra yola çıkınca yol süresi."""
        t = self.dur_rows[a][b]
        if self.traffic is None:
            return t
        return t * self.traffic[int((self.day_start_s + clock) // 3600) % 24]

    # Granüler komşuluk: yerel arama bir durağı yalnızca en yakın K durağın (ve
    # deponun) yanına taşımayı dener. Uzak bir noktanın yanına taşımak neredeyse
    # hiç iyileştirme getirmez ama aday sayısını n² mertebesinde büyütür.
    granular_k: ClassVar[int] = 12

    @cached_property
    def near(self) -> list[frozenset[int]]:
        """Problem indeksiyle: i -> en yakın K durak + depo. Ölçü iki yönün toplamı (asimetrik matris)."""
        d = self.dist_rows
        n = self.size
        out: list[frozenset[int]] = [frozenset(range(n + 1))]          # depo için kısıt yok
        for i in range(1, n + 1):
            others = sorted((j for j in range(1, n + 1) if j != i), key=lambda j: (d[i][j] + d[j][i], j))
            out.append(frozenset([DEPOT, *others[:self.granular_k]]))
        return out

    def reachable(self, a: int, b: int) -> bool:
        return math.isfinite(self.distance[a, b]) and math.isfinite(self.duration[a, b])

    @classmethod
    def from_node_matrix(
        cls,
        node_ids: Sequence[int],
        distance_m: Sequence[Sequence[float | None]],
        duration_s: Sequence[Sequence[float | None]],
        depot_node_id: int,
        stops: Sequence[Stop],
        vehicles: Sequence[Vehicle],
        costs: CostParams | None = None,
        max_duration_s: float | None = None,
        start_node_id: int | None = None,
        goal: str = "COST",
        max_stops_per_route: int | None = None,
        break_at_s: float | None = None,
        break_s: float = 0.0,
        traffic: Sequence[float] | None = None,
        day_start_s: float = 0.0,
        hard_windows: bool = False,
    ) -> Problem:
        """
        Düğüm sıralı matristen problem indeksli matrise.

        `start_node_id` verilirse 0 indeksinin satırı o düğümden, sütunu depodan
        alınır: 0 -> x "kuryenin bulunduğu yerden x'e", x -> 0 "x'ten depoya".
        """
        pos = {int(n): i for i, n in enumerate(node_ids)}
        stop_pos = [pos[s.node_id] for s in stops]
        start = depot_node_id if start_node_id is None else start_node_id
        rows = np.array([pos[start], *stop_pos], dtype=np.int64)
        cols = np.array([pos[depot_node_id], *stop_pos], dtype=np.int64)
        return cls(
            depot_node_id=depot_node_id,
            stops=tuple(stops),
            vehicles=tuple(vehicles),
            distance=_to_array(distance_m)[np.ix_(rows, cols)],
            duration=_to_array(duration_s)[np.ix_(rows, cols)],
            costs=costs,
            max_duration_s=max_duration_s,
            start_node_id=start_node_id,
            goal=goal,
            max_stops_per_route=max_stops_per_route,
            break_at_s=break_at_s,
            break_s=break_s,
            traffic=None if traffic is None else tuple(float(f) for f in traffic),
            day_start_s=day_start_s,
            hard_windows=hard_windows,
        )


@dataclass
class Route:
    vehicle: Vehicle
    stops: list[int] = field(default_factory=list)   # problem indeksleri, depo hariç


@dataclass
class Solution:
    algorithm: str
    routes: list[Route]
    computation_time_ms: float = 0.0


def _to_array(rows: Sequence[Sequence[float | None]]) -> np.ndarray:
    """null -> inf."""
    return np.array([[math.inf if v is None else float(v) for v in r] for r in rows],
                    dtype=float)
