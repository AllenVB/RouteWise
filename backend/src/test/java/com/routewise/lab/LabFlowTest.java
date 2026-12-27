package com.routewise.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.routewise.common.error.ApiException;
import com.routewise.lab.LabDtos.LabInstance;
import com.routewise.lab.LabDtos.LabMethod;
import com.routewise.lab.LabDtos.LabRobustnessRequest;
import com.routewise.lab.LabDtos.LabRobustnessResult;
import com.routewise.lab.LabDtos.LabSolveRequest;
import com.routewise.lab.LabDtos.LabSolveResult;
import com.routewise.optimization.client.OptimizerClient;
import com.routewise.support.ApiTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/** Algorithm lab: a thin proxy to the optimizer, company only, validated at the edge. */
class LabFlowTest extends ApiTest {

    @MockitoBean
    private OptimizerClient optimizer;

    private static final LabSolveResult SOLVED = new LabSolveResult("A-n32-k5", "CVRP", "ALNS", 3L, "quick", true,
            null, 784.0, 0.0, 5, 784.0, 1200.0, null, 784.0, 5, true,
            List.of(List.of(82.0, 76.0), List.of(96.0, 44.0)), List.of(List.of(1)), Map.of("random", 1.2));

    @BeforeEach
    void setUp() {
        user("firma@test", "COMPANY");
        user("kurye@test", "COURIER");
    }

    private ResultActions postAs(String email, String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", bearer(email))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Nested
    class Reads {

        @Test
        @DisplayName("örnek kataloğu optimizer'dan olduğu gibi gelir")
        void shouldListInstances() throws Exception {
            doReturn(List.of(new LabInstance("c101", "VRPTW", "C1", 100, 200, 828.94, 10, false)))
                    .when(optimizer).labInstances();

            mvc.perform(get("/api/v1/lab/instances").header("Authorization", bearer("firma@test")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("c101"))
                    .andExpect(jsonPath("$[0].bksVehicles").value(10))
                    .andExpect(jsonPath("$[0].bksOptimal").value(false));
        }

        @Test
        @DisplayName("hazır sonuçlar biçimi değiştirilmeden geçer")
        void shouldPassResultsThrough() throws Exception {
            doReturn(new ObjectMapper().readTree("{\"budget\":\"full\",\"cvrp\":{\"summary\":{\"ALNS\":{\"best\":7}}}}"))
                    .when(optimizer).labResults();

            mvc.perform(get("/api/v1/lab/results").header("Authorization", bearer("firma@test")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.budget").value("full"))
                    .andExpect(jsonPath("$.cvrp.summary.ALNS.best").value(7));
        }

        @Test
        @DisplayName("sonuç dosyası yoksa 404")
        void shouldReturn404WhenResultsMissing() throws Exception {
            doThrow(ApiException.notFound("Hazır laboratuvar sonucu")).when(optimizer).labResults();

            mvc.perform(get("/api/v1/lab/results").header("Authorization", bearer("firma@test")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }

        @Test
        @DisplayName("kurye laboratuvarı göremez")
        void shouldForbidCourier() throws Exception {
            mvc.perform(get("/api/v1/lab/instances").header("Authorization", bearer("kurye@test")))
                    .andExpect(status().isForbidden());
            verify(optimizer, never()).labInstances();
        }
    }

    @Nested
    class Solve {

        @Test
        @DisplayName("varsayılan tohum 1 ve sert aralık; yanıt rotaları ve operatör ağırlıklarını taşır")
        void shouldApplyDefaults() throws Exception {
            doReturn(SOLVED).when(optimizer).labSolve(any());

            postAs("firma@test", "/api/v1/lab/solve", "{\"instance\":\"A-n32-k5\",\"method\":\"ALNS\"}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.feasible").value(true))
                    .andExpect(jsonPath("$.gapPct").value(0.0))
                    .andExpect(jsonPath("$.coords[1][0]").value(96.0))
                    .andExpect(jsonPath("$.routes[0][0]").value(1))
                    .andExpect(jsonPath("$.operatorWeights.random").value(1.2));

            ArgumentCaptor<LabSolveRequest> sent = ArgumentCaptor.forClass(LabSolveRequest.class);
            verify(optimizer).labSolve(sent.capture());
            assertThat(sent.getValue()).isEqualTo(new LabSolveRequest("A-n32-k5", LabMethod.ALNS, 1L, true));
        }

        @Test
        @DisplayName("esnek aralık ve tohum iletilir")
        void shouldForwardSoftWindowsAndSeed() throws Exception {
            doReturn(SOLVED).when(optimizer).labSolve(any());

            postAs("firma@test", "/api/v1/lab/solve",
                    "{\"instance\":\"c101\",\"method\":\"ROUTEWISE\",\"seed\":42,\"hardWindows\":false}")
                    .andExpect(status().isOk());

            ArgumentCaptor<LabSolveRequest> sent = ArgumentCaptor.forClass(LabSolveRequest.class);
            verify(optimizer).labSolve(sent.capture());
            assertThat(sent.getValue().seed()).isEqualTo(42L);
            assertThat(sent.getValue().hardWindows()).isFalse();
        }

        @Test
        @DisplayName("bilinmeyen yöntem, boş örnek ya da negatif tohum 400; optimizer çağrılmaz")
        void shouldRejectInvalidInput() throws Exception {
            for (String body : List.of("{\"instance\":\"c101\",\"method\":\"GENETIC\"}",
                    "{\"instance\":\"\",\"method\":\"ALNS\"}",
                    "{\"instance\":\"c101\"}",
                    "{\"instance\":\"c101\",\"method\":\"ALNS\",\"seed\":-1}")) {
                postAs("firma@test", "/api/v1/lab/solve", body).andExpect(status().isBadRequest());
            }
            verify(optimizer, never()).labSolve(any());
        }

        @Test
        @DisplayName("bilinmeyen örnek 404")
        void shouldReturn404ForUnknownInstance() throws Exception {
            doThrow(ApiException.notFound("Test örneği")).when(optimizer).labSolve(any());

            postAs("firma@test", "/api/v1/lab/solve", "{\"instance\":\"zzz\",\"method\":\"ALNS\"}")
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    class Robustness {

        @Test
        @DisplayName("varsayılan gürültü ve 1000 gün; sonuç oranları taşınır")
        void shouldApplyDefaults() throws Exception {
            doReturn(new LabRobustnessResult("c101", "ROUTEWISE", 0.1, true, null, 828.9, 10, 1000, 100, 97.5, 40.0,
                    12.0, 0.0, 9000.0, 9800.0, 8800.0)).when(optimizer).labRobustness(any());

            postAs("firma@test", "/api/v1/lab/robustness", "{\"instance\":\"c101\",\"buffer\":0.1}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.onTimePct").value(97.5))
                    .andExpect(jsonPath("$.samples").value(1000));

            ArgumentCaptor<LabRobustnessRequest> sent = ArgumentCaptor.forClass(LabRobustnessRequest.class);
            verify(optimizer).labRobustness(sent.capture());
            assertThat(sent.getValue()).isEqualTo(
                    new LabRobustnessRequest("c101", LabMethod.ROUTEWISE, 1L, 0.1, 0.25, 0.4, 0.1, 1000));
        }

        @Test
        @DisplayName("tampon %50'yi, örnek sayısı 2000'i aşamaz")
        void shouldRejectOutOfRange() throws Exception {
            postAs("firma@test", "/api/v1/lab/robustness", "{\"instance\":\"c101\",\"buffer\":0.9}")
                    .andExpect(status().isBadRequest());
            postAs("firma@test", "/api/v1/lab/robustness", "{\"instance\":\"c101\",\"samples\":5000}")
                    .andExpect(status().isBadRequest());
            verify(optimizer, never()).labRobustness(any());
        }
    }
}
