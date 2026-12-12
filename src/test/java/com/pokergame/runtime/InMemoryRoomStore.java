package com.pokergame.runtime;

import com.pokergame.persistence.RoomStore;
import com.pokergame.room.Room;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A {@link RoomStore} that keeps the last saved state of each room in memory and remembers deletes. */
final class InMemoryRoomStore implements RoomStore {

    private final Map<String, Room> saved = new HashMap<>();
    private final List<String> deletes = new ArrayList<>();

    @Override
    public synchronized void save(String roomId, Room room) {
        saved.put(roomId, room);
    }

    @Override
    public synchronized Map<String, Room> loadAll() {
        return Map.copyOf(saved);
    }

    @Override
    public synchronized void delete(String roomId) {
        saved.remove(roomId);
        deletes.add(roomId);
    }

    @Override
    public synchronized void quarantine(String roomId, String reason) {
        saved.remove(roomId);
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
}
