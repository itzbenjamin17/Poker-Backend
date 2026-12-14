package com.pokergame.runtime;

import com.pokergame.room.DomainEvent;
import java.util.ArrayList;
import java.util.List;

/** A {@link RoomPublisher} that records what it was asked to send, and can be told to fail. */
final class RecordingRoomPublisher implements RoomPublisher {

    private final List<Sent> sent = new ArrayList<>();
    private boolean failing;

    @Override
    public synchronized void send(Broadcasts broadcasts, List<DomainEvent> events) {
        if (failing) {
            throw new IllegalStateException("The broker is down.");
        }
        sent.add(new Sent(broadcasts, List.copyOf(events)));
    }

    /** Makes every later send throw. */
    synchronized void failSends() {
        failing = true;
    }

    /** Everything sent so far, oldest first. */
    synchronized List<Sent> getSent() {
        return List.copyOf(sent);
    }

    /** The most recent send. */
    synchronized Sent getLastSent() {
        if (sent.isEmpty()) {
            throw new AssertionError("Nothing was sent.");
        }
        return sent.getLast();
    }

    /** Forgets what was sent so far. */
    synchronized void clear() {
        sent.clear();
    }

    /** One call to {@link #send}. */
    record Sent(Broadcasts broadcasts, List<DomainEvent> events) {
    }
}
