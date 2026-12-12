package com.pokergame.e2e;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

    static final String PRIVATE_QUEUE = "/user/queue/private";

    private static final String FRONTEND_ORIGIN = "http://localhost:5173";
    private static final int MAX_ROOM_NAME_LENGTH = 50;
    private static final int ROOM_SUFFIX_LENGTH = 12;
    private static final ObjectMapper SHARED_MAPPER = new ObjectMapper();

    private final int port;
    private final Duration timeout;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final List<StompConnection> openConnections = new CopyOnWriteArrayList<>();

    /**
     * Creates a test client bound to the given local server port and request timeout.
     *
     * @param port    running server HTTP/WebSocket port
     * @param timeout connect, request, and Awaitility wait timeout
     */
    PokerTestClient(int port, Duration timeout) {
        requireNonNull(timeout, "timeout must not be null");
        this.port = port;
        this.timeout = timeout;
        this.baseUrl = "http://localhost:" + port;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
                .build();
    }

    /**
     * Generates a unique room name with a random suffix within the server's 50-character cap.
     *
     * @param prefix readable room-name prefix
     * @return unique room name
     */
    static String uniqueRoomName(String prefix) {
        requireNonNull(prefix, "prefix must not be null");
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, ROOM_SUFFIX_LENGTH);
        String name = prefix + "-" + suffix;
        assertThat(name.length())
                .as("Generated room name '%s' must not exceed %d characters", name, MAX_ROOM_NAME_LENGTH)
                .isLessThanOrEqualTo(MAX_ROOM_NAME_LENGTH);
        return name;
    }

    /**
     * Base64URL-decodes a JWT payload and extracts {@code sub}, {@code roomId}, and {@code membershipId}.
     *
     * @param token signed JWT string
     * @return decoded token claims
     */
    static TokenClaims decodeToken(String token) {
        requireNonNull(token, "token must not be null");
        String[] parts = token.split("\\.");
        assertThat(parts).as("JWT must contain header, payload, and signature").hasSize(3);
        String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        JsonNode payload = SHARED_MAPPER.readTree(payloadJson);
        String playerName = payload.path("sub").asString();
        String roomId = payload.path("roomId").asString();
        String membershipId = payload.path("membershipId").asString();
        assertThat(playerName).as("JWT sub claim must not be blank").isNotBlank();
        assertThat(roomId).as("JWT roomId claim must not be blank").isNotBlank();
        assertThat(membershipId).as("JWT membershipId claim must not be blank").isNotBlank();
        return new TokenClaims(playerName, roomId, membershipId);
    }

    /**
     * Attempts to parse {@code body} as JSON, returning empty when blank or unparseable.
     *
     * @param body raw UTF-8 body text
     * @return parsed JSON node if valid
     */
    static Optional<JsonNode> parseJson(String body) {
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
     * Reports whether a JSON field is absent or JSON {@code null}.
     *
     * @param node field node returned by {@code path(...)}
     * @return {@code true} when missing or {@code null}
     */
    static boolean isAbsent(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull();
    }

    /**
     * Creates a 2-player room through {@code POST /api/room/create}.
     *
     * @param roomName   unique room display name
     * @param playerName host player name
     * @return parsed {@code TokenResponse} JSON
     */
    JsonNode createRoom(String roomName, String playerName) {
        return createRoom(roomName, playerName, 2);
    }

    /**
     * Creates a room through {@code POST /api/room/create} with the requested seat count.
     *
     * @param roomName   unique room display name
     * @param playerName host player name
     * @param maxPlayers maximum player count
     * @return parsed {@code TokenResponse} JSON
     */
    JsonNode createRoom(String roomName, String playerName, int maxPlayers) {
        return createRoom(roomName, playerName, maxPlayers, null);
    }

    /**
     * Creates a room through {@code POST /api/room/create} with the requested seat count and optional password.
     *
     * @param roomName   unique room display name
     * @param playerName host player name
     * @param maxPlayers maximum player count
     * @param password   optional room password, or {@code null} to omit
     * @return parsed {@code TokenResponse} JSON
     */
    JsonNode createRoom(String roomName, String playerName, int maxPlayers, String password) {
        HttpResult result = createRoomRaw(roomName, playerName, maxPlayers, password);
        assertThat(result.statusCode()).isEqualTo(200);
        JsonNode json = result.json();
        assertThat(json.path("roomId").asString()).isNotBlank();
        assertThat(json.path("token").asString()).isNotBlank();
        return json;
    }

    /**
     * Sends {@code POST /api/room/create} with default blinds/buy-in and returns the raw HTTP result.
     *
     * @param roomName   room display name
     * @param playerName host player name
     * @param maxPlayers maximum player count
     * @return raw HTTP status, content type, and body
     */
    HttpResult createRoomRaw(String roomName, String playerName, int maxPlayers) {
        return createRoomRaw(roomName, playerName, maxPlayers, null);
    }

    /**
     * Sends {@code POST /api/room/create} with default blinds/buy-in and an optional password.
     *
     * @param roomName   room display name
     * @param playerName host player name
     * @param maxPlayers maximum player count
     * @param password   optional room password, or {@code null} to omit
     * @return raw HTTP status, content type, and body
     */
    HttpResult createRoomRaw(String roomName, String playerName, int maxPlayers, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("roomName", roomName);
        body.put("playerName", playerName);
        body.put("maxPlayers", maxPlayers);
        body.put("smallBlind", 10);
        body.put("bigBlind", 20);
        body.put("buyIn", 1000);
        if (password != null) {
            body.put("password", password);
        }
        return createRoomRaw(body);
    }

    /**
     * Sends {@code POST /api/room/create} with a custom request body and returns the raw HTTP result.
     *
     * @param body JSON request fields
     * @return raw HTTP status, content type, and body
     */
    HttpResult createRoomRaw(Map<String, Object> body) {
        return postJsonRaw("/api/room/create", body);
    }

    /**
     * Joins an existing room through {@code POST /api/room/join}.
     *
     * @param roomName   room display name
     * @param playerName joining player name
     * @return parsed {@code TokenResponse} JSON
     */
    JsonNode joinRoom(String roomName, String playerName) {
        return joinRoom(roomName, playerName, null);
    }

    /**
     * Joins an existing room through {@code POST /api/room/join} with an optional password.
     *
     * @param roomName   room display name
     * @param playerName joining player name
     * @param password   optional room password, or {@code null} to omit
     * @return parsed {@code TokenResponse} JSON
     */
    JsonNode joinRoom(String roomName, String playerName, String password) {
        HttpResult result = joinRoomRaw(roomName, playerName, password);
        assertThat(result.statusCode()).isEqualTo(200);
        JsonNode json = result.json();
        assertThat(json.path("roomId").asString()).isNotBlank();
        assertThat(json.path("token").asString()).isNotBlank();
        assertThat(json.path("playerName").asString()).isEqualTo(playerName);
        return json;
    }

    /**
     * Sends {@code POST /api/room/join} without a password and returns the raw HTTP result.
     *
     * @param roomName   room display name
     * @param playerName joining player name
     * @return raw HTTP status, content type, and body
     */
    HttpResult joinRoomRaw(String roomName, String playerName) {
        return joinRoomRaw(roomName, playerName, null);
    }

    /**
     * Sends {@code POST /api/room/join} with an optional password and returns the raw HTTP result.
     *
     * @param roomName   room display name
     * @param playerName joining player name
     * @param password   optional room password, or {@code null} to omit
     * @return raw HTTP status, content type, and body
     */
    HttpResult joinRoomRaw(String roomName, String playerName, String password) {
        Map<String, Object> body = password == null
                ? Map.of("roomName", roomName, "playerName", playerName)
                : Map.of("roomName", roomName, "playerName", playerName, "password", password);
        return postJsonRaw("/api/room/join", body);
    }

    /**
     * Starts the game in {@code roomId} through {@code POST /api/room/{roomId}/start-game}.
     *
     * @param roomId    room identifier
     * @param hostToken host bearer token
     */
    void startGame(String roomId, String hostToken) {
        HttpResult result = startGameRaw(roomId, hostToken);
        assertThat(result.statusCode()).isEqualTo(204);
    }

    /**
     * Sends {@code POST /api/room/{roomId}/start-game} and returns the raw HTTP result.
     *
     * @param roomId room identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult startGameRaw(String roomId, String token) {
        return postEmptyRaw("/api/room/" + roomId + "/start-game", token);
    }

    /**
     * Leaves {@code roomId} through {@code POST /api/room/{roomId}/leave}, asserting {@code 204}.
     *
     * @param roomId room identifier
     * @param token  member bearer token
     * @return {@code 204}
     */
    int leaveRoom(String roomId, String token) {
        HttpResult result = leaveRoomRaw(roomId, token);
        assertThat(result.statusCode()).isEqualTo(204);
        return result.statusCode();
    }

    /**
     * Sends {@code POST /api/room/{roomId}/leave} and returns the raw HTTP result.
     *
     * @param roomId room identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult leaveRoomRaw(String roomId, String token) {
        return postEmptyRaw("/api/room/" + roomId + "/leave", token);
    }

    /**
     * Fetches {@code GET /api/room/{roomId}} and asserts {@code 200}.
     *
     * @param roomId room identifier
     * @param token  member bearer token
     * @return parsed {@code RoomDataResponse} JSON
     */
    JsonNode getRoom(String roomId, String token) {
        HttpResult result = getRoomRaw(roomId, token);
        assertThat(result.statusCode()).isEqualTo(200);
        return result.json();
    }

    /**
     * Sends {@code GET /api/room/{roomId}} and returns the raw HTTP result.
     *
     * @param roomId room identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult getRoomRaw(String roomId, String token) {
        return getRaw("/api/room/" + roomId, token);
    }

    /**
     * Fetches {@code GET /api/game/{gameId}/state} and asserts {@code 200}.
     *
     * @param gameId game identifier
     * @param token  player bearer token
     * @return parsed {@code PublicGameStateResponse} JSON
     */
    JsonNode getGameState(String gameId, String token) {
        HttpResult result = getGameStateRaw(gameId, token);
        assertThat(result.statusCode()).isEqualTo(200);
        return result.json();
    }

    /**
     * Sends {@code GET /api/game/{gameId}/state} and returns the raw HTTP result.
     *
     * @param gameId game identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult getGameStateRaw(String gameId, String token) {
        return getRaw("/api/game/" + gameId + "/state", token);
    }

    /**
     * Fetches {@code GET /api/game/{gameId}/private-state} and asserts {@code 200}.
     *
     * @param gameId game identifier
     * @param token  player bearer token
     * @return parsed {@code PrivatePlayerState} JSON
     */
    JsonNode getPrivateState(String gameId, String token) {
        HttpResult result = getPrivateStateRaw(gameId, token);
        assertThat(result.statusCode()).isEqualTo(200);
        return result.json();
    }

    /**
     * Sends {@code GET /api/game/{gameId}/private-state} and returns the raw HTTP result.
     *
     * @param gameId game identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult getPrivateStateRaw(String gameId, String token) {
        return getRaw("/api/game/" + gameId + "/private-state", token);
    }

    /**
     * Fetches {@code GET /api/game/{gameId}/review} and asserts {@code 200}.
     *
     * @param gameId game identifier
     * @param token  player bearer token
     * @return parsed {@code PublicGameStateResponse} JSON
     */
    JsonNode getGameReview(String gameId, String token) {
        HttpResult result = getGameReviewRaw(gameId, token);
        assertThat(result.statusCode()).isEqualTo(200);
        return result.json();
    }

    /**
     * Sends {@code GET /api/game/{gameId}/review} and returns the raw HTTP result.
     *
     * @param gameId game identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult getGameReviewRaw(String gameId, String token) {
        return getRaw("/api/game/" + gameId + "/review", token);
    }

    /**
     * Claims a win through {@code POST /api/game/{gameId}/claim-win} and asserts {@code 200}.
     *
     * @param gameId game identifier
     * @param token  player bearer token
     * @return parsed final {@code PublicGameStateResponse} JSON
     */
    JsonNode claimWin(String gameId, String token) {
        HttpResult result = claimWinRaw(gameId, token);
        assertThat(result.statusCode()).isEqualTo(200);
        return result.json();
    }

    /**
     * Sends {@code POST /api/game/{gameId}/claim-win} and returns the raw HTTP result.
     *
     * @param gameId game identifier
     * @param token  bearer token
     * @return raw HTTP status, content type, and body
     */
    HttpResult claimWinRaw(String gameId, String token) {
        return postEmptyRaw("/api/game/" + gameId + "/claim-win", token);
    }

    /**
     * Serializes a default {@code CreateRoomRequest} JSON payload for raw HTTP security and payload tests.
     *
     * @param roomName   room display name
     * @param playerName host player name
     * @param maxPlayers maximum player count
     * @return serialized JSON request body
     */
    static String createRoomJson(String roomName, String playerName, int maxPlayers) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("roomName", roomName);
        body.put("playerName", playerName);
        body.put("maxPlayers", maxPlayers);
        body.put("smallBlind", 10);
        body.put("bigBlind", 20);
        body.put("buyIn", 1000);
        return SHARED_MAPPER.writeValueAsString(body);
    }

    /**
     * Sends an arbitrary HTTP request with custom headers and optional body.
     *
     * @param method  HTTP method (e.g. {@code GET}, {@code POST}, {@code OPTIONS})
     * @param path    request path starting with {@code /}
     * @param headers request headers (may be empty)
     * @param body    optional UTF-8 request body, or {@code null}
     * @return raw HTTP status, content type, body, and response headers
     */
    HttpResult sendRawHttp(String method, String path, Map<String, String> headers, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout);
        applyHeadersAndDefaultContentType(builder, headers, body != null);
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
        builder.method(method, publisher);
        return toHttpResult(sendHttp(builder.build()));
    }

    /**
     * Sends a {@code POST} request with {@code Transfer-Encoding: chunked} (unknown content length).
     *
     * @param path    request path starting with {@code /}
     * @param headers optional request headers
     * @param body    UTF-8 request payload bytes
     * @return raw HTTP status, content type, body, and response headers
     */
    HttpResult postChunkedRaw(String path, Map<String, String> headers, byte[] body) {
        HttpRequest.BodyPublisher chunked = HttpRequest.BodyPublishers.ofInputStream(
                () -> new ByteArrayInputStream(body));
        assertThat(chunked.contentLength()).isEqualTo(-1L);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout);
        applyHeadersAndDefaultContentType(builder, headers, true);
        builder.POST(chunked);
        return toHttpResult(sendHttp(builder.build()));
    }

    /**
     * Sends a raw HTTP WebSocket upgrade request with the given {@code Origin} header and returns
     * the HTTP status code of the handshake response ({@code 101} or {@code 403}).
     *
     * @param origin {@code Origin} header value
     * @return HTTP status code from the upgrade response line
     */
    int websocketHandshakeStatus(String origin) {
        try (Socket socket = new Socket("localhost", port);
                BufferedReader response = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
            socket.setSoTimeout((int) timeout.toMillis());
            String request = "GET /ws HTTP/1.1\r\n"
                    + "Host: localhost:" + port + "\r\n"
                    + "Origin: " + origin + "\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                    + "\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            String statusLine = response.readLine();
            assertThat(statusLine).as("WebSocket handshake status line").isNotBlank();
            return Integer.parseInt(statusLine.split(" ")[1]);
        } catch (IOException ex) {
            throw new IllegalStateException("WebSocket handshake failed for origin " + origin, ex);
        }
    }

    /**
     * Opens a raw WebSocket STOMP connection, sends {@code CONNECT}, and awaits {@code CONNECTED}.
     *
     * @param token player bearer token
     * @return connected STOMP session tracked for teardown
     */
    StompConnection connect(String token) {
        return connect(token, null);
    }

    /**
     * Opens a raw WebSocket STOMP connection, delivers inbound frames to {@code frameListener},
     * sends {@code CONNECT}, and awaits {@code CONNECTED}.
     *
     * @param token         player bearer token
     * @param frameListener optional callback invoked for every non-heartbeat server frame
     * @return connected STOMP session tracked for teardown
     */
    StompConnection connect(String token, Consumer<StompFrame> frameListener) {
        StompConnection connection = StompConnection.open(
                httpClient, port, timeout, token, frameListener);
        openConnections.add(connection);
        Awaitility.await().atMost(timeout).until(() ->
                !connection.framesOf(StompCommand.CONNECTED).isEmpty()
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
     * Opens a raw WebSocket STOMP connection, sends {@code CONNECT} (omitting {@code Authorization}
     * when {@code token == null}), allows expected {@code ERROR} frames without failing teardown,
     * and returns immediately without waiting for {@code CONNECTED}.
     *
     * @param token optional bearer token, or {@code null} to omit the header
     * @return raw STOMP session tracked for teardown
     */
    StompConnection connectRaw(String token) {
        StompConnection connection = StompConnection.open(httpClient, port, timeout, token, null, true);
        openConnections.add(connection);
        return connection;
    }

    /**
     * Returns all unexpected STOMP {@code ERROR} frames and transport errors recorded across open
     * or previously opened connections prior to intentional teardown.
     *
     * @return copy of recorded unexpected errors
     */
    List<String> unexpectedErrors() {
        return openConnections.stream()
                .flatMap(conn -> conn.unexpectedErrors().stream())
                .toList();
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

    private HttpResult postJsonRaw(String path, Map<String, Object> body) {
        String payload = SHARED_MAPPER.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        return toHttpResult(sendHttp(request));
    }

    private HttpResult postEmptyRaw(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .POST(HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return toHttpResult(sendHttp(builder.build()));
    }

    private HttpResult getRaw(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .GET();
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return toHttpResult(sendHttp(builder.build()));
    }

    private static void applyHeadersAndDefaultContentType(
            HttpRequest.Builder builder, Map<String, String> headers, boolean hasBody) {
        boolean hasContentType = false;
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
                if ("Content-Type".equalsIgnoreCase(entry.getKey())) {
                    hasContentType = true;
                }
            }
        }
        if (hasBody && !hasContentType) {
            builder.header("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        }
    }

    private HttpResult toHttpResult(HttpResponse<String> response) {
        String contentType = response.headers().firstValue("Content-Type").orElse(null);
        return new HttpResult(response.statusCode(), contentType, response.body(), response.headers());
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
     * Decoded JWT claims read directly from a token payload.
     *
     * @param playerName   subject ({@code sub}) claim
     * @param roomId       bound room ID ({@code roomId}) claim
     * @param membershipId bound membership ID ({@code membershipId}) claim
     */
    record TokenClaims(String playerName, String roomId, String membershipId) {
    }

    /**
     * Raw HTTP response returned by black-box test calls.
     *
     * @param statusCode  HTTP status code
     * @param contentType response {@code Content-Type} header, or {@code null} when absent
     * @param body        UTF-8 response body
     * @param headers     all HTTP response headers
     */
    record HttpResult(int statusCode, String contentType, String body, HttpHeaders headers) {

        /**
         * Creates an HTTP result without response headers.
         *
         * @param statusCode  HTTP status code
         * @param contentType response {@code Content-Type} header, or {@code null} when absent
         * @param body        UTF-8 response body
         */
        HttpResult(int statusCode, String contentType, String body) {
            this(statusCode, contentType, body, null);
        }

        /**
         * Returns the first value of the named HTTP response header if present.
         *
         * @param name header name (case-insensitive)
         * @return first header value, or empty if absent
         */
        Optional<String> header(String name) {
            return headers == null ? Optional.empty() : headers.firstValue(name);
        }

        /**
         * Parses the response body as JSON after asserting it is non-blank.
         *
         * @return parsed JSON tree
         */
        JsonNode json() {
            assertThat(body).isNotBlank();
            return SHARED_MAPPER.readTree(body);
        }

        /**
         * Asserts that this response is an RFC 9457 {@code ProblemDetail} with the expected status and detail.
         *
         * @param expectedStatus expected HTTP status
         * @param expectedDetail expected {@code $.detail} text
         */
        void assertProblem(HttpStatus expectedStatus, String expectedDetail) {
            assertThat(statusCode).isEqualTo(expectedStatus.value());
            assertThat(contentType).isNotNull();
            assertThat(contentType).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            JsonNode problem = json();
            assertThat(problem.path("status").asInt()).isEqualTo(expectedStatus.value());
            assertThat(problem.path("title").asString()).isEqualTo(expectedStatus.getReasonPhrase());
            assertThat(problem.path("detail").asString()).isEqualTo(expectedDetail);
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
                Consumer<StompFrame> frameListener) {
            return open(httpClient, port, timeout, token, frameListener, false);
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
         * Configures this session so subsequent STOMP {@code ERROR} frames and close-time transport
         * errors are treated as expected and excluded from {@link #unexpectedErrors()}.
         */
        void allowExpectedError() {
            allowExpectedError.set(true);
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
         * Sends a {@code SUBSCRIBE} frame with a required {@code receipt} header and waits until the
         * server confirms the subscription with exactly one matching {@code RECEIPT}.
         *
         * @param subscriptionId STOMP subscription {@code id} header
         * @param destination    target destination
         * @param receiptId      non-null {@code receipt} header value
         */
        void subscribeAndAwaitReceipt(String subscriptionId, String destination, String receiptId) {
            requireNonNull(receiptId, "receiptId must not be null");
            subscribe(subscriptionId, destination, receiptId);
            Awaitility.await().atMost(timeout).until(() ->
                    !receiptsFor(receiptId).isEmpty()
                            || !framesOf(StompCommand.ERROR).isEmpty()
                            || isClosed());
            assertThat(framesOf(StompCommand.ERROR))
                    .as("SUBSCRIBE to %s must not receive ERROR", destination)
                    .isEmpty();
            assertThat(receiptsFor(receiptId))
                    .as("SUBSCRIBE to %s must receive exactly one RECEIPT", destination)
                    .hasSize(1);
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
         * Sends a JSON-serialized {@code SEND} frame to {@code destination}.
         *
         * @param destination target STOMP destination
         * @param body        JSON-serializable payload
         */
        void sendJson(String destination, Object body) {
            sendRawJson(destination, SHARED_MAPPER.writeValueAsString(body));
        }

        /**
         * Sends a raw JSON string {@code SEND} frame to {@code destination}.
         *
         * @param destination target STOMP destination
         * @param rawJson     raw UTF-8 JSON payload
         */
        void sendRawJson(String destination, String rawJson) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
            accessor.setDestination(destination);
            accessor.setContentType(MimeTypeUtils.APPLICATION_JSON);
            byte[] payload = rawJson.getBytes(StandardCharsets.UTF_8);
            sendFrame(accessor, payload);
        }

        /**
         * Waits until the server sends a STOMP {@code ERROR} frame and closes the WebSocket session.
         *
         * @return the first received {@code ERROR} frame
         */
        StompFrame awaitClosedWithError() {
            Awaitility.await().atMost(timeout).until(() ->
                    isClosed() && !framesOf(StompCommand.ERROR).isEmpty());
            List<StompFrame> errors = framesOf(StompCommand.ERROR);
            assertThat(errors).isNotEmpty();
            assertThat(errors.getFirst().headers().getMessage()).isNotBlank();
            return errors.getFirst();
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

        boolean isClosed() {
            return closed.get();
        }

        List<Throwable> transportErrors() {
            return List.copyOf(transportErrors);
        }

        List<String> unexpectedErrors() {
            return List.copyOf(unexpectedErrors);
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
            if (token != null) {
                accessor.setNativeHeader("Authorization", "Bearer " + token);
            }
            sendFrame(accessor, EMPTY_PAYLOAD);
        }

        private void sendFrame(StompHeaderAccessor accessor, byte[] payload) {
            byte[] encoded = encoder.encode(accessor.getMessageHeaders(), payload);
            String frameText = new String(encoded, StandardCharsets.UTF_8);
            synchronized (sendLock) {
                try {
                    webSocket.sendText(frameText, true).get(timeout.toSeconds(), TimeUnit.SECONDS);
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
