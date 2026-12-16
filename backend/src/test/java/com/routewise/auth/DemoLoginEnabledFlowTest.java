package com.routewise.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.routewise.support.ApiTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"routewise.auth.demo-login.enabled=true",
        "routewise.auth.demo-login.email=demo-firma@test"})
class DemoLoginEnabledFlowTest extends ApiTest {

    @BeforeEach
    void seed() {
        user("demo-firma@test", "COMPANY");
    }

    @Test
    @DisplayName("ayar açıkken firma hesabıyla oturum açar; belirteç korumalı uçlarda geçer")
    void shouldSignInAsCompany() throws Exception {
        String body = mvc.perform(post("/api/v1/auth/demo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("COMPANY"))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");

        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("demo-firma@test"));
    }

    @Test
    @DisplayName("ayarlı hesap firma değilse oturum vermez")
    void shouldRefuseNonCompanyAccount() throws Exception {
        jdbc.update("UPDATE users SET role = 'COURIER' WHERE email = 'demo-firma@test'");

        mvc.perform(post("/api/v1/auth/demo")).andExpect(status().isInternalServerError());
    }
}
