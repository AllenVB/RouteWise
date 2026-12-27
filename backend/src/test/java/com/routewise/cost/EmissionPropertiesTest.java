package com.routewise.cost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EmissionPropertiesTest {

    @Test
    @DisplayName("varsayılan dizel katsayısı: 10 L → 26,15 kg CO₂")
    void shouldDefaultToDiesel() {
        EmissionProperties p = new EmissionProperties(null);

        assertThat(p.co2KgPerFuelL()).isEqualTo(2.615);
        assertThat(p.co2Kg(new BigDecimal("10"))).isEqualByComparingTo("26.15");
        assertThat(p.co2Kg(1.0)).isEqualByComparingTo("2.62");
    }

    @Test
    @DisplayName("yakıt bilinmiyorsa CO₂ de yok")
    void shouldBeNullWithoutFuel() {
        assertThat(new EmissionProperties(2.31).co2Kg((BigDecimal) null)).isNull();
    }

    @Test
    @DisplayName("sıfır ya da negatif katsayı reddedilir")
    void shouldRejectNonPositive() {
        assertThatThrownBy(() -> new EmissionProperties(0.0)).isInstanceOf(IllegalArgumentException.class);
    }
}
