"""Faz 6 — tasarruf agregasyonu, Excel ve PDF raporu."""

from __future__ import annotations

import io
import re
from datetime import date

import pytest
from fastapi.testclient import TestClient
from openpyxl import load_workbook

import app.main as main
from app.analysis.aggregate import Period, PlanRow, aggregate, total

client = TestClient(main.app)


def row(d: date, opt: float, base: float, shipments: int = 10) -> PlanRow:
    return PlanRow(plan_date=d, optimized_cost_try=opt, baseline_cost_try=base, optimized_distance_m=opt * 50,
                   baseline_distance_m=base * 50, vehicle_count=2, shipment_count=shipments)


ROWS = [
    row(date(2026, 11, 2), 800, 1000),     # pazartesi
    row(date(2026, 11, 8), 90, 100),       # pazar: aynı ISO hafta
    row(date(2026, 11, 9), 450, 500),      # sonraki pazartesi
    row(date(2026, 12, 1), 300, 400),
    row(date(2027, 1, 4), 200, 200),
]


class TestAggregate:
    def test_haftalar_pazartesi_baslar_yuzde_toplamdan(self):
        weeks = aggregate(ROWS, Period.WEEK)
        assert [b.start for b in weeks] == [date(2026, 11, 2), date(2026, 11, 9), date(2026, 11, 30), date(2027, 1, 4)]
        first = weeks[0]
        assert first.end == date(2026, 11, 8) and first.plans == 2 and first.shipments == 20
        assert first.savings_try == 210.0
        # Ağırlıklı: 210 / 1100, günlük yüzdelerin ortalaması (%20 ve %10 → %15) değil.
        assert first.savings_pct == pytest.approx(19.09, abs=0.01)

    def test_ay_ve_yil(self):
        months = aggregate(ROWS, Period.MONTH)
        assert [(b.start, b.plans) for b in months] == [(date(2026, 11, 1), 3), (date(2026, 12, 1), 1), (date(2027, 1, 1), 1)]
        assert months[-1].savings_pct == 0.0
        years = aggregate(ROWS, Period.YEAR)
        assert [(b.start.year, b.plans) for b in years] == [(2026, 4), (2027, 1)]
        assert years[0].end == date(2026, 12, 31)

    def test_toplam_ve_bos_veri(self):
        t = total(ROWS)
        assert t.plans == 5 and t.baseline_cost_try == 2200 and t.savings_try == 360
        assert t.distance_savings_pct == pytest.approx(16.36, abs=0.01)
        assert aggregate([], Period.WEEK) == [] and total([]) is None

    def test_baseline_sifirsa_yuzde_yok(self):
        assert aggregate([row(date(2026, 11, 2), 0, 0)], Period.WEEK)[0].savings_pct is None


def rows_json():
    return [{"planDate": r.plan_date.isoformat(), "optimizedCostTry": r.optimized_cost_try,
             "baselineCostTry": r.baseline_cost_try, "optimizedDistanceM": r.optimized_distance_m,
             "baselineDistanceM": r.baseline_distance_m, "vehicleCount": 2, "shipmentCount": 10} for r in ROWS]


EXPERIMENT = {
    "id": 4, "baseSeed": 2026, "scenarios": 30, "stopCount": 10,
    "algorithms": [
        {"algorithm": "NAIVE", "scenarios": 30, "medianGapPct": 17.3, "meanGapPct": 17.2, "maxGapPct": 33.2, "optimalCount": 0, "medianTimeMs": 0.01},
        {"algorithm": "ROUTEWISE", "scenarios": 30, "medianGapPct": 0, "meanGapPct": 0, "maxGapPct": 0, "optimalCount": 30, "medianTimeMs": 239},
    ],
    "tests": [{"candidate": "ROUTEWISE", "reference": "NAIVE", "n": 30, "candidateBetter": 30, "ties": 0,
               "meanDiffPct": -14.47, "wilcoxonP": 9.3e-10, "tP": 2.1e-17, "significant": True}],
    "claim": "RouteWise, 30 senaryoda kanıtlı optimumun ortalama %0,00, en kötü %0,00 içinde; 30 senaryoda optimumu buldu.",
    "gaps": {"NAIVE": [17.0, 20.5, 12.1], "ROUTEWISE": [0.0, 0.0, 0.0]},
}
PATH_STATS = [
    {"algorithm": "DIJKSTRA", "runs": 3, "medianDeviationPct": 0, "maxDeviationPct": 0, "medianNodesVisited": 6276, "medianTimeMs": 19.1},
    {"algorithm": "DFS", "runs": 3, "medianDeviationPct": 890.6, "maxDeviationPct": 6502.6, "medianNodesVisited": 4752, "medianTimeMs": 8.3},
]


def export(fmt, **extra):
    body = {"format": fmt, "period": "MONTH", "dateFrom": "2026-11-01", "dateTo": "2027-01-31",
            "generatedAt": "2026-11-21T14:00:00", "rows": rows_json(), "pathStats": PATH_STATS,
            "experiment": EXPERIMENT, **extra}
    return client.post("/internal/reports/export", json=body)


class TestApi:
    def test_tasarruf_ucu(self):
        r = client.post("/internal/analysis/savings", json={"period": "WEEK", "rows": rows_json()})
        assert r.status_code == 200, r.text
        b = r.json()
        assert b["buckets"][0]["start"] == "2026-11-02" and b["buckets"][0]["savingsTry"] == 210.0
        assert b["total"]["savingsTry"] == 360.0

    def test_bos_aralik(self):
        b = client.post("/internal/analysis/savings", json={"period": "YEAR", "rows": []}).json()
        assert b["buckets"] == [] and b["total"] is None

    def test_excel_bes_sayfa(self):
        r = export("XLSX")
        assert r.status_code == 200, r.text
        assert r.headers["content-type"].startswith("application/vnd.openxmlformats")
        wb = load_workbook(io.BytesIO(r.content))
        assert wb.sheetnames == ["Özet", "Dönemsel tasarruf", "Günlük planlar", "Seviye 1 - yol bulma", "Seviye 2 - deney"]
        ozet = {row[0]: row[1] for row in wb["Özet"].iter_rows(values_only=True) if row and row[0]}
        assert ozet["Tasarruf (TL)"] == 360 and ozet["Sevk edilen plan"] == 5
        assert ozet["Deney"].startswith("RouteWise, 30 senaryoda")
        periods = list(wb["Dönemsel tasarruf"].iter_rows(min_row=2, values_only=True))
        assert len(periods) == 3 and periods[0][6] == 260.0     # kasım: 200 + 10 + 50
        daily = list(wb["Günlük planlar"].iter_rows(min_row=2, values_only=True))
        assert [d[0].date() for d in daily] == [r_.plan_date for r_ in ROWS]
        level1 = list(wb["Seviye 1 - yol bulma"].iter_rows(min_row=2, values_only=True))
        assert level1[1][:4] == ("DFS", 3, 890.6, 6502.6)
        deney = [r_ for r_ in wb["Seviye 2 - deney"].iter_rows(values_only=True) if r_ and r_[0]]
        assert any(r_[0] == "ROUTEWISE" and r_[5] == 30 for r_ in deney)
        assert any(r_[0] == "ROUTEWISE" and r_[1] == "NAIVE" and r_[8] == "evet" for r_ in deney)

    def test_pdf_uc_sayfa(self):
        r = export("PDF")
        assert r.status_code == 200, r.text
        assert r.headers["content-type"] == "application/pdf"
        assert r.content.startswith(b"%PDF")
        assert len(re.findall(rb"/Type\s*/Page[^s]", r.content)) == 3

    def test_deney_ve_veri_yoksa_tek_sayfa(self):
        r = export("PDF", rows=[], pathStats=[], experiment=None)
        assert r.status_code == 200
        assert len(re.findall(rb"/Type\s*/Page[^s]", r.content)) == 1
        wb = load_workbook(io.BytesIO(export("XLSX", rows=[], pathStats=[], experiment=None).content))
        assert wb["Seviye 2 - deney"]["A1"].value == "Tamamlanmış deney yok."

    def test_bilinmeyen_bicim_422(self):
        assert export("CSV").status_code == 422


class TestTurkishNumbers:
    def test_binlik_nokta_ondalik_virgul(self):
        from app.analysis.export import pct, tr
        assert tr(1398.18) == "1.398,18"
        assert tr(1234567.5, 1) == "1.234.567,5"
        assert tr(0.0) == "0,00"
        assert pct(24.8) == "%24,8"
        assert pct(-14.47, 2) == "-%14,47"
        assert pct(None) == "—"


class TestThesisBundle:
    """Faz 7 görev 5 — tez paketi: şekiller, tablolar, sonuç metni."""

    def _zip(self, **extra):
        import zipfile
        r = export("THESIS", **extra)
        assert r.status_code == 200, r.text
        assert r.headers["content-type"] == "application/zip"
        return zipfile.ZipFile(io.BytesIO(r.content)), r.content

    def test_tum_veriyle_uc_sekil_dort_tablo(self):
        z, _ = self._zip()
        names = set(z.namelist())
        for slug in ("sekil-1-donemsel-tasarruf", "sekil-2-yol-bulma", "sekil-3-deney-sapma"):
            assert {f"sekiller/{slug}.png", f"sekiller/{slug}.svg"} <= names
        assert z.read("sekiller/sekil-1-donemsel-tasarruf.png").startswith(b"\x89PNG")
        assert b"<svg" in z.read("sekiller/sekil-3-deney-sapma.svg")
        assert {f"tablolar/{t}.csv" for t in ("tablo-1-donemsel-tasarruf", "tablo-2-yol-bulma",
                                              "tablo-3-deney-algoritmalar", "tablo-4-anlamlilik")} <= names
        assert {"BENIOKU.md", "sonuclar.md", "tablolar/tablolar.tex"} <= names

    def test_sekillerde_baslik_yok_altyazi_metinde(self):
        from app.analysis import figures
        from app.analysis.thesis import _untitled
        fig = _untitled(figures.experiment_figure({"NAIVE": [1.0, 2.0]}))
        assert all(fig.axes[0].get_title(loc=loc) == "" for loc in ("left", "center", "right"))

    def test_png_300_dpi(self):
        from PIL import Image
        z, _ = self._zip()
        dpi = Image.open(io.BytesIO(z.read("sekiller/sekil-2-yol-bulma.png"))).info["dpi"]
        assert round(dpi[0]) == 300

    def test_csv_turkce_excel_bicimi(self):
        z, _ = self._zip()
        raw = z.read("tablolar/tablo-1-donemsel-tasarruf.csv")
        assert raw.startswith(b"\xef\xbb\xbf")         # UTF-8 BOM: Excel Türkçe karakterleri doğru açar
        lines = raw.decode("utf-8-sig").splitlines()
        assert lines[0].split(";")[0] == "Dönem başı"
        # kasım: naive 1600, uygulanan 1340, tasarruf 260, %16,25
        assert lines[1].split(";") == ["01.11.2026", "3", "30", "1600", "1340", "260", "16,25", "16,25"]
        p = z.read("tablolar/tablo-4-anlamlilik.csv").decode("utf-8-sig").splitlines()[1].split(";")
        assert p[:3] == ["RouteWise", "Geliş sırası", "30"] and p[6] == "< 0,0001" and p[8] == "evet"
        algs = z.read("tablolar/tablo-2-yol-bulma.csv").decode("utf-8-sig").splitlines()
        assert [a.split(";")[0] for a in algs[1:]] == ["Dijkstra", "DFS"]

    def test_latex_kacisli_ve_booktabs(self):
        z, _ = self._zip()
        tex = z.read("tablolar/tablolar.tex").decode()
        assert tex.count(r"\begin{table}") == 4 and r"\toprule" in tex
        # 8, 7 ve 9 sütunlu tablolar metin genişliğine küçültülür; 6 sütunlu olduğu gibi sığar.
        assert tex.count(r"\resizebox{\linewidth}{!}{%") == 3 and tex.count(r"\end{tabular}}") == 3
        assert r"Sapma medyan (\%)" in tex and r"$\alpha$ = 0,05" in tex
        assert "1.600,00" in tex                  # Türkçe sayı

    def test_latex_ozel_karakter_kacisi(self):
        from app.analysis.thesis import _tex
        assert _tex("GREEDY_NN %5 & #1") == r"GREEDY\_NN \%5 \& \#1"

    def test_sonuc_metni_sayilari_girdiden(self):
        z, _ = self._zip()
        md = z.read("sonuclar.md").decode()
        assert "5 planda (50 teslimat)" in md and "360,00 TL (%16,4) tasarruf" in md
        assert "DFS (ilk bulduğu yol) en kısa yoldan medyan %890,6, en kötü %6.502,6 sapmıştır (3 koşu)." in md
        assert EXPERIMENT["claim"] in md
        assert "RouteWise ile Geliş sırası karşılaştırıldığında: 30 senaryodan 30 tanesinde aday daha ucuz" in md
        assert "Wilcoxon işaretli sıra testi p < 0,0001" in md
        assert "**Şekil 3**" in md and "**Tablo 4**" in md

    def test_eski_iddia_cumlesindeki_p_duzeltilir(self):
        old = {**EXPERIMENT, "claim": "Geliş sırası karşısında anlamlı ölçüde daha ucuz (Wilcoxon p = < 0,0001, n = 30)."}
        z, _ = self._zip(experiment=old)
        md = z.read("sonuclar.md").decode()
        assert "(Wilcoxon p < 0,0001, n = 30)" in md and "p = <" not in md

    def test_veri_yoksa_sekil_tablo_yok_metin_var(self):
        z, _ = self._zip(rows=[], pathStats=[], experiment=None)
        assert sorted(z.namelist()) == ["BENIOKU.md", "sonuclar.md"]
        assert "Bu aralıkta sevk edilmiş plan yok." in z.read("sonuclar.md").decode()
        assert "Şekil yok: veri yok." in z.read("BENIOKU.md").decode()

    def test_ayni_girdi_ayni_zip(self):
        _, a = self._zip()
        _, b = self._zip()
        assert a == b
