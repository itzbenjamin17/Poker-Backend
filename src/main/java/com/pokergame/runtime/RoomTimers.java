package com.pokergame.runtime;

import com.pokergame.room.ScheduledEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * Keeps a room's running timers matching the scheduled events the room wants.
 */
public interface RoomTimers {

    /**
     * Starts, stops and replaces timers so that exactly {@code wanted} are running
     * for the room.
     *
     * @param onFire run with the event when its timer goes off
     */
    void sync(String roomId, List<ScheduledEvent> wanted, Consumer<ScheduledEvent> onFire);
}
