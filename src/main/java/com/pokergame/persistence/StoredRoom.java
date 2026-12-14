package com.pokergame.persistence;

import com.pokergame.room.Room;

/**
 * What one WAL record holds: a room, or a tombstone for a room that was deleted.
 *
 * @param room {@code null} exactly when {@code deleted} is true
 */
record StoredRoom(boolean deleted, Room room) {

    static final StoredRoom TOMBSTONE = new StoredRoom(true, null);

    /**
     * Checks that a tombstone carries no room and a saved room does.
     *
     * @throws IllegalArgumentException if they disagree
     */
    StoredRoom {
        if (deleted != (room == null)) {
            throw new IllegalArgumentException("A stored room is either deleted or holds a room.");
        }
    }
}
