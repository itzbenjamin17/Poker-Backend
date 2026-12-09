package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.Optional;

/**
 * A deadline the room wants kept, one per {@link ScheduledEventKey}.
 *
 * @param timerVersion taken from the room's counter and never reused
 * @param playerName present only for {@link ScheduledEventType#DISCONNECT_GRACE}
 */
public record ScheduledEvent(ScheduledEventType type, Instant at, long timerVersion, Optional<String> playerName) {

    /**
     * Checks the key rule and that the version is positive.
     *
     * @throws IllegalArgumentException if the player name does not match the type or the version is below 1
     */
    public ScheduledEvent {
        requireNonNull(at, "at must not be null");
        ScheduledEventKey.requireValid(type, playerName);
        if (timerVersion < 1) {
            throw new IllegalArgumentException("timerVersion must be at least 1.");
        }
    }

    /** Returns the key this event is stored under. */
    public ScheduledEventKey key() {
        return new ScheduledEventKey(type, playerName);
    }
}
