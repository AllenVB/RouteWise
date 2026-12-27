"""
Laboratuvar deney paketi — hazır sonuçları üretir (`results/lab-results.json`).

    python -m app.lab.suite [--seeds 3] [--workers 3] [--quick] [--only cvrp,vrptw,...]

Deneyler:
  - cvrp       Augerat A seti, 7 yöntem: optimuma uzaklık (A setinin hepsi kanıtlı optimum)
  - vrptw      Solomon 100 müşteri, sert aralık: araç sayısı ve mesafe, en iyi bilinene göre
  - ablation   RouteWise'ın her parçası kapatılarak (CVRP), tam RouteWise'a göre kayıp
  - fleet      filo büyüklüğünün etkisi: en iyi bilinen + 1 araç ile sınırsız filo (CVRP)
  - windows    sert ve esnek zaman aralığı modeli, her Solomon grubundan bir örnek
  - robustness Monte Carlo: tamponsuz ve tamponlu plan, 1000 simüle gün
  - exact      kesin yöntemler: dal-sınır (DFS) ile Held-Karp'ın süresi, aynı optimum

Anlamlılık: eşleştirilmiş Wilcoxon ve t-testi (`analysis.significance`), örnek başına
tohumların medyanıyla. Tekrar üretilebilirlik: tohumlar 1..seeds, bütçe iterasyon
sayısıdır; aynı komut aynı rotaları verir. Süreler makineye bağlıdır ve paralel koşuda
(--workers) birbirini etkiler; yalnızca büyüklük sırası olarak okunmalıdır.

Yarım kalan koşu sürdürülebilir: her görev sonucu önbellek dosyasına satır olarak
yazılır (`--cache`), aynı görev ikinci kez koşmaz.
"""

from __future__ import annotations

import argparse
import json
import re
import statistics
import time
from collections import defaultdict
from collections.abc import Iterable
from concurrent.futures import ProcessPoolExecutor
from dataclasses import asdict
from datetime import UTC, datetime
from pathlib import Path

from ..analysis.significance import paired_test
from ..pathfinding.base import Timer
from ..vrp.exhaustive import exhaustive_tour
from ..vrp.held_karp import held_karp_tour
from ..vrp.model import Problem, Vehicle
from ..vrp.objective import late_stops, walk
from . import instances as I
from .methods import ABLATIONS, ALNS, BUDGETS, FULL_BUDGET, METHODS, ROUTEWISE, SEEDED, TABU, run
from .robustness import Noise, buffered, simulate

RESULTS = Path(__file__).parent / "results" / "lab-results.json"
EXPERIMENTS = ("cvrp", "vrptw", "ablation", "fleet", "windows", "robustness", "exact")
WINDOW_SAMPLES = ("c101", "c201", "r101", "r201", "rc101", "rc201")
ROBUST_SAMPLES = ("c101", "r101", "rc101", "r201")
BUFFERS = (0.0, 0.1, 0.2, 0.3)
ROBUST_NOISE = Noise(travel_cv=0.25, service_cv=0.4, day_cv=0.1, samples=1000)


# --- görevler (süreç havuzunda koşar; argüman ve sonuç düz veri) ---

def _task(spec: dict) -> dict:
    kind = spec["kind"]
    inst = I.get(spec["instance"])
    budget = BUDGETS[spec["budget"]]
    seed = spec.get("seed", 0)
    if kind == "solve":
        p = I.to_problem(inst, hard_windows=spec.get("hard", True), fleet=spec.get("fleet"))
        variant = ABLATIONS[spec.get("variant", "FULL")]
        try:
            r = run(p, spec["method"], seed, budget, variant)
        except Exception as e:      # noqa: BLE001 — olursuz kurulum da sonuçtur, kaydedilir
            return {**spec, "feasible": False, "error": f"{type(e).__name__}: {e}"[:300]}
        out = {**spec, "feasible": True, "objective": r.objective, "distance": I.distance_of(inst, r.routes),
               "vehicles": r.vehicles, "timeMs": r.time_ms, "unassigned": len(r.unassigned)}
        if not spec.get("hard", True):
            # Esnek modelde aralık dışı kalan duraklar: sert modelde olursuz olurdu.
            hp = I.to_problem(inst, hard_windows=True)
            out["lateStops"] = sum(len(late_stops(hp, route)) for route in r.routes)
            out["windowViolation"] = sum(walk(p, route).window_violation_s for route in r.routes)
        if r.alns is not None:
            out["alnsWeights"] = {**r.alns.destroy_weights, **r.alns.repair_weights}
        return out
    if kind == "robust":
        p = I.to_problem(inst)
        try:
            r = run(buffered(p, spec["buffer"]), ROUTEWISE, seed, budget)
        except Exception as e:      # noqa: BLE001 — tampon filoya sığmıyorsa bu da sonuçtur
            return {**spec, "feasible": False, "error": f"{type(e).__name__}: {e}"[:300]}
        rob = simulate(p, r.routes, ROBUST_NOISE, seed=seed)
        return {**spec, "feasible": True, "distance": I.distance_of(inst, r.routes), "vehicles": r.vehicles,
                **asdict(rob)}
    raise ValueError(kind)


def _key(spec: dict) -> str:
    return json.dumps(spec, sort_keys=True)


def _run_all(specs: list[dict], workers: int, cache: Path) -> list[dict]:
    done: dict[str, dict] = {}
    if cache.exists():
        for line in cache.read_text(encoding="utf-8").splitlines():
            row = json.loads(line)
            done[_key(row["spec"])] = row["result"]
    todo = [s for s in specs if _key(s) not in done]
    print(f"{len(specs)} görev, {len(specs) - len(todo)} önbellekte, {len(todo)} koşacak", flush=True)
    cache.parent.mkdir(parents=True, exist_ok=True)
    started = time.time()
    with cache.open("a", encoding="utf-8") as f, ProcessPoolExecutor(max_workers=workers) as pool:
        for k, (spec, result) in enumerate(zip(todo, pool.map(_task, todo), strict=True), 1):
            done[_key(spec)] = result
            f.write(json.dumps({"spec": spec, "result": result}) + "\n")
            f.flush()
            if k % 20 == 0 or k == len(todo):
                print(f"  {k}/{len(todo)} ({time.time() - started:.0f} sn)", flush=True)
    return [done[_key(s)] for s in specs]


# --- özetler ---

_SNAKE = re.compile(r"^[a-z][a-z0-9]*(_[a-z0-9]+)+$")


def camel(value):
    """
    Dataclass'lardan (asdict) gelen snake_case alan adlarını camelCase yapar; API ile aynı.
    Yalnızca küçük harfli adlar çevrilir: GREEDY_NN, NO_MULTI_START gibi yöntem adları ve
    örnek adları veri anahtarıdır, olduğu gibi kalır.
    """
    if isinstance(value, dict):
        return {(_to_camel(k) if isinstance(k, str) and _SNAKE.match(k) else k): camel(v) for k, v in value.items()}
    if isinstance(value, list):
        return [camel(v) for v in value]
    return value


def _to_camel(key: str) -> str:
    head, *rest = key.split("_")
    return head + "".join(part.capitalize() for part in rest)


def _median(xs: Iterable[float]) -> float | None:
    xs = list(xs)
    return statistics.median(xs) if xs else None


def _per_instance(rows: list[dict], label: str = "method") -> dict[str, dict[str, list[dict]]]:
    out: dict[str, dict[str, list[dict]]] = defaultdict(lambda: defaultdict(list))
    for r in rows:
        out[r["instance"]][r[label]].append(r)
    return out


def _summarize(rows: list[dict], label: str, labels: Iterable[str], reference: str | None) -> dict:
    """Örnek × yöntem tablosu (tohum medyanı), yöntem özeti ve eşleştirilmiş testler."""
    table = []
    by = _per_instance(rows, label)
    labels = list(labels)
    for name, groups in by.items():
        inst = I.get(name)
        row = {"instance": name, "group": inst.group, "customers": inst.customers,
               "bksDistance": inst.bks_distance, "bksVehicles": inst.bks_vehicles, "bksOptimal": inst.bks_optimal,
               "results": {}}
        for m in labels:
            runs = [r for r in groups.get(m, []) if r.get("feasible")]
            if not runs:
                row["results"][m] = {"feasible": False, "error": next((r.get("error") for r in groups.get(m, [])), None)}
                continue
            dist = [r["distance"] for r in runs]
            row["results"][m] = {
                "feasible": True,
                "objective": _median(r["objective"] for r in runs),
                "distance": _median(dist),
                "distanceMin": min(dist), "distanceMax": max(dist),
                "gapPct": I.gap_pct(_median(dist), inst.bks_distance),
                "vehicles": _median(r["vehicles"] for r in runs),
                "timeMs": _median(r["timeMs"] for r in runs),
                "runs": len(runs),
            }
        table.append(row)

    summary = {}
    for m in labels:
        cells = [t["results"][m] for t in table]
        ok = [c for c in cells if c["feasible"]]
        # Solomon'da sıralama önce araç sayısıdır: en iyi bilinenden çok araçla daha kısa yol "ulaşmak" sayılmaz.
        paired = [(t["bksVehicles"], t["results"][m]) for t in table if t["results"][m]["feasible"]]
        extra = [c["vehicles"] - v for v, c in paired if v is not None]
        at_bks = sum(1 for v, c in paired if c["gapPct"] <= 1e-6 and (v is None or c["vehicles"] <= v))
        best_count = 0
        for t in table:
            feas = {k: v for k, v in t["results"].items() if v["feasible"]}
            if m in feas and feas[m]["objective"] <= min(v["objective"] for v in feas.values()) + 1e-6:
                best_count += 1
        summary[m] = {
            "feasible": len(ok), "instances": len(cells),
            "meanGapPct": statistics.fmean(c["gapPct"] for c in ok) if ok else None,
            "medianGapPct": _median(c["gapPct"] for c in ok),
            "atBks": at_bks,
            "best": best_count,
            "meanVehicles": statistics.fmean(c["vehicles"] for c in ok) if ok else None,
            "meanExtraVehicles": statistics.fmean(extra) if extra else None,
            "medianTimeMs": _median(c["timeMs"] for c in ok),
        }

    tests = []
    pairs = [(reference, m) for m in labels if m != reference] if reference else []
    if label == "method":
        pairs += [(ALNS, ROUTEWISE), (ALNS, TABU), (TABU, ROUTEWISE)]
    pairs = [(c, r) for c, r in pairs if c in labels and r in labels]
    for cand, ref in pairs:
        both = [t for t in table if t["results"][cand]["feasible"] and t["results"][ref]["feasible"]]
        if len(both) < 2:
            continue
        test = paired_test([t["results"][cand]["objective"] for t in both],
                           [t["results"][ref]["objective"] for t in both])
        tests.append({"candidate": cand, "reference": ref, **asdict(test)})
    return {"instances": table, "summary": summary, "tests": tests}


def _alns_weights(rows: list[dict]) -> dict[str, float]:
    weights = [r["alnsWeights"] for r in rows if r.get("alnsWeights")]
    if not weights:
        return {}
    keys = weights[0].keys()
    return {k: statistics.fmean(w[k] for w in weights) for k in keys}


def _exact() -> list[dict]:
    """Aynı tek araç turu, iki kesin yöntem: n = 5..10 ikisi, 11..18 yalnızca Held-Karp."""
    inst = I.get("A-n80-k10")
    full = I.to_problem(inst)
    out = []
    for n in range(5, 19):
        p = Problem(depot_node_id=0, stops=full.stops[:n], vehicles=(Vehicle(1, 1e9),),
                    distance=full.distance[:n + 1, :n + 1], duration=full.duration[:n + 1, :n + 1])
        stops = list(range(1, n + 1))
        row: dict = {"stops": n}
        with Timer() as t:
            dp = held_karp_tour(p, p.vehicles[0], stops)
        row.update(heldKarpMs=t.ms, heldKarpStates=dp.states, objective=dp.objective)
        if n <= 10:
            with Timer() as t:
                ex = exhaustive_tour(p, p.vehicles[0], stops)
            if abs(ex.objective - dp.objective) > 1e-6:
                raise RuntimeError(f"kesin yöntemler ayrıştı (n={n})")
            row.update(dfsMs=t.ms, dfsExplored=ex.explored)
        out.append(row)
    return out


def build(experiments: Iterable[str], seeds: int, workers: int, budget_name: str, cache: Path) -> dict:
    experiments = list(experiments)
    seed_list = list(range(1, seeds + 1))
    cvrp = [i.name for i in I.catalog() if i.family == I.CVRP]
    vrptw = [i.name for i in I.catalog() if i.family == I.VRPTW]

    def solves(names: list[str], methods: Iterable[str], **extra) -> list[dict]:
        out = []
        for name in names:
            for m in methods:
                for s in (seed_list if m in SEEDED else [0]):
                    out.append({"kind": "solve", "instance": name, "method": m, "seed": s,
                                "budget": budget_name, **extra})
        return out

    specs: dict[str, list[dict]] = {}
    if "cvrp" in experiments:
        specs["cvrp"] = solves(cvrp, METHODS)
    if "vrptw" in experiments:
        specs["vrptw"] = solves(vrptw, METHODS)
    if "ablation" in experiments:
        specs["ablation"] = [{**s, "variant": v} for v in ABLATIONS for s in solves(cvrp, [ROUTEWISE])]
    if "fleet" in experiments:
        specs["fleet"] = [{**s, "fleet": I.get(s["instance"]).customers, "fleetLabel": "unlimited"}
                          for s in solves(cvrp, [ROUTEWISE, ALNS])]
    if "windows" in experiments:
        specs["windows"] = solves(list(WINDOW_SAMPLES), [ROUTEWISE], hard=True) + \
            solves(list(WINDOW_SAMPLES), [ROUTEWISE], hard=False)
    if "robustness" in experiments:
        specs["robustness"] = [{"kind": "robust", "instance": n, "buffer": b, "seed": 1, "budget": budget_name}
                               for n in ROBUST_SAMPLES for b in BUFFERS]

    flat = [s for group in specs.values() for s in group]
    results = _run_all(flat, workers, cache)
    by_key = {_key(s): r for s, r in zip(flat, results, strict=True)}

    def rows(name: str) -> list[dict]:
        return [by_key[_key(s)] for s in specs.get(name, [])]

    out: dict = {
        "generatedAt": datetime.now(UTC).isoformat(timespec="seconds"),
        "budget": budget_name, "seeds": seed_list,
        "budgets": {"annealIterations": BUDGETS[budget_name].anneal.iterations,
                    "alnsIterations": BUDGETS[budget_name].alns.iterations,
                    "tabuIterations": BUDGETS[budget_name].tabu.iterations,
                    "tabuCandidates": BUDGETS[budget_name].tabu.candidates},
        "vehicleWeight": I.VEHICLE_WEIGHT, "fleetSlack": I.FLEET_SLACK,
    }
    if "cvrp" in specs:
        out["cvrp"] = {**_summarize(rows("cvrp"), "method", METHODS, ROUTEWISE),
                       "alnsWeights": _alns_weights(rows("cvrp"))}
    if "vrptw" in specs:
        out["vrptw"] = {**_summarize(rows("vrptw"), "method", METHODS, ROUTEWISE),
                        "alnsWeights": _alns_weights(rows("vrptw"))}
    if "ablation" in specs:
        out["ablation"] = _summarize(rows("ablation"), "variant", ABLATIONS, "FULL")
    if "fleet" in specs:
        limited = [r for r in rows("cvrp") if r["method"] in (ROUTEWISE, ALNS)]
        unlimited = rows("fleet")
        out["fleet"] = {
            "limited": _summarize(limited, "method", [ROUTEWISE, ALNS], None)["summary"],
            "unlimited": _summarize(unlimited, "method", [ROUTEWISE, ALNS], None)["summary"],
        }
    if "windows" in specs:
        w = rows("windows")
        out["windows"] = [
            {"instance": n, "model": "hard" if hard else "soft",
             "distance": _median(r["distance"] for r in w if r["instance"] == n and r["hard"] == hard and r["feasible"]),
             "vehicles": _median(r["vehicles"] for r in w if r["instance"] == n and r["hard"] == hard and r["feasible"]),
             "lateStops": _median(r.get("lateStops", 0) for r in w if r["instance"] == n and r["hard"] == hard
                                  and r["feasible"]),
             "windowViolation": _median(r.get("windowViolation", 0.0) for r in w
                                        if r["instance"] == n and r["hard"] == hard and r["feasible"]),
             "bksDistance": I.get(n).bks_distance, "bksVehicles": I.get(n).bks_vehicles}
            for n in WINDOW_SAMPLES for hard in (True, False)]
    if "robustness" in specs:
        out["robustness"] = {"noise": asdict(ROBUST_NOISE), "rows": rows("robustness")}
    if "exact" in experiments:
        out["exact"] = _exact()
    return camel(out)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--seeds", type=int, default=3)
    ap.add_argument("--workers", type=int, default=3)
    ap.add_argument("--quick", action="store_true", help="canlı koşu bütçesi (hızlı deneme)")
    ap.add_argument("--only", default=",".join(EXPERIMENTS))
    ap.add_argument("--cache", type=Path, default=Path("/tmp/routewise-lab-cache.jsonl"))
    ap.add_argument("--out", type=Path, default=RESULTS)
    args = ap.parse_args()
    budget = "quick" if args.quick else FULL_BUDGET.name
    data = build(args.only.split(","), args.seeds, args.workers, budget, args.cache)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(data, ensure_ascii=False, indent=1, allow_nan=False), encoding="utf-8")
    print(f"yazıldı: {args.out}")


if __name__ == "__main__":
    main()

