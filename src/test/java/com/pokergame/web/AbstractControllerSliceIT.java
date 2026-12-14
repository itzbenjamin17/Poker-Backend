package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pokergame.testutil.MutableClock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * Shared web slice for {@link RoomController} and {@link GameController}: the real filters and a real runtime behind
 * MockMvc, with a clock the tests can move. Both controller ITs extend it, so they share one cached context.
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "poker.rate-limiting.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ControllerSliceClockConfig.class)
abstract class AbstractControllerSliceIT {
    static final String STALE_MEMBERSHIP = "Token membership is stale or invalid.";
    static final String HOST = "HostPlayer";
    static final String PLAYER = "Player1";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    RateLimitService rateLimitService;

    @Autowired
    JwtService jwtService;

    /** Drives lobby deadlines and rate-limit windows; the runtime, tokens and rate limits all read it. */
    @Autowired
    MutableClock clock;

    /** Gives every test full REST and join-password allowances at the real time. */
    @BeforeEach
    void resetClockAndRateLimits() {
        clock.setMillis(System.currentTimeMillis());
        rateLimitService.reset();
    }

    /** Returns a room name no other test uses. */
    static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Creates an open room of six through the API and returns the host's token. */
    TokenResponse createRoom(String roomName, String hostName) throws Exception {
        return createRoom(roomName, hostName, null);
    }

    /** Creates a room of six through the API, with a password or none, and returns the host's token. */
    TokenResponse createRoom(String roomName, String hostName, String password) throws Exception {
        String body = sendCreate(new CreateRoomRequest(roomName, hostName, 6, 10, 20, 1000, password))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readValue(body, TokenResponse.class);
    }

    /** Sends a create request and returns the response, whatever it is. */
    ResultActions sendCreate(CreateRoomRequest request) throws Exception {
        return mockMvc.perform(post("/api/room/create")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    /** Sends a join request and returns the response, whatever it is. */
    ResultActions sendJoin(String roomName, String playerName, String password) throws Exception {
        return mockMvc.perform(post("/api/room/join")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new JoinRoomRequest(roomName, playerName, password))));
    }

    /** Joins through the API and returns the player's token. */
    TokenResponse joinRoom(String roomName, String playerName) throws Exception {
        String body = sendJoin(roomName, playerName, null)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        TokenResponse joined = objectMapper.readValue(body, TokenResponse.class);
        assertThat(joined.playerName()).isEqualTo(playerName);
        return joined;
    }

    /** Sends a leave request with the caller's token and returns the response, whatever it is. */
    ResultActions sendLeave(String roomId, TokenResponse caller) throws Exception {
        return mockMvc.perform(post("/api/room/{roomId}/leave", roomId).header("Authorization", bearer(caller)));
    }

    /** Sends a start-game request with the caller's token and returns the response, whatever it is. */
    ResultActions sendStartGame(String roomId, TokenResponse caller) throws Exception {
        return mockMvc.perform(post("/api/room/{roomId}/start-game", roomId).header("Authorization", bearer(caller)));
    }

    /** Creates a room, joins {@link #PLAYER} and starts the game; returns the host's token. */
    TokenResponse startGame(String roomName) throws Exception {
        TokenResponse host = createRoom(roomName, HOST);
        joinRoom(roomName, PLAYER);
        sendStartGame(host.roomId(), host).andExpect(status().isNoContent());
        return host;
    }

    /** Checks that a response is a {@code ProblemDetail} with this status and detail. */
    static void expectProblem(ResultActions result, HttpStatus status, String detail) throws Exception {
        result.andExpect(status().is(status.value()))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status.value()))
                .andExpect(jsonPath("$.title").value(status.getReasonPhrase()))
                .andExpect(jsonPath("$.detail").value(detail));
    }

    /** Returns the header value that carries a token. */
    static String bearer(TokenResponse token) {
        return "Bearer " + token.token();
    }
}
