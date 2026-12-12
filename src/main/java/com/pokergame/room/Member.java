package com.pokergame.room;

/**
 * A player who belongs to a room.
 *
 * @param membershipId created when they joined; a rejoin gets a new one
 */
public record Member(String name, String membershipId, boolean connected) {

    /**
     * Checks that the name and membership id are present.
     *
     * @throws IllegalArgumentException if either is blank
     */
    public Member {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Member name cannot be null or empty.");
        }
        if (membershipId == null || membershipId.isBlank()) {
            throw new IllegalArgumentException("Membership id cannot be null or empty.");
        }
    }

    /** Hides the membership id. */
    @Override
    public String toString() {
        return "Member[name=" + name + ", membershipId=<hidden>, connected=" + connected + "]";
    }

    /** Returns a copy that has a WebSocket open. */
    Member markConnected() {
        return new Member(name, membershipId, true);
    }

    /** Returns a copy that has no WebSocket open. */
    Member markDisconnected() {
        return new Member(name, membershipId, false);
    }
}
