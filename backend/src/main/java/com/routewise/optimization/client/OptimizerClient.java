package com.routewise.optimization.client;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.routewise.common.error.ApiException;
import com.routewise.lab.LabDtos.LabInstance;
import com.routewise.lab.LabDtos.LabRobustnessRequest;
import com.routewise.lab.LabDtos.LabRobustnessResult;
import com.routewise.lab.LabDtos.LabSolveRequest;
import com.routewise.lab.LabDtos.LabSolveResult;
import com.routewise.optimization.client.OptimizerDtos.GeometryRequest;
import com.routewise.optimization.client.OptimizerDtos.GeometryResult;
import com.routewise.optimization.client.OptimizerDtos.OptimizeRequest;
import com.routewise.optimization.client.OptimizerDtos.OptimizeResult;
import com.routewise.optimization.client.OptimizerDtos.PathCompareRequest;
import com.routewise.optimization.client.OptimizerDtos.PathCompareResult;
import com.routewise.optimization.client.OptimizerDtos.TourCompareRequest;
import com.routewise.optimization.client.OptimizerDtos.TourCompareResult;
import com.routewise.optimization.client.OptimizerDtos.ExportRequest;
import com.routewise.optimization.client.OptimizerDtos.PairedRequest;
import com.routewise.optimization.client.OptimizerDtos.SavingsRequest;
import com.routewise.optimization.client.OptimizerDtos.SavingsResult;
import com.routewise.optimization.client.OptimizerDtos.PairedResult;
import com.routewise.optimization.client.OptimizerDtos.TourScenarioRequest;
import com.routewise.optimization.client.OptimizerDtos.TourScenarioResult;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the stateless optimizer. It never touches the database; everything travels in the request. */
@Component
public class OptimizerClient {

    private final RestClient optimizerClient;

    public OptimizerClient(RestClient optimizerClient) {
        this.optimizerClient = optimizerClient;
    }

    public OptimizeResult optimize(OptimizeRequest request) {
        return OptimizerCalls.call("optimize", () -> optimizerClient.post()
                .uri("/internal/optimize")
                .body(request)
                .retrieve()
                .body(OptimizeResult.class));
    }

    /** Level 1: Dijkstra, A*, BFS and DFS on the same pair of road nodes. */
    public PathCompareResult comparePath(PathCompareRequest request) {
        return OptimizerCalls.call("yol karsilastirma", () -> optimizerClient.post()
                .uri("/internal/compare/path")
                .body(request)
                .retrieve()
                .body(PathCompareResult.class));
    }

    /** Level 2: NAIVE, GREEDY_NN, SAVINGS, ROUTEWISE; DFS_EXHAUSTIVE up to 10 stops, HELD_KARP up to 18. */
    public TourCompareResult compareTour(TourCompareRequest request) {
        return OptimizerCalls.call("tur karsilastirma", () -> optimizerClient.post()
                .uri("/internal/compare/tour")
                .body(request)
                .retrieve()
                .body(TourCompareResult.class));
    }

    /** Builds one synthetic scenario from its seed and runs every tour algorithm on it. */
    public TourScenarioResult tourScenario(TourScenarioRequest request) {
        return OptimizerCalls.call("deney senaryosu", () -> optimizerClient.post()
                .uri("/internal/experiments/tour-scenario")
                .body(request)
                .retrieve()
                .body(TourScenarioResult.class));
    }

    /** Wilcoxon signed-rank and paired t-test, one-sided, per candidate/reference pair. */
    public PairedResult pairedTests(PairedRequest request) {
        return OptimizerCalls.call("anlamlilik testi", () -> optimizerClient.post()
                .uri("/internal/analysis/paired")
                .body(request)
                .retrieve()
                .body(PairedResult.class));
    }

    /** Weekly / monthly / yearly savings of dispatched plans. */
    public SavingsResult savings(SavingsRequest request) {
        return OptimizerCalls.call("tasarruf", () -> optimizerClient.post()
                .uri("/internal/analysis/savings")
                .body(request)
                .retrieve()
                .body(SavingsResult.class));
    }

    /** The report file itself: Excel (5 sheets) or PDF. */
    public byte[] exportReport(ExportRequest request) {
        return OptimizerCalls.call("rapor", () -> optimizerClient.post()
                .uri("/internal/reports/export")
                .body(request)
                .retrieve()
                .body(byte[].class));
    }

    /** Road-following coordinates for a visiting order, depot at both ends. */
    public GeometryResult routeGeometry(List<Long> nodeIds) {
        return OptimizerCalls.call("geometri", () -> optimizerClient.post()
                .uri("/internal/route-geometry")
                .body(new GeometryRequest(nodeIds))
                .retrieve()
                .body(GeometryResult.class));
    }

    // --- /internal/lab: algorithm lab on standard benchmarks ---

    public List<LabInstance> labInstances() {
        return OptimizerCalls.call("lab ornekleri", () -> optimizerClient.get()
                .uri("/internal/lab/instances")
                .retrieve()
                .body(new ParameterizedTypeReference<List<LabInstance>>() {}));
    }

    /**
     * The precomputed suite output, passed through as it is: a large nested report the
     * backend neither stores nor reshapes (the frontend validates it with its own schema).
     * A 404 there (not generated yet) is the user's 404, raised before {@link OptimizerCalls}
     * would turn every other 4xx into INTERNAL_ERROR.
     */
    public JsonNode labResults() {
        return OptimizerCalls.call("lab sonuclari", () -> optimizerClient.get()
                .uri("/internal/lab/results")
                .retrieve()
                .onStatus(s -> s.value() == HttpStatus.NOT_FOUND.value(), (req, res) -> {
                    throw ApiException.notFound("Hazır laboratuvar sonucu");
                })
                .body(JsonNode.class));
    }

    /** One live run on the quick budget; an unknown instance is a 404. */
    public LabSolveResult labSolve(LabSolveRequest request) {
        return OptimizerCalls.call("lab cozum", () -> optimizerClient.post()
                .uri("/internal/lab/solve")
                .body(request)
                .retrieve()
                .onStatus(s -> s.value() == HttpStatus.NOT_FOUND.value(), (req, res) -> {
                    throw ApiException.notFound("Test örneği");
                })
                .body(LabSolveResult.class));
    }

    public LabRobustnessResult labRobustness(LabRobustnessRequest request) {
        return OptimizerCalls.call("lab dayaniklilik", () -> optimizerClient.post()
                .uri("/internal/lab/robustness")
                .body(request)
                .retrieve()
                .onStatus(s -> s.value() == HttpStatus.NOT_FOUND.value(), (req, res) -> {
                    throw ApiException.notFound("Test örneği");
                })
                .body(LabRobustnessResult.class));
    }
}
