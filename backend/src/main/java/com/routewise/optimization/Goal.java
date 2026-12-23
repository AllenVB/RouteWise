package com.routewise.optimization;

/**
 * What ROUTEWISE minimises. The compared algorithms ignore it, so a day's
 * comparison table is always against the same baseline solutions.
 */
public enum Goal {
    /** Lowest money: fuel + driver + vehicle fixed cost (plus the priority penalty). */
    COST,
    /** Shortest total route time (driving + delivery); ties go to the cheaper solution. */
    TIME,
    /**
     * Both at once: cost and time as percentages of the rivals' best, summed. A little
     * more time is accepted when it buys a bigger cost cut, and the other way round.
     */
    BALANCED,
    /**
     * Chosen by the day's shipment count ({@link GoalPolicyProperties}): many shipments
     * favour time, few favour cost, in between balanced. Never sent to the optimizer.
     */
    AUTO
}
