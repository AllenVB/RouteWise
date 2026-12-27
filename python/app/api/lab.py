"""
Laboratuvar uçları — backend tarafından çağrılır, dışarıya açılmaz.

  GET  /internal/lab/instances    standart test örnekleri ve en iyi bilinen çözümleri
  GET  /internal/lab/results      hazır deney sonuçları (`python -m app.lab.suite`)
  POST /internal/lab/solve        tek örnek, tek yöntem — canlı koşu (hızlı bütçe)
  POST /internal/lab/robustness   tek plan, Monte Carlo dayanıklılık

Canlı koşu her zaman hızlı bütçeyle çalışır (birkaç saniye): tam bütçe Solomon
örneklerinde dakikayı bulur ve backend'in okuma zaman aşımını aşar. Tam bütçeli
sonuçlar hazır sonuç dosyasındadır.
"""

from __future__ import annotations

import logging

from fastapi import APIRouter, HTTPException, Response

from ..lab import instances as I
from ..lab.methods import QUICK_BUDGET, run
from ..lab.robustness import Noise, buffered, simulate
from ..lab.suite import RESULTS
from ..schemas.lab import (
    InstanceOut,
    LabRobustnessRequest,
    LabRobustnessResponse,
    LabSolveRequest,
    LabSolveResponse,
)
from ..vrp.model import InfeasibleError
from ..vrp.objective import late_stops

log = logging.getLogger(__name__)
router = APIRouter(prefix="/internal/lab", tags=["servisler arası"])


def _instance(name: str) -> I.Instance:
    try:
        return I.get(name)
    except KeyError as e:
        raise HTTPException(status_code=404, detail={"code": "LAB_INSTANCE_NOT_FOUND", "message": str(e)}) from e


@router.get("/instances", response_model=list[InstanceOut], response_model_by_alias=True)
def lab_instances() -> list[InstanceOut]:
    return [InstanceOut(name=i.name, family=i.family, group=i.group, customers=i.customers, capacity=i.capacity,
                        bks_distance=i.bks_distance, bks_vehicles=i.bks_vehicles, bks_optimal=i.bks_optimal)
            for i in I.catalog()]


@router.get("/results")
def lab_results() -> Response:
    """Hazır sonuç dosyası olduğu gibi (JSON); henüz üretilmediyse 404."""
    if not RESULTS.exists():
        raise HTTPException(status_code=404, detail={
            "code": "LAB_RESULTS_MISSING", "message": "Hazır sonuç yok: python -m app.lab.suite ile üretilir."})
    return Response(content=RESULTS.read_bytes(), media_type="application/json")


@router.post("/solve", response_model=LabSolveResponse, response_model_by_alias=True)
def lab_solve(req: LabSolveRequest) -> LabSolveResponse:
    inst = _instance(req.instance)
    problem = I.to_problem(inst, hard_windows=req.hard_windows)
    base = dict(instance=inst.name, family=inst.family, method=req.method, budget=QUICK_BUDGET.name,
                bks_distance=inst.bks_distance, bks_vehicles=inst.bks_vehicles, bks_optimal=inst.bks_optimal,
                coords=list(inst.coords))
    try:
        r = run(problem, req.method, req.seed, QUICK_BUDGET)
    except InfeasibleError as e:
        return LabSolveResponse(**base, seed=None, feasible=False, error=str(e))
    distance = I.distance_of(inst, r.routes)
    late = None
    if inst.family == I.VRPTW and not req.hard_windows:
        hard = I.to_problem(inst, hard_windows=True)
        late = sum(len(late_stops(hard, route)) for route in r.routes)
    weights = None if r.alns is None else {**r.alns.destroy_weights, **r.alns.repair_weights}
    log.info("lab: %s %s tohum %s -> %.1f (%d araç, %.0f ms)", inst.name, req.method, r.seed, distance,
             r.vehicles, r.time_ms)
    return LabSolveResponse(
        **base, seed=r.seed, feasible=True, distance=round(distance, 2),
        gap_pct=round(I.gap_pct(distance, inst.bks_distance), 3), vehicles=r.vehicles,
        objective=round(r.objective, 2), computation_time_ms=round(r.time_ms, 1), late_stops=late,
        routes=[route for route in r.routes if route],
        operator_weights=None if weights is None else {k: round(v, 3) for k, v in weights.items()},
    )


@router.post("/robustness", response_model=LabRobustnessResponse, response_model_by_alias=True)
def lab_robustness(req: LabRobustnessRequest) -> LabRobustnessResponse:
    inst = _instance(req.instance)
    problem = I.to_problem(inst)
    noise = Noise(travel_cv=req.travel_cv, service_cv=req.service_cv, day_cv=req.day_cv, samples=req.samples)
    try:
        r = run(buffered(problem, req.buffer), req.method, req.seed, QUICK_BUDGET)
    except InfeasibleError as e:
        return LabRobustnessResponse(instance=inst.name, method=req.method, buffer=req.buffer, feasible=False,
                                     error=str(e), samples=req.samples)
    rob = simulate(problem, r.routes, noise, seed=req.seed)
    return LabRobustnessResponse(
        instance=inst.name, method=req.method, buffer=req.buffer, feasible=True,
        distance=round(I.distance_of(inst, r.routes), 2), vehicles=r.vehicles,
        samples=rob.samples, windowed_stops=rob.windowed_stops,
        on_time_pct=_r(rob.on_time_pct), days_with_late_pct=_r(rob.days_with_late_pct),
        mean_late_s=_r(rob.mean_late_s), overtime_pct=_r(rob.overtime_pct),
        makespan_mean_s=_r(rob.makespan_mean_s), makespan_p95_s=_r(rob.makespan_p95_s),
        planned_makespan_s=_r(rob.planned_makespan_s),
    )


def _r(x: float | None) -> float | None:
    return None if x is None else round(x, 2)

