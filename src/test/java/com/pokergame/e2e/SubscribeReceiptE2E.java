package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.function.Predicate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import tools.jackson.databind.JsonNode;

/**
 * End-to-end tests for STOMP {@code SUBSCRIBE} receipt handling across room, game, and private
 * user destinations.
 */
@Tag("e2e")
class SubscribeReceiptE2E extends AbstractE2ESupport {

    @Test
    void givenSubscribedClient_whenSubscribingWithReceipt_thenReceivesOneReceiptPerDestination() {
        String roomName = uniqueRoomName("receipt-room");
        HostedSession alice = createRoomAndConnect(roomName, "Alice");
        String roomId = alice.roomId();
        StompTestClient.StompConnection conn = alice.connection();

        conn.subscribe("sub-room", "/room/" + roomId, "rcpt-room");
        awaitReceipt(conn, "rcpt-room");

        // Join immediately after RECEIPT without any internal broker wait; the broadcast proves
        // the /room/{roomId} subscription was already recorded before the RECEIPT went out.
        client.joinRoom(roomName, "Bob");
        awaitMessage(conn, "/room/" + roomId, json -> containsPlayer(json.path("players"), "Bob"));

        conn.subscribe("sub-game", "/game/" + roomId, "rcpt-game");
        awaitReceipt(conn, "rcpt-game");

        conn.subscribe("sub-private", PokerTestClient.PRIVATE_QUEUE, "rcpt-private");
        awaitReceipt(conn, "rcpt-private");

        // Start immediately after both receipts; receiving both the public hand-1 broadcast and
        // private hole cards proves both subscriptions were recorded before their RECEIPTs.
        client.startGame(roomId, alice.token());
        awaitMessage(conn, "/game/" + roomId, json -> json.path("handNumber").asInt() == 1);
        awaitMessage(conn, PokerTestClient.PRIVATE_QUEUE, json -> json.path("holeCards").size() == 2);

        assertThat(conn.receiptsFor("rcpt-room")).hasSize(1);
        assertThat(conn.receiptsFor("rcpt-game")).hasSize(1);
        assertThat(conn.receiptsFor("rcpt-private")).hasSize(1);
        assertThat(conn.framesOf(StompCommand.RECEIPT)).hasSize(3);
        assertThat(conn.framesOf(StompCommand.ERROR)).isEmpty();
        assertThat(conn.transportErrors()).isEmpty();
    }

    @Test
    void givenAnotherRoom_whenSubscribingWithReceipt_thenReceivesErrorAndNoReceipt() {
        HostedSession alice = createRoomAndConnect(uniqueRoomName("receipt-room"), "Alice");
        String otherRoomId = client.createRoom(uniqueRoomName("receipt-other"), "Bob").path("roomId").asString();

        assertRefusedSubscribe(alice.connection(), "/room/" + otherRoomId, "rcpt-refused-room");
        assertRefusedSubscribe(client.connect(alice.token()), "/game/" + otherRoomId, "rcpt-refused-game");
    }

    @Test
    void givenClient_whenSubscribingWithoutReceipt_thenBroadcastsWorkWithNoReceipt() {
        String roomName = uniqueRoomName("receipt-room");
        HostedSession alice = createRoomAndConnect(roomName, "Alice");
        String roomId = alice.roomId();
        StompTestClient.StompConnection conn = alice.connection();

        conn.subscribe("sub-room", "/room/" + roomId, null);
        conn.subscribe("sub-game", "/game/" + roomId, null);
        conn.subscribe("sub-private", PokerTestClient.PRIVATE_QUEUE, null);

        // Sending /ready before game start triggers private ACTION_ERROR feedback while keeping the
        // session open; 250ms polling (4/sec) stays under the 5 msg/sec WebSocket rate limit.
        await().pollInterval(Duration.ofMillis(250)).until(() -> {
            conn.send("/app/" + roomId + "/ready");
            return conn.hasMessage(PokerTestClient.PRIVATE_QUEUE, json -> !json.path("type").asString().isBlank());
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
            StompTestClient.StompConnection conn, String destination, String receiptId) {
        conn.allowExpectedError();
        conn.subscribe("sub-refused", destination, receiptId);

        conn.awaitClosedWithError();
        assertThat(conn.framesOf(StompCommand.RECEIPT)).isEmpty();
    }

    private void awaitReceipt(StompTestClient.StompConnection conn, String receiptId) {
        await().until(() -> !conn.receiptsFor(receiptId).isEmpty());
    }

    private void awaitMessage(
            StompTestClient.StompConnection conn, String destination, Predicate<JsonNode> matcher) {
        await().until(() -> conn.hasMessage(destination, matcher));
    }

    private static boolean containsPlayer(JsonNode playersNode, String expectedName) {
        for (JsonNode player : playersNode) {
            if (expectedName.equals(player.path("name").asString())) {
                return true;
            }
        }
        return false;
    }

    private record HostedSession(String roomId, String token, StompTestClient.StompConnection connection) {
    }
}
