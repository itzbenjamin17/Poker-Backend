package com.pokergame.views;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Public lobby snapshot of a room.
 *
 * @param inactivityDeadlineEpochMs lobby or game inactivity deadline in UTC epoch ms, or {@code null}
 * @param closedReason              why the room has just closed (for example {@code "HOST_LEFT"} or
 *                                  {@code "INACTIVITY"}); {@code null}, and left out of the JSON, while open
 */
public record RoomDataResponse(
        String roomId,
        String roomName,
        int maxPlayers,
        int buyIn,
        int smallBlind,
        int bigBlind,
        List<RoomPlayer> players,
        boolean canStartGame,
        boolean gameStarted,
        boolean gameFinished,
        Long inactivityDeadlineEpochMs,
        Long serverTimeEpochMs,
        @JsonInclude(JsonInclude.Include.NON_NULL) String closedReason) {

    /** Copies the player list; a missing list becomes empty. */
    public RoomDataResponse {
        players = players == null ? List.of() : List.copyOf(players);
    }

    /**
     * Member entry inside a {@link RoomDataResponse}.
     *
     * @param name   player display name
     * @param isHost whether the player is currently the room host
     */
    public record RoomPlayer(String name, boolean isHost) {
    }
}
