package com.pokergame.runtime;

/**
 * Thrown by {@link RoomService#create}, {@link RoomService#join} and {@link RoomService#submit} once shutdown has
 * begun, so {@code web} can answer 503 without reading the message.
 */
public class ServerShuttingDownException extends IllegalStateException {

    /** Creates the exception with the fixed message "The server is shutting down." */
    public ServerShuttingDownException() {
        super("The server is shutting down.");
    }
}
