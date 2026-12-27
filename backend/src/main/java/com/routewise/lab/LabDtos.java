package com.routewise.lab;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Algorithm lab wire types. Field names match the optimizer's {@code /internal/lab/*}
 * models, so the same records serve both sides of the proxy.
 */
public final class LabDtos {

    private LabDtos() {}

    /** Methods the lab runs; names match the optimizer's {@code LabMethod}. */
    public enum LabMethod { NAIVE, GREEDY_NN, SAVINGS, CLUSTER, TABU, ALNS, ROUTEWISE }

    /**
     * One benchmark instance.
     *
     * @param family     CVRP (Augerat A) or VRPTW (Solomon)
     * @param bksOptimal whether the best known solution is a proven optimum
     */
    public record LabInstance(String name, String family, String group, int customers, double capacity,
                              double bksDistance, Integer bksVehicles, boolean bksOptimal) {}

    /** @param hardWindows Solomon only: hard windows (wait when early, never late) or the soft penalty model */
    public record LabSolveRequest(@NotBlank @Size(max = 40) String instance, @NotNull LabMethod method,
                                  @Min(0) @Max(Integer.MAX_VALUE) Long seed, Boolean hardWindows) {

        public LabSolveRequest {
            seed = seed == null ? 1L : seed;
            hardWindows = hardWindows == null || hardWindows;
        }
    }

    /**
     * One live run on the quick budget.
     *
     * @param coords          plane coordinates, 0 = depot
     * @param routes          customer order of each used vehicle
     * @param lateStops       soft model only: stops reached after their window
     * @param operatorWeights ALNS only: final adaptive weight of each destroy/repair operator
     */
    public record LabSolveResult(String instance, String family, String method, Long seed, String budget,
                                 boolean feasible, String error, Double distance, Double gapPct, Integer vehicles,
                                 Double objective, Double computationTimeMs, Integer lateStops,
                                 double bksDistance, Integer bksVehicles, boolean bksOptimal,
                                 List<List<Double>> coords, List<List<Integer>> routes,
                                 Map<String, Double> operatorWeights) {}

    /** Monte Carlo robustness of one plan; CVs are the coefficient of variation of each noise source. */
    public record LabRobustnessRequest(@NotBlank @Size(max = 40) String instance, LabMethod method,
                                       @Min(0) @Max(Integer.MAX_VALUE) Long seed,
                                       @DecimalMin("0.0") @DecimalMax("0.5") Double buffer,
                                       @DecimalMin("0.0") @DecimalMax("1.0") Double travelCv,
                                       @DecimalMin("0.0") @DecimalMax("1.5") Double serviceCv,
                                       @DecimalMin("0.0") @DecimalMax("0.5") Double dayCv,
                                       @Min(50) @Max(2000) Integer samples) {

        public LabRobustnessRequest {
            method = method == null ? LabMethod.ROUTEWISE : method;
            seed = seed == null ? 1L : seed;
            buffer = buffer == null ? 0.0 : buffer;
            travelCv = travelCv == null ? 0.25 : travelCv;
            serviceCv = serviceCv == null ? 0.4 : serviceCv;
            dayCv = dayCv == null ? 0.1 : dayCv;
            samples = samples == null ? 1000 : samples;
        }
    }

    public record LabRobustnessResult(String instance, String method, double buffer, boolean feasible, String error,
                                      Double distance, Integer vehicles, int samples, Integer windowedStops,
                                      Double onTimePct, Double daysWithLatePct, Double meanLateS, Double overtimePct,
                                      Double makespanMeanS, Double makespanP95S, Double plannedMakespanS) {}
}
