package com.pokergame.room;

import java.util.ArrayList;
import java.util.List;

/** A shuffled deck and the position of the next card to deal. */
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

    /** Returns all 52 cards, suit by suit and rank by rank, in a new modifiable list. */
    public static List<Card> listAllCards() {
        List<Card> cards = new ArrayList<>(Suit.values().length * Rank.values().length);
        for (Suit suit : Suit.values()) {
            for (Rank rank : Rank.values()) {
                cards.add(new Card(rank, suit));
            }
        }
        return cards;
    }

    /**
     * Deals the next {@code count} cards.
     *
     * @throws IllegalStateException if fewer cards are left
     */
    public DealtCards deal(int count) {
        if (count > remaining()) {
            throw new IllegalStateException("The deck has only " + remaining() + " cards left.");
        }
        return new DealtCards(cards.subList(next, next + count), new Deck(cards, next + count));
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

    /** The cards dealt, in order, and the deck that remains. */
    public record DealtCards(List<Card> cards, Deck rest) {

        /** Copies the card list. */
        public DealtCards {
            cards = List.copyOf(cards);
        }
    }
}
