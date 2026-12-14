package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.time.Duration;

/** The durations behind the room's deadlines. */
public record RoomTimings(
        Duration gameEndDisplayDelay,
        Duration roundEndDisplayDelay,
        Duration readyCountdown,
        Duration turnAllowance,
        Duration autoAdvanceStepDelay,
        Duration finalShowdownDisplayDelay,
        Duration gameInactivityAllowance,
        Duration disconnectGracePeriod,
        Duration lobbyInactivity) {

    /**
     * Checks that every duration is present and not negative.
     *
     * @throws IllegalArgumentException if a duration is negative
     */
    public RoomTimings {
        requireNotNegative(gameEndDisplayDelay, "gameEndDisplayDelay");
        requireNotNegative(roundEndDisplayDelay, "roundEndDisplayDelay");
        requireNotNegative(readyCountdown, "readyCountdown");
        requireNotNegative(turnAllowance, "turnAllowance");
        requireNotNegative(autoAdvanceStepDelay, "autoAdvanceStepDelay");
        requireNotNegative(finalShowdownDisplayDelay, "finalShowdownDisplayDelay");
        requireNotNegative(gameInactivityAllowance, "gameInactivityAllowance");
        requireNotNegative(disconnectGracePeriod, "disconnectGracePeriod");
        requireNotNegative(lobbyInactivity, "lobbyInactivity");
    }

    private static void requireNotNegative(Duration value, String name) {
        requireNonNull(value, name + " must not be null");
        if (value.isNegative()) {
            throw new IllegalArgumentException(name + " must not be negative.");
        }
    }
}
