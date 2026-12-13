package com.pokergame.runtime;

import static java.util.Objects.requireNonNull;

import com.pokergame.views.PrivatePlayerState;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.views.RoomDataResponse;
import java.util.List;
import java.util.Optional;

/**
 * The views that changed in one room change, and only those.
 *
 * @param roomData      for {@code /room/{roomId}}
 * @param publicState   for {@code /game/{gameId}}
 * @param privateStates one per player, for their {@code /user/queue/private}
 */
public record Broadcasts(
        String roomId,
        Optional<RoomDataResponse> roomData,
        Optional<PublicGameStateResponse> publicState,
        List<PrivateState> privateStates) {

    public Broadcasts {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(roomData, "roomData must not be null");
        requireNonNull(publicState, "publicState must not be null");
        privateStates = List.copyOf(privateStates);
    }

    /** One player's private state and the membership it is routed by. */
    public record PrivateState(Caller.Player player, PrivatePlayerState state) {

        public PrivateState {
            requireNonNull(player, "player must not be null");
            requireNonNull(state, "state must not be null");
        }

        /** Hides the membership id and the hole cards. */
        @Override
        public String toString() {
            return "PrivateState[player=" + player + ", state=<hidden>]";
        }
    }
}
