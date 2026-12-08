package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.PokerApplication;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/**
 * End-to-end tests for STOMP {@code SUBSCRIBE} receipt handling across room, game, and private
 * user destinations.
 */
@Tag("e2e")
@SpringBootTest(
        classes = PokerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SubscribeReceiptE2E {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String PRIVATE_QUEUE = "/user/queue/private";

    @LocalServerPort
    private int port;

    private PokerTestClient client;

    @BeforeEach
    void setUp() {
        client = new PokerTestClient(port, TIMEOUT);
    }

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.close();
        }
    }

    @Test
    void subscribeWithReceiptReceivesExactlyOneReceiptPerDestinationKind() {
        String roomName = uniqueRoomName();
        HostedSession alice = createRoomAndConnect(roomName, "Alice");
        String roomId = alice.roomId();
        PokerTestClient.StompConnection conn = alice.connection();

        conn.subscribe("sub-room", "/room/" + roomId, "rcpt-room");
        awaitReceipt(conn, "rcpt-room");

        // Join immediately after RECEIPT without any internal broker wait; the broadcast proves
        // the /room/{roomId} subscription was already recorded before the RECEIPT went out.
        client.joinRoom(roomName, "Bob");
        awaitMessage(conn, "/room/" + roomId, json -> containsPlayer(json.path("players"), "Bob"));

        conn.subscribe("sub-game", "/game/" + roomId, "rcpt-game");
        awaitReceipt(conn, "rcpt-game");

        conn.subscribe("sub-private", PRIVATE_QUEUE, "rcpt-private");
        awaitReceipt(conn, "rcpt-private");

        // Start immediately after both receipts; receiving both the public hand-1 broadcast and
        // private hole cards proves both subscriptions were recorded before their RECEIPTs.
        client.startGame(roomId, alice.token());
        awaitMessage(conn, "/game/" + roomId, json -> json.path("handNumber").asInt() == 1);
        awaitMessage(conn, PRIVATE_QUEUE, json -> json.path("holeCards").size() == 2);

        assertThat(conn.receiptsFor("rcpt-room")).hasSize(1);
        assertThat(conn.receiptsFor("rcpt-game")).hasSize(1);
        assertThat(conn.receiptsFor("rcpt-private")).hasSize(1);
        assertThat(conn.framesOf(StompCommand.RECEIPT)).hasSize(3);
        assertThat(conn.framesOf(StompCommand.ERROR)).isEmpty();
        assertThat(conn.transportErrors()).isEmpty();
    }

    @Test
    void refusedSubscribeToAnotherRoomGetsErrorAndNoReceipt() {
        HostedSession alice = createRoomAndConnect(uniqueRoomName(), "Alice");
        String otherRoomId = client.createRoom(uniqueRoomName(), "Bob").path("roomId").asString();

        assertRefusedSubscribe(alice.connection(), "/room/" + otherRoomId, "rcpt-refused-room");
        assertRefusedSubscribe(client.connect(alice.token()), "/game/" + otherRoomId, "rcpt-refused-game");
    }

    @Test
    void subscribeWithoutReceiptBehavesAsBefore() {
        String roomName = uniqueRoomName();
        HostedSession alice = createRoomAndConnect(roomName, "Alice");
        String roomId = alice.roomId();
        PokerTestClient.StompConnection conn = alice.connection();

        conn.subscribe("sub-room", "/room/" + roomId, null);
        conn.subscribe("sub-game", "/game/" + roomId, null);
        conn.subscribe("sub-private", PRIVATE_QUEUE, null);

        // Sending /ready before game start triggers private ACTION_ERROR feedback while keeping the
        // session open; 250ms polling (4/sec) stays under the 5 msg/sec WebSocket rate limit.
        await().pollInterval(Duration.ofMillis(250)).until(() -> {
            conn.send("/app/" + roomId + "/ready");
            return conn.hasMessage(PRIVATE_QUEUE, json -> !json.path("type").asString().isBlank());
        });

        client.joinRoom(roomName, "Bob");
        awaitMessage(conn, "/room/" + roomId, json -> containsPlayer(json.path("players"), "Bob"));

        client.startGame(roomId, alice.token());
        awaitMessage(conn, "/game/" + roomId, json -> json.path("handNumber").asInt() == 1);

        assertThat(conn.framesOf(StompCommand.RECEIPT)).isEmpty();
        assertThat(conn.framesOf(StompCommand.ERROR)).isEmpty();
        assertThat(conn.transportErrors()).isEmpty();
    }

    private HostedSession createRoomAndConnect(String roomName, String hostName) {
        JsonNode created = client.createRoom(roomName, hostName);
        String roomId = created.path("roomId").asString();
        String token = created.path("token").asString();
        return new HostedSession(roomId, token, client.connect(token));
    }

    private void assertRefusedSubscribe(
            PokerTestClient.StompConnection conn, String destination, String receiptId) {
        conn.subscribe("sub-refused", destination, receiptId);

        await().until(() -> conn.isClosed() && !conn.framesOf(StompCommand.ERROR).isEmpty());

        List<PokerTestClient.StompFrame> errors = conn.framesOf(StompCommand.ERROR);
        assertThat(errors).isNotEmpty();
        assertThat(errors.getFirst().headers().getMessage()).isNotBlank();
        assertThat(conn.framesOf(StompCommand.RECEIPT)).isEmpty();
    }

    private void awaitReceipt(PokerTestClient.StompConnection conn, String receiptId) {
        await().until(() -> !conn.receiptsFor(receiptId).isEmpty());
    }

    private void awaitMessage(
            PokerTestClient.StompConnection conn, String destination, Predicate<JsonNode> matcher) {
        await().until(() -> conn.hasMessage(destination, matcher));
    }

    private ConditionFactory await() {
        return Awaitility.await().atMost(TIMEOUT);
    }

    private static boolean containsPlayer(JsonNode playersNode, String expectedName) {
        for (JsonNode player : playersNode) {
            if (expectedName.equals(player.path("name").asString())) {
                return true;
            }
        }
        return false;
    }

    private static String uniqueRoomName() {
        return "receipt-room-" + UUID.randomUUID();
    }

    private record HostedSession(String roomId, String token, PokerTestClient.StompConnection connection) {
    }
}
