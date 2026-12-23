package com.routewise.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.routewise.address.AddressDtos.Coordinate;

/**
 * Sade sipariş girişi: müşteri adı, ağırlık, teslim günü ve haritada seçilen konum.
 *
 * @param phone       isteğe bağlı; aynı telefonla gelen sipariş aynı müşteriye yazılır
 * @param addressNote isteğe bağlı (bina, daire); yoksa adres sokak adından oluşur
 * @param timeWindowStart isteğe bağlı esnek teslimat saati aralığı; bitişle birlikte verilir
 */
public record OrderRequest(
        @NotBlank(message = "Müşteri adı gerekli.")
        @Size(max = 150, message = "Müşteri adı en fazla 150 karakter olabilir.")
        String customerName,

        @Pattern(regexp = "^\\+?[0-9 ]{7,20}$", message = "Telefon yalnızca rakam içermeli (7–20 hane).")
        String phone,

        @NotNull(message = "Ağırlık gerekli.")
        @DecimalMin(value = "0.01", message = "Ağırlık sıfırdan büyük olmalı.")
        @DecimalMax(value = "1000", message = "Ağırlık en fazla 1000 kg olabilir.")
        BigDecimal weightKg,

        @NotNull(message = "Teslim günü gerekli.")
        LocalDate deliveryDate,

        @NotNull(message = "Haritada teslimat noktasını seç.")
        @Valid
        Coordinate location,

        @Size(max = 200, message = "Adres notu en fazla 200 karakter olabilir.")
        String addressNote,

        LocalTime timeWindowStart,
        LocalTime timeWindowEnd) {

    public OrderRequest(String customerName, String phone, BigDecimal weightKg, LocalDate deliveryDate,
                        Coordinate location, String addressNote) {
        this(customerName, phone, weightKg, deliveryDate, location, addressNote, null, null);
    }
}
