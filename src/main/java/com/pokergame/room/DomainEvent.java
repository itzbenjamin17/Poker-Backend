package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.Optional;

public sealed interface DomainEvent {

    /**
     * A message for one player.
     *
     * @param membershipId the membership the message is routed by, so a later member with the same name never gets it
     */
    record PlayerNotice(String playerName, String membershipId, String message) implements DomainEvent {

        /** Checks that every part is present. */
        public PlayerNotice {
            requireNonNull(playerName, "playerName must not be null");
            requireNonNull(membershipId, "membershipId must not be null");
            requireNonNull(message, "message must not be null");
        }

        /** Hides the membership id. */
        @Override
        public String toString() {
            return "PlayerNotice[playerName=" + playerName + ", membershipId=<hidden>, message=" + message + "]";
        }
    }

    /** A player's membership ended. */
    record MembershipEnded(String playerName, String membershipId) implements DomainEvent {

        /** Checks that both parts are present. */
        public MembershipEnded {
            requireNonNull(playerName, "playerName must not be null");
            requireNonNull(membershipId, "membershipId must not be null");
        }

        /** Hides the membership id. */
        @Override
        public String toString() {
            return "MembershipEnded[playerName=" + playerName + ", membershipId=<hidden>]";
        }
    }

    /**
     * The room closed.
     *
     * @param reason empty for the quiet cleanup after a review
     */
    record RoomClosed(Optional<ClosedReason> reason) implements DomainEvent {

        /** Checks that the reason holder is present. */
        public RoomClosed {
            requireNonNull(reason, "reason must not be null");
        }
    }
}
