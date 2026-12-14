package com.pokergame.runtime;

/** A room that was just created, and the host's membership of it. */
public record CreatedRoom(String roomId, String hostMembershipId) {

    /** Hides the membership id. */
    @Override
    public String toString() {
        return "CreatedRoom[roomId=" + roomId + ", hostMembershipId=<hidden>]";
    }
}
