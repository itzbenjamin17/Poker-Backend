package com.pokergame.room;

import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;

/** Applies player actions and the betting-round timers. Not written yet. */
final class BettingRules {

    private BettingRules() {
    }

    /**
     * Applies a player action and moves the turn or the phase.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome apply(Room room, PlayerActed command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("BettingRules.apply is not written yet");
    }

    /**
     * Handles the auto-advance and turn-timeout timers.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("BettingRules.onTimer is not written yet");
    }
}
