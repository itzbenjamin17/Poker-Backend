package com.pokergame.room;

import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerUnready;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;

/** Ready, unready, the countdown and the next hand. Not written yet. */
final class ReadyRules {

    private ReadyRules() {
    }

    /**
     * Marks a player ready and starts the next hand when everyone is.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome markReady(Room room, PlayerReady command, Instant now, Deck freshDeck, RoomTimings timings) {
        throw new UnsupportedOperationException("ReadyRules.markReady is not written yet");
    }

    /**
     * Takes back a ready mark.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome markUnready(Room room, PlayerUnready command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("ReadyRules.markUnready is not written yet");
    }

    /**
     * Handles the ready-open, ready-timeout and new-hand timers.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, Deck freshDeck, RoomTimings timings) {
        throw new UnsupportedOperationException("ReadyRules.onTimer is not written yet");
    }
}
