package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.List;
import java.util.Optional;

/**
 * Who sits where in the current hand.
 *
 * @param handSeatOrder kept even as players bust or leave
 */
public record Seating(
        List<String> handSeatOrder,
        Optional<String> dealer,
        Optional<String> smallBlind,
        Optional<String> bigBlind,
        Optional<String> currentPlayer) {

    /** Copies the seat order. */
    public Seating {
        handSeatOrder = List.copyOf(handSeatOrder);
        requireNonNull(dealer, "dealer must not be null");
        requireNonNull(smallBlind, "smallBlind must not be null");
        requireNonNull(bigBlind, "bigBlind must not be null");
        requireNonNull(currentPlayer, "currentPlayer must not be null");
    }
}
