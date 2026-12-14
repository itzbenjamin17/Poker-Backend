package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.Optional;

/** What the creator chose for a room. */
public record RoomSettings(
        String roomName,
        int maxPlayers,
        int smallBlind,
        int bigBlind,
        int buyIn,
        Optional<String> passwordHash) {

    /** Checks that no part is null. */
    public RoomSettings {
        requireNonNull(roomName, "roomName must not be null");
        requireNonNull(passwordHash, "passwordHash must not be null");
    }

    /** Hides the password hash. */
    @Override
    public String toString() {
        return "RoomSettings[roomName=" + roomName + ", maxPlayers=" + maxPlayers + ", smallBlind=" + smallBlind
                + ", bigBlind=" + bigBlind + ", buyIn=" + buyIn
                + ", password=" + (passwordHash.isPresent() ? "<set>" : "<none>") + "]";
    }
}
