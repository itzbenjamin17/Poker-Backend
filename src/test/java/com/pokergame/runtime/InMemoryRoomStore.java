package com.pokergame.runtime;

import com.pokergame.persistence.RoomStore;
import com.pokergame.room.Room;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * A {@link RoomStore} that keeps the last saved state of each room in memory, remembers deletes and quarantines, and
 * loads rooms in room id order, as the real store loads them in file name order.
 */
final class InMemoryRoomStore implements RoomStore {

    private final Map<String, Room> saved = new HashMap<>();
    private final List<String> deletes = new ArrayList<>();
    private final List<String> quarantines = new ArrayList<>();

    @Override
    public synchronized void save(String roomId, Room room) {
        saved.put(roomId, room);
    }

    @Override
    public synchronized Map<String, Room> loadAll() {
        return new TreeMap<>(saved);
    }

    @Override
    public synchronized void delete(String roomId) {
        saved.remove(roomId);
        deletes.add(roomId);
    }

    @Override
    public synchronized void quarantine(String roomId, String reason) {
        saved.remove(roomId);
        quarantines.add(roomId);
    }

    @Override
    public synchronized Set<String> unsavedRoomIds() {
        return Set.of();
    }

    /** The last state saved for the room, unless it was deleted since. */
    synchronized Optional<Room> findSaved(String roomId) {
        return Optional.ofNullable(saved.get(roomId));
    }

    /** Whether the room was deleted. */
    synchronized boolean wasDeleted(String roomId) {
        return deletes.contains(roomId);
    }

    /** Whether the room was quarantined. */
    synchronized boolean wasQuarantined(String roomId) {
        return quarantines.contains(roomId);
    }
}
