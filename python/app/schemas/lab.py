"""`/internal/lab/*` istek/yanıt modelleri — algoritma laboratuvarı."""

from __future__ import annotations

from typing import Literal

from pydantic import Field

from ..lab.methods import METHODS
from .base import CamelModel

LabMethod = Literal["NAIVE", "GREEDY_NN", "SAVINGS", "CLUSTER", "TABU", "ALNS", "ROUTEWISE"]
assert set(LabMethod.__args__) == set(METHODS)  # type: ignore[attr-defined]

MAX_SAMPLES = 2_000


class InstanceOut(CamelModel):
    name: str
    family: Literal["CVRP", "VRPTW"]
    group: str
    customers: int
    capacity: float
    bks_distance: float
    bks_vehicles: int | None
    bks_optimal: bool


class LabSolveRequest(CamelModel):
    instance: str
    method: LabMethod
    seed: int = Field(1, ge=0, le=2**31 - 1)
    hard_windows: bool = Field(True, description="Solomon: sert (bekleme + geç varış yasak) ya da esnek aralık.")


class LabSolveResponse(CamelModel):
    instance: str
    family: str
    method: str
    seed: int | None
    budget: str
    feasible: bool
    error: str | None = None
    distance: float | None = None
    gap_pct: float | None = Field(None, description="En iyi bilinen çözüme göre mesafe farkı (%).")
    vehicles: int | None = None
    objective: float | None = None
    computation_time_ms: float | None = None
    late_stops: int | None = Field(None, description="Esnek modelde aralık sonundan sonra varılan durak sayısı.")
    bks_distance: float
    bks_vehicles: int | None
    bks_optimal: bool
    coords: list[tuple[float, float]] = Field(..., description="0 depo, 1..n müşteri — düzlem koordinatı.")
    routes: list[list[int]] = Field(default_factory=list, description="Kullanılan araçların müşteri sırası.")
    operator_weights: dict[str, float] | None = Field(None, description="ALNS: operatörlerin son ağırlığı.")


class LabRobustnessRequest(CamelModel):
    instance: str
    method: LabMethod = "ROUTEWISE"
    seed: int = Field(1, ge=0, le=2**31 - 1)
    buffer: float = Field(0.0, ge=0.0, le=0.5, description="Plan süreleri (1 + tampon) ile yapılır.")
    travel_cv: float = Field(0.25, ge=0.0, le=1.0)
    service_cv: float = Field(0.4, ge=0.0, le=1.5)
    day_cv: float = Field(0.1, ge=0.0, le=0.5)
    samples: int = Field(1_000, ge=50, le=MAX_SAMPLES)


class LabRobustnessResponse(CamelModel):
    instance: str
    method: str
    buffer: float
    feasible: bool
    error: str | None = None
    distance: float | None = None
    vehicles: int | None = None
    samples: int
    windowed_stops: int | None = None
    on_time_pct: float | None = None
    days_with_late_pct: float | None = None
    mean_late_s: float | None = None
    overtime_pct: float | None = None
    makespan_mean_s: float | None = None
    makespan_p95_s: float | None = None
    planned_makespan_s: float | None = None
