package com.pokergame.room;

import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;

/** Game end, game and lobby inactivity and cleanup. Not written yet. */
final class EndingRules {

    private EndingRules() {
    }

    /**
     * Handles game end, inactivity and cleanup timers.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("EndingRules.onTimer is not written yet");
    }
}
