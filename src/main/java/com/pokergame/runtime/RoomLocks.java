package com.pokergame.runtime;

import static java.util.Objects.requireNonNull;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One lock per room, so all reads and writes to a room happen one thread at a time (ADR-0007).
 * <p>
 * A thread may lock the room it already holds again. Locking a different room while holding one throws
 * {@link IllegalStateException}, so two rooms can never deadlock each other. A room's entry is removed once nobody
 * holds or waits for its lock.
 * </p>
 */
final class RoomLocks {

    private final ConcurrentMap<String, RoomEntry> entries = new ConcurrentHashMap<>();

    // The room this thread holds, for the cross-room check; cleared when the thread's last lease on it closes.
    private final ThreadLocal<String> heldRoomId = new ThreadLocal<>();

    /**
     * Locks the room, waiting if another thread holds it, and returns the lease that unlocks it.
     *
     * @throws IllegalStateException if the current thread already holds a different room
     */
    RoomLease acquire(String roomId) {
        requireNonNull(roomId, "roomId must not be null");
        String held = heldRoomId.get();
        if (held != null && !held.equals(roomId)) {
            throw new IllegalStateException("Cannot lock room " + roomId + " while holding room " + held);
        }
        RoomEntry entry = reserveEntry(roomId);
        entry.lock.lock();
        heldRoomId.set(roomId);
        return new RoomLease(roomId, entry);
    }

    /** Counts the rooms that have an entry: someone holds or waits for their lock. */
    int countRoomEntries() {
        return entries.size();
    }

    /** Counts the holder, the waiting threads and the holder's nested leases on the room's lock. */
    int countReservations(String roomId) {
        RoomEntry entry = entries.get(roomId);
        return entry != null ? entry.reservations.get() : 0;
    }

    // Every acquisition reserves the entry before it waits, so the entry cannot be removed while a thread is
    // queued on its lock; otherwise a newcomer would create a second lock for the same room.
    private RoomEntry reserveEntry(String roomId) {
        return entries.compute(roomId, (_, existing) -> {
            RoomEntry entry = existing != null ? existing : new RoomEntry();
            entry.reservations.incrementAndGet();
            return entry;
        });
    }

    private void releaseReservation(String roomId, RoomEntry entry) {
        entries.compute(roomId, (_, existing) -> {
            if (existing == entry && existing.reservations.decrementAndGet() == 0) {
                return null;
            }
            return existing;
        });
    }

    private static final class RoomEntry {
        final ReentrantLock lock = new ReentrantLock();
        final AtomicInteger reservations = new AtomicInteger();
    }

    /** An open hold on one room's lock; closing it unlocks the room. */
    final class RoomLease implements AutoCloseable {
        private final String roomId;
        private final RoomEntry entry;
        private boolean closed;

        private RoomLease(String roomId, RoomEntry entry) {
            this.roomId = roomId;
            this.entry = entry;
        }

        /**
         * Unlocks the room and releases this lease's reservation. Closing a lease again changes nothing.
         *
         * @throws IllegalMonitorStateException if the lease is open and another thread holds it
         */
        @Override
        public void close() {
            if (closed) {
                return;
            }
            if (!entry.lock.isHeldByCurrentThread()) {
                throw new IllegalMonitorStateException("Lease must be closed by the thread that acquired it");
            }
            closed = true;
            try {
                entry.lock.unlock();
            } finally {
                releaseReservation(roomId, entry);
                if (!entry.lock.isHeldByCurrentThread()) {
                    heldRoomId.remove();
                }
            }
        }
    }
}
