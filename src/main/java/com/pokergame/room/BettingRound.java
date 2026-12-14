package com.pokergame.room;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The current betting round.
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

    /** Returns a betting round that has just started. */
    static BettingRound start() {
        return new BettingRound(0, false, Set.of(), 0, Map.of());
    }

    /** Returns a copy whose highest bet is {@code bet} if that is more than it was. */
    BettingRound raiseHighestBet(int bet) {
        return new BettingRound(Math.max(currentHighestBet, bet), allPlayersHadInitialTurn, actedPlayers,
                lastFullRaise, previousBets);
    }

    /** Returns a copy whose highest bet is lowered to {@code bet}, once the player who made the higher bet left. */
    BettingRound capHighestBet(int bet) {
        return new BettingRound(bet, allPlayersHadInitialTurn, actedPlayers, lastFullRaise, previousBets);
    }

    /** Returns a copy that records every player who can act as having had a first turn. */
    BettingRound markInitialTurnsDone() {
        return new BettingRound(currentHighestBet, true, actedPlayers, lastFullRaise, previousBets);
    }

    /** Returns a copy that records a full raise of {@code size}, which sets the next minimum raise. */
    BettingRound recordFullRaise(int size) {
        return new BettingRound(currentHighestBet, allPlayersHadInitialTurn, actedPlayers, size, previousBets);
    }

    /** Returns a copy with no full raise recorded, so the minimum raise is the big blind again. */
    BettingRound clearFullRaise() {
        return new BettingRound(currentHighestBet, allPlayersHadInitialTurn, actedPlayers, 0, previousBets);
    }

    /** Returns a copy that records the player's turn and their bet after it. */
    BettingRound recordTurn(String playerName, int betAfterTurn) {
        Set<String> acted = new HashSet<>(actedPlayers);
        acted.add(playerName);
        Map<String, Integer> bets = new HashMap<>(previousBets);
        bets.put(playerName, betAfterTurn);
        return new BettingRound(currentHighestBet, allPlayersHadInitialTurn, acted, lastFullRaise, bets);
    }

    /** Returns a copy in which nobody has acted. */
    BettingRound clearActedPlayers() {
        return new BettingRound(currentHighestBet, allPlayersHadInitialTurn, Set.of(), lastFullRaise, previousBets);
    }
}
