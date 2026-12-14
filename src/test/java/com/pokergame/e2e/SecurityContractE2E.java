package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.stomp.StompCommand;
import tools.jackson.databind.JsonNode;

/**
 * Black-box E2E tests covering REST authentication, room-bound token enforcement, stale-membership
 * refusal across REST and STOMP, STOMP destination isolation, CORS, WebSocket origin checks, and
 * HTTP payload size limits.
 */
@Tag("e2e")
@DisplayName("Security contract E2E")
class SecurityContractE2E extends AbstractE2ESupport {

    private static final String ALLOWED_ORIGIN = "http://localhost:5173";
    private static final String DISALLOWED_ORIGIN = "http://malicious-site.com";
    private static final String UNAUTHENTICATED_DETAIL = "Session expired or invalid token";
    private static final String STALE_MEMBERSHIP_DETAIL = "Token membership is stale or invalid.";
    private static final String WRONG_ROOM_DETAIL = "Token is not valid for this room.";
    private static final String WRONG_GAME_DETAIL = "Token is not valid for this game.";

    @Nested
    @DisplayName("REST authentication and room-bound authorization")
    class RestSecurity {

        private static Stream<Arguments> protectedEndpoints() {
            return Stream.of(
                    arguments("GET", "/api/room/{roomId}"),
                    arguments("POST", "/api/room/{roomId}/leave"),
                    arguments("POST", "/api/room/{roomId}/start-game"),
                    arguments("GET", "/api/game/{roomId}/state"),
                    arguments("GET", "/api/game/{roomId}/private-state"),
                    arguments("GET", "/api/game/{roomId}/review"),
                    arguments("POST", "/api/game/{roomId}/claim-win"));
        }

        @ParameterizedTest(name = "{0} {1}")
        @MethodSource("protectedEndpoints")
        @DisplayName("should reject missing bearer tokens across all protected REST endpoints with 401")
        void givenProtectedEndpoint_whenNoBearerToken_thenReturn401ProblemDetail(String method, String pathTemplate) {
            PlayerClient host = createPlayer(uniqueRoomName("ProtectedRest"), "RestHost", 6);
            String path = pathTemplate.replace("{roomId}", host.roomId());

            client.sendRawHttp(method, path, Map.of(), null)
                    .assertProblem(HttpStatus.UNAUTHORIZED, UNAUTHENTICATED_DETAIL);
        }

        @Test
        @DisplayName("should refuse GET /api/room/{roomId} with invalid or non-Bearer Authorization headers")
        void givenRoom_whenReadingRoomInfoWithInvalidOrNonBearerHeader_thenReturn401() {
            PlayerClient roomA = createPlayer(uniqueRoomName("RoomAccessA"), "Alice", 6);
            String path = "/api/room/" + roomA.roomId();

            client.getRoomRaw(roomA.roomId(), "invalid-token-here")
                    .assertProblem(HttpStatus.UNAUTHORIZED, UNAUTHENTICATED_DETAIL);
            client.sendRawHttp("GET", path, Map.of("Authorization", "Basic " + roomA.token()), null)
                    .assertProblem(HttpStatus.UNAUTHORIZED, UNAUTHENTICATED_DETAIL);

            assertThat(client.getRoom(roomA.roomId(), roomA.token()).path("roomId").asString())
                    .isEqualTo(roomA.roomId());
        }

        @Test
        @DisplayName("should expose only /actuator/health anonymously and reject other actuator endpoints")
        void givenActuatorEndpoints_whenRequestedAnonymously_thenOnlyHealthIsPublic() {
            PokerTestClient.HttpResult health = client.sendRawHttp("GET", "/actuator/health", Map.of(), null);
            assertThat(health.statusCode()).isEqualTo(HttpStatus.OK.value());
            assertThat(health.json().path("status").asString()).isEqualTo("UP");

            for (String path : new String[] {"/actuator/info", "/actuator/env"}) {
                client.sendRawHttp("GET", path, Map.of(), null)
                        .assertProblem(HttpStatus.UNAUTHORIZED, UNAUTHENTICATED_DETAIL);
            }
        }

        @Test
        @DisplayName("should reject tokens bound to another room on all room and game endpoints")
        void givenTwoRooms_whenUsingForeignToken_thenReturn403ProblemDetail() {
            String roomNameA = uniqueRoomName("ForeignA");
            PlayerClient hostA = createPlayer(roomNameA, "HostA", 6);
            joinPlayer(roomNameA, "GuestA");
            client.startGame(hostA.roomId(), hostA.token());

            PlayerClient hostB = createPlayer(uniqueRoomName("ForeignB"), "HostB", 6);
            String roomIdA = hostA.roomId();

            client.getRoomRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_ROOM_DETAIL);
            client.leaveRoomRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_ROOM_DETAIL);
            client.startGameRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_ROOM_DETAIL);
            client.getGameStateRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_GAME_DETAIL);
            client.getPrivateStateRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_GAME_DETAIL);
            client.getGameReviewRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_GAME_DETAIL);
            client.claimWinRaw(roomIdA, hostB.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_GAME_DETAIL);
        }

        @Test
        @DisplayName("should retire a player's old token across room and game endpoints after leave and rejoin")
        void givenLeaveAndRejoin_whenUsingStaleToken_thenReturn401AndAllowActiveToken() {
            String roomName = uniqueRoomName("StaleRestRoom");
            PlayerClient host = createPlayer(roomName, "StaleHost", 6);
            PlayerClient staleGuest = joinPlayer(roomName, "Alice");

            client.leaveRoom(host.roomId(), staleGuest.token());
            PlayerClient activeGuest = joinPlayer(roomName, "Alice");
            assertThat(activeGuest.token()).isNotEqualTo(staleGuest.token());

            client.getRoomRaw(host.roomId(), staleGuest.token())
                    .assertProblem(HttpStatus.UNAUTHORIZED, STALE_MEMBERSHIP_DETAIL);
            assertThat(client.getRoom(host.roomId(), activeGuest.token()).path("roomId").asString())
                    .isEqualTo(host.roomId());

            client.startGame(host.roomId(), host.token());

            client.getGameStateRaw(host.roomId(), staleGuest.token())
                    .assertProblem(HttpStatus.UNAUTHORIZED, STALE_MEMBERSHIP_DETAIL);
            client.getPrivateStateRaw(host.roomId(), staleGuest.token())
                    .assertProblem(HttpStatus.UNAUTHORIZED, STALE_MEMBERSHIP_DETAIL);
            assertThat(client.getGameState(host.roomId(), activeGuest.token()).path("players"))
                    .anyMatch(player -> "Alice".equals(player.path("name").asString()));
        }
    }

    @Nested
    @DisplayName("STOMP authentication, membership, and destination isolation")
    class StompSecurity {

        @Test
        @DisplayName("should reject STOMP CONNECT with missing or invalid bearer token")
        void givenMissingOrInvalidToken_whenConnectOverStomp_thenReceiveErrorAndCloseSession() {
            StompTestClient.StompConnection missingAuth = client.connectRaw(null);
            missingAuth.awaitClosedWithError();
            assertThat(missingAuth.framesOf(StompCommand.CONNECTED)).isEmpty();

            StompTestClient.StompConnection invalidAuth = client.connectRaw("not.a.valid.jwt");
            invalidAuth.awaitClosedWithError();
            assertThat(invalidAuth.framesOf(StompCommand.CONNECTED)).isEmpty();
        }

        @Test
        @DisplayName("should reject STOMP CONNECT, SUBSCRIBE, and SEND with an ended-membership token")
        void givenEndedMembership_whenConnectingSubscribingOrSendingOverStomp_thenErrorAndClose() {
            String roomName = uniqueRoomName("EndedStompMembership");
            PlayerClient host = createPlayer(roomName, "EndedHost", 6);
            host.connect().subscribeRoom();

            PlayerClient guestConnect = joinPlayer(roomName, "GuestConnect");
            host.awaitRoomState(room -> room.path("players").size() == 2);
            client.leaveRoom(host.roomId(), guestConnect.token());
            host.awaitRoomState(room -> room.path("players").size() == 1);

            StompTestClient.StompConnection staleConnect = client.connectRaw(guestConnect.token());
            staleConnect.awaitClosedWithError();
            assertThat(staleConnect.framesOf(StompCommand.CONNECTED)).isEmpty();

            PlayerClient guestSubscribe = joinConnectLeaveAndAllowError(roomName, "GuestSubscribe", host);
            guestSubscribe.sendSubscribe("sub-ended", "/room/" + host.roomId(), "rcpt-ended");
            guestSubscribe.awaitClosedWithError();
            assertThat(guestSubscribe.receipts()).isEmpty();

            PlayerClient guestSend = joinConnectLeaveAndAllowError(roomName, "GuestSend", host);
            guestSend.sendRawFrame("/app/" + host.roomId() + "/ready");
            guestSend.awaitClosedWithError();
        }

        private PlayerClient joinConnectLeaveAndAllowError(String roomName, String playerName, PlayerClient host) {
            PlayerClient guest = joinPlayer(roomName, playerName);
            host.awaitRoomState(room -> room.path("players").size() == 2);
            guest.connect().allowExpectedStompError();
            client.leaveRoom(host.roomId(), guest.token());
            host.awaitRoomState(room -> room.path("players").size() == 1);
            return guest;
        }

        @ParameterizedTest
        @ValueSource(strings = {"/room/{otherRoomId}", "/game/{otherRoomId}"})
        @DisplayName("should reject cross-room STOMP SUBSCRIBE with ERROR and no RECEIPT")
        void givenTwoRooms_whenSubscribeToOtherRoomTopic_thenReceiveErrorAndNoReceipt(String destinationTemplate) {
            PlayerClient player1 = createPlayer(uniqueRoomName("CrossSub1"), "SubPlayer1", 6);
            PlayerClient player2 = createPlayer(uniqueRoomName("CrossSub2"), "SubPlayer2", 6);
            String destination = destinationTemplate.replace("{otherRoomId}", player2.roomId());

            StompTestClient.StompConnection conn = client.connect(player1.token());
            conn.allowExpectedError();
            conn.subscribe("sub-cross", destination, "rcpt-cross");

            conn.awaitClosedWithError();
            assertThat(conn.framesOf(StompCommand.RECEIPT)).isEmpty();
        }

        @Test
        @DisplayName("should reject subscribing to another player's private topic path with ERROR and no RECEIPT")
        void givenRoomWithTwoPlayers_whenSubscribeToForeignPrivateTopic_thenErrorAndClose() {
            String roomName = uniqueRoomName("ForeignPrivateSub");
            PlayerClient player1 = createPlayer(roomName, "Player1", 6);
            joinPlayer(roomName, "Player2");

            StompTestClient.StompConnection conn = client.connect(player1.token());
            conn.allowExpectedError();
            conn.subscribe("sub-private-spoof", "/game/" + player1.roomId() + "/player-name/Player2/private", "rcpt-spoof");

            conn.awaitClosedWithError();
            assertThat(conn.framesOf(StompCommand.RECEIPT)).isEmpty();
        }

        @Test
        @DisplayName("should reject direct SEND to /game/{roomId} without delivering spoofed frames to subscribers")
        void givenSubscribedOpponent_whenDirectSendToGameTopic_thenCloseSenderAndNeverDeliverToOpponent() {
            String roomName = uniqueRoomName("DirectGameSend");
            PlayerClient host = createPlayer(roomName, "SpoofHost", 6);
            PlayerClient guest = joinPlayer(roomName, "SpoofGuest");

            guest.connect().subscribeGameBeforeStart();

            StompTestClient.StompConnection sender = client.connect(host.token());
            sender.allowExpectedError();
            sender.sendRawJson("/game/" + host.roomId(), "{\"spoofed\":\"event\"}");
            sender.awaitClosedWithError();

            client.startGame(host.roomId(), host.token());
            JsonNode firstHand = guest.awaitPublicState(state -> state.path("handNumber").asLong() == 1L);
            assertThat(isAbsent(firstHand.path("spoofed"))).isTrue();
            assertThat(firstHand.path("phase").asString()).isEqualTo("PRE_FLOP");
        }

        @ParameterizedTest
        @ValueSource(strings = {"/room/{roomId}", "/queue/private", "/app/"})
        @DisplayName("should reject direct SEND to broker destinations or blank /app/ destination")
        void givenDirectBrokerOrBlankAppDestination_whenSend_thenErrorAndClose(String destinationTemplate) {
            PlayerClient player = createPlayer(uniqueRoomName("BrokerDestBlock"), "DestPlayer", 6);
            String destination = destinationTemplate.replace("{roomId}", player.roomId());

            StompTestClient.StompConnection conn = client.connect(player.token());
            conn.allowExpectedError();
            conn.sendRawJson(destination, "{\"spoofed\":\"payload\"}");
            conn.awaitClosedWithError();
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "/app/{otherRoomId}/action",
                "/app/{otherRoomId}/ready",
                "/app/{otherRoomId}/unready",
                "/app/game/{otherRoomId}/ready",
                "/app/room/{otherRoomId}/action"
        })
        @DisplayName("should reject cross-room STOMP SEND frames with ERROR and close session")
        void givenTwoRooms_whenSendToOtherRoomDestination_thenErrorAndClose(String destinationTemplate) {
            PlayerClient player1 = createPlayer(uniqueRoomName("CrossSend1"), "SendPlayer1", 6);
            PlayerClient player2 = createPlayer(uniqueRoomName("CrossSend2"), "SendPlayer2", 6);
            String destination = destinationTemplate.replace("{otherRoomId}", player2.roomId());

            StompTestClient.StompConnection conn = client.connect(player1.token());
            conn.allowExpectedError();
            conn.sendJson(destination, Map.of("action", "FOLD", "amount", 0));
            conn.awaitClosedWithError();
        }
    }

    @Nested
    @DisplayName("CORS, WebSocket origin, and HTTP payload caps")
    class TransportAndPayloadContract {

        private static final int OVERSIZED_NAME_LENGTH = 11_000;

        @Test
        @DisplayName("should enforce CORS origin and method policy across preflight and actual requests")
        void givenCorsPolicy_whenSendingAllowedAndDisallowedRequests_thenEnforceHeadersAndBlocks() {
            PokerTestClient.HttpResult allowedPreflight = client.sendRawHttp(
                    "OPTIONS",
                    "/api/room/create",
                    Map.of(
                            "Origin", ALLOWED_ORIGIN,
                            "Access-Control-Request-Method", "POST",
                            "Access-Control-Request-Headers", "authorization,content-type"),
                    null);
            assertThat(allowedPreflight.statusCode()).isEqualTo(HttpStatus.OK.value());
            assertThat(allowedPreflight.header("Access-Control-Allow-Origin")).contains(ALLOWED_ORIGIN);
            assertThat(allowedPreflight.header("Access-Control-Allow-Methods").orElse("")).contains("POST");
            assertThat(allowedPreflight.header("Access-Control-Allow-Headers").orElse(""))
                    .containsIgnoringCase("authorization")
                    .containsIgnoringCase("content-type");

            PokerTestClient.HttpResult disallowedOriginPreflight = client.sendRawHttp(
                    "OPTIONS",
                    "/api/room/create",
                    Map.of("Origin", DISALLOWED_ORIGIN, "Access-Control-Request-Method", "POST"),
                    null);
            assertThat(disallowedOriginPreflight.statusCode()).isEqualTo(HttpStatus.FORBIDDEN.value());
            assertThat(disallowedOriginPreflight.header("Access-Control-Allow-Origin")).isEmpty();

            PokerTestClient.HttpResult disallowedMethodPreflight = client.sendRawHttp(
                    "OPTIONS",
                    "/api/room/create",
                    Map.of("Origin", ALLOWED_ORIGIN, "Access-Control-Request-Method", "DELETE"),
                    null);
            assertThat(disallowedMethodPreflight.statusCode()).isEqualTo(HttpStatus.FORBIDDEN.value());
            assertThat(disallowedMethodPreflight.header("Access-Control-Allow-Origin")).isEmpty();

            String allowedRoomName = uniqueRoomName("CorsAllowed");
            String allowedBody = PokerTestClient.createRoomJson(allowedRoomName, "CorsHost", 6);
            PokerTestClient.HttpResult allowedCreate = client.sendRawHttp(
                    "POST", "/api/room/create", Map.of("Origin", ALLOWED_ORIGIN), allowedBody);
            assertThat(allowedCreate.statusCode()).isEqualTo(HttpStatus.OK.value());
            assertThat(allowedCreate.header("Access-Control-Allow-Origin")).contains(ALLOWED_ORIGIN);
            assertThat(allowedCreate.header("Access-Control-Expose-Headers").orElse(""))
                    .containsIgnoringCase("Authorization");

            String blockedRoomName = uniqueRoomName("CorsBlocked");
            String blockedBody = PokerTestClient.createRoomJson(blockedRoomName, "Intruder", 6);
            PokerTestClient.HttpResult blockedCreate = client.sendRawHttp(
                    "POST", "/api/room/create", Map.of("Origin", DISALLOWED_ORIGIN), blockedBody);
            assertThat(blockedCreate.statusCode()).isEqualTo(HttpStatus.FORBIDDEN.value());
            assertThat(blockedCreate.header("Access-Control-Allow-Origin")).isEmpty();
            client.joinRoomRaw(blockedRoomName, "Prober").assertProblem(HttpStatus.NOT_FOUND, "Room not found");
        }

        @Test
        @DisplayName("should upgrade WebSocket handshakes only from allowed origins")
        void givenWebSocketHandshake_whenOriginAllowedOrDisallowed_thenReturn101Or403() {
            assertThat(client.websocketHandshakeStatus(ALLOWED_ORIGIN)).isEqualTo(101);
            assertThat(client.websocketHandshakeStatus(DISALLOWED_ORIGIN)).isEqualTo(403);
        }

        @Test
        @DisplayName("should reject declared and chunked payloads above 10KB with 413 and accept valid chunked requests")
        void givenHttpPayloads_whenOversizedOrChunkedWithinLimit_thenEnforce10KbCap() {
            String largeBody = "{\"roomName\":\"" + "A".repeat(OVERSIZED_NAME_LENGTH) + "\"}";

            client.sendRawHttp("POST", "/api/room/create", Map.of(), largeBody)
                    .assertProblem(HttpStatus.CONTENT_TOO_LARGE, "Request payload too large. Maximum allowed is 10KB.");

            client.postChunkedRaw("/api/room/create", Map.of(), largeBody.getBytes(StandardCharsets.UTF_8))
                    .assertProblem(HttpStatus.CONTENT_TOO_LARGE, "Request payload too large. Maximum allowed is 10KB.");

            String roomName = uniqueRoomName("ChunkedValid");
            String validBody = PokerTestClient.createRoomJson(roomName, "ChunkHost", 6);
            PokerTestClient.HttpResult chunkedOk = client.postChunkedRaw(
                    "/api/room/create", Map.of(), validBody.getBytes(StandardCharsets.UTF_8));
            assertThat(chunkedOk.statusCode()).isEqualTo(HttpStatus.OK.value());
            JsonNode created = chunkedOk.json();
            assertThat(client.getRoom(created.path("roomId").asString(), created.path("token").asString())
                    .path("roomName").asString()).isEqualTo(roomName);
        }
    }
}
