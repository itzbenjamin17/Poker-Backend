package com.pokergame.runtime;

import com.pokergame.room.ScheduledEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * Keeps a room's running timers matching the scheduled events the room wants.
 */
public interface RoomTimers {

    /**
     * Starts, stops and replaces timers so that the room has a running timer for each
     * {@code wanted} event, and no others. A failure is logged by the implementation and is never thrown. Calls
     * for the same room must not run at the same time: call it only while holding that room's lock.
     *
     * @param onFire run with the event when its timer goes off
     */
    void sync(String roomId, List<ScheduledEvent> wanted, Consumer<ScheduledEvent> onFire);

    /** Stops every running timer of every room; called once, at shutdown. */
    void cancelAll();
}
