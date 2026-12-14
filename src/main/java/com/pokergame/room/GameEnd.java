package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.List;
import java.util.Optional;

/** How a game ended, kept for the review. */
public record GameEnd(
        Optional<String> winner,
        int winnerChips,
        boolean forfeit,
        boolean abandoned,
        Optional<GameEndReason> reason,
        List<String> forfeitedPlayers,
        String message,
        List<FinalStanding> finalStandings,
        List<String> finalRoster) {

    /** Copies the lists. */
    public GameEnd {
        requireNonNull(winner, "winner must not be null");
        requireNonNull(reason, "reason must not be null");
        requireNonNull(message, "message must not be null");
        forfeitedPlayers = List.copyOf(forfeitedPlayers);
        finalStandings = List.copyOf(finalStandings);
        finalRoster = List.copyOf(finalRoster);
    }

    /** One player's result. */
    public record FinalStanding(String name, int chips) {
    }
}
