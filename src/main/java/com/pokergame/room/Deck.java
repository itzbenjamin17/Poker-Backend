package com.pokergame.room;

import java.util.List;

/**
 * A shuffled deck and the position of the next card to deal. Dealing moves only the position; the card
 * list is shared, never copied.
 */
public record Deck(List<Card> cards, int next) {

    /**
     * Copies the card list and checks the position.
     *
     * @throws IllegalArgumentException if the position is outside the deck
     */
    public Deck {
        cards = List.copyOf(cards);
        if (next < 0 || next > cards.size()) {
            throw new IllegalArgumentException("next must be between 0 and " + cards.size() + ".");
        }
    }

    /**
     * Deals the next card.
     *
     * @throws IllegalStateException if no cards are left
     */
    public Dealt deal() {
        if (next >= cards.size()) {
            throw new IllegalStateException("The deck has no cards left.");
        }
        return new Dealt(cards.get(next), new Deck(cards, next + 1));
    }

    /** Returns how many cards have not been dealt. */
    public int remaining() {
        return cards.size() - next;
    }

    /** Prints the position and the number of cards left */
    @Override
    public String toString() {
        return "Deck[next=" + next + ", remaining=" + remaining() + ", cards=<hidden>]";
    }

    /** The card dealt and the deck that remains. */
    public record Dealt(Card card, Deck rest) {
    }
}
