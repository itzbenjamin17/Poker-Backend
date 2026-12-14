package com.pokergame.room;

import static java.util.Objects.requireNonNull;

public record Card(Rank rank, Suit suit) {

    public Card {
        requireNonNull(rank, "rank must not be null");
        requireNonNull(suit, "suit must not be null");
    }

    /** Returns the rank's numeric value; an ace is 14. */
    int value() {
        return rank.getValue();
    }
}
