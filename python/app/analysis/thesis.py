"""
Tez paketi: rapor verisinin tez raporuna doğrudan girecek hâli (roadmap Faz 7, görev 5).

ZIP içeriği:
  BENIOKU.md            ne nerede, verinin kaynağı ve aralığı
  sonuclar.md           yapıştırmaya hazır sonuç cümleleri ve şekil / tablo altyazıları
  sekiller/*.png        300 dpi, Word için
  sekiller/*.svg        vektör, LaTeX / Inkscape için (yazı eğriye çevrili; font gerekmez)
  tablolar/*.csv        Türkçe Excel: `;` ayraç, ondalık virgül, UTF-8 BOM
  tablolar/tablolar.tex booktabs tabloları, `\\input` ile eklenir

Şekillerde başlık yoktur; tezde başlık şekil altyazısıdır (sonuclar.md). Sayılar
yalnızca girdiden gelir; PDF / Excel raporuyla aynı `ReportData`'dır.
Aynı girdi aynı ZIP'i verir (sabit dosya zamanı, metadatasız şekiller).
"""

from __future__ import annotations

import io
import zipfile
from dataclasses import dataclass

import matplotlib.pyplot as plt
from matplotlib.figure import Figure

from . import figures
from .export import ReportData, _p, pct, tr

PERIOD_TEXT = figures.PERIOD_TITLE

PNG_DPI = 300
WIDE_TABLE_COLUMNS = 7     # bu ve daha geniş tablolar LaTeX'te metin genişliğine küçültülür (resizebox)
BOM = bytes([0xEF, 0xBB, 0xBF])     # UTF-8 BOM: Excel Türkçe karakterleri ancak bununla doğru açar

# Ekrandaki adlar (frontend comparison/labels.ts ve deney iddia cümlesiyle aynı).
NAMES = {
    "DIJKSTRA": "Dijkstra", "ASTAR": "A*", "BFS": "BFS", "DFS": "DFS",
    "NAIVE": "Geliş sırası", "GREEDY_NN": "En yakın komşu", "SAVINGS": "Clarke-Wright",
    "ROUTEWISE": "RouteWise", "DFS_EXHAUSTIVE": "Kesin arama (DFS)",
}


def _name(code: str) -> str:
    return NAMES.get(code, code)


def _claim(text: str) -> str:
    """Eski deneylerin iddia cümlesinde `p = < 0,0001` yazıyordu; tezde `p < 0,0001`."""
    return text.replace("p = < ", "p < ")


@dataclass(frozen=True)
class Table:
    slug: str
    caption: str
    header: list[str]
    rows: list[list]          # sayı ya da metin; biçim CSV / LaTeX'te ayrı ayrı


def to_thesis_zip(d: ReportData) -> bytes:
    figs = _figures(d)
    tables = _tables(d)
    stamp = (d.generated_at.year, d.generated_at.month, d.generated_at.day,
             d.generated_at.hour, d.generated_at.minute, 0)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        def put(name: str, data: bytes) -> None:
            info = zipfile.ZipInfo(name, date_time=stamp)
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, data)

        put("BENIOKU.md", _readme(d, figs, tables).encode())
        put("sonuclar.md", _results(d, figs, tables).encode())
        for slug, _caption, fig in figs:
            for fmt, extra in (("png", {"dpi": PNG_DPI, "metadata": {"Software": None}}),
                               ("svg", {"metadata": {"Date": None, "Creator": None}})):
                out = io.BytesIO()
                # SVG iç kimlikleri rastgele tuzla üretilir; sabit tuz aynı girdiye aynı dosyayı verir.
                with plt.rc_context({"svg.hashsalt": "routewise"}):
                    fig.savefig(out, format=fmt, bbox_inches="tight", **extra)
                put(f"sekiller/{slug}.{fmt}", out.getvalue())
            plt.close(fig)
        for t in tables:
            put(f"tablolar/{t.slug}.csv", _csv(t))
        if tables:
            put("tablolar/tablolar.tex", _latex(tables).encode())
    return buf.getvalue()


# --- Şekiller ----------------------------------------------------------------------

def _untitled(fig: Figure) -> Figure:
    for loc in ("left", "center", "right"):     # figürler başlığı loc="left" ile yazar
        fig.axes[0].set_title("", loc=loc)
    return fig


def _figures(d: ReportData) -> list[tuple[str, str, Figure]]:
    out: list[tuple[str, str, Figure]] = []
    buckets = d.buckets
    if buckets:
        out.append(("sekil-1-donemsel-tasarruf",
                    f"{PERIOD_TEXT[d.period]} toplam maliyet: geliş sırası (naive) ve uygulanan rota. "
                    "Çubuk üstündeki değer dönemin tasarruf oranıdır.",
                    _untitled(figures.savings_figure(buckets, d.period))))
    if d.path_stats:
        out.append(("sekil-2-yol-bulma",
                    "Seviye 1: yol bulma algoritmalarının gezdiği düğüm sayısı ve Dijkstra'nın bulduğu en kısa "
                    "yoldan sapması (medyan; sapma ekseni 1'in üstünde logaritmik).",
                    figures.path_figure(d.path_stats, NAMES)))
    e = d.experiment
    if e and any(e.gaps.values()):
        out.append(("sekil-3-deney-sapma",
                    f"Seviye 2: {e.scenarios} senaryoda ({e.stop_count} durak, tohum {e.base_seed}) her "
                    "algoritmanın kesin aramayla bulunan optimumdan sapması. Kutu dağılımı, nokta tek senaryoyu "
                    "gösterir.",
                    _untitled(figures.experiment_figure(e.gaps, NAMES))))
    return out


# --- Tablolar ----------------------------------------------------------------------

def _tables(d: ReportData) -> list[Table]:
    out: list[Table] = []
    if d.buckets:
        out.append(Table(
            "tablo-1-donemsel-tasarruf", f"{PERIOD_TEXT[d.period]} maliyet ve tasarruf",
            ["Dönem başı", "Plan", "Teslimat", "Naive (TL)", "Uygulanan (TL)", "Tasarruf (TL)", "Tasarruf (%)",
             "Mesafe tasarrufu (%)"],
            [[b.start.strftime("%d.%m.%Y"), b.plans, b.shipments, b.baseline_cost_try, b.optimized_cost_try,
              b.savings_try, b.savings_pct, b.distance_savings_pct] for b in d.buckets]))
    if d.path_stats:
        out.append(Table(
            "tablo-2-yol-bulma", "Seviye 1: yol bulma algoritmaları (Dijkstra referans)",
            ["Algoritma", "Koşu", "Sapma medyan (%)", "Sapma en kötü (%)", "Gezilen düğüm (medyan)",
             "Süre medyan (ms)"],
            [[_name(s["algorithm"]), s["runs"], s["median_deviation_pct"], s["max_deviation_pct"],
              s["median_nodes_visited"], s["median_time_ms"]] for s in d.path_stats]))
    e = d.experiment
    if e:
        out.append(Table(
            "tablo-3-deney-algoritmalar",
            f"Seviye 2: optimumdan sapma, {e.scenarios} senaryo, {e.stop_count} durak, tohum {e.base_seed}",
            ["Algoritma", "Senaryo", "Sapma medyan (%)", "Sapma ort. (%)", "Sapma en kötü (%)", "Optimumu bulduğu",
             "Süre medyan (ms)"],
            [[_name(a["algorithm"]), a["scenarios"], a["median_gap_pct"], a["mean_gap_pct"], a["max_gap_pct"],
              a["optimal_count"], a["median_time_ms"]] for a in e.algorithms]))
        if e.tests:
            out.append(Table(
                "tablo-4-anlamlilik",
                "Seviye 2: eşleştirilmiş anlamlılık testleri (tek yönlü, α = 0,05)",
                ["Aday", "Referans", "n", "Aday daha ucuz", "Eşit", "Ort. fark (%)", "Wilcoxon p", "t p",
                 "Anlamlı"],
                [[_name(t["candidate"]), _name(t["reference"]), t["n"], t["candidate_better"], t["ties"], t["mean_diff_pct"],
                  _P(t["wilcoxon_p"]), _P(t["t_p"]), "evet" if t["significant"] else "hayır"] for t in e.tests]))
    return out


def _p_text(v: float) -> str:
    """Cümle içinde: `p < 0,0001` ya da `p = 0,0123`."""
    t = _p(v)
    return f"p {t}" if t.startswith("<") else f"p = {t}"


class _P(float):
    """p değeri: tabloda bilimsel gösterim yerine `< 0,0001` yazılır."""


def _cell_csv(v) -> str:
    if v is None:
        return ""
    if isinstance(v, _P):
        return _p(v)
    if isinstance(v, bool) or not isinstance(v, int | float):
        return str(v)
    if isinstance(v, int):
        return str(v)
    # Excel TR'de sayı kalsın diye binlik ayraç yok, ondalık virgül.
    return f"{v:.4f}".rstrip("0").rstrip(".").replace(".", ",")


def _csv(t: Table) -> bytes:
    def line(cells: list) -> str:
        return ";".join(_quote(_cell_csv(c)) for c in cells)
    text = "\r\n".join([line(t.header), *(line(r) for r in t.rows)]) + "\r\n"
    return BOM + text.encode()


def _quote(s: str) -> str:
    return '"' + s.replace('"', '""') + '"' if any(c in s for c in ';"\n\r') else s


_TEX_ESCAPE = str.maketrans({"%": r"\%", "&": r"\&", "_": r"\_", "#": r"\#", "$": r"\$",
                             "{": r"\{", "}": r"\}", "~": r"\textasciitilde{}", "^": r"\^{}",
                             "\\": r"\textbackslash{}", "α": r"$\alpha$"})


def _tex(s: str) -> str:
    return s.translate(_TEX_ESCAPE)


def _cell_tex(v) -> str:
    if v is None:
        return "---"
    if isinstance(v, _P):
        return _tex(_p(v))
    if isinstance(v, bool) or not isinstance(v, int | float):
        return _tex(str(v))
    if isinstance(v, int):
        return tr(v, 0)
    return tr(v, 2)


def _latex(tables: list[Table]) -> str:
    parts = ["% RouteWise tez tabloları. Gerekli paketler: \\usepackage{booktabs}, \\usepackage{graphicx}", ""]
    for t in tables:
        cols = "l" + "r" * (len(t.header) - 1)
        wide = len(t.header) >= WIDE_TABLE_COLUMNS
        parts += [
            "\\begin{table}[htbp]",
            "  \\centering",
            "  \\small",
            f"  \\caption{{{_tex(t.caption)}}}",
            f"  \\label{{tab:{t.slug}}}",
            *(["  \\resizebox{\\linewidth}{!}{%"] if wide else []),
            f"  \\begin{{tabular}}{{{cols}}}",
            "    \\toprule",
            "    " + " & ".join(_tex(h) for h in t.header) + " \\\\",
            "    \\midrule",
            *("    " + " & ".join(_cell_tex(c) for c in r) + " \\\\" for r in t.rows),
            "    \\bottomrule",
            "  \\end{tabular}" + ("}" if wide else ""),
            "\\end{table}",
            "",
        ]
    return "\n".join(parts)


# --- Metinler ----------------------------------------------------------------------

def _readme(d: ReportData, figs: list, tables: list[Table]) -> str:
    lines = [
        "# RouteWise tez paketi",
        "",
        f"- Aralık: {d.date_from:%d.%m.%Y} – {d.date_to:%d.%m.%Y} ({PERIOD_TEXT[d.period].lower()})",
        f"- Oluşturulma: {d.generated_at:%d.%m.%Y %H:%M}",
        "- Kaynak: sevk edilmiş planlar (tasarruf), aralıktaki Seviye 1 karşılaştırmaları, son tamamlanan "
        "Seviye 2 deneyi. Aynı veri Raporlar ekranındaki Excel / PDF'tedir.",
        "",
        "## İçerik",
        "",
        "- `sonuclar.md`: sonuç cümleleri ve şekil / tablo altyazıları",
    ]
    lines += [f"- `sekiller/{slug}.png` / `.svg`" for slug, _c, _f in figs] or ["- Şekil yok: veri yok."]
    lines += [f"- `tablolar/{t.slug}.csv`" for t in tables]
    if tables:
        lines.append("- `tablolar/tablolar.tex`: aynı tablolar, LaTeX (booktabs)")
    lines += [
        "",
        "## Kullanım",
        "",
        "- Word: PNG'yi *Ekle → Resimler* ile ekleyin; CSV'yi Excel'de açıp tabloyu kopyalayın.",
        "- LaTeX: `\\includegraphics{sekiller/...svg}` için svg paketi ya da PNG; tablolar için "
        "`\\input{tablolar/tablolar.tex}`.",
        "- Şekillerde başlık yoktur; altyazılar `sonuclar.md`'dedir.",
    ]
    return "\n".join(lines) + "\n"


def _results(d: ReportData, figs: list, tables: list[Table]) -> str:
    lines = ["# Sonuçlar", ""]
    t = d.total
    lines.append("## Tasarruf")
    lines.append("")
    if t:
        s = (f"{d.date_from:%d.%m.%Y} – {d.date_to:%d.%m.%Y} aralığında sevk edilen {t.plans} planda "
             f"({t.shipments} teslimat) uygulanan rotaların toplam maliyeti {tr(t.optimized_cost_try)} TL, "
             f"aynı kargoların geliş sırasıyla (naive) maliyeti {tr(t.baseline_cost_try)} TL'dir: "
             f"{tr(t.savings_try)} TL")
        s += "." if t.savings_pct is None else f" ({pct(t.savings_pct)}) tasarruf."
        if t.distance_savings_pct is not None:
            s += f" Mesafedeki azalma: {pct(t.distance_savings_pct)}."
        lines.append(s)
    else:
        lines.append("Bu aralıkta sevk edilmiş plan yok.")
    lines.append("")

    if d.path_stats:
        lines += ["## Seviye 1 — yol bulma", ""]
        by = {s["algorithm"]: s for s in d.path_stats}
        dij, ast = by.get("DIJKSTRA"), by.get("ASTAR")
        if dij and ast and dij["median_nodes_visited"] > 0:
            ratio = 100 * ast["median_nodes_visited"] / dij["median_nodes_visited"]
            lines.append(f"A*, Dijkstra ile aynı uzunlukta yolu bulmuştur (medyan sapma "
                         f"{pct(ast['median_deviation_pct'], 2)}); gezdiği düğüm sayısı Dijkstra'nınkinin "
                         f"{pct(ratio)} kadarıdır (medyan).")
        for name, label in (("BFS", "BFS (kenar sayısını en aza indirir)"), ("DFS", "DFS (ilk bulduğu yol)")):
            s = by.get(name)
            if s:
                lines.append(f"{label} en kısa yoldan medyan {pct(s['median_deviation_pct'])}, en kötü "
                             f"{pct(s['max_deviation_pct'])} sapmıştır ({s['runs']} koşu).")
        lines.append("")

    e = d.experiment
    if e:
        lines += ["## Seviye 2 — tur algoritmaları", "", _claim(e.claim), ""]
        for t_ in e.tests:
            verdict = "anlamlıdır" if t_["significant"] else "anlamlı değildir"
            lines.append(f"- {_name(t_['candidate'])} ile {_name(t_['reference'])} karşılaştırıldığında: {t_['n']} senaryodan "
                         f"{t_['candidate_better']} tanesinde aday daha ucuz, {t_['ties']} tanesinde eşit; ortalama fark "
                         f"{pct(t_['mean_diff_pct'], 2)}. Wilcoxon işaretli sıra testi {_p_text(t_['wilcoxon_p'])}, "
                         f"eşleştirilmiş t testi {_p_text(t_['t_p'])}: fark α = 0,05 düzeyinde {verdict}.")
        lines.append("")

    if figs or tables:
        lines += ["## Altyazılar", ""]
        for i, (slug, caption, _f) in enumerate(figs, start=1):
            lines.append(f"- **Şekil {i}** (`{slug}`): {caption}")
        for i, tb in enumerate(tables, start=1):
            lines.append(f"- **Tablo {i}** (`{tb.slug}`): {tb.caption}.")
        lines.append("")
    return "\n".join(lines)
