package com.routewise.lab;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.routewise.lab.LabDtos.LabInstance;
import com.routewise.lab.LabDtos.LabRobustnessRequest;
import com.routewise.lab.LabDtos.LabRobustnessResult;
import com.routewise.lab.LabDtos.LabSolveRequest;
import com.routewise.lab.LabDtos.LabSolveResult;
import com.routewise.optimization.client.OptimizerClient;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Algorithm lab: standard benchmarks, alternative methods, ablation and robustness (company only). */
@RestController
@Tag(name = "Laboratuvar", description = "Standart test setlerinde algoritma karşılaştırması")
public class LabController {

    private final OptimizerClient optimizer;

    public LabController(OptimizerClient optimizer) {
        this.optimizer = optimizer;
    }

    @GetMapping("/lab/instances")
    @Operation(summary = "Standart test örnekleri",
            description = "CVRPLIB Augerat A seti (27 CVRP, kanıtlı optimum) ve Solomon (56 VRPTW, en iyi bilinen).")
    public List<LabInstance> instances() {
        return optimizer.labInstances();
    }

    @GetMapping("/lab/results")
    @Operation(summary = "Hazır deney sonuçları",
            description = "Tam bütçeyle, sabit tohumlarla üretilmiş deney paketi (`python -m app.lab.suite`): "
                    + "CVRP ve VRPTW karşılaştırması, ablasyon, filo etkisi, sert/esnek aralık, dayanıklılık, kesin "
                    + "yöntemler. Henüz üretilmediyse 404.")
    public JsonNode results() {
        return optimizer.labResults();
    }

    @PostMapping("/lab/solve")
    @Operation(summary = "Canlı koşu",
            description = "Tek örnek, tek yöntem, hızlı bütçe (birkaç saniye). Olurlu çözüm kurulamazsa 200 ve "
                    + "`feasible: false` döner: kurulamamak da yöntemin sonucudur.")
    public LabSolveResult solve(@Valid @RequestBody LabSolveRequest body) {
        return optimizer.labSolve(body);
    }

    @PostMapping("/lab/robustness")
    @Operation(summary = "Monte Carlo dayanıklılık",
            description = "Plan (isteğe bağlı tamponla) kurulur, sonra yol, teslim ve gün dalgalanmasıyla "
                    + "`samples` gün yeniden yürütülür: zamanında varış, geç kalınan gün ve mesai aşımı oranı.")
    public LabRobustnessResult robustness(@Valid @RequestBody LabRobustnessRequest body) {
        return optimizer.labRobustness(body);
    }
}
