package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.List;
import java.util.Optional;

/** Set while the game waits for a disconnected sole contender to return or run out of time on their grace period. */
public record DisconnectedPause(Optional<ForfeitReason> reason, List<String> forfeitedPlayers) {

    /** Copies the player list. */
    public DisconnectedPause {
        requireNonNull(reason, "reason must not be null");
        forfeitedPlayers = List.copyOf(forfeitedPlayers);
    }
}
