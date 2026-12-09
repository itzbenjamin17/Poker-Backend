package com.pokergame.room;

import java.util.Map;
import java.util.Set;

/**
 * The state of the current betting round.
 *
 * @param lastFullRaise 0 when there has been none, so the big blind applies
 */
public record BettingRound(
        int currentHighestBet,
        boolean allPlayersHadInitialTurn,
        Set<String> actedPlayers,
        int lastFullRaise,
        Map<String, Integer> previousBets) {

    /**
     * Copies the collections and checks the amounts.
     *
     * @throws IllegalArgumentException if an amount is negative
     */
    public BettingRound {
        if (currentHighestBet < 0 || lastFullRaise < 0) {
            throw new IllegalArgumentException("Bet amounts cannot be negative.");
        }
        actedPlayers = Set.copyOf(actedPlayers);
        previousBets = Map.copyOf(previousBets);
    }
}
