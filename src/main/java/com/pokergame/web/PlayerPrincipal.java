package com.pokergame.web;

import static java.util.Objects.requireNonNull;

import com.pokergame.runtime.Caller;
import java.security.Principal;

/**
 * The player a valid token names: their name, the room the token is bound to and their membership of it.
 *
 * @param playerName   the token's subject
 * @param roomId       the room (and game) the token is bound to
 * @param membershipId the membership the token was issued for
 */
public record PlayerPrincipal(String playerName, String roomId, String membershipId) implements Principal {

    public PlayerPrincipal {
        requireNonNull(playerName, "playerName must not be null");
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(membershipId, "membershipId must not be null");
    }

    /**
     * Refuses a request whose path names a room other than the token's.
     *
     * @param expectedRoomId   the room or game the request targets
     * @param rejectionMessage the client message, which says "room" or "game" as the route does
     * @throws UnauthorisedActionException if the token is bound to another room
     */
    public void assertBoundTo(String expectedRoomId, String rejectionMessage) {
        if (!roomId.equals(expectedRoomId)) {
            throw new UnauthorisedActionException(rejectionMessage);
        }
    }

    /** Returns the runtime caller this token stands for. */
    public Caller.Player toCaller() {
        return new Caller.Player(playerName, roomId, membershipId);
    }

    /** Returns {@code playerName:roomId:membershipId}, the name Spring routes {@code /user/queue/private} by. */
    @Override
    public String getName() {
        return playerName + ":" + roomId + ":" + membershipId;
    }

    /** Hides the membership id. */
    @Override
    public String toString() {
        return "PlayerPrincipal[playerName=" + playerName + ", roomId=" + roomId + ", membershipId=<hidden>]";
    }
}
