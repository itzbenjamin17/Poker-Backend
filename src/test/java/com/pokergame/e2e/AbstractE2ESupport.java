package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.PokerApplication;
import java.time.Duration;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/**
 * Shared black-box REST and WebSocket STOMP fixture for end-to-end tests.
 * <p>
 * Imports only {@link PokerApplication} from production code and drives every journey strictly over public HTTP and STOMP endpoints
 * </p>
 */
@Tag("e2e")
@SpringBootTest(
        classes = PokerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"test", "e2e"})
public abstract class AbstractE2ESupport {

    protected static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(15);

    @LocalServerPort
    protected int port;

    protected PokerTestClient client;

    @BeforeEach
    void setUpBaseClient() {
        client = new PokerTestClient(port, DEFAULT_TIMEOUT);
    }

    @AfterEach
    void tearDownBaseClient() {
        if (client != null) {
            var errors = client.unexpectedErrors();
            client.close();
            assertThat(errors)
                    .as("STOMP clients must not report unexpected errors")
                    .isEmpty();
        }
    }

    /**
     * Returns a unique room name with a random suffix bounded to 50 characters.
     *
     * @param prefix readable prefix for the room name
     * @return unique room name
     */
    protected static String uniqueRoomName(String prefix) {
        return PokerTestClient.uniqueRoomName(prefix);
    }

    /**
     * Starts an Awaitility wait bounded by {@link #DEFAULT_TIMEOUT} that fails immediately if any
     * STOMP connection reports an unexpected error.
     *
     * @return configured condition factory
     */
    protected ConditionFactory await() {
        return Awaitility.await()
                .atMost(DEFAULT_TIMEOUT)
                .failFast("A STOMP client reported an unexpected error", () -> !client.unexpectedErrors().isEmpty());
    }

    /**
     * Creates a room through {@code POST /api/room/create} and wraps the host token in a {@link PlayerClient}.
     *
     * @param roomName   unique room name
     * @param hostName   host player name
     * @param maxPlayers seat count
     * @return player client bound to the host's token
     */
    protected PlayerClient createPlayer(String roomName, String hostName, int maxPlayers) {
        return createPlayer(roomName, hostName, maxPlayers, null);
    }

    /**
     * Creates a room through {@code POST /api/room/create} with an optional password and wraps the host token in a {@link PlayerClient}.
     *
     * @param roomName   unique room name
     * @param hostName   host player name
     * @param maxPlayers seat count
     * @param password   optional room password, or {@code null}
     * @return player client bound to the host's token
     */
    protected PlayerClient createPlayer(String roomName, String hostName, int maxPlayers, String password) {
        JsonNode response = client.createRoom(roomName, hostName, maxPlayers, password);
        return new PlayerClient(client, response.path("token").asString(), DEFAULT_TIMEOUT);
    }

    /**
     * Joins an existing room through {@code POST /api/room/join} and wraps the token in a {@link PlayerClient}.
     *
     * @param roomName   target room name
     * @param playerName joining player name
     * @return player client bound to the joiner's token
     */
    protected PlayerClient joinPlayer(String roomName, String playerName) {
        return joinPlayer(roomName, playerName, null);
    }

    /**
     * Joins an existing room through {@code POST /api/room/join} with an optional password and wraps the token in a {@link PlayerClient}.
     *
     * @param roomName   target room name
     * @param playerName joining player name
     * @param password   optional room password, or {@code null}
     * @return player client bound to the joiner's token
     */
    protected PlayerClient joinPlayer(String roomName, String playerName, String password) {
        JsonNode response = client.joinRoom(roomName, playerName, password);
        return new PlayerClient(client, response.path("token").asString(), DEFAULT_TIMEOUT);
    }

    /**
     * Polls {@code GET /api/room/{roomId}} until the finished room is removed and returns {@code 404}.
     * <p>
     * This is the one permitted HTTP poll in E2E tests, because post-review cleanup pushes no message.
     * </p>
     *
     * @param roomId room identifier
     * @param token  former member bearer token
     */
    protected void awaitRoomDestruction(String roomId, String token) {
        await().untilAsserted(() -> assertThat(client.getRoomRaw(roomId, token).statusCode())
                .isEqualTo(HttpStatus.NOT_FOUND.value()));
    }

    /**
     * Sends {@code action} as the current player indicated by {@code observer.publicState()} and waits until {@code observer} receives a newer pushed state satisfying {@code expectedState}.
     *
     * @param observer      subscribed player observing pushed public states
     * @param action        action name to submit
     * @param amount        chip amount ({@code 0} for non-betting actions)
     * @param actorA        first candidate actor
     * @param actorB        second candidate actor
     * @param expectedState predicate the new state must satisfy
     * @return the name of the player who acted
     */
    protected String performActionByCurrentPlayer(
            PlayerClient observer,
            String action,
            int amount,
            PlayerClient actorA,
            PlayerClient actorB,
            Predicate<JsonNode> expectedState) {
        JsonNode before = observer.publicState();
        assertThat(before).as("Observer must hold a public game state before acting").isNotNull();
        long beforeHand = before.path("handNumber").asLong();
        long beforeRevision = before.path("stateRevision").asLong();
        String currentPlayerName = before.path("currentPlayerName").asString();
        PlayerClient acting = currentPlayerName.equals(actorA.name()) ? actorA : actorB;
        assertThat(acting.name())
                .as("Expected current player %s to be %s or %s", currentPlayerName, actorA.name(), actorB.name())
                .isEqualTo(currentPlayerName);

        acting.sendAction(action, amount);
        observer.awaitPublicState(next ->
                PlayerClient.isNewerPublicState(next, beforeHand, beforeRevision) && expectedState.test(next));
        return acting.name();
    }

    /**
     * Finds one player's entry inside a {@code PublicGameStateResponse} JSON node.
     *
     * @param state      public game state JSON
     * @param playerName player display name
     * @return matching player JSON node
     */
    protected static JsonNode findPlayer(JsonNode state, String playerName) {
        for (JsonNode player : state.path("players")) {
            if (playerName.equals(player.path("name").asString())) {
                return player;
            }
        }
        throw new AssertionError("Missing player in game state: " + playerName);
    }

    /**
     * Reports whether {@code playerName} has folded in {@code state}.
     *
     * @param state      public game state JSON
     * @param playerName player display name
     * @return {@code true} when present and {@code hasFolded == true}
     */
    protected static boolean playerHasFolded(JsonNode state, String playerName) {
        for (JsonNode player : state.path("players")) {
            if (playerName.equals(player.path("name").asString())) {
                return player.path("hasFolded").asBoolean();
            }
        }
        return false;
    }

    /**
     * Reports whether a JSON field is absent or JSON {@code null}.
     *
     * @param node field node returned by {@code path(...)}
     * @return {@code true} when missing or {@code null}
     */
    protected static boolean isAbsent(JsonNode node) {
        return PokerTestClient.isAbsent(node);
    }

    /**
     * Returns the sum of every player's chip stack plus the table pot in {@code state}.
     *
     * @param state public game state JSON
     * @return total chips in play
     */
    protected static int totalChipsAndPot(JsonNode state) {
        int sum = state.path("pot").asInt();
        for (JsonNode player : state.path("players")) {
            sum += player.path("chips").asInt();
        }
        return sum;
    }

    /**
     * Asserts that all fields decoded by the frontend are present with expected JSON types and that
     * the deck is never exposed in public state.
     *
     * @param state public game state JSON
     */
    protected static void assertFrontendPublicStateContract(JsonNode state) {
        assertThat(state.path("maxPlayers").isIntegralNumber()).isTrue();
        assertThat(state.path("phase").asString()).isNotBlank();
        assertThat(state.path("pot").isIntegralNumber()).isTrue();
        assertThat(state.path("pots").isArray()).isTrue();
        assertThat(state.path("currentBet").isIntegralNumber()).isTrue();
        assertThat(state.path("players").isArray()).isTrue();
        assertThat(state.path("communityCards").isArray()).isTrue();
        assertThat(state.path("handNumber").isIntegralNumber()).isTrue();
        assertThat(state.path("stateRevision").isIntegralNumber()).isTrue();
        assertThat(state.path("readyGateState").asString()).isNotBlank();
        assertThat(state.path("serverTimeEpochMs").isIntegralNumber()).isTrue();
        assertThat(state.path("isReadyCountdownActive").isBoolean()).isTrue();
        assertThat(isAbsent(state.path("deck"))).isTrue();

        if (!"SHOWDOWN".equals(state.path("phase").asString())
                && !state.path("isAutoAdvancing").asBoolean()
                && isAbsent(state.path("gameEnd"))) {
            assertThat(state.path("inactivityDeadlineEpochMs").isIntegralNumber()).isTrue();
            assertThat(state.path("legalActions").isArray()).isTrue();
            assertThat(state.path("isAutoAdvancing").isBoolean()).isTrue();
            assertThat(state.path("handSettled").isBoolean()).isTrue();
            assertThat(state.path("claimWinAvailable").isBoolean()).isTrue();
        } else {
            if (!isAbsent(state.path("legalActions"))) {
                assertThat(state.path("legalActions").isArray()).isTrue();
            }
            if (!isAbsent(state.path("isAutoAdvancing"))) {
                assertThat(state.path("isAutoAdvancing").isBoolean()).isTrue();
            }
            if (!isAbsent(state.path("handSettled"))) {
                assertThat(state.path("handSettled").isBoolean()).isTrue();
            }
            if (!isAbsent(state.path("claimWinAvailable"))) {
                assertThat(state.path("claimWinAvailable").isBoolean()).isTrue();
            }
        }
        if (!isAbsent(state.path("minimumRaiseAmount"))) {
            assertThat(state.path("minimumRaiseAmount").isIntegralNumber()).isTrue();
        }
    }

    /**
     * Asserts that whenever a betting turn is active, {@code currentPlayerName} refers to an
     * eligible player who has not folded, is not all-in, is not out, and still holds chips.
     *
     * @param state public game state JSON
     */
    protected static void assertTurnBelongsToActionablePlayer(JsonNode state) {
        if ("SHOWDOWN".equals(state.path("phase").asString()) || state.path("isAutoAdvancing").asBoolean()) {
            return;
        }
        String currentName = state.path("currentPlayerName").asString();
        assertThat(currentName).isNotBlank();
        JsonNode actor = findPlayer(state, currentName);
        assertThat(actor.path("hasFolded").asBoolean()).isFalse();
        assertThat(actor.path("isAllIn").asBoolean()).isFalse();
        assertThat(actor.path("status").asString()).isNotEqualTo("OUT");
        assertThat(actor.path("chips").asInt()).isPositive();
    }
}
