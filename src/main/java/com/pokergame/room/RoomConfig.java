package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.Optional;

/** The room's settings plus when it was created. */
public record RoomConfig(RoomSettings settings, Instant createdAt) {

    /** The fewest seats a room may have. */
    public static final int MIN_PLAYERS = 2;
    /** The most seats a room may have. */
    public static final int MAX_PLAYERS = 10;
    /** The smallest small blind. */
    public static final int MIN_SMALL_BLIND = 1;
    /** How many small blinds the big blind must at least be. */
    public static final int BIG_BLIND_MULTIPLE = 2;

    /**
     * Repeats the game-rule check of {@link Room#create} as a last defence.
     *
     * @throws IllegalArgumentException if a game rule is broken
     */
    public RoomConfig {
        requireNonNull(settings, "settings must not be null");
        requireNonNull(createdAt, "createdAt must not be null");
        findViolation(settings).ifPresent(reason -> {
            throw new IllegalArgumentException(reason);
        });
    }

    /** Returns the reason the settings break a game rule, if they do. */
    static Optional<String> findViolation(RoomSettings settings) {
        if (settings.roomName().isBlank()) {
            return Optional.of("Room name is required.");
        }
        if (settings.maxPlayers() < MIN_PLAYERS || settings.maxPlayers() > MAX_PLAYERS) {
            return Optional.of("Max players must be between " + MIN_PLAYERS + " and " + MAX_PLAYERS + ".");
        }
        if (settings.smallBlind() < MIN_SMALL_BLIND) {
            return Optional.of("Small blind must be at least " + MIN_SMALL_BLIND + ".");
        }
        if (settings.bigBlind() < (long) BIG_BLIND_MULTIPLE * settings.smallBlind()) {
            return Optional.of("Big blind must be at least twice the small blind.");
        }
        if (settings.buyIn() < settings.bigBlind()) {
            return Optional.of("Buy-in must be at least the big blind amount.");
        }
        return Optional.empty();
    }
}
