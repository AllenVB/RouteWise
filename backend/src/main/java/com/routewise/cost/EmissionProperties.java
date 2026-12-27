package com.routewise.cost;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Yakıttan CO₂: yanan her litre yakıtın salımı. Varsayılan 2,615 kg/L dizel içindir
 * (MIT CTL, NTM yöntemi); filo benzinliyse ~2,31 verilir.
 *
 * <p>Yakıt planın kendi ölçümüdür (km × araç tüketimi), yani CO₂ de planın tahminidir;
 * trafik, rölanti ve sürüş biçimi bu sayıya girmez.
 *
 * @param co2KgPerFuelL kg CO₂ / L yakıt
 */
@ConfigurationProperties(prefix = "routewise.emissions")
public record EmissionProperties(Double co2KgPerFuelL) {

    public EmissionProperties {
        co2KgPerFuelL = co2KgPerFuelL != null ? co2KgPerFuelL : 2.615;
        if (co2KgPerFuelL <= 0) {
            throw new IllegalArgumentException("routewise.emissions.co2-kg-per-fuel-l pozitif olmalı");
        }
    }

    /** @return kg CO₂, 2 basamak; yakıt bilinmiyorsa null */
    public BigDecimal co2Kg(BigDecimal fuelL) {
        return fuelL == null ? null : co2Kg(fuelL.doubleValue());
    }

    public BigDecimal co2Kg(double fuelL) {
        return BigDecimal.valueOf(fuelL * co2KgPerFuelL).setScale(2, RoundingMode.HALF_UP);
    }
}
