package com.pokergame.e2e;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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
 * Raw WebSocket STOMP transport client for black-box end-to-end tests.
 */
final class StompTestClient implements AutoCloseable {

    private static final String FRONTEND_ORIGIN = "http://localhost:5173";
    private static final ObjectMapper SHARED_MAPPER = new ObjectMapper();

    private final HttpClient httpClient;
    private final int port;
    private final Duration timeout;
    private final List<StompConnection> openConnections = new CopyOnWriteArrayList<>();
    private final List<String> clientErrors = new CopyOnWriteArrayList<>();

    /**
     * Creates a raw STOMP transport client bound to the target local server port.
     *
     * @param httpClient HTTP client used for WebSocket handshakes
     * @param port       running server HTTP/WebSocket port
     * @param timeout    connect, send, and Awaitility wait timeout
     * @throws NullPointerException if {@code httpClient} or {@code timeout} is null
     */
    StompTestClient(HttpClient httpClient, int port, Duration timeout) {
        requireNonNull(httpClient, "httpClient must not be null");
        requireNonNull(timeout, "timeout must not be null");
        this.httpClient = httpClient;
        this.port = port;
        this.timeout = timeout;
    }

    /**
     * Opens a raw WebSocket STOMP connection, delivers inbound frames to {@code frameListener},
     * sends {@code CONNECT}, and awaits {@code CONNECTED}.
     */
    StompConnection connect(String token, Consumer<StompFrame> frameListener) {
        StompConnection connection = StompConnection.open(httpClient, port, timeout, token, frameListener, false);
        openConnections.add(connection);
        Awaitility.await()
                .alias("STOMP handshake completion")
                .atMost(timeout)
                .until(() -> !connection.framesOf(StompCommand.CONNECTED).isEmpty()
                        || !connection.framesOf(StompCommand.ERROR).isEmpty()
                        || connection.isClosed());
        assertThat(connection.framesOf(StompCommand.ERROR))
                .as("STOMP CONNECT must not receive an ERROR frame")
                .isEmpty();
        assertThat(connection.framesOf(StompCommand.CONNECTED))
                .as("STOMP CONNECT must receive CONNECTED")
                .isNotEmpty();
        return connection;
    }

    /**
     * Opens a raw WebSocket STOMP connection expecting teardown/auth errors without waiting for {@code CONNECTED}.
     */
    StompConnection connectRaw(String token) {
        StompConnection connection = StompConnection.open(httpClient, port, timeout, token, null, true);
        openConnections.add(connection);
        return connection;
    }

    /**
     * Records an unexpected client-side STOMP payload or protocol error to fail teardown and waits.
     *
     * @param message description of the unexpected error
     */
    void recordUnexpectedError(String message) {
        requireNonNull(message, "message must not be null");
        clientErrors.add(message);
    }

    /** Returns all unexpected STOMP {@code ERROR} frames and transport errors across tracked connections. */
    List<String> unexpectedErrors() {
        List<String> errors = new ArrayList<>(clientErrors);
        for (StompConnection conn : openConnections) {
            errors.addAll(conn.unexpectedErrors());
        }
        return List.copyOf(errors);
    }

    @Override
    public void close() {
        for (StompConnection connection : openConnections) {
            connection.close();
            connection.abort();
        }
        openConnections.clear();
    }

    private static Optional<JsonNode> parseJson(String body) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(SHARED_MAPPER.readTree(body));
        } catch (RuntimeException ex) {
            return Optional.empty();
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
        private final Consumer<StompFrame> frameListener;
        private final StompEncoder encoder = new StompEncoder();
        private final StompDecoder decoder = new StompDecoder();
        private final List<StompFrame> frames = new CopyOnWriteArrayList<>();
        private final List<Throwable> transportErrors = new CopyOnWriteArrayList<>();
        private final List<String> unexpectedErrors = new CopyOnWriteArrayList<>();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final AtomicBoolean allowExpectedError = new AtomicBoolean();
        private final Object sendLock = new Object();
        private final StringBuilder textBuffer = new StringBuilder();
        private volatile WebSocket webSocket;

        private StompConnection(Duration timeout, Consumer<StompFrame> frameListener) {
            this.timeout = timeout;
            this.frameListener = frameListener;
        }

        private static StompConnection open(
                HttpClient httpClient,
                int port,
                Duration timeout,
                String token,
                Consumer<StompFrame> frameListener,
                boolean expectedError) {
            StompConnection conn = new StompConnection(timeout, frameListener);
            if (expectedError) {
                conn.allowExpectedError();
            }
            URI uri = URI.create("ws://localhost:" + port + "/ws");
            try {
                conn.webSocket = httpClient.newWebSocketBuilder()
                        .header("Origin", FRONTEND_ORIGIN)
                        .connectTimeout(timeout)
                        .buildAsync(uri, conn.new Listener())
                        .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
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

        /** Marks this session so expected STOMP {@code ERROR} frames do not fail teardown. */
        void allowExpectedError() {
            allowExpectedError.set(true);
        }

        /** Sends a {@code SUBSCRIBE} frame with an optional {@code receipt} header. */
        void subscribe(String subscriptionId, String destination, String receiptId) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            accessor.setSubscriptionId(subscriptionId);
            accessor.setDestination(destination);
            if (receiptId != null) {
                accessor.setReceipt(receiptId);
            }
            sendFrame(accessor, EMPTY_PAYLOAD);
        }

        /** Sends a {@code SUBSCRIBE} frame and waits for one matching {@code RECEIPT}. */
        void subscribeAndAwaitReceipt(String subscriptionId, String destination, String receiptId) {
            requireNonNull(receiptId, "receiptId must not be null");
            subscribe(subscriptionId, destination, receiptId);
            Awaitility.await()
                    .alias("STOMP RECEIPT " + receiptId + " for " + destination)
                    .atMost(timeout)
                    .until(() -> !receiptsFor(receiptId).isEmpty()
                            || !framesOf(StompCommand.ERROR).isEmpty()
                            || isClosed());
            assertThat(framesOf(StompCommand.ERROR))
                    .as("SUBSCRIBE to %s must not receive ERROR", destination)
                    .isEmpty();
            assertThat(receiptsFor(receiptId))
                    .as("SUBSCRIBE to %s must receive exactly one RECEIPT", destination)
                    .hasSize(1);
        }

        /** Sends an empty-payload {@code SEND} frame to {@code destination}. */
        void send(String destination) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
            accessor.setDestination(destination);
            accessor.setContentType(MimeTypeUtils.APPLICATION_JSON);
            sendFrame(accessor, EMPTY_PAYLOAD);
        }

        /** Sends a JSON-serialized {@code SEND} frame to {@code destination}. */
        void sendJson(String destination, Object body) {
            sendRawJson(destination, SHARED_MAPPER.writeValueAsString(body));
        }

        /** Sends a raw JSON string {@code SEND} frame to {@code destination}. */
        void sendRawJson(String destination, String rawJson) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
            accessor.setDestination(destination);
            accessor.setContentType(MimeTypeUtils.APPLICATION_JSON);
            byte[] payload = rawJson.getBytes(StandardCharsets.UTF_8);
            sendFrame(accessor, payload);
        }

        /** Waits until the server sends a STOMP {@code ERROR} frame and closes the WebSocket session. */
        StompFrame awaitClosedWithError() {
            Awaitility.await()
                    .alias("STOMP ERROR frame and WebSocket closure")
                    .atMost(timeout)
                    .until(() -> isClosed() && !framesOf(StompCommand.ERROR).isEmpty());
            List<StompFrame> errors = framesOf(StompCommand.ERROR);
            assertThat(errors).isNotEmpty();
            assertThat(errors.getFirst().headers().getMessage()).isNotBlank();
            return errors.getFirst();
        }

        /** Returns all received frames matching {@code command}. */
        List<StompFrame> framesOf(StompCommand command) {
            return frames.stream()
                    .filter(frame -> command.equals(frame.command()))
                    .toList();
        }

        /** Returns all received {@code RECEIPT} frames matching {@code receiptId}. */
        List<StompFrame> receiptsFor(String receiptId) {
            return framesOf(StompCommand.RECEIPT).stream()
                    .filter(frame -> receiptId.equals(frame.headers().getReceiptId()))
                    .toList();
        }

        /** Reports whether a {@code MESSAGE} frame for {@code destination} has JSON matching {@code matcher}. */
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

        boolean isClosed() {
            return closed.get();
        }

        List<Throwable> transportErrors() {
            return List.copyOf(transportErrors);
        }

        List<String> unexpectedErrors() {
            return List.copyOf(unexpectedErrors);
        }

        /** Sends a best-effort STOMP {@code DISCONNECT} and closes the WebSocket within 2 seconds. */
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
                sendFrame(disconnect, EMPTY_PAYLOAD, Duration.ofSeconds(2));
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

        /** Forcefully releases the underlying WebSocket transport during client teardown. */
        void abort() {
            WebSocket socket = this.webSocket;
            if (socket != null) {
                socket.abort();
            }
            closed.set(true);
        }

        private void sendConnect(String token) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            accessor.setAcceptVersion("1.2");
            if (token != null) {
                accessor.setNativeHeader("Authorization", "Bearer " + token);
            }
            sendFrame(accessor, EMPTY_PAYLOAD, timeout);
        }

        private void sendFrame(StompHeaderAccessor accessor, byte[] payload) {
            sendFrame(accessor, payload, timeout);
        }

        private void sendFrame(StompHeaderAccessor accessor, byte[] payload, Duration sendTimeout) {
            byte[] encoded = encoder.encode(accessor.getMessageHeaders(), payload);
            String frameText = new String(encoded, StandardCharsets.UTF_8);
            synchronized (sendLock) {
                try {
                    webSocket.sendText(frameText, true).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while sending STOMP frame " + accessor.getCommand(), ex);
                } catch (Exception ex) {
                    throw new IllegalStateException("Failed to send STOMP frame " + accessor.getCommand(), ex);
                }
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
                        StompFrame frame = new StompFrame(accessor.getCommand(), accessor, body);
                        frames.add(frame);
                        if (StompCommand.ERROR.equals(frame.command())
                                && !closing.get()
                                && !allowExpectedError.get()) {
                            unexpectedErrors.add("STOMP ERROR frame: "
                                    + accessor.getMessage() + " body=" + body);
                        }
                        if (frameListener != null) {
                            frameListener.accept(frame);
                        }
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
                if (!closing.get() && !allowExpectedError.get()) {
                    transportErrors.add(error);
                    unexpectedErrors.add("WebSocket transport error: " + error);
                }
                closed.set(true);
            }
        }
    }
}
