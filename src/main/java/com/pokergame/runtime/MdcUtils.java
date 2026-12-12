package com.pokergame.runtime;

import org.slf4j.MDC;

/**
 * Sets the Mapped Diagnostic Context (MDC) for code that runs outside a request: creating a room, a timer firing,
 * recovery. Requests get theirs from {@code web}'s JWT filter and STOMP interceptor.
 */
public final class MdcUtils {

    private MdcUtils() {
        // utility class
    }

    /**
     * Sets exactly these MDC keys on the current thread until the returned scope closes: a null value removes its
     * key, so nothing from earlier work on this thread is left behind.
     *
     * @return a scope that restores the previous context on close
     */
    public static MdcScope setContext(String roomId, String playerName, String sessionId) {
        MdcScope scope = new MdcScope(
                MDC.get(MdcKeys.ROOM_ID), MDC.get(MdcKeys.PLAYER_NAME), MDC.get(MdcKeys.SESSION_ID));
        putOrRemove(MdcKeys.ROOM_ID, roomId);
        putOrRemove(MdcKeys.PLAYER_NAME, playerName);
        putOrRemove(MdcKeys.SESSION_ID, sessionId);
        return scope;
    }

    private static void putOrRemove(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        } else {
            MDC.remove(key);
        }
    }

    /** Restores the MDC values that were there before {@link #setContext}; closing it again changes nothing. */
    public static final class MdcScope implements AutoCloseable {

        private final String previousRoomId;
        private final String previousPlayerName;
        private final String previousSessionId;
        private boolean closed;

        private MdcScope(String previousRoomId, String previousPlayerName, String previousSessionId) {
            this.previousRoomId = previousRoomId;
            this.previousPlayerName = previousPlayerName;
            this.previousSessionId = previousSessionId;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            putOrRemove(MdcKeys.ROOM_ID, previousRoomId);
            putOrRemove(MdcKeys.PLAYER_NAME, previousPlayerName);
            putOrRemove(MdcKeys.SESSION_ID, previousSessionId);
        }
    }
}
