package com.routewise.optimization;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which goal ROUTEWISE uses when the caller asks for {@link Goal#AUTO}, by the
 * number of shipments being routed that day.
 *
 * <ul>
 *   <li>fewer than {@code economyBelow}: {@link Goal#COST} — a quiet day; the
 *       priority is the cheapest way to deliver</li>
 *   <li>otherwise: {@link Goal#BALANCED} — price/performance, price first</li>
 *   <li>only when {@code fastAbove} is set, more than that: {@link Goal#TIME} — the
 *       last vehicle's return (when the day ends) is minimised, even at a higher cost</li>
 * </ul>
 *
 * <p>By default {@code fastAbove} is unset: a cheaper day is what the customer notices
 * first, so the fastest goal is never picked on its own; it stays available on request.
 *
 * @param economyBelow lower threshold (default 5)
 * @param fastAbove    upper threshold, or {@code null} (default) for no automatic fastest goal
 */
@ConfigurationProperties(prefix = "routewise.goal-policy")
public record GoalPolicyProperties(Integer economyBelow, Integer fastAbove) {

    /**
     * Price first in {@link Goal#BALANCED}: 1% of cost weighs as much as this many percent
     * of time. The optimizer uses the same weight ({@code COST_PRIORITY} in objective.py).
     */
    public static final double COST_PRIORITY = 2.0;

    public GoalPolicyProperties {
        economyBelow = economyBelow != null ? economyBelow : 5;
        if (economyBelow < 1 || (fastAbove != null && fastAbove < economyBelow)) {
            throw new IllegalArgumentException(
                    "routewise.goal-policy: economy-below >= 1 ve fast-above >= economy-below olmalı");
        }
    }

    public Goal resolve(int shipmentCount) {
        if (fastAbove != null && shipmentCount > fastAbove) {
            return Goal.TIME;
        }
        if (shipmentCount < economyBelow) {
            return Goal.COST;
        }
        return Goal.BALANCED;
    }
}
