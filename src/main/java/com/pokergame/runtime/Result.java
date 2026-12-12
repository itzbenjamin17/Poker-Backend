package com.pokergame.runtime;

import static java.util.Objects.requireNonNull;

import com.pokergame.room.Outcome;
import com.pokergame.room.RejectionCode;

/** What a {@link RoomService} method returns: what the caller asked for, or why it was refused. */
public sealed interface Result<T> {

    /** Returns a refusal with the same code and reason as the room's. */
    static <T> Result<T> refuse(Outcome.Rejected rejected) {
        return new Refused<>(rejected.code(), rejected.reason());
    }

    /**
     * The request was carried out.
     *
     * @param value null only for a {@code Result<Void>}
     */
    record Ok<T>(T value) implements Result<T> {
    }

    /** The request was refused and nothing changed, except that an expired lobby may have closed. */
    record Refused<T>(RejectionCode code, String reason) implements Result<T> {

        public Refused {
            requireNonNull(code, "code must not be null");
            requireNonNull(reason, "reason must not be null");
        }

        /** Returns the same refusal as the result of another request. */
        <U> Refused<U> retyped() {
            return new Refused<>(code, reason);
        }
    }
}
