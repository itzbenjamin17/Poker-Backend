package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.Optional;

/**
 * Identifies a scheduled event by its type, plus the player for disconnect grace.
 *
 * @param playerName present only for {@link ScheduledEventType#DISCONNECT_GRACE}
 */
public record ScheduledEventKey(ScheduledEventType type, Optional<String> playerName) {

    /**
     * Checks the player name against the type.
     *
     * @throws IllegalArgumentException if the player name does not match the type
     */
    public ScheduledEventKey {
        requireValid(type, playerName);
    }

    /**
     * Checks that a player is named exactly when the type is disconnect grace.
     *
     * @throws IllegalArgumentException if the player name does not match the type
     */
    static void requireValid(ScheduledEventType type, Optional<String> playerName) {
        requireNonNull(type, "type must not be null");
        requireNonNull(playerName, "playerName must not be null");
        if (playerName.isPresent() != (type == ScheduledEventType.DISCONNECT_GRACE)) {
            throw new IllegalArgumentException(
                    "A player name is required for DISCONNECT_GRACE and not allowed for other types.");
        }
    }

    /** Creates the key of a type that has no player. */
    public static ScheduledEventKey of(ScheduledEventType type) {
        return new ScheduledEventKey(type, Optional.empty());
    }

    /** Creates the key of one player's disconnect grace. */
    public static ScheduledEventKey disconnectGrace(String playerName) {
        return new ScheduledEventKey(ScheduledEventType.DISCONNECT_GRACE, Optional.of(playerName));
    }
}
