package com.pokergame.views;

import java.util.List;

/**
 * One player's private state: the only place hole cards are shown before a showdown.
 *
 * @param playerId   the player's id, which is their name
 * @param handNumber the hand number this private state belongs to
 * @param holeCards  the player's own hole cards as compact card strings such as {@code "AS"} and {@code "10D"}
 */
public record PrivatePlayerState(
        String playerId,
        long handNumber,
        List<String> holeCards
) {

    /** Copies the card list; a missing list becomes empty. */
    public PrivatePlayerState {
        holeCards = holeCards == null ? List.of() : List.copyOf(holeCards);
    }
}
