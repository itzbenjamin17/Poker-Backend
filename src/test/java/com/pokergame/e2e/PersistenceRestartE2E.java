package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.PokerApplication;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * Full black-box restart E2E test that stops a live server mid-hand, boots a second server over
 * the same encrypted WAL directory and keyring, and verifies HTTP and STOMP play continues.
 */
@Tag("e2e")
@DisplayName("Persistence restart E2E")
class PersistenceRestartE2E {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String TEST_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    @TempDir
    Path walDirectory;

    @Test
    @DisplayName("should restore an active hand across a server stop and restart and continue play over HTTP and STOMP")
    void givenActiveHand_whenServerStopsAndRestartsOnSameWal_thenGameContinuesOverHttpAndStomp() {
        String roomName = PokerTestClient.uniqueRoomName("RestartE2E");
        String gameId;
        String hostToken;
        String guestToken;
        List<String> hostHoleBefore;
        List<String> guestHoleBefore;
        long handNumberBefore;
        long revisionBeforeRestart;
        int potBefore;
        int hostChipsBefore;
        int guestChipsBefore;
        String nextActorName;

        try (ConfigurableApplicationContext server1 = startServer();
                PokerTestClient client1 = new PokerTestClient(serverPort(server1), TIMEOUT)) {
            JsonNode created = client1.createRoom(roomName, "RestartHost", 2);
            gameId = created.path("roomId").asString();
            hostToken = created.path("token").asString();
            guestToken = client1.joinRoom(roomName, "RestartGuest").path("token").asString();
            client1.startGame(gameId, hostToken);

            PlayerClient host1 = new PlayerClient(client1, hostToken, TIMEOUT).connect().subscribeGame().subscribePrivate();
            PlayerClient guest1 = new PlayerClient(client1, guestToken, TIMEOUT).connect().subscribeGame().subscribePrivate();
            host1.awaitPlayerStatus("RestartHost", "ACTIVE");
            host1.awaitPlayerStatus("RestartGuest", "ACTIVE");

            hostHoleBefore = holeCards(host1.privateState());
            guestHoleBefore = holeCards(guest1.privateState());
            assertThat(hostHoleBefore).hasSize(2);
            assertThat(guestHoleBefore).hasSize(2);

            JsonNode initial = host1.publicState();
            long initialRevision = initial.path("stateRevision").asLong();
            String firstActorName = initial.path("currentPlayerName").asString();
            PlayerClient firstActor = "RestartHost".equals(firstActorName) ? host1 : guest1;
            nextActorName = "RestartHost".equals(firstActorName) ? "RestartGuest" : "RestartHost";

            firstActor.sendAction("CALL", 0);
            JsonNode afterCall = host1.awaitPublicState(state ->
                    state.path("stateRevision").asLong() > initialRevision
                            && state.path("pot").asInt() == 40
                            && nextActorName.equals(state.path("currentPlayerName").asString()));

            handNumberBefore = afterCall.path("handNumber").asLong();
            revisionBeforeRestart = afterCall.path("stateRevision").asLong();
            potBefore = afterCall.path("pot").asInt();
            hostChipsBefore = AbstractE2ESupport.findPlayer(afterCall, "RestartHost").path("chips").asInt();
            guestChipsBefore = AbstractE2ESupport.findPlayer(afterCall, "RestartGuest").path("chips").asInt();

            host1.disconnect();
            guest1.disconnect();
            assertThat(client1.unexpectedErrors()).isEmpty();
        }

        try (ConfigurableApplicationContext server2 = startServer();
                PokerTestClient client2 = new PokerTestClient(serverPort(server2), TIMEOUT)) {
            PokerTestClient.HttpResult health = client2.sendRawHttp("GET", "/actuator/health", Map.of(), null);
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.json().path("status").asString()).isEqualTo("UP");

            JsonNode restoredRoom = client2.getRoom(gameId, hostToken);
            assertThat(restoredRoom.path("roomId").asString()).isEqualTo(gameId);
            assertThat(restoredRoom.path("gameStarted").asBoolean()).isTrue();
            assertThat(restoredRoom.path("players")).hasSize(2);

            JsonNode restoredState = client2.getGameState(gameId, hostToken);
            assertThat(restoredState.path("handNumber").asLong()).isEqualTo(handNumberBefore);
            assertThat(restoredState.path("stateRevision").asLong())
                    .isGreaterThanOrEqualTo(revisionBeforeRestart);
            assertThat(restoredState.path("phase").asString()).isEqualTo("PRE_FLOP");
            assertThat(restoredState.path("pot").asInt()).isEqualTo(potBefore);
            assertThat(restoredState.path("currentPlayerName").asString()).isEqualTo(nextActorName);
            assertThat(AbstractE2ESupport.findPlayer(restoredState, "RestartHost").path("chips").asInt())
                    .isEqualTo(hostChipsBefore);
            assertThat(AbstractE2ESupport.findPlayer(restoredState, "RestartGuest").path("chips").asInt())
                    .isEqualTo(guestChipsBefore);
            for (JsonNode player : restoredState.path("players")) {
                assertThat(player.path("status").asString()).isEqualTo("DISCONNECTED");
                assertThat(player.path("disconnectDeadlineEpochMs").asLong()).isPositive();
            }

            assertThat(holeCards(client2.getPrivateState(gameId, hostToken))).isEqualTo(hostHoleBefore);
            assertThat(holeCards(client2.getPrivateState(gameId, guestToken))).isEqualTo(guestHoleBefore);

            PlayerClient host2 = new PlayerClient(client2, hostToken, TIMEOUT).connect().subscribeGame().subscribePrivate();
            PlayerClient guest2 = new PlayerClient(client2, guestToken, TIMEOUT).connect().subscribeGame().subscribePrivate();
            host2.awaitPlayerStatus("RestartHost", "ACTIVE");
            host2.awaitPlayerStatus("RestartGuest", "ACTIVE");

            JsonNode reconnectedState = host2.publicState();
            for (JsonNode player : reconnectedState.path("players")) {
                assertThat(AbstractE2ESupport.isAbsent(player.path("disconnectDeadlineEpochMs"))).isTrue();
            }
            long revisionBeforeCheck = reconnectedState.path("stateRevision").asLong();

            PlayerClient nextActor = "RestartHost".equals(nextActorName) ? host2 : guest2;
            nextActor.sendAction("CHECK", 0);

            JsonNode flop = host2.awaitPublicState(state ->
                    "FLOP".equals(state.path("phase").asString())
                            && state.path("communityCards").size() == 3);
            assertThat(flop.path("stateRevision").asLong()).isGreaterThan(revisionBeforeCheck);
            assertThat(flop.path("pot").asInt()).isEqualTo(40);
            assertThat(AbstractE2ESupport.totalChipsAndPot(flop)).isEqualTo(2000);

            String flopActorName = flop.path("currentPlayerName").asString();
            PlayerClient flopActor = "RestartHost".equals(flopActorName) ? host2 : guest2;
            flopActor.sendAction("FOLD", 0);

            JsonNode showdown = host2.awaitPublicState(state -> "SHOWDOWN".equals(state.path("phase").asString()));
            assertThat(showdown.path("winners")).hasSize(1);
            assertThat(AbstractE2ESupport.totalChipsAndPot(showdown)).isEqualTo(2000);
            assertThat(client2.unexpectedErrors()).isEmpty();
        }
    }

    private ConfigurableApplicationContext startServer() {
        return new SpringApplicationBuilder(PokerApplication.class)
                .profiles("test", "e2e")
                .web(WebApplicationType.SERVLET)
                .bannerMode(Banner.Mode.OFF)
                .run(
                        "--server.port=0",
                        "--poker.persistence.enabled=true",
                        "--poker.persistence.directory=" + walDirectory.toString().replace('\\', '/'),
                        "--poker.persistence.current-key-id=current",
                        "--poker.persistence.keys.current=" + TEST_KEY,
                        "--poker.game.turn-allowance-ms=20000",
                        "--poker.room.disconnect-grace-period-ms=15000",
                        "--poker.game.game-inactivity-allowance-ms=60000");
    }

    private static int serverPort(ConfigurableApplicationContext context) {
        Integer port = context.getEnvironment().getProperty("local.server.port", Integer.class);
        assertThat(port).as("local.server.port").isNotNull().isPositive();
        return port;
    }

    private static List<String> holeCards(JsonNode privateState) {
        return privateState.path("holeCards").valueStream().map(JsonNode::asString).toList();
    }
}
