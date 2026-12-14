package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.PokerApplication;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/**
 * Black-box E2E tests verifying HTTP REST rate limits, wrong join-password throttling, filter chain
 * ordering against payload caps and JWT checks, and STOMP message rate-limit isolation.
 */
@Tag("e2e")
@SpringBootTest(
        classes = PokerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "poker.rate-limiting.enabled=true")
@ActiveProfiles({"test", "e2e"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@DisplayName("Rate limit E2E")
class RateLimitE2E extends AbstractE2ESupport {

    private static final String ALLOWED_ORIGIN = "http://localhost:5173";

    @Test
    @DisplayName("should reject oversized payloads with 413 before rate limiting or JWT validation runs")
    void givenRateLimitingEnabled_whenSendingOversizedPayloads_thenReturn413WithoutConsumingRestLimit() {
        String largeBody = "{\"roomName\":\"" + "A".repeat(11_000) + "\"}";
        Map<String, String> headers = Map.of("Authorization", "Bearer malformed.invalid.token");

        for (int index = 0; index < 21; index++) {
            client.sendRawHttp("POST", "/api/room/create", headers, largeBody)
                    .assertProblem(HttpStatus.CONTENT_TOO_LARGE, "Request payload too large. Maximum allowed is 10KB.");
        }

        assertThat(client.createRoom(uniqueRoomName("After413"), "Host413", 6).path("roomId").asString()).isNotBlank();
    }

    @Test
    @DisplayName("should not consume the room creation rate limit on CORS preflight requests")
    void givenRateLimitingEnabled_whenSendingManyCorsPreflights_thenRoomCreateStillSucceeds() {
        Map<String, String> headers = Map.of(
                "Origin", ALLOWED_ORIGIN,
                "Access-Control-Request-Method", "POST");

        for (int index = 0; index < 21; index++) {
            PokerTestClient.HttpResult preflight = client.sendRawHttp("OPTIONS", "/api/room/create", headers, null);
            assertThat(preflight.statusCode()).isEqualTo(HttpStatus.OK.value());
        }

        assertThat(client.createRoom(uniqueRoomName("AfterPreflight"), "HostCors", 6).path("roomId").asString())
                .isNotBlank();
    }

    @Test
    @DisplayName("should throttle wrong join-password attempts per room while leaving other rooms joinable")
    void givenPasswordRoom_whenWrongPasswordBudgetExhausted_thenRejectEvenCorrectPasswordWhileOtherRoomWorks() {
        String protectedRoom = uniqueRoomName("PassLimitRoom");
        createPlayer(protectedRoom, "PassHost", 6, "secret12");

        String openRoom = uniqueRoomName("OpenJoinRoom");
        createPlayer(openRoom, "OpenHost", 6);

        for (int attempt = 0; attempt < 10; attempt++) {
            client.joinRoomRaw(protectedRoom, "Guesser" + attempt, "wrong")
                    .assertProblem(HttpStatus.BAD_REQUEST, "Invalid password");
        }

        PokerTestClient.HttpResult throttled = client.joinRoomRaw(protectedRoom, "ValidGuesser", "secret12");
        assertThat(throttled.statusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(throttled.header("Retry-After")).isPresent();
        JsonNode problem = throttled.json();
        assertThat(problem.path("status").asInt()).isEqualTo(429);
        assertThat(problem.path("title").asString()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase());
        assertThat(problem.path("detail").asString()).startsWith("Too many requests. Please try again in ");

        assertThat(client.joinRoom(openRoom, "OpenGuest").path("roomId").asString()).isNotBlank();
    }

    @Test
    @DisplayName("should close a STOMP connection on message burst without affecting the same player name in another room")
    void givenTwoRoomsWithSamePlayerName_whenOneExceedsStompRateLimit_thenOnlyThatSessionCloses() {
        PlayerClient room1Player = createPlayer(uniqueRoomName("WsLimit1"), "Alice", 6);
        PlayerClient room2Player = createPlayer(uniqueRoomName("WsLimit2"), "Alice", 6);

        room1Player.connect().allowExpectedStompError();
        room2Player.connect().subscribePrivateWithoutSnapshot();

        for (int index = 0; index < 10; index++) {
            try {
                room1Player.sendAction("CHECK", 0);
            } catch (RuntimeException sessionAlreadyClosed) {
                break;
            }
        }

        room1Player.awaitClosedWithError();

        room2Player.sendAction("CHECK", 0);
        JsonNode feedback = room2Player.awaitFeedback(fb -> "GAME_NOT_FOUND".equals(fb.path("code").asString()));
        assertThat(feedback.path("type").asString()).isEqualTo("ACTION_ERROR");
        assertThat(feedback.path("action").asString()).isEqualTo("CHECK");
        assertThat(room2Player.isStompClosed()).isFalse();
    }

    @Test
    @DisplayName("should return 429 before JWT validation once the REST create rate limit is exhausted")
    void givenRestCreateRateLimitExhausted_whenCallingWithMalformedJwt_thenReturn429Before401() {
        String oversizedName = "A".repeat(51);
        int badRequests = 0;
        boolean rateLimitReached = false;

        for (int attempt = 0; attempt < 25; attempt++) {
            PokerTestClient.HttpResult result = client.createRoomRaw(oversizedName, "Player", 6);
            if (result.statusCode() == HttpStatus.TOO_MANY_REQUESTS.value()) {
                rateLimitReached = true;
                break;
            }
            result.assertProblem(HttpStatus.BAD_REQUEST, "Room name must be 50 characters or less");
            badRequests++;
        }

        assertThat(badRequests).isPositive();
        assertThat(rateLimitReached).isTrue();

        PokerTestClient.HttpResult rateLimited = client.sendRawHttp(
                "POST",
                "/api/room/create",
                Map.of("Authorization", "Bearer malformed.invalid.token"),
                "{\"roomName\":\"" + oversizedName + "\"}");
        assertThat(rateLimited.statusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(rateLimited.header("Retry-After")).isPresent();
        JsonNode problem = rateLimited.json();
        assertThat(problem.path("status").asInt()).isEqualTo(429);
        assertThat(problem.path("detail").asString()).startsWith("Too many requests. Please try again in ");
    }
}
