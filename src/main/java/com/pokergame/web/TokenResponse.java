package com.pokergame.web;

/**
 * What create and join return: the player's token, their room, and their name as it was stored.
 */
public record TokenResponse(String token, String roomId, String playerName) {

    /** Hides the token. */
    @Override
    public String toString() {
        return "TokenResponse[token=<hidden>, roomId=" + roomId + ", playerName=" + playerName + "]";
    }
}
