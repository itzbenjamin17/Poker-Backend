package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * End-to-end test verifying real WebSocket disconnect detection and reconnect grace restoration.
 */
@Tag("e2e")
@DisplayName("Player reconnect E2E")
class PlayerReconnectE2E extends AbstractE2ESupport {

    private static final String HOST_NAME = "ReconnectHost";
    private static final String GUEST_NAME = "ReconnectGuest";

    @Test
    @DisplayName("should let a disconnected player reconnect, receive broadcasts again, and keep acting")
    void givenActiveGame_whenPlayerDisconnectsAndReconnects_thenBroadcastsResumeAndPlayerCanAct() {
        String roomName = uniqueRoomName("ReconnectRoom");
        PlayerClient host = createPlayer(roomName, HOST_NAME, 2);
        String gameId = host.roomId();
        PlayerClient guest = joinPlayer(roomName, GUEST_NAME);
        client.startGame(gameId, host.token());

        host.connect().subscribeGame();
        guest.connect().subscribeGame();

        String currentName = host.publicState().path("currentPlayerName").asString();
        boolean hostActsFirst = HOST_NAME.equals(currentName);
        PlayerClient current = hostActsFirst ? host : guest;
        PlayerClient other = hostActsFirst ? guest : host;

        current.awaitPlayerStatus(current.name(), "ACTIVE");
        current.awaitPlayerStatus(other.name(), "ACTIVE");

        performActionByCurrentPlayer(
                current,
                "CALL",
                0,
                current,
                other,
                state -> "PRE_FLOP".equals(state.path("phase").asString())
                        && other.name().equals(state.path("currentPlayerName").asString()));

        other.disconnect();
        current.awaitPlayerStatus(other.name(), "DISCONNECTED");

        other.reconnectToGame();
        current.awaitPlayerStatus(other.name(), "ACTIVE");
        other.awaitPlayerStatus(other.name(), "ACTIVE");
        long revisionBeforeCheck = other.publicState().path("stateRevision").asLong();

        other.sendAction("CHECK", 0);

        JsonNode flopOnOther = other.awaitPublicState(state -> "FLOP".equals(state.path("phase").asString()));
        JsonNode flopOnCurrent = current.awaitPublicState(state -> "FLOP".equals(state.path("phase").asString()));

        for (JsonNode flopState : new JsonNode[] {flopOnOther, flopOnCurrent}) {
            assertThat(flopState.path("stateRevision").asLong()).isGreaterThan(revisionBeforeCheck);
            assertThat(flopState.path("communityCards")).hasSize(3);
            assertThat(flopState.path("pot").asInt()).isEqualTo(40);
            for (JsonNode player : flopState.path("players")) {
                assertThat(player.path("status").asString()).isEqualTo("ACTIVE");
                assertThat(isAbsent(player.path("disconnectDeadlineEpochMs")))
                        .as("%s must have no reconnect deadline", player.path("name").asString())
                        .isTrue();
            }
        }
    }
}
