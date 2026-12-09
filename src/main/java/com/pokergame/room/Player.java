package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.List;

/**
 * One player's chips and cards in a game, identified by name (unique ignoring case).
 *
 * @param out no chips left and out of the game
 */
public record Player(
        String name,
        int chips,
        int currentBet,
        boolean folded,
        boolean allIn,
        boolean out,
        boolean readyForNextHand,
        List<Card> holeCards,
        List<Card> bestHand,
        HandRank handRank) {

    /**
     * Copies the card lists and checks the identity and chip counts.
     *
     * @throws IllegalArgumentException if the name is blank or an amount is negative
     */
    public Player {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Player name required.");
        }
        if (chips < 0) {
            throw new IllegalArgumentException("Chips cannot be negative.");
        }
        if (currentBet < 0) {
            throw new IllegalArgumentException("Current bet cannot be negative.");
        }
        holeCards = List.copyOf(holeCards);
        bestHand = List.copyOf(bestHand);
        requireNonNull(handRank, "handRank must not be null");
    }

    /** Hides the hole cards and the best hand. */
    @Override
    public String toString() {
        return "Player[name=" + name + ", chips=" + chips + ", currentBet=" + currentBet + ", folded=" + folded
                + ", allIn=" + allIn + ", out=" + out + ", readyForNextHand=" + readyForNextHand
                + ", holeCards=<hidden>, bestHand=<hidden>, handRank=" + handRank + "]";
    }
}
