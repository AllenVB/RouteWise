"""
`/internal/optimize` uç testleri — backend ile sözleşme.

Graf gerekmez: matris istekle gelir. TestClient bağlam yöneticisiz kurulur,
böylece açılışta graf yükleme (lifespan) çalışmaz.
"""

from __future__ import annotations

import math

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import app
from app.schemas.optimize import MatrixIn

client = TestClient(app)

# Düğüm -> x konumu (x100 m). Depo 10; kargolar: 501@13 (x=5), 502@11 (x=1), 503@12 (x=3)
X = {10: 0, 11: 1, 12: 3, 13: 5, 14: 6}   # 14: kuryenin yoldaki konumu (yeniden rotalama)
VARSAYILAN = (10, 11, 12, 13)


def matris(dugumler=None, *, kopuk=()):
    """Doğru üzerinde mesafe; `kopuk` düğümlerine giden ve onlardan gelen yol yok."""
    ids = sorted(dugumler or VARSAYILAN)

    def hucre(a, b, olcek):
        if a != b and (a in kopuk or b in kopuk):
            return None
        return abs(X[a] - X[b]) * olcek

    return {
        "nodeIds": ids,
        "distanceM": [[hucre(a, b, 100.0) for b in ids] for a in ids],
        "durationS": [[hucre(a, b, 10.0) for b in ids] for a in ids],
    }


def istek(**degisen):
    govde = {
        "algorithm": "GREEDY_NN",
        "depotNodeId": 10,
        "stops": [
            {"id": 501, "nodeId": 13, "demandKg": 2.0},
            {"id": 502, "nodeId": 11, "demandKg": 3.0},
            {"id": 503, "nodeId": 12, "demandKg": 4.0},
        ],
        "vehicles": [{"id": 1, "capacityKg": 100.0}],
        "matrix": matris(),
    }
    govde.update(degisen)
    return govde


def post(govde):
    return client.post("/internal/optimize", json=govde)


# --- başarılı yol ---

def test_nn_sirasi_ve_baseline_birlikte_doner():
    r = post(istek())
    assert r.status_code == 200, r.text
    b = r.json()

    sonuc = b["result"]
    assert sonuc["algorithm"] == "GREEDY_NN"
    duraklar = sonuc["routes"][0]["stops"]
    assert [d["stopId"] for d in duraklar] == [502, 503, 501]
    assert [d["sequenceNo"] for d in duraklar] == [1, 2, 3]
    assert [d["distanceFromPrevM"] for d in duraklar] == [100.0, 200.0, 200.0]
    assert sonuc["routes"][0]["returnDistanceM"] == 500.0
    assert sonuc["totalDistanceM"] == 1000.0
    assert sonuc["vehicleCount"] == 1

    assert b["baseline"]["algorithm"] == "NAIVE"
    assert b["baseline"]["totalDistanceM"] == 1400.0     # 500 + 400 + 200 + 300
    assert b["unassigned"] == []


def test_durak_dugum_kimligi_yanitta_doner():
    """Backend geometri isteğini bu düğümlerle kurar."""
    duraklar = post(istek()).json()["result"]["routes"][0]["stops"]
    assert [d["nodeId"] for d in duraklar] == [11, 12, 13]


def test_toplam_sure_servis_suresini_icerir():
    stops = [{**s, "serviceTimeS": 60.0} for s in istek()["stops"]]
    rota = post(istek(stops=stops)).json()["result"]["routes"][0]
    assert rota["travelTimeS"] == 100.0
    assert rota["serviceTimeS"] == 180.0
    assert rota["totalDurationS"] == 280.0
    assert rota["totalLoadKg"] == 9.0


def test_naive_istenirse_gelis_sirasi():
    duraklar = post(istek(algorithm="NAIVE")).json()["result"]["routes"][0]["stops"]
    assert [d["stopId"] for d in duraklar] == [501, 502, 503]


def test_ulasilamayan_durak_rapor_edilir_rotaya_girmez():
    b = post(istek(matrix=matris(kopuk={13}))).json()
    assert b["unassigned"] == [{"stopId": 501, "reason": "UNREACHABLE"}]
    for cozum in (b["result"], b["baseline"]):
        assert 501 not in [d["stopId"] for d in cozum["routes"][0]["stops"]]


# --- iş kuralı: 409 ---

def test_kapasite_asilirsa_409():
    r = post(istek(vehicles=[{"id": 1, "capacityKg": 5.0}]))
    assert r.status_code == 409
    assert r.json()["detail"]["code"] == "NO_FEASIBLE_SOLUTION"
    assert "kapasite" in r.json()["detail"]["message"]


def test_hicbir_duraga_yol_yoksa_409():
    r = post(istek(matrix=matris(kopuk={11, 12, 13})))
    assert r.status_code == 409
    assert r.json()["detail"]["code"] == "NO_FEASIBLE_SOLUTION"


# --- biçimsiz girdi: 422 ---

@pytest.mark.parametrize("degisen", [
    pytest.param({"depotNodeId": 99}, id="depo-matriste-yok"),
    pytest.param({"stops": [{"id": 1, "nodeId": 77, "demandKg": 1.0}]}, id="durak-matriste-yok"),
    pytest.param({"stops": [{"id": 1, "nodeId": 11, "demandKg": 1.0},
                            {"id": 1, "nodeId": 12, "demandKg": 1.0}]}, id="tekrar-eden-kargo"),
    pytest.param({"stops": [{"id": 1, "nodeId": 11, "demandKg": 0}]}, id="sifir-yuk"),
    pytest.param({"stops": []}, id="bos-durak-listesi"),
    pytest.param({"vehicles": [{"id": 1, "capacityKg": 50.0},
                               {"id": 1, "capacityKg": 50.0}]}, id="tekrar-eden-arac"),
    pytest.param({"algorithm": "DFS_EXHAUSTIVE"}, id="henuz-yazilmamis-algoritma"),
    pytest.param({"randomSeed": -1}, id="negatif-tohum"),
])
def test_bicimsiz_girdi_422(degisen):
    assert post(istek(**degisen)).status_code == 422


def test_kare_olmayan_matris_422():
    m = matris()
    m["distanceM"] = m["distanceM"][:-1]
    assert post(istek(matrix=m)).status_code == 422


def test_negatif_mesafe_422():
    m = matris()
    m["distanceM"][0][1] = -5.0
    assert post(istek(matrix=m)).status_code == 422


def test_nan_mesafe_422():
    """
    Jackson NaN'ı varsayılan olarak "NaN" metni olarak yazar; pydantic bunu
    float('nan')'a çevirir. NaN karşılaştırmaları hep False döndüğü için en
    yakın komşu seçimini sessizce bozardı.
    """
    m = matris()
    m["distanceM"][0][1] = "NaN"
    assert post(istek(matrix=m)).status_code == 422


@pytest.mark.parametrize("deger", [math.nan, math.inf])
def test_matris_dogrulayicisi_nan_ve_sonsuzu_reddeder(deger):
    """Doğrudan model düzeyinde: hangi yoldan gelirse gelsin algoritmaya ulaşmaz."""
    m = matris()
    m["durationS"][1][2] = deger
    with pytest.raises(ValidationError, match="sonlu"):
        MatrixIn.model_validate(m)


# --- Faz 3 sözleşmesi ---

def test_vehicle_fuel_field_name_matches_backend_and_counts_in_cost():
    """
    Backend `fuelLPer100km` gönderir. Alias uyuşmazsaydı alan atılır, yakıt 0
    sayılırdı — bu gerçekten oldu; test aynı adla gönderip yakıtın maliyete
    girdiğini sınar.
    """
    govde = istek(
        vehicles=[{"id": 1, "capacityKg": 100.0, "fuelLPer100km": 10.0, "fixedCostPerDay": 0.0}],
        costParams={"fuelPricePerL": 50.0, "driverCostPerHour": 0.0, "priorityPenalty": 0.0},
    )
    sonuc = post(govde).json()["result"]
    # 1000 m (NN turu) × 10 L/100 km = 0,1 L × 50 TL = 5 TL
    assert sonuc["totalFuelL"] == pytest.approx(0.1)
    assert sonuc["totalCostTry"] == pytest.approx(5.0)


@pytest.mark.parametrize("degisen", [
    pytest.param({"vehicles": [{"id": 1, "capacityKg": 100.0, "fuelLPer100Km": 10.0}]}, id="yanlis-buyuk-harf"),
    pytest.param({"bilinmeyenAlan": 1}, id="ust-duzey-bilinmeyen"),
])
def test_unknown_field_is_rejected_not_silently_dropped(degisen):
    assert post(istek(**degisen)).status_code == 422


def test_routewise_returns_seed_and_reproduces_it():
    ilk = post(istek(algorithm="ROUTEWISE", iterations=500)).json()
    assert ilk["randomSeed"] is not None
    tekrar = post(istek(algorithm="ROUTEWISE", iterations=500, randomSeed=ilk["randomSeed"])).json()
    assert tekrar["result"]["routes"] == ilk["result"]["routes"]


# --- Faz 4: çalışma günü ve varış süreleri ---

def test_arrival_seconds_returned_per_stop():
    """NN sırası 502 (10 s), 503 (+20 s), 501 (+20 s); teslim süresi 0."""
    duraklar = post(istek()).json()["result"]["routes"][0]["stops"]
    assert [d["arrivalS"] for d in duraklar] == [10.0, 30.0, 50.0]


def test_stop_beyond_workday_is_excluded_with_reason():
    """501'e gidip dönmek 100 s; gün 90 s. Diğerleri (60 s) sığar."""
    b = post(istek(maxRouteDurationS=90)).json()
    assert b["unassigned"] == [{"stopId": 501, "reason": "EXCEEDS_WORKDAY"}]
    assert b["result"]["routes"][0]["totalDurationS"] <= 90


def test_workday_too_short_for_the_fleet_is_409():
    """
    Teslim süresi 10 s. Tek tek gidiş-dönüş: 501 110 s, 502 30 s, 503 70 s — hepsi
    120 s'lik güne sığar. Üçü birlikte 130 s sürer: tek araçla olurlu çözüm yok.
    """
    stops = [{**s, "serviceTimeS": 10.0} for s in istek()["stops"]]
    r = post(istek(stops=stops, maxRouteDurationS=120))
    assert r.status_code == 409
    assert "çalışma süresi" in r.json()["detail"]["message"]


def test_baseline_null_reports_reason_instead_of_failing():
    """Yanıt şeması baseline'ın yokluğunu taşıyabilmeli (gerçek tetikleme test_cvrp'de)."""
    from app.schemas.optimize import OptimizeResponse
    ok = post(istek()).json()
    alt = OptimizeResponse.model_validate({**ok, "baseline": None, "baselineError": "sığmıyor"})
    assert alt.baseline is None and alt.baseline_error == "sığmıyor"


# --- Faz 5: yolda yeniden rotalama — araç son kapanan duraktan çıkar, depoya döner ---


def test_route_starts_at_start_node_and_returns_to_depot():
    # 14 (x=6) -> 13 -> 12 -> 11 -> depo: 100 + 200 + 200 + 100 m
    r = post(istek(matrix=matris(X), startNodeId=14)).json()["result"]["routes"][0]
    assert [s["stopId"] for s in r["stops"]] == [501, 503, 502]
    assert r["stops"][0]["distanceFromPrevM"] == 100.0
    assert r["stops"][0]["arrivalS"] == 10.0
    assert r["returnDistanceM"] == 100.0
    assert r["totalDistanceM"] == 600.0


def test_start_node_equal_to_depot_behaves_like_no_start():
    ilk = post(istek()).json()
    ayni = post(istek(startNodeId=10)).json()
    assert ayni["result"]["routes"] == ilk["result"]["routes"]
    assert ayni["baseline"]["routes"] == ilk["baseline"]["routes"]


def test_workday_limit_counts_from_start_node():
    # Başlangıçtan kalan tur 60 sn; depodan kurulsaydı 100 sn sürerdi.
    yoldan = post(istek(matrix=matris(X), startNodeId=14, maxRouteDurationS=60)).json()
    assert yoldan["unassigned"] == []
    assert yoldan["result"]["totalDurationS"] == 60.0
    assert post(istek(maxRouteDurationS=60)).json()["result"]["totalDurationS"] <= 60.0


def test_start_node_missing_from_matrix_is_422():
    assert post(istek(startNodeId=99)).status_code == 422


# --- kurye iş yükü ve esnek zaman aralığı ---

FIYAT = {"fuelPricePerL": 44.0, "driverCostPerHour": 0.0}


def test_window_offset_and_penalty_are_reported():
    # NN sırası 502 (10 s), 503 (30 s), 501 (50 s); 502'nin aralığı 5. saniyede bitiyor.
    govde = istek(costParams={**FIYAT, "timeWindowPenalty": 3600.0})
    govde["stops"][1]["windowEndS"] = 5.0
    sonuc = post(govde).json()["result"]
    duraklar = {s["stopId"]: s for s in sonuc["routes"][0]["stops"]}
    assert duraklar[502]["windowOffsetS"] == 5.0
    assert duraklar[501]["windowOffsetS"] is None
    assert sonuc["windowViolations"] == 1
    assert sonuc["timeWindowPenalty"] == 5.0          # 3600 TL/sa × 5 s


def test_break_shifts_later_arrivals_and_is_reported():
    # 503'te teslim 30 s'de biter (>= 20): 100 s mola; 501'e 150 s'de varılır.
    r = post(istek(breakAtS=20, breakDurationS=100)).json()["result"]["routes"][0]
    assert r["breakAfterSequenceNo"] == 2
    assert r["breakDurationS"] == 100.0
    assert [s["arrivalS"] for s in r["stops"]] == [10.0, 30.0, 150.0]
    assert r["totalDurationS"] == 200.0


def test_stop_cap_is_hard():
    uc_arac = [{"id": k, "capacityKg": 100.0} for k in (1, 2, 3)]
    rotalar = post(istek(vehicles=uc_arac, maxStopsPerRoute=1)).json()["result"]["routes"]
    assert max(len(r["stops"]) for r in rotalar) == 1
    cevap = post(istek(maxStopsPerRoute=2))
    assert cevap.status_code == 409
    assert cevap.json()["detail"]["code"] == "NO_FEASIBLE_SOLUTION"


def test_fairness_spread_is_reported():
    uc_arac = [{"id": k, "capacityKg": 100.0} for k in (1, 2, 3)]
    sonuc = post(istek(vehicles=uc_arac, maxStopsPerRoute=1,
                       costParams={**FIYAT, "fairnessPenalty": 3600.0})).json()["result"]
    # Vardiyalar 20, 60, 100 s: fark 80 s -> 80 TL ceza.
    assert sonuc["workloadSpreadS"] == 80.0
    assert sonuc["fairnessPenalty"] == 80.0


def test_window_start_after_end_is_422():
    govde = istek()
    govde["stops"][0].update(windowStartS=100.0, windowEndS=50.0)
    assert post(govde).status_code == 422
