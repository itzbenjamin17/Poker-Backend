package com.pokergame.e2e;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.springframework.messaging.simp.stomp.StompCommand;
import tools.jackson.databind.JsonNode;

/**
 * Per-player black-box client following the frontend's STOMP subscription and state-merging rules.
 * <p>
 * Subscriptions follow the contract order: {@code CONNECT}, {@code SUBSCRIBE} with {@code receipt}
 * and wait for {@code RECEIPT}, then one HTTP snapshot read. Public game state merges snapshot
 * and pushes by {@code (handNumber, stateRevision)}, while room data and private state keep the
 * latest received message. Later updates are observed strictly from STOMP pushes.
 * </p>
 */
final class PlayerClient {

    private final PokerTestClient client;
    private final String token;
    private final PokerTestClient.TokenClaims claims;
    private final Duration timeout;
    private final AtomicInteger subscriptionCounter = new AtomicInteger();
    private final Object stateLock = new Object();
    private final LatestSlot roomSlot = new LatestSlot();
    private final LatestSlot privateSlot = new LatestSlot();
    private final List<JsonNode> privateFeedback = new CopyOnWriteArrayList<>();
    private final AtomicInteger feedbackCursor = new AtomicInteger();

    private volatile StompTestClient.StompConnection connection;
    private JsonNode latestPublicState;

    /**
     * Creates a player client bound to the supplied JWT token and shared HTTP/STOMP client.
     *
     * @param client  shared black-box client
     * @param token   signed JWT issued by create or join
     * @param timeout Awaitility wait timeout
     */
    PlayerClient(PokerTestClient client, String token, Duration timeout) {
        requireNonNull(client, "client must not be null");
        requireNonNull(token, "token must not be null");
        requireNonNull(timeout, "timeout must not be null");
        this.client = client;
        this.token = token;
        this.claims = PokerTestClient.decodeToken(token);
        this.timeout = timeout;
    }

    /**
     * Reports whether {@code candidate} has a strictly newer {@code (handNumber, stateRevision)} than
     * {@code (previousHand, previousRevision)}.
     *
     * @param candidate        candidate public game state JSON
     * @param previousHand     prior hand number
     * @param previousRevision prior state revision within {@code previousHand}
     * @return {@code true} when {@code candidate} is strictly newer
     */
    static boolean isNewerPublicState(JsonNode candidate, long previousHand, long previousRevision) {
        if (candidate == null) {
            return false;
        }
        long candidateHand = candidate.path("handNumber").asLong();
        return candidateHand > previousHand
                || (candidateHand == previousHand && candidate.path("stateRevision").asLong() > previousRevision);
    }

    /**
     * Opens a STOMP connection for this player and waits for {@code CONNECTED}.
     *
     * @return this client for chaining
     */
    PlayerClient connect() {
        assertThat(connection).as("Player %s already has an open STOMP connection", name()).isNull();
        connection = client.connect(token, this::onFrame);
        return this;
    }

    /**
     * Disconnects this player's active STOMP connection, if connected.
     */
    void disconnect() {
        StompTestClient.StompConnection current = this.connection;
        this.connection = null;
        if (current != null) {
            current.close();
        }
    }

    /**
     * Subscribes to {@code /room/{roomId}} with a receipt, then reads {@code GET /api/room/{roomId}} once.
     *
     * @return this client for chaining
     */
    PlayerClient subscribeRoom() {
        return subscribeLatest(
                "room",
                roomDestination(),
                roomSlot,
                () -> client.getRoom(roomId(), token));
    }

    /**
     * Subscribes to {@code /game/{roomId}} with a receipt before the game has started, without
     * reading an HTTP game snapshot.
     *
     * @return this client for chaining
     */
    PlayerClient subscribeGameBeforeStart() {
        StompTestClient.StompConnection conn = requireConnection();
        int seq = subscriptionCounter.incrementAndGet();
        conn.subscribeAndAwaitReceipt("sub-game-" + seq, gameDestination(), "rcpt-game-" + seq);
        return this;
    }

    /**
     * Subscribes to {@code /game/{roomId}} with a receipt, then reads {@code GET /api/game/{roomId}/state}
     * once and merges it with any pushed state by {@code (handNumber, stateRevision)}.
     *
     * @return this client for chaining
     */
    PlayerClient subscribeGame() {
        StompTestClient.StompConnection conn = requireConnection();
        int seq = subscriptionCounter.incrementAndGet();
        conn.subscribeAndAwaitReceipt("sub-game-" + seq, gameDestination(), "rcpt-game-" + seq);
        JsonNode snapshot = client.getGameState(roomId(), token);
        synchronized (stateLock) {
            latestPublicState = mergePublicState(latestPublicState, snapshot);
        }
        return this;
    }

    /**
     * Subscribes to {@code /user/queue/private} with a receipt, then reads
     * {@code GET /api/game/{roomId}/private-state} once.
     *
     * @return this client for chaining
     */
    PlayerClient subscribePrivate() {
        return subscribeLatest(
                "private",
                PokerTestClient.PRIVATE_QUEUE,
                privateSlot,
                () -> client.getPrivateState(roomId(), token));
    }

    /**
     * Subscribes to {@code /user/queue/private} with a receipt without reading an HTTP snapshot.
     *
     * @return this client for chaining
     */
    PlayerClient subscribePrivateWithoutSnapshot() {
        StompTestClient.StompConnection conn = requireConnection();
        int seq = subscriptionCounter.incrementAndGet();
        conn.subscribeAndAwaitReceipt("sub-private-" + seq, PokerTestClient.PRIVATE_QUEUE, "rcpt-private-" + seq);
        return this;
    }

    /**
     * Reconnects over STOMP, resubscribes to {@code /game/{roomId}} with a receipt, and fetches
     * the HTTP snapshot once, merging by {@code (handNumber, stateRevision)}.
     *
     * @return this client for chaining
     */
    PlayerClient reconnectToGame() {
        disconnect();
        connect();
        subscribeGame();
        return this;
    }

    /**
     * Sends a gameplay action over {@code /app/{gameId}/action}.
     *
     * @param action action name (e.g. {@code FOLD}, {@code CHECK}, {@code CALL})
     * @param amount chip amount ({@code 0} for non-betting actions)
     */
    void sendAction(String action, int amount) {
        requireConnection().sendJson("/app/" + roomId() + "/action", Map.of("action", action, "amount", amount));
    }

    /**
     * Sends {@code READY} over {@code /app/{gameId}/ready}.
     */
    void sendReady() {
        requireConnection().send("/app/" + roomId() + "/ready");
    }

    /**
     * Sends {@code UNREADY} over {@code /app/{gameId}/unready}.
     */
    void sendUnready() {
        requireConnection().send("/app/" + roomId() + "/unready");
    }

    /**
     * Sends a raw JSON string payload over {@code /app/{gameId}/action}.
     *
     * @param rawJson raw UTF-8 JSON payload
     */
    void sendRawAction(String rawJson) {
        requireConnection().sendRawJson("/app/" + roomId() + "/action", rawJson);
    }

    /**
     * Waits until the latest merged room state satisfies {@code condition}.
     *
     * @param condition predicate applied to the latest room state
     * @return the matching room state JSON
     */
    JsonNode awaitRoomState(Predicate<JsonNode> condition) {
        return awaitState(this::roomState, condition, "room state");
    }

    /**
     * Waits until the latest merged public game state satisfies {@code condition}.
     *
     * @param condition predicate applied to the latest public game state
     * @return the matching public game state JSON
     */
    JsonNode awaitPublicState(Predicate<JsonNode> condition) {
        return awaitState(this::publicState, condition, "public game state");
    }

    /**
     * Waits until a pushed private feedback message after previously consumed feedback satisfies
     * {@code condition}.
     *
     * @param condition predicate applied to each unread {@code PlayerFeedbackResponse} JSON
     * @return the first matching unread feedback message
     */
    JsonNode awaitFeedback(Predicate<JsonNode> condition) {
        return await("private feedback for " + name())
                .until(() -> {
                    synchronized (privateFeedback) {
                        for (int i = feedbackCursor.get(); i < privateFeedback.size(); i++) {
                            JsonNode item = privateFeedback.get(i);
                            if (condition.test(item)) {
                                feedbackCursor.set(i + 1);
                                return Optional.of(item);
                            }
                        }
                        return Optional.<JsonNode>empty();
                    }
                }, Optional::isPresent)
                .orElseThrow();
    }

    /**
     * Waits until {@code playerName} has {@code expectedStatus} in the pushed public game state.
     *
     * @param playerName     player display name
     * @param expectedStatus expected public status (e.g. {@code ACTIVE}, {@code DISCONNECTED})
     * @return matching public game state JSON
     */
    JsonNode awaitPlayerStatus(String playerName, String expectedStatus) {
        return awaitState(this::publicState, state -> {
            for (JsonNode player : state.path("players")) {
                if (playerName.equals(player.path("name").asString())) {
                    return expectedStatus.equals(player.path("status").asString());
                }
            }
            return false;
        }, "player " + playerName + " status " + expectedStatus);
    }

    String name() {
        return claims.playerName();
    }

    String roomId() {
        return claims.roomId();
    }

    String membershipId() {
        return claims.membershipId();
    }

    String token() {
        return token;
    }

    PokerTestClient.TokenClaims claims() {
        return claims;
    }

    JsonNode roomState() {
        synchronized (stateLock) {
            return roomSlot.value();
        }
    }

    JsonNode publicState() {
        synchronized (stateLock) {
            return latestPublicState;
        }
    }

    JsonNode privateState() {
        synchronized (stateLock) {
            return privateSlot.value();
        }
    }

    List<JsonNode> feedback() {
        return List.copyOf(privateFeedback);
    }

    /**
     * Marks this player's STOMP session so intentional {@code ERROR} frames do not fail teardown.
     *
     * @return this client for chaining
     */
    PlayerClient allowExpectedStompError() {
        requireConnection().allowExpectedError();
        return this;
    }

    /**
     * Sends a raw STOMP {@code SUBSCRIBE} frame with optional receipt without waiting for confirmation.
     *
     * @param subscriptionId STOMP subscription {@code id} header
     * @param destination    target STOMP destination
     * @param receiptId      optional {@code receipt} header value
     */
    void sendSubscribe(String subscriptionId, String destination, String receiptId) {
        requireConnection().subscribe(subscriptionId, destination, receiptId);
    }

    /**
     * Sends a raw empty-payload STOMP {@code SEND} frame to {@code destination}.
     *
     * @param destination target STOMP destination
     */
    void sendRawFrame(String destination) {
        requireConnection().send(destination);
    }

    /**
     * Waits until this player's STOMP session receives an {@code ERROR} frame and closes, and
     * returns the {@code ERROR} frame.
     *
     * @return first received {@code ERROR} frame
     */
    StompTestClient.StompFrame awaitClosedWithError() {
        return requireConnection().awaitClosedWithError();
    }

    /**
     * Returns all {@code RECEIPT} frames received on this player's STOMP session.
     *
     * @return received receipt frames
     */
    List<StompTestClient.StompFrame> receipts() {
        return requireConnection().framesOf(StompCommand.RECEIPT);
    }

    /**
     * Returns all {@code ERROR} frames received on this player's STOMP session.
     *
     * @return received error frames
     */
    List<StompTestClient.StompFrame> stompErrors() {
        return requireConnection().framesOf(StompCommand.ERROR);
    }

    /**
     * Reports whether this player's STOMP session has closed.
     *
     * @return {@code true} when closed
     */
    boolean isStompClosed() {
        return requireConnection().isClosed();
    }

    private PlayerClient subscribeLatest(
            String keyPrefix, String destination, LatestSlot slot, Supplier<JsonNode> snapshotLoader) {
        StompTestClient.StompConnection conn = requireConnection();
        synchronized (stateLock) {
            slot.resetBeforeSubscribe();
        }
        int seq = subscriptionCounter.incrementAndGet();
        conn.subscribeAndAwaitReceipt("sub-" + keyPrefix + "-" + seq, destination, "rcpt-" + keyPrefix + "-" + seq);
        JsonNode snapshot = snapshotLoader.get();
        synchronized (stateLock) {
            slot.seedIfNoPush(snapshot);
        }
        return this;
    }

    private JsonNode awaitState(Supplier<JsonNode> stateSupplier, Predicate<JsonNode> condition, String description) {
        return await(description + " for " + name())
                .until(() -> {
                    JsonNode current = stateSupplier.get();
                    if (current != null && condition.test(current)) {
                        return Optional.of(current);
                    }
                    return Optional.<JsonNode>empty();
                }, Optional::isPresent)
                .orElseThrow();
    }

    private void onFrame(StompTestClient.StompFrame frame) {
        if (!StompCommand.MESSAGE.equals(frame.command())) {
            return;
        }
        String destination = frame.headers().getDestination();
        Optional<JsonNode> parsed = PokerTestClient.parseJson(frame.body());
        if (parsed.isEmpty()) {
            client.recordUnexpectedError("Invalid JSON on " + destination + ": " + frame.body());
            return;
        }
        JsonNode json = parsed.get();
        if (roomDestination().equals(destination)) {
            synchronized (stateLock) {
                roomSlot.onPush(json);
            }
        } else if (gameDestination().equals(destination)) {
            synchronized (stateLock) {
                latestPublicState = mergePublicState(latestPublicState, json);
            }
        } else if (PokerTestClient.PRIVATE_QUEUE.equals(destination)) {
            if (!PokerTestClient.isAbsent(json.path("type"))) {
                privateFeedback.add(json);
            } else {
                synchronized (stateLock) {
                    privateSlot.onPush(json);
                }
            }
        }
    }

    private static JsonNode mergePublicState(JsonNode current, JsonNode candidate) {
        if (candidate == null) {
            return current;
        }
        if (current == null || isNewerPublicState(
                candidate, current.path("handNumber").asLong(), current.path("stateRevision").asLong())) {
            return candidate;
        }
        return current;
    }

    private StompTestClient.StompConnection requireConnection() {
        assertThat(connection).as("Player %s must be connected before using STOMP", name()).isNotNull();
        return connection;
    }

    private ConditionFactory await(String description) {
        return Awaitility.await()
                .alias(description)
                .atMost(timeout)
                .failFast("A STOMP client reported an unexpected error", () -> !client.unexpectedErrors().isEmpty());
    }

    private String roomDestination() {
        return "/room/" + roomId();
    }

    private String gameDestination() {
        return "/game/" + roomId();
    }

    private static final class LatestSlot {
        private JsonNode value;
        private boolean pushReceived;

        void resetBeforeSubscribe() {
            pushReceived = false;
        }

        void onPush(JsonNode pushed) {
            value = pushed;
            pushReceived = true;
        }

        void seedIfNoPush(JsonNode snapshot) {
            if (!pushReceived) {
                value = snapshot;
            }
        }

        JsonNode value() {
            return value;
        }
    }
}
