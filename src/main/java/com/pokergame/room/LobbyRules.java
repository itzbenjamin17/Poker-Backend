package com.pokergame.room;

import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import java.time.Instant;

/** Join, leave and host transfer. Not written yet. */
final class LobbyRules {

    private LobbyRules() {
    }

    /**
     * Adds a player to the lobby.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome join(Room room, JoinRoom command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("LobbyRules.join is not written yet");
    }

    /**
     * Removes a player and moves the host if needed.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome leave(Room room, LeaveRoom command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("LobbyRules.leave is not written yet");
    }
}
