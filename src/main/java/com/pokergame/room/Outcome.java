package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.List;
import java.util.Optional;

/** The result of {@link Room#handle} or {@link Room#create}. */
public sealed interface Outcome {

    /** The command was accepted. */
    record Applied(Room next, List<DomainEvent> events) implements Outcome {

        /** Copies the event list. */
        public Applied {
            requireNonNull(next, "next must not be null");
            events = List.copyOf(events);
        }

        /** Returns the event that closes the room, if the events have one. */
        public Optional<DomainEvent.RoomClosed> findRoomClosed() {
            return events.stream()
                    .filter(DomainEvent.RoomClosed.class::isInstance)
                    .map(DomainEvent.RoomClosed.class::cast)
                    .findFirst();
        }
    }

    /** The command was refused and nothing changed. */
    record Rejected(RejectionCode code, String reason) implements Outcome {

        /** Checks that both parts are present. */
        public Rejected {
            requireNonNull(code, "code must not be null");
            requireNonNull(reason, "reason must not be null");
        }
    }
}
