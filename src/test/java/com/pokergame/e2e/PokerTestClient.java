package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompDecoder;
import org.springframework.messaging.simp.stomp.StompEncoder;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Black-box HTTP and raw-frame STOMP client for end-to-end tests.
 */
final class PokerTestClient implements AutoCloseable {

    private static final String FRONTEND_ORIGIN = "http://localhost:5173";

    private final int port;
    private final Duration timeout;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<StompConnection> openConnections = new CopyOnWriteArrayList<>();

    /**
     * Creates a test client bound to the given local server port and request timeout.
     *
     * @param port    running server HTTP/WebSocket port
     * @param timeout connect, request, and Awaitility wait timeout
     */
    PokerTestClient(int port, Duration timeout) {
        this.port = port;
        this.timeout = timeout;
        this.baseUrl = "http://localhost:" + port;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
                .build();
    }

    /**
     * Creates a 2-player room through {@code POST /api/room/create}.
     *
     * @param roomName   unique room display name
     * @param playerName host player name
     * @return parsed {@code TokenResponse} JSON
     */
    JsonNode createRoom(String roomName, String playerName) {
        return postJson("/api/room/create", Map.of(
                "roomName", roomName,
                "playerName", playerName,
                "maxPlayers", 2,
                "smallBlind", 10,
                "bigBlind", 20,
                "buyIn", 1000));
    }

    /**
     * Joins an existing room through {@code POST /api/room/join}.
     *
     * @param roomName   room display name
     * @param playerName joining player name
     */
    void joinRoom(String roomName, String playerName) {
        postJson("/api/room/join", Map.of(
                "roomName", roomName,
                "playerName", playerName));
    }

    /**
     * Starts the game in {@code roomId} through {@code POST /api/room/{roomId}/start-game}.
     *
     * @param roomId    room identifier
     * @param hostToken host bearer token
     */
    void startGame(String roomId, String hostToken) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/room/" + roomId + "/start-game"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + hostToken)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = sendHttp(request);
        assertThat(response.statusCode()).isEqualTo(204);
    }

    /**
     * Opens a raw WebSocket STOMP connection, sends {@code CONNECT}, and awaits {@code CONNECTED}.
     *
     * @param token player bearer token
     * @return connected STOMP session tracked for teardown
     */
    StompConnection connect(String token) {
        StompConnection connection = StompConnection.open(httpClient, port, timeout, token, objectMapper);
        openConnections.add(connection);
        Awaitility.await().atMost(timeout).until(() -> !connection.framesOf(StompCommand.CONNECTED).isEmpty());
        return connection;
    }

    /**
     * Closes all open STOMP connections and shuts down the underlying HTTP client.
     */
    @Override
    public void close() {
        for (StompConnection connection : openConnections) {
            connection.close();
        }
        openConnections.clear();
        httpClient.close();
    }

    private JsonNode postJson(String path, Map<String, Object> body) {
        String payload = objectMapper.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = sendHttp(request);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isNotBlank();
        return objectMapper.readTree(response.body());
    }

    private HttpResponse<String> sendHttp(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during HTTP request to " + request.uri(), ex);
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP request failed for " + request.uri(), ex);
        }
    }

    /**
     * Decoded STOMP wire frame received by {@link StompConnection}.
     *
     * @param command STOMP frame command
     * @param headers decoded STOMP headers
     * @param body    UTF-8 frame payload
     */
    record StompFrame(StompCommand command, StompHeaderAccessor headers, String body) {
    }

    /**
     * Raw WebSocket STOMP session that records every server frame without deduplicating receipts.
     */
    static final class StompConnection {

        private static final byte[] EMPTY_PAYLOAD = new byte[0];

        private final Duration timeout;
        private final ObjectMapper objectMapper;
        private final StompEncoder encoder = new StompEncoder();
        private final StompDecoder decoder = new StompDecoder();
        private final List<StompFrame> frames = new CopyOnWriteArrayList<>();
        private final List<Throwable> transportErrors = new CopyOnWriteArrayList<>();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final StringBuilder textBuffer = new StringBuilder();
        private volatile WebSocket webSocket;

        private StompConnection(Duration timeout, ObjectMapper objectMapper) {
            this.timeout = timeout;
            this.objectMapper = objectMapper;
        }

        private static StompConnection open(
                HttpClient httpClient,
                int port,
                Duration timeout,
                String token,
                ObjectMapper objectMapper) {
            StompConnection conn = new StompConnection(timeout, objectMapper);
            URI uri = URI.create("ws://localhost:" + port + "/ws");
            try {
                conn.webSocket = httpClient.newWebSocketBuilder()
                        .header("Origin", FRONTEND_ORIGIN)
                        .connectTimeout(timeout)
                        .buildAsync(uri, conn.new Listener())
                        .get(timeout.toSeconds(), TimeUnit.SECONDS);
                conn.sendConnect(token);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                conn.close();
                throw new IllegalStateException("Interrupted while connecting WebSocket to " + uri, ex);
            } catch (Exception ex) {
                conn.close();
                throw new IllegalStateException("Failed to open WebSocket connection to " + uri, ex);
            }
            return conn;
        }

        /**
         * Sends a {@code SUBSCRIBE} frame with an optional {@code receipt} header.
         *
         * @param subscriptionId STOMP subscription {@code id} header
         * @param destination    target destination
         * @param receiptId      optional {@code receipt} header value, or {@code null} to omit
         */
        void subscribe(String subscriptionId, String destination, String receiptId) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            accessor.setSubscriptionId(subscriptionId);
            accessor.setDestination(destination);
            if (receiptId != null) {
                accessor.setReceipt(receiptId);
            }
            sendFrame(accessor, EMPTY_PAYLOAD);
        }

        /**
         * Sends an empty-payload {@code SEND} frame to {@code destination}.
         *
         * @param destination target STOMP destination
         */
        void send(String destination) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
            accessor.setDestination(destination);
            accessor.setContentType(MimeTypeUtils.APPLICATION_JSON);
            sendFrame(accessor, EMPTY_PAYLOAD);
        }

        /**
         * Returns all received frames matching {@code command}.
         *
         * @param command STOMP command to filter by
         * @return matching frames in arrival order
         */
        List<StompFrame> framesOf(StompCommand command) {
            return frames.stream()
                    .filter(frame -> command.equals(frame.command()))
                    .toList();
        }

        /**
         * Returns all received {@code RECEIPT} frames matching {@code receiptId}.
         *
         * @param receiptId expected {@code receipt-id} header
         * @return matching receipt frames in arrival order
         */
        List<StompFrame> receiptsFor(String receiptId) {
            return framesOf(StompCommand.RECEIPT).stream()
                    .filter(frame -> receiptId.equals(frame.headers().getReceiptId()))
                    .toList();
        }

        /**
         * Reports whether a {@code MESSAGE} frame for {@code destination} has JSON matching {@code matcher}.
         *
         * @param destination expected {@code destination} header
         * @param matcher     JSON payload predicate
         * @return {@code true} when a matching message has been received
         */
        boolean hasMessage(String destination, Predicate<JsonNode> matcher) {
            for (StompFrame frame : frames) {
                if (!StompCommand.MESSAGE.equals(frame.command())) {
                    continue;
                }
                if (!destination.equals(frame.headers().getDestination())) {
                    continue;
                }
                Optional<JsonNode> parsed = parseJson(frame.body());
                if (parsed.isPresent() && matcher.test(parsed.get())) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Reports whether the underlying WebSocket session has closed or failed.
         *
         * @return {@code true} after close or transport error
         */
        boolean isClosed() {
            return closed.get();
        }

        /**
         * Returns unexpected transport errors observed prior to intentional teardown.
         *
         * @return copy of recorded transport errors
         */
        List<Throwable> transportErrors() {
            return List.copyOf(transportErrors);
        }

        /**
         * Sends a best-effort STOMP {@code DISCONNECT} and closes the WebSocket.
         */
        void close() {
            if (!closing.compareAndSet(false, true)) {
                return;
            }
            WebSocket socket = this.webSocket;
            if (socket == null || closed.get()) {
                return;
            }
            try {
                StompHeaderAccessor disconnect = StompHeaderAccessor.create(StompCommand.DISCONNECT);
                sendFrame(disconnect, EMPTY_PAYLOAD);
            } catch (RuntimeException ignored) {
                // Best-effort DISCONNECT during teardown.
            }
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "")
                        .get(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                socket.abort();
            } catch (Exception ignored) {
                socket.abort();
            }
        }

        private void sendConnect(String token) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            accessor.setAcceptVersion("1.2");
            accessor.setNativeHeader("Authorization", "Bearer " + token);
            sendFrame(accessor, EMPTY_PAYLOAD);
        }

        private void sendFrame(StompHeaderAccessor accessor, byte[] payload) {
            byte[] encoded = encoder.encode(accessor.getMessageHeaders(), payload);
            String frameText = new String(encoded, StandardCharsets.UTF_8);
            try {
                webSocket.sendText(frameText, true).get(timeout.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while sending STOMP frame " + accessor.getCommand(), ex);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to send STOMP frame " + accessor.getCommand(), ex);
            }
        }

        private Optional<JsonNode> parseJson(String body) {
            if (body == null || body.isBlank()) {
                return Optional.empty();
            }
            try {
                return Optional.of(objectMapper.readTree(body));
            } catch (Exception ex) {
                return Optional.empty();
            }
        }

        private final class Listener implements WebSocket.Listener {

            @Override
            public void onOpen(WebSocket socket) {
                socket.request(1);
            }

            @Override
            public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                textBuffer.append(data);
                if (last) {
                    String payload = textBuffer.toString();
                    textBuffer.setLength(0);
                    ByteBuffer buffer = ByteBuffer.wrap(payload.getBytes(StandardCharsets.UTF_8));
                    List<Message<byte[]>> decoded = decoder.decode(buffer);
                    for (Message<byte[]> msg : decoded) {
                        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(msg);
                        if (accessor.isHeartbeat() || accessor.getCommand() == null) {
                            continue;
                        }
                        String body = new String(msg.getPayload(), StandardCharsets.UTF_8);
                        frames.add(new StompFrame(accessor.getCommand(), accessor, body));
                    }
                }
                socket.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
                closed.set(true);
                return null;
            }

            @Override
            public void onError(WebSocket socket, Throwable error) {
                if (!closing.get()) {
                    transportErrors.add(error);
                }
                closed.set(true);
            }
        }
    }
}
