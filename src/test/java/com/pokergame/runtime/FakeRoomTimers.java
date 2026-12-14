package com.pokergame.runtime;

import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventKey;
import com.pokergame.room.ScheduledEventType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** {@link RoomTimers} that start nothing: they keep what each room wants so a test can fire it by hand. */
final class FakeRoomTimers implements RoomTimers {

    private final Map<String, List<ScheduledEvent>> running = new HashMap<>();
    private final Map<String, Consumer<ScheduledEvent>> callbacks = new HashMap<>();
    private boolean cancelled;

    @Override
    public synchronized void sync(String roomId, List<ScheduledEvent> wanted, Consumer<ScheduledEvent> onFire) {
        running.put(roomId, List.copyOf(wanted));
        callbacks.put(roomId, onFire);
    }

    /** Stops every room's timers; the callbacks are kept, so a test can still fire a timer that was already due. */
    @Override
    public synchronized void cancelAll() {
        running.clear();
        cancelled = true;
    }

    /** Whether {@link #cancelAll} was called. */
    synchronized boolean wasCancelled() {
        return cancelled;
    }

    /** The timers running for the room; empty once its timers were stopped or it never had any. */
    synchronized List<ScheduledEvent> getRunning(String roomId) {
        return running.getOrDefault(roomId, List.of());
    }

    /** The running timer of this type, which has no player. */
    synchronized Optional<ScheduledEvent> findRunning(String roomId, ScheduledEventType type) {
        return find(roomId, ScheduledEventKey.of(type));
    }

    /** The running disconnect grace timer of the player. */
    synchronized Optional<ScheduledEvent> findRunningGrace(String roomId, String playerName) {
        return find(roomId, ScheduledEventKey.disconnectGrace(playerName));
    }

    /** The callback last given for the room, as a timer started then would hold it. */
    synchronized Consumer<ScheduledEvent> getCallback(String roomId) {
        Consumer<ScheduledEvent> callback = callbacks.get(roomId);
        if (callback == null) {
            throw new AssertionError("No timers were ever synced for " + roomId + ".");
        }
        return callback;
    }

    /** Fires the running timer of this type, which has no player, as the real timer would. */
    void fire(String roomId, ScheduledEventType type) {
        fire(roomId, findRunning(roomId, type)
                .orElseThrow(() -> new AssertionError("No " + type + " timer is running.")));
    }

    /** Fires the player's running disconnect grace timer, as the real timer would. */
    void fireGrace(String roomId, String playerName) {
        fire(roomId, findRunningGrace(roomId, playerName)
                .orElseThrow(() -> new AssertionError("No grace timer is running for " + playerName + ".")));
    }

    /** Runs the callback last given for the room with {@code event}, whether or not the event still runs. */
    void fire(String roomId, ScheduledEvent event) {
        getCallback(roomId).accept(event);
    }

    private Optional<ScheduledEvent> find(String roomId, ScheduledEventKey key) {
        return getRunning(roomId).stream().filter(event -> event.key().equals(key)).findFirst();
    }
}
