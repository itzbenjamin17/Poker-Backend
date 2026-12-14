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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Black-box HTTP client and STOMP coordinator for end-to-end tests.
 */
final class PokerTestClient implements AutoCloseable {

    static final String PRIVATE_QUEUE = "/user/queue/private";

    private static final int MAX_ROOM_NAME_LENGTH = 50;
    private static final int ROOM_SUFFIX_LENGTH = 12;
    private static final ObjectMapper SHARED_MAPPER = new ObjectMapper();

    private final int port;
    private final Duration timeout;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final StompTestClient stompClient;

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
        this.stompClient = new StompTestClient(httpClient, port, timeout);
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
     */
    void leaveRoom(String roomId, String token) {
        HttpResult result = leaveRoomRaw(roomId, token);
        assertThat(result.statusCode()).isEqualTo(204);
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
            String[] parts = statusLine.split(" ");
            assertThat(parts.length).as("Malformed HTTP status line: '%s'", statusLine).isGreaterThanOrEqualTo(2);
            return Integer.parseInt(parts[1]);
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
    StompTestClient.StompConnection connect(String token) {
        return connect(token, null);
    }

    /**
     * Opens a raw WebSocket STOMP connection, delivers inbound frames to {@code frameListener},
     * sends {@code CONNECT}, and awaits {@code CONNECTED}.
     */
    StompTestClient.StompConnection connect(String token, Consumer<StompTestClient.StompFrame> frameListener) {
        return stompClient.connect(token, frameListener);
    }

    /**
     * Opens a raw WebSocket STOMP connection expecting teardown/auth errors without waiting for {@code CONNECTED}.
     */
    StompTestClient.StompConnection connectRaw(String token) {
        return stompClient.connectRaw(token);
    }

    /** Returns all unexpected STOMP {@code ERROR} frames and transport errors recorded across open connections. */
    List<String> unexpectedErrors() {
        return stompClient.unexpectedErrors();
    }

    /** Records an unexpected client-side STOMP payload or protocol error. */
    void recordUnexpectedError(String message) {
        stompClient.recordUnexpectedError(message);
    }

    /** Closes all open STOMP connections and shuts down the underlying HTTP client. */
    @Override
    public void close() {
        stompClient.close();
        httpClient.shutdownNow();
        try {
            httpClient.awaitTermination(Duration.ofSeconds(5));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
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
}
