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

    /** Tells whether the player still holds a live hand: not folded and not out. */
    public boolean inHand() {
        return !folded && !out;
    }

    /** Tells whether the player can still act in this hand: in the hand and not all-in. */
    public boolean canAct() {
        return inHand() && !allIn;
    }

    /** Hides the hole cards and the best hand. */
    @Override
    public String toString() {
        return "Player[name=" + name + ", chips=" + chips + ", currentBet=" + currentBet + ", folded=" + folded
                + ", allIn=" + allIn + ", out=" + out + ", readyForNextHand=" + readyForNextHand
                + ", holeCards=<hidden>, bestHand=<hidden>, handRank=" + handRank + "]";
    }

    /** Creates a seated player with a full stack and no cards. */
    static Player seated(String name, int chips) {
        return new Player(name, chips, 0, false, false, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    /** Returns a copy that has won {@code amount} more chips, from a pot or a refund of an uncalled bet. */
    Player winChips(int amount) {
        return new Player(name, chips + amount, currentBet, folded, allIn, out, readyForNextHand, holeCards, bestHand,
                handRank);
    }

    /**
     * Returns a copy that has put {@code amount} more chips into the current bet.
     *
     * @throws IllegalArgumentException if the amount is negative or more than the stack
     */
    Player pay(int amount) {
        if (amount < 0 || amount > chips) {
            throw new IllegalArgumentException("Cannot pay " + amount + " from a stack of " + chips + ".");
        }
        int left = chips - amount;
        return new Player(name, left, currentBet + amount, folded, allIn || left == 0, out, readyForNextHand,
                holeCards, bestHand, handRank);
    }

    /** Returns a copy that has folded. */
    Player fold() {
        return new Player(name, chips, currentBet, true, allIn, out, readyForNextHand, holeCards, bestHand,
                handRank);
    }

    /** Returns a copy whose current bet is back to 0, for a new betting round. */
    Player clearCurrentBet() {
        return new Player(name, chips, 0, folded, allIn, out, readyForNextHand, holeCards, bestHand, handRank);
    }

    /** Returns a copy that is out of the game. */
    Player markOut() {
        return new Player(name, chips, currentBet, folded, allIn, true, readyForNextHand, holeCards, bestHand,
                handRank);
    }

    /** Returns a copy that is ready for the next hand. */
    Player markReady() {
        return new Player(name, chips, currentBet, folded, allIn, out, true, holeCards, bestHand, handRank);
    }

    /** Returns a copy that is not ready for the next hand. */
    Player markUnready() {
        return new Player(name, chips, currentBet, folded, allIn, out, false, holeCards, bestHand, handRank);
    }

    /** Returns a copy holding these hole cards. */
    Player receiveHoleCards(List<Card> cards) {
        return new Player(name, chips, currentBet, folded, allIn, out, readyForNextHand, cards, bestHand, handRank);
    }

    /** Returns a copy showing its evaluated best hand. */
    Player showBestHand(List<Card> cards, HandRank rank) {
        return new Player(name, chips, currentBet, folded, allIn, out, readyForNextHand, holeCards, cards, rank);
    }

    /** Returns a copy cleared for a new hand: chips and the out mark stay, everything else resets. */
    Player clearForNewHand() {
        return new Player(name, chips, 0, false, false, out, false, List.of(), List.of(), HandRank.NO_HAND);
    }
}
