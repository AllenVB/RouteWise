package com.routewise.optimization;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Saate göre trafik öğrenmesi ({@link TrafficLearner}).
 *
 * @param enabled         kapalıysa planlar serbest akış süresiyle yapılır (bugünkü davranış)
 * @param lookbackDays    bu kadar günlük kapanışlardan öğrenilir (varsayılan 60)
 * @param minObservations bir saatte bundan az gözlem varsa o saat serbest akış sayılır (varsayılan 10)
 * @param priorWeight     az veride çarpanı 1'e çeken ağırlık, gözlem sayısı cinsinden (varsayılan 20):
 *                        n gözlemde çarpan = (n × eğim + ağırlık × 1) / (n + ağırlık)
 * @param minLegSpreadS   bir saatteki bacak sürelerinin standart sapması bundan küçükse eğim
 *                        güvenilir değildir, o saat serbest akış sayılır (varsayılan 60 s)
 * @param minFactor       çarpanın alt sınırı (varsayılan 0,8)
 * @param maxFactor       çarpanın üst sınırı (varsayılan 2,5)
 */
@ConfigurationProperties(prefix = "routewise.traffic")
public record TrafficProperties(Boolean enabled, Integer lookbackDays, Integer minObservations, Integer priorWeight,
                                Integer minLegSpreadS, Double minFactor, Double maxFactor) {

    /** Optimizer'ın kabul ettiği aralık (python: MIN/MAX_TRAFFIC_FACTOR). */
    static final double OPTIMIZER_MIN = 0.5;
    static final double OPTIMIZER_MAX = 4.0;

    public TrafficProperties {
        enabled = enabled == null || enabled;
        lookbackDays = lookbackDays != null ? lookbackDays : 60;
        minObservations = minObservations != null ? minObservations : 10;
        priorWeight = priorWeight != null ? priorWeight : 20;
        minLegSpreadS = minLegSpreadS != null ? minLegSpreadS : 60;
        minFactor = minFactor != null ? minFactor : 0.8;
        maxFactor = maxFactor != null ? maxFactor : 2.5;
        if (lookbackDays < 1 || minObservations < 2 || priorWeight < 0 || minLegSpreadS < 0
                || minFactor < OPTIMIZER_MIN || maxFactor > OPTIMIZER_MAX || minFactor > 1 || maxFactor < 1) {
            throw new IllegalArgumentException("routewise.traffic: lookback-days >= 1, min-observations >= 2, "
                    + "prior-weight >= 0, min-leg-spread-s >= 0, 0.5 <= min-factor <= 1 <= max-factor <= 4 olmalı");
        }
    }
}
