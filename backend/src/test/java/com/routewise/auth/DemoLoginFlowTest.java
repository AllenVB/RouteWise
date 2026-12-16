package com.routewise.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.routewise.support.ApiTest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DemoLoginFlowTest extends ApiTest {

    @Test
    @DisplayName("ayar kapalıyken (varsayılan) şifresiz giriş yok: 404")
    void shouldRefuseWhenDisabled() throws Exception {
        user("firma@routewise.local", "COMPANY");

        mvc.perform(post("/api/v1/auth/demo"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }
}
