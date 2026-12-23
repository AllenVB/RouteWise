package com.routewise.courier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.routewise.common.geo.Points;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CourierPropertiesTest {

    @Test
    @DisplayName("Varsayılanlar: 3 durak önceden haber, 200 m uzaklık eşiği")
    void shouldUseDefaultsWhenUnset() {
        CourierProperties p = new CourierProperties(null, null);

        assertThat(p.approachStopsAhead()).isEqualTo(3);
        assertThat(p.farFromAddressM()).isEqualTo(200);
    }

    @Test
    @DisplayName("Geçersiz ayar uygulamayı başlatmaz")
    void shouldRejectInvalidValues() {
        assertThatThrownBy(() -> new CourierProperties(-1, 200)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CourierProperties(3, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Uzaklık, konum hatası düşüldükten sonra eşiği aşarsa uzakta sayılır")
    void shouldSubtractAccuracyBeforeComparing() {
        CourierProperties p = new CourierProperties(3, 200);

        assertThat(p.isFar(null, 10)).isNull();
        assertThat(p.isFar(201, null)).isTrue();
        assertThat(p.isFar(200, null)).isFalse();
        assertThat(p.isFar(260, 80)).isFalse();
        assertThat(p.isFar(400, 80)).isTrue();
    }

    @Test
    @DisplayName("Haversine uzaklığı: 0.001° enlem ≈ 111 m, aynı nokta 0")
    void shouldMeasureShortDistances() {
        assertThat(Points.distanceM(40.35, 27.97, 40.35, 27.97)).isZero();
        assertThat(Points.distanceM(40.35, 27.97, 40.351, 27.97)).isBetween(110.0, 112.0);
    }
}
