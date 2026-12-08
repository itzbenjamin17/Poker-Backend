package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.PokerApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * Black-box E2E tests verifying lobby inactivity closure and active-game inactivity abandonment in
 * a dedicated fast-inactivity Spring context.
 */
@Tag("e2e")
@SpringBootTest(
        classes = PokerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "poker.room.lobby-inactivity-ms=1500",
                "poker.game.game-inactivity-allowance-ms=2000",
                "poker.game.turn-allowance-ms=20000",
                "poker.room.disconnect-grace-period-ms=20000",
                "poker.game.game-end-display-delay-ms=1000"
        })
@DisplayName("Lobby and game inactivity E2E")
class InactivityE2E extends AbstractE2ESupport {

    @Test
    @DisplayName("should close an idle lobby due to inactivity, push closedReason, and return 404 on reads")
    void givenIdleLobby_whenInactivityExpires_thenPushClosedReasonAndDestroyRoom() {
        PlayerClient host = createPlayer(uniqueRoomName("IdleLobbyE2E"), "IdleLobbyHost", 6);
        host.connect().subscribeRoom();

        JsonNode initialRoom = host.roomState();
        assertThat(initialRoom.path("inactivityDeadlineEpochMs").asLong())
                .isGreaterThan(initialRoom.path("serverTimeEpochMs").asLong());

        JsonNode closed = host.awaitRoomState(room -> !isAbsent(room.path("closedReason")));
        assertThat(closed.path("closedReason").asString()).isEqualTo("INACTIVITY");
        client.getRoomRaw(host.roomId(), host.token()).assertProblem(HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    @DisplayName("should abandon an inactive game, preserve review without revealing hole cards, and clean up")
    void givenIdleStartedGame_whenInactivityExpires_thenAbandonGameServeReviewAndCleanup() {
        String roomName = uniqueRoomName("IdleGameE2E");
        PlayerClient host = createPlayer(roomName, "IdleGameHost", 6);
        String gameId = host.roomId();
        PlayerClient guest = joinPlayer(roomName, "IdleGameGuest");
        client.startGame(gameId, host.token());

        host.connect().subscribeGame();
        guest.connect().subscribeGame();
        host.awaitPlayerStatus("IdleGameHost", "ACTIVE");
        host.awaitPlayerStatus("IdleGameGuest", "ACTIVE");

        assertThat(host.publicState().path("inactivityDeadlineEpochMs").asLong()).isPositive();

        JsonNode abandoned = host.awaitPublicState(state -> !isAbsent(state.path("gameEnd")));
        assertThat(abandoned.path("gameEnd").path("abandoned").asBoolean()).isTrue();
        assertThat(abandoned.path("gameEnd").path("reason").asString()).isEqualTo("INACTIVITY");
        assertThat(isAbsent(abandoned.path("gameEnd").path("winner"))).isTrue();
        for (JsonNode player : abandoned.path("players")) {
            assertThat(isAbsent(player.path("holeCards"))).isTrue();
        }

        JsonNode review = client.getGameReview(gameId, host.token());
        assertThat(review.path("gameEnd")).isEqualTo(abandoned.path("gameEnd"));
        awaitRoomDestruction(gameId, host.token());
    }
}
