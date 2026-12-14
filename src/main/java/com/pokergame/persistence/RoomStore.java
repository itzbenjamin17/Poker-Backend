package com.pokergame.persistence;

import com.pokergame.room.Room;
import java.util.Map;
import java.util.Set;

/**
 * Keeps rooms across a server restart. The caller serializes calls for one room; calls for different rooms may run
 * at the same time.
 */
public interface RoomStore {

    /**
     * Saves the latest state of a room. A failure to write is logged and leaves the room in
     * {@link #unsavedRoomIds()}, and is never thrown, so the caller can keep playing from memory and save again
     * later.
     */
    void save(String roomId, Room room);

    /**
     * Loads every saved room, ignoring files whose name is not a room id. A file that cannot be loaded, or whose
     * room id differs from its file name, is quarantined and left out.
     *
     * @return the rooms by room id, in file name order
     * @throws PersistenceException if the save directory cannot be read or an encryption key is missing
     */
    Map<String, Room> loadAll();

    /**
     * Removes a room's saved state. A failure to write is logged and leaves the room in
     * {@link #unsavedRoomIds()}, and is never thrown; call {@code delete} again to retry.
     */
    void delete(String roomId);

    /**
     * Sets a room's file aside as corrupted so it is never loaded again, and forgets everything about the room.
     *
     * @param reason what is wrong with the room, logged but never saved
     * @throws PersistenceException if the file cannot be moved
     */
    void quarantine(String roomId, String reason);

    /** Returns the rooms whose latest save or delete failed and has not succeeded since. */
    Set<String> unsavedRoomIds();
}
