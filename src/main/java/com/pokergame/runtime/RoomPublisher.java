package com.pokergame.runtime;

import com.pokergame.room.DomainEvent;
import java.util.List;

/** Sends what one room change produced to the players. Called while the room lock is held. */
public interface RoomPublisher {

    /** Sends the changed views, then acts on the domain events. */
    void send(Broadcasts broadcasts, List<DomainEvent> events);
}
