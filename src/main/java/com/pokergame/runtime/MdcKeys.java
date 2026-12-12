package com.pokergame.runtime;

/** The Mapped Diagnostic Context (MDC) keys that tie log lines to a room, a player and a WebSocket session. */
public final class MdcKeys {

    public static final String ROOM_ID = "roomId";
    public static final String PLAYER_NAME = "playerName";
    public static final String SESSION_ID = "sessionId";

    private MdcKeys() {
        // utility class
    }
}
