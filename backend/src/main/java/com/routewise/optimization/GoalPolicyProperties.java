package com.routewise.optimization;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which goal ROUTEWISE uses when the caller asks for {@link Goal#AUTO}, by the
 * number of shipments being routed that day.
 *
 * <ul>
 *   <li>more than {@code fastAbove}: {@link Goal#TIME} — a busy day; the priority is
 *       getting everything delivered that day, so the last vehicle's return
 *       (when the day ends) is minimised</li>
 *   <li>fewer than {@code economyBelow}: {@link Goal#COST} — a quiet day; the
 *       priority is the cheapest way to deliver</li>
 *   <li>in between (inclusive): {@link Goal#BALANCED} — price/performance</li>
 * </ul>
 *
 * @param economyBelow lower threshold (default 5)
 * @param fastAbove    upper threshold (default 10)
 */
@ConfigurationProperties(prefix = "routewise.goal-policy")
public record GoalPolicyProperties(Integer economyBelow, Integer fastAbove) {

    public GoalPolicyProperties {
        economyBelow = economyBelow != null ? economyBelow : 5;
        fastAbove = fastAbove != null ? fastAbove : 10;
        if (economyBelow < 1 || fastAbove < economyBelow) {
            throw new IllegalArgumentException(
                    "routewise.goal-policy: economy-below >= 1 ve fast-above >= economy-below olmalı");
        }
    }

    public Goal resolve(int shipmentCount) {
        if (shipmentCount > fastAbove) {
            return Goal.TIME;
        }
        if (shipmentCount < economyBelow) {
            return Goal.COST;
        }
        return Goal.BALANCED;
    }
}
