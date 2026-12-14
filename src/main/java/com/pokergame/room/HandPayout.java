package com.pokergame.room;

import java.util.Map;
import java.util.Set;

/** How a settled hand was paid out. */
public record HandPayout(
        Map<String, Integer> potWinnings,
        Map<String, Integer> refunds,
        Set<String> winners,
        int remainder,
        boolean wentToShowdown) {

    /**
     * Copies the collections and checks the remainder.
     *
     * @throws IllegalArgumentException if the remainder is negative
     */
    public HandPayout {
        potWinnings = Map.copyOf(potWinnings);
        refunds = Map.copyOf(refunds);
        winners = Set.copyOf(winners);
        if (remainder < 0) {
            throw new IllegalArgumentException("Remainder cannot be negative.");
        }
    }
}
