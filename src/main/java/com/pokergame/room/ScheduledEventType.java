package com.pokergame.room;

/** Which timer a scheduled event is, and so what happens when it fires. */
public enum ScheduledEventType {
    AUTO_ADVANCE,
    READY_OPEN,
    READY_TIMEOUT,
    NEW_HAND,
    CLEANUP,
    TURN_TIMEOUT,
    GAME_END,
    /** One per player whose disconnect grace is running. */
    DISCONNECT_GRACE,
    GAME_INACTIVITY,
    LOBBY_INACTIVITY
}
