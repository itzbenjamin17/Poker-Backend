package com.pokergame.room;

import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.ServerRestarted;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;

/**
 * Handles players who disconnect, forfeit or claim a win, and the state after a
 * restart. Not written yet.
 **/
final class DepartureRules {

    private DepartureRules() {
    }

    /**
     * Lets the last player left claim the win.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome claimWin(Room room, ClaimWin command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("DepartureRules.claimWin is not written yet");
    }

    /**
     * Starts a player's disconnect grace.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome disconnect(Room room, PlayerDisconnected command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("DepartureRules.disconnect is not written yet");
    }

    /**
     * Stops a player's disconnect grace.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome reconnect(Room room, PlayerReconnected command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("DepartureRules.reconnect is not written yet");
    }

    /**
     * Marks everyone disconnected with a fresh grace after a restart.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome serverRestarted(Room room, ServerRestarted command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("DepartureRules.serverRestarted is not written yet");
    }

    /**
     * Handles an expired disconnect grace.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("DepartureRules.onTimer is not written yet");
    }
}
