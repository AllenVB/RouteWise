package com.routewise.courier;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Kuryenin durağı kapattığı andaki konumu: cihazdan tek seferlik okunur, canlı
 * izleme değildir. Hepsi isteğe bağlı; enlem ve boylam birlikte verilir.
 *
 * @param accuracyM cihazın bildirdiği konum hatası (metre)
 */
public record CloseLocation(
        @DecimalMin(value = "-90", message = "Enlem -90 ile 90 arasında olmalı.")
        @DecimalMax(value = "90", message = "Enlem -90 ile 90 arasında olmalı.")
        Double lat,
        @DecimalMin(value = "-180", message = "Boylam -180 ile 180 arasında olmalı.")
        @DecimalMax(value = "180", message = "Boylam -180 ile 180 arasında olmalı.")
        Double lon,
        @PositiveOrZero(message = "Konum hatası negatif olamaz.")
        @DecimalMax(value = MAX_ACCURACY_M, message = "Konum hatası en fazla 100 km olabilir.")
        Double accuracyM) {

    /** Bundan büyük bir hata konum değil; sınır ayrıca sayıyı int'e sığdırır. */
    public static final String MAX_ACCURACY_M = "100000";

    @AssertTrue(message = "Enlem ve boylam birlikte verilmeli.")
    public boolean isComplete() {
        return (lat == null) == (lon == null);
    }

    public boolean present() {
        return lat != null && lon != null;
    }
}
