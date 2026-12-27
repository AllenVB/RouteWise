package com.routewise.analytics;

import java.time.LocalDate;

import com.routewise.analytics.AnalyticsService.Format;
import com.routewise.analytics.AnalyticsService.Period;
import com.routewise.analytics.AnalyticsService.Report;
import com.routewise.analytics.AnalyticsService.Savings;
import com.routewise.analytics.DrivenCostService.DrivenReport;
import com.routewise.analytics.EtaAccuracyService.EtaAccuracy;
import com.routewise.optimization.TrafficLearner;
import com.routewise.optimization.TrafficLearner.Profile;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/analytics")
@Tag(name = "Analiz", description = "Tasarruf raporları (F9) ve plan–gerçek karşılaştırması")
public class AnalyticsController {

    private final AnalyticsService service;
    private final EtaAccuracyService etaAccuracy;
    private final DrivenCostService drivenCost;
    private final TrafficLearner traffic;

    public AnalyticsController(AnalyticsService service, EtaAccuracyService etaAccuracy,
                               DrivenCostService drivenCost, TrafficLearner traffic) {
        this.service = service;
        this.etaAccuracy = etaAccuracy;
        this.drivenCost = drivenCost;
        this.traffic = traffic;
    }

    @GetMapping("/driven-cost")
    @Operation(summary = "Planlanan ve sürülen maliyet",
            description = "Sevk edilmiş planlarda tamamlanan rotalar: planın maliyeti ile kuryenin gerçek kapanış "
                    + "sırasına göre (depo → kapanan duraklar → depo) yeniden kurulan yolun mesafesi, süresi, yakıtı, "
                    + "CO₂'si ve maliyeti. Süre ilk ve son kapanış arasında ölçülür; iki uç serbest akıştır. "
                    + "Varsayılan son 30 gün, en fazla 366 gün.")
    public DrivenReport drivenCost(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return drivenCost.report(from, to);
    }

    @GetMapping("/traffic-profile")
    @Operation(summary = "Saate göre trafik",
            description = "Kurye kapanışlarından öğrenilen saat başı trafik çarpanı (serbest akışın kaç katı) ve "
                    + "kapı başı süre. Az gözlemli saatler 1'dir; planlar bu çarpanlarla yapılır.")
    public Profile trafficProfile() {
        return traffic.profile();
    }

    @GetMapping("/eta-accuracy")
    @Operation(summary = "Plan ve gerçek",
            description = "Sevk edilmiş planlarda teslim edilen duraklar: planlanan kapanış (ETA + planlanan teslim "
                    + "süresi) ile kuryenin dokunuşu arasındaki sapma, ±15 dk zamanında sayılır. Kurye ve saat "
                    + "bazında kırılım, saat aralığına uyum ve gözlenen teslim süreleri. Varsayılan son 30 gün.")
    public EtaAccuracy etaAccuracy(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return etaAccuracy.report(from, to);
    }

    @GetMapping("/savings")
    @Operation(summary = "Dönemsel tasarruf",
            description = "Sevk edilmiş planlar, uygulanan koşu ile aynı kargoların naive baseline'ı. Dönem "
                    + "yüzdesi ağırlıklıdır (toplamlardan). `from`/`to` verilmezse bugüne kadar 12 hafta, 12 ay "
                    + "ya da 5 yıl. Plan yapılmamış dönem satır üretmez.")
    public Savings savings(@RequestParam(defaultValue = "MONTH") Period period,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.savings(period, from, to);
    }

    @GetMapping("/export")
    @Operation(summary = "Rapor indir",
            description = "XLSX (5 sayfa: özet, dönemsel tasarruf, günlük planlar, Seviye 1, Seviye 2 deneyi), "
                    + "PDF ya da THESIS (tez paketi ZIP: şekiller PNG/SVG, tablolar CSV/LaTeX, sonuç metni). Aralık tasarrufla aynı; Seviye 1 aralıktaki karşılaştırmalardan, Seviye 2 son "
                    + "tamamlanan deneyden.")
    public ResponseEntity<byte[]> export(@RequestParam Format format,
                                         @RequestParam(defaultValue = "MONTH") Period period,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        Report r = service.export(format, period, from, to);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(r.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(r.filename()).build()
                        .toString())
                .body(r.content());
    }
}
