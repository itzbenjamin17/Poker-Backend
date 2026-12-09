package com.pokergame.room;

public enum LobbyPhase {
    /** Players are joining; no game has started. */
    LOBBY,
    /** A game is running. */
    IN_GAME,
    /** The game has ended; the room stays up for review until its cleanup deadline. */
    FINISHED
}
