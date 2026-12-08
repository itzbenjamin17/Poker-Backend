package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.PokerApplication;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;

/**
 * Black-box E2E tests for turn timeouts (including refused-action timer retention) and disconnect
 * grace expiration in both active games and lobbies, running in a dedicated fast-timer context.
 */
@Tag("e2e")
@SpringBootTest(
        classes = PokerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "poker.room.disconnect-grace-period-ms=1200",
                "poker.game.turn-allowance-ms=3000",
                "poker.game.game-end-display-delay-ms=1000",
                "poker.game.game-inactivity-allowance-ms=30000",
                "poker.room.lobby-inactivity-ms=30000"
        })
@DisplayName("Turn timeout and disconnect expiry E2E")
class TurnTimeoutAndDisconnectExpiryE2E extends AbstractE2ESupport {

    @Test
    @DisplayName("should forfeit the current actor on turn timeout and award heads-up victory")
    void givenTwoPlayerGame_whenCurrentPlayerDoesNotAct_thenTurnTimeoutForfeitsAndEndsGame() {
        String roomName = uniqueRoomName("TurnTimeout2P");
        PlayerClient host = createPlayer(roomName, "TurnHost", 6);
        String gameId = host.roomId();
        PlayerClient guest = joinPlayer(roomName, "TurnGuest");
        client.startGame(gameId, host.token());

        host.connect().subscribeGame();
        guest.connect().subscribeGame();
        host.awaitPlayerStatus("TurnHost", "ACTIVE");
        host.awaitPlayerStatus("TurnGuest", "ACTIVE");

        String timedOutActor = host.publicState().path("currentPlayerName").asString();
        String survivorName = "TurnHost".equals(timedOutActor) ? "TurnGuest" : "TurnHost";
        PlayerClient survivor = "TurnHost".equals(survivorName) ? host : guest;

        JsonNode ended = survivor.awaitPublicState(state -> !isAbsent(state.path("gameEnd")));
        assertFrontendPublicStateContract(ended);
        assertThat(ended.path("gameEnd").path("winner").asString()).isEqualTo(survivorName);
        assertThat(ended.path("gameEnd").path("isForfeit").asBoolean()).isTrue();
        assertThat(ended.path("gameEnd").path("forfeitedPlayers"))
                .extracting(JsonNode::asString)
                .containsExactly(timedOutActor);

        assertThat(client.getGameReview(gameId, survivor.token()).path("gameEnd"))
                .isEqualTo(ended.path("gameEnd"));
        awaitRoomDestruction(gameId, survivor.token());
    }

    @Test
    @DisplayName("should keep the turn timer armed after a refused action and advance a 3-player game on timeout")
    void givenThreePlayerGame_whenActorSendsIllegalCheckThenTimesOut_thenPlayerIsRemovedAndGameContinues() {
        String roomName = uniqueRoomName("TurnTimeout3P");
        PlayerClient host = createPlayer(roomName, "TriHost", 6);
        String gameId = host.roomId();
        PlayerClient second = joinPlayer(roomName, "TriSecond");
        PlayerClient third = joinPlayer(roomName, "TriThird");
        client.startGame(gameId, host.token());

        host.connect().subscribeGame().subscribePrivate();
        second.connect().subscribeGame().subscribePrivate();
        third.connect().subscribeGame().subscribePrivate();

        List<PlayerClient> allPlayers = List.of(host, second, third);
        for (PlayerClient player : allPlayers) {
            host.awaitPlayerStatus(player.name(), "ACTIVE");
        }

        String timedOutName = host.publicState().path("currentPlayerName").asString();
        int potBefore = host.publicState().path("pot").asInt();
        PlayerClient actor = allPlayers.stream()
                .filter(p -> p.name().equals(timedOutName))
                .findFirst()
                .orElseThrow();
        List<PlayerClient> survivors = allPlayers.stream()
                .filter(p -> !p.name().equals(timedOutName))
                .toList();
        PlayerClient observer = survivors.getFirst();

        actor.sendAction("CHECK", 0);
        JsonNode rejected = actor.awaitFeedback(fb -> "CHECK_NOT_AVAILABLE".equals(fb.path("code").asString()));
        assertThat(rejected.path("type").asString()).isEqualTo("ACTION_ERROR");
        assertThat(rejected.path("action").asString()).isEqualTo("CHECK");

        JsonNode afterTimeout = observer.awaitPublicState(state -> state.path("players").size() == 2);
        assertFrontendPublicStateContract(afterTimeout);
        assertTurnBelongsToActionablePlayer(afterTimeout);
        assertThat(afterTimeout.path("pot").asInt()).isEqualTo(potBefore);
        assertThat(afterTimeout.path("players"))
                .extracting(player -> player.path("name").asString())
                .containsExactlyInAnyOrder(survivors.get(0).name(), survivors.get(1).name());
        assertThat(afterTimeout.path("turnDeadlineEpochMs").asLong()).isPositive();

        performActionByCurrentPlayer(
                observer,
                "FOLD",
                0,
                survivors.get(0),
                survivors.get(1),
                state -> "SHOWDOWN".equals(state.path("phase").asString()));
    }

    @Test
    @DisplayName("should forfeit a disconnected player when disconnect grace expires during an active game")
    void givenActiveGame_whenDisconnectedPlayerGraceExpires_thenPlayerForfeitsAndOpponentWins() {
        String roomName = uniqueRoomName("GraceExpiryGame");
        PlayerClient host = createPlayer(roomName, "GraceHost", 6);
        String gameId = host.roomId();
        PlayerClient guest = joinPlayer(roomName, "GraceGuest");
        client.startGame(gameId, host.token());

        host.connect().subscribeGame();
        guest.connect().subscribeGame();
        host.awaitPlayerStatus("GraceHost", "ACTIVE");
        host.awaitPlayerStatus("GraceGuest", "ACTIVE");

        guest.disconnect();
        JsonNode disconnected = host.awaitPlayerStatus("GraceGuest", "DISCONNECTED");
        assertThat(findPlayer(disconnected, "GraceGuest").path("disconnectDeadlineEpochMs").asLong()).isPositive();

        JsonNode ended = host.awaitPublicState(state -> !isAbsent(state.path("gameEnd")));
        assertThat(ended.path("gameEnd").path("winner").asString()).isEqualTo("GraceHost");
        assertThat(ended.path("gameEnd").path("isForfeit").asBoolean()).isTrue();
        assertThat(client.getGameReview(gameId, host.token()).path("gameEnd"))
                .isEqualTo(ended.path("gameEnd"));
        awaitRoomDestruction(gameId, host.token());
    }

    @Test
    @DisplayName("should remove an absent guest from the lobby when disconnect grace expires")
    void givenLobby_whenGuestDisconnectGraceExpires_thenGuestIsRemovedFromRoom() {
        String roomName = uniqueRoomName("GraceExpiryLobby");
        PlayerClient host = createPlayer(roomName, "LobbyHost", 6);
        host.connect().subscribeRoom();

        PlayerClient guest = joinPlayer(roomName, "LobbyGuest");
        host.awaitRoomState(room -> room.path("players").size() == 2);

        guest.connect();
        guest.disconnect();

        JsonNode afterExpiry = host.awaitRoomState(room -> room.path("players").size() == 1);
        assertThat(afterExpiry.path("players"))
                .extracting(player -> player.path("name").asString())
                .containsExactly("LobbyHost");
    }
}
