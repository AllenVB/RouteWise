package com.routewise.optimization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class GoalPolicyPropertiesTest {

    private final GoalPolicyProperties policy = new GoalPolicyProperties(5, 10);

    @ParameterizedTest(name = "{0} kargo -> {1}")
    @CsvSource({
            "1, COST", "4, COST",          // alt eşiğin altı: en ucuz
            "5, BALANCED", "7, BALANCED", "10, BALANCED",   // eşikler dahil: fiyat/performans
            "11, TIME", "40, TIME"         // üst eşiğin üstü: gününde dağıt
    })
    @DisplayName("kargo sayısına göre hedef")
    void shouldPickGoalByShipmentCount(int count, Goal expected) {
        assertThat(policy.resolve(count)).isEqualTo(expected);
    }

    @Test
    @DisplayName("eşik verilmezse 5 ve 10")
    void shouldDefaultToFiveAndTen() {
        GoalPolicyProperties defaults = new GoalPolicyProperties(null, null);
        assertThat(defaults.economyBelow()).isEqualTo(5);
        assertThat(defaults.fastAbove()).isEqualTo(10);
    }

    @Test
    @DisplayName("ters eşik reddedilir")
    void shouldRejectInvertedThresholds() {
        assertThatThrownBy(() -> new GoalPolicyProperties(10, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
