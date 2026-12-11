package com.pokergame.persistence;

import com.pokergame.room.Room;
import java.util.Map;
import java.util.Set;

/** Saves nothing and loads nothing; used when {@code poker.persistence.enabled} is false. */
final class NoOpRoomStore implements RoomStore {

    @Override
    public void save(String roomId, Room room) {
    }

    @Override
    public Map<String, Room> loadAll() {
        return Map.of();
    }

    @Override
    public void delete(String roomId) {
    }

    @Override
    public void quarantine(String roomId, String reason) {
    }

    @Override
    public Set<String> unsavedRoomIds() {
        return Set.of();
    }
}
