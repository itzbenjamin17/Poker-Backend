package com.pokergame.runtime;

import static java.util.Objects.requireNonNull;

import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.Room;
import java.util.Optional;

/** Who is asking the runtime to read or change a room. */
public sealed interface Caller {

    /**
     * Refuses a caller whose membership of the room has ended (ADR-0002).
     *
     * @return {@code MEMBERSHIP_ENDED}, or empty when the caller may go on
     */
    Optional<Rejected> findMembershipRefusal(Room room);

    /** A player, as named by their token. */
    record Player(String name, String roomId, String membershipId) implements Caller {

        public Player {
            requireNonNull(name, "name must not be null");
            requireNonNull(roomId, "roomId must not be null");
            requireNonNull(membershipId, "membershipId must not be null");
        }

        /** Refuses unless the room has a member with this name and membership id. */
        @Override
        public Optional<Rejected> findMembershipRefusal(Room room) {
            boolean member = room.roomId().equals(roomId) && room.hasMember(name, membershipId);
            return member
                    ? Optional.empty()
                    : Optional.of(new Rejected(RejectionCode.MEMBERSHIP_ENDED, "Token membership is stale or invalid."));
        }

        /** Hides the membership id. */
        @Override
        public String toString() {
            return "Player[name=" + name + ", roomId=" + roomId + ", membershipId=<hidden>]";
        }
    }

    /** Someone without a token, who may only create or join a room. */
    record Anonymous() implements Caller {

        @Override
        public Optional<Rejected> findMembershipRefusal(Room room) {
            return Optional.empty();
        }
    }
}
