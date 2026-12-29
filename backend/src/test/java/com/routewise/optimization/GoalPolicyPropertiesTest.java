package com.routewise.optimization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class GoalPolicyPropertiesTest {

    private final GoalPolicyProperties policy = new GoalPolicyProperties(5, null);

    @ParameterizedTest(name = "{0} kargo -> {1}")
    @CsvSource({
            "1, COST", "4, COST",          // alt eşiğin altı: en ucuz
            "5, BALANCED", "11, BALANCED", "40, BALANCED"   // gerisi: fiyat/performans, en hızlı hiç seçilmez
    })
    @DisplayName("varsayılan kural: kargo sayısına göre hedef, en hızlı kendiliğinden seçilmez")
    void shouldPickGoalByShipmentCount(int count, Goal expected) {
        assertThat(policy.resolve(count)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "üst eşik 20, {0} kargo -> {1}")
    @CsvSource({"4, COST", "20, BALANCED", "21, TIME"})
    @DisplayName("üst eşik verilirse çok yoğun günde en hızlı seçilir")
    void shouldPickFastestOnlyAboveAConfiguredThreshold(int count, Goal expected) {
        assertThat(new GoalPolicyProperties(5, 20).resolve(count)).isEqualTo(expected);
    }

    @Test
    @DisplayName("eşik verilmezse alt eşik 5, üst eşik yok")
    void shouldDefaultToFiveAndNoFastest() {
        GoalPolicyProperties defaults = new GoalPolicyProperties(null, null);
        assertThat(defaults.economyBelow()).isEqualTo(5);
        assertThat(defaults.fastAbove()).isNull();
    }

    @Test
    @DisplayName("ters eşik reddedilir")
    void shouldRejectInvertedThresholds() {
        assertThatThrownBy(() -> new GoalPolicyProperties(10, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
