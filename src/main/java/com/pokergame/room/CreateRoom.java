package com.pokergame.room;

import static java.util.Objects.requireNonNull;

/** A request to create a new room. */
public record CreateRoom(String roomId, String hostName, String hostMembershipId, RoomSettings settings) {

    public CreateRoom {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(hostName, "hostName must not be null");
        requireNonNull(hostMembershipId, "hostMembershipId must not be null");
        requireNonNull(settings, "settings must not be null");
    }

    /** Hides the membership id. */
    @Override
    public String toString() {
        return "CreateRoom[roomId=" + roomId + ", hostName=" + hostName + ", hostMembershipId=<hidden>, settings="
                + settings + "]";
    }
}
