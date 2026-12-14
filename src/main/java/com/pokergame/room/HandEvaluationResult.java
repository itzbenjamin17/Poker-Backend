package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.List;

/** The best five cards a player can make, and their rank. */
record HandEvaluationResult(List<Card> bestHand, HandRank handRank) {

    /** Copies the cards and checks that both parts are present. */
    HandEvaluationResult {
        requireNonNull(bestHand, "bestHand must not be null");
        requireNonNull(handRank, "handRank must not be null");
        bestHand = List.copyOf(bestHand);
    }
}
