package com.routewise.courier;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param approachStopsAhead "kurye yaklaşıyor" bildirimi, bir durak kapanınca sıradaki bu kadar
 *                           açık durağın alıcısına gider (varsayılan 3; 0 kapatır)
 * @param farFromAddressM    kapanış konumu adrese bundan uzaksa (konum hatası düşüldükten sonra)
 *                           durak firmaya işaretlenir (varsayılan 200 m)
 */
@ConfigurationProperties(prefix = "routewise.courier")
public record CourierProperties(Integer approachStopsAhead, Integer farFromAddressM) {

    public CourierProperties {
        approachStopsAhead = approachStopsAhead != null ? approachStopsAhead : 3;
        farFromAddressM = farFromAddressM != null ? farFromAddressM : 200;
        if (approachStopsAhead < 0 || farFromAddressM < 1) {
            throw new IllegalArgumentException(
                    "routewise.courier: approach-stops-ahead >= 0 ve far-from-address-m >= 1 olmalı");
        }
    }

    /**
     * Konum hatası payı düşüldükten sonra bile eşiğin ötesinde mi? Hatası büyük bir
     * konum kuryeyi haksız yere "uzakta" göstermesin.
     *
     * @return null: kapanışta konum yok
     */
    public Boolean isFar(Integer distanceM, Integer accuracyM) {
        if (distanceM == null) {
            return null;
        }
        int margin = accuracyM == null ? 0 : accuracyM;
        return distanceM - margin > farFromAddressM;
    }
}
