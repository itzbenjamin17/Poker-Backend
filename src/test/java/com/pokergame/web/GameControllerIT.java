package com.pokergame.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Tests the game routes through the real filters and a real runtime. */
@Tag("integration")
class GameControllerIT extends AbstractControllerSliceIT {

    /** The secured game routes, which bind the token to the game and check the membership. */
    private enum GameEndpoint {
        STATE("GET /api/game/{gameId}/state") {
            @Override
            MockHttpServletRequestBuilder request(String gameId) {
                return get("/api/game/{gameId}/state", gameId);
            }
        },
        PRIVATE_STATE("GET /api/game/{gameId}/private-state") {
            @Override
            MockHttpServletRequestBuilder request(String gameId) {
                return get("/api/game/{gameId}/private-state", gameId);
            }
        },
        REVIEW("GET /api/game/{gameId}/review") {
            @Override
            MockHttpServletRequestBuilder request(String gameId) {
                return get("/api/game/{gameId}/review", gameId);
            }
        },
        CLAIM_WIN("POST /api/game/{gameId}/claim-win") {
            @Override
            MockHttpServletRequestBuilder request(String gameId) {
                return post("/api/game/{gameId}/claim-win", gameId);
            }
        };

        private final String label;

        GameEndpoint(String label) {
            this.label = label;
        }

        abstract MockHttpServletRequestBuilder request(String gameId);

        @Override
        public String toString() {
            return label;
        }
    }

    @Test
    @DisplayName("GET /api/game/{gameId}/state - A player in a live game gets the public snapshot")
    void givenPlayerInLiveGame_whenReadingGameState_thenReturnsPublicSnapshot() throws Exception {
        TokenResponse host = startGame(uniqueName("State"));

        mockMvc.perform(get("/api/game/{gameId}/state", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phase").value("PRE_FLOP"))
                .andExpect(jsonPath("$.handNumber").value(1))
                .andExpect(jsonPath("$.players.length()").value(2));
    }

    @Test
    @DisplayName("GET /api/game/{gameId}/private-state - A player in a live game gets their own hole cards")
    void givenPlayerInLiveGame_whenReadingPrivateState_thenReturnsPrivateSnapshot() throws Exception {
        TokenResponse host = startGame(uniqueName("Private"));

        mockMvc.perform(get("/api/game/{gameId}/private-state", host.roomId())
                        .header("Authorization", bearer(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handNumber").value(1))
                .andExpect(jsonPath("$.holeCards.length()").value(2));
    }

    @ParameterizedTest
    @EnumSource(GameEndpoint.class)
    @DisplayName("Game route - A lobby with no game gets 404 Game not found")
    void givenLobbyWithoutGame_whenCallingGameEndpoint_thenReturnsNotFound(GameEndpoint endpoint) throws Exception {
        String roomName = uniqueName("NoGame");
        TokenResponse host = createRoom(roomName, HOST);
        joinRoom(roomName, PLAYER);

        expectProblem(mockMvc.perform(endpoint.request(host.roomId()).header("Authorization", bearer(host))),
                HttpStatus.NOT_FOUND, "Game not found");
    }

    @Test
    @DisplayName("GET /api/game/{gameId}/review - A game still being played gets 409")
    void givenRunningGame_whenReadingGameReview_thenReturnsConflict() throws Exception {
        TokenResponse host = startGame(uniqueName("Running"));

        expectProblem(mockMvc.perform(get("/api/game/{gameId}/review", host.roomId())
                .header("Authorization", bearer(host))), HttpStatus.CONFLICT, "Game has not finished");
    }

    @Test
    @DisplayName("GET /api/game/{gameId}/review - A playerName query naming someone else is ignored")
    void givenSpoofedQueryPlayerName_whenReadingGameReview_thenUsesAuthenticatedPrincipal() throws Exception {
        String roomName = uniqueName("Review");
        TokenResponse host = createRoom(roomName, HOST);
        TokenResponse player = joinRoom(roomName, PLAYER);
        sendStartGame(host.roomId(), host).andExpect(status().isNoContent());
        sendLeave(host.roomId(), player).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/game/{gameId}/review", host.roomId())
                        .queryParam("playerName", PLAYER)
                        .header("Authorization", bearer(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gameEnd.winner").value(HOST));
    }

    @Test
    void givenCallerWithNoOpenWebSocket_whenClaimingTheWin_thenCannotClaimWinRightNow() throws Exception {
        TokenResponse host = startGame(uniqueName("Claim"));

        expectProblem(mockMvc.perform(post("/api/game/{gameId}/claim-win", host.roomId())
                .header("Authorization", bearer(host))), HttpStatus.FORBIDDEN, "Cannot claim win right now.");
    }

    @ParameterizedTest
    @EnumSource(GameEndpoint.class)
    @DisplayName("Game route - A token for another game gets 403")
    void givenTokenForAnotherGame_whenCallingGameEndpoint_thenReturnsForbidden(GameEndpoint endpoint)
            throws Exception {
        TokenResponse host = startGame(uniqueName("Target"));
        TokenResponse outsider = createRoom(uniqueName("Elsewhere"), HOST);

        expectProblem(mockMvc.perform(endpoint.request(host.roomId()).header("Authorization", bearer(outsider))),
                HttpStatus.FORBIDDEN, "Token is not valid for this game.");
    }

    @ParameterizedTest
    @EnumSource(GameEndpoint.class)
    @DisplayName("Game route - A token from a membership that ended gets 401 before any game read")
    void givenStaleMembershipToken_whenCallingGameEndpoint_thenReturnsUnauthorized(GameEndpoint endpoint)
            throws Exception {
        String roomName = uniqueName("Stale");
        TokenResponse host = createRoom(roomName, HOST);
        TokenResponse stale = joinRoom(roomName, PLAYER);
        sendLeave(host.roomId(), stale).andExpect(status().isNoContent());
        joinRoom(roomName, PLAYER);
        sendStartGame(host.roomId(), host).andExpect(status().isNoContent());

        expectProblem(mockMvc.perform(endpoint.request(host.roomId()).header("Authorization", bearer(stale))),
                HttpStatus.UNAUTHORIZED, STALE_MEMBERSHIP);
    }
}
