package com.pokergame.runtime;

import com.pokergame.persistence.PersistenceException;
import com.pokergame.persistence.RoomStore;
import com.pokergame.room.Room;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A {@link RoomStore} in front of an {@link InMemoryRoomStore} that can be told to fail writes or loads. While writes
 * fail, a save or delete never reaches the store behind it and leaves the room unsaved, as the real store does; once
 * healed, the next save or delete of the room goes through and clears it.
 */
final class FailingRoomStore implements RoomStore {

    private final InMemoryRoomStore disk;
    private final Set<String> unsaved = new LinkedHashSet<>();
    private boolean writesFail;
    private boolean loadsFail;
    private boolean quarantineFails;
    private int writeCount;

    FailingRoomStore(InMemoryRoomStore disk) {
        this.disk = disk;
    }

    @Override
    public synchronized void save(String roomId, Room room) {
        writeCount++;
        if (writesFail) {
            unsaved.add(roomId);
            return;
        }
        disk.save(roomId, room);
        unsaved.remove(roomId);
    }

    @Override
    public synchronized Map<String, Room> loadAll() {
        if (loadsFail) {
            throw new PersistenceException("The save directory cannot be read.");
        }
        return disk.loadAll();
    }

    @Override
    public synchronized void delete(String roomId) {
        writeCount++;
        if (writesFail) {
            unsaved.add(roomId);
            return;
        }
        disk.delete(roomId);
        unsaved.remove(roomId);
    }

    @Override
    public synchronized void quarantine(String roomId, String reason) {
        if (quarantineFails) {
            throw new PersistenceException("The quarantine directory cannot be written.");
        }
        disk.quarantine(roomId, reason);
        unsaved.remove(roomId);
    }

    @Override
    public synchronized Set<String> unsavedRoomIds() {
        return Set.copyOf(unsaved);
    }

    /** Makes every later save and delete fail. */
    synchronized void failWrites() {
        writesFail = true;
    }

    /** Makes loading throw, as the real store does when the save directory cannot be read or a key is missing. */
    synchronized void failLoads() {
        loadsFail = true;
    }

    /** Makes {@link #quarantine(String, String)} throw a {@link PersistenceException}. */
    synchronized void failQuarantine() {
        quarantineFails = true;
    }

    /** Lets later saves and deletes through again. */
    synchronized void healWrites() {
        writesFail = false;
    }

    /** How many saves and deletes were asked for so far, failed or not. */
    synchronized int getWriteCount() {
        return writeCount;
    }
}
