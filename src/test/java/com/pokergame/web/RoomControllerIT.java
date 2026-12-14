package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pokergame.runtime.RoomService;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Tests the room routes through the real filters and a real runtime. */
@Tag("integration")
class RoomControllerIT extends AbstractControllerSliceIT {
    /** Past the default 30-minute lobby inactivity. */
    private static final long PAST_LOBBY_INACTIVITY_MS = Duration.ofMinutes(31).toMillis();
    /** 25 CJK characters are 75 UTF-8 bytes: within the 50-character limit but over BCrypt's 72-byte limit. */
    private static final String OVERSIZED_UNICODE_PASSWORD = "漢".repeat(25);

    @Autowired
    private RoomService roomService;

    /** The secured room routes, which bind the token to the room and check the membership. */
    private enum SecuredRoomEndpoint {
        LEAVE("POST /api/room/{roomId}/leave") {
            @Override
            MockHttpServletRequestBuilder request(String roomId) {
                return post("/api/room/{roomId}/leave", roomId);
            }
        },
        START_GAME("POST /api/room/{roomId}/start-game") {
            @Override
            MockHttpServletRequestBuilder request(String roomId) {
                return post("/api/room/{roomId}/start-game", roomId);
            }
        },
        ROOM_INFO("GET /api/room/{roomId}") {
            @Override
            MockHttpServletRequestBuilder request(String roomId) {
                return get("/api/room/{roomId}", roomId);
            }
        };

        private final String label;

        SecuredRoomEndpoint(String label) {
            this.label = label;
        }

        abstract MockHttpServletRequestBuilder request(String roomId);

        @Override
        public String toString() {
            return label;
        }
    }

    @Test
    @DisplayName("POST /api/room/create - Issues a token for the trimmed name and the host's membership")
    void createRoom_ValidRequest_ReturnsTokenForCanonicalNameAndMembership() throws Exception {
        String roomName = uniqueName("Create");

        TokenResponse created = createRoom("  " + roomName + " ", "  " + HOST + " ");

        assertThat(created.playerName()).isEqualTo(HOST);
        PlayerPrincipal principal = jwtService.parseValidPrincipal(created.token()).orElseThrow();
        assertThat(principal.playerName()).isEqualTo(HOST);
        assertThat(principal.roomId()).isEqualTo(created.roomId());
        assertThat(principal.membershipId()).isNotBlank();
        mockMvc.perform(get("/api/room/{roomId}", created.roomId()).header("Authorization", bearer(created)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomName").value(roomName))
                .andExpect(jsonPath("$.players[0].name").value(HOST))
                .andExpect(jsonPath("$.players[0].isHost").value(true));
    }

    @Test
    @DisplayName("POST /api/room/join - Issues a token for the trimmed name and a new membership")
    void joinRoom_ValidRequest_ReturnsTokenForCanonicalNameAndMembership() throws Exception {
        String roomName = uniqueName("Join");
        TokenResponse host = createRoom(roomName, HOST);

        String body = sendJoin(roomName.toUpperCase(), "  " + PLAYER + "  ", null)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        TokenResponse joined = objectMapper.readValue(body, TokenResponse.class);
        assertThat(joined.roomId()).isEqualTo(host.roomId());
        assertThat(joined.playerName()).isEqualTo(PLAYER);
        PlayerPrincipal principal = jwtService.parseValidPrincipal(joined.token()).orElseThrow();
        assertThat(principal.playerName()).isEqualTo(PLAYER);
        assertThat(principal.membershipId())
                .isNotEqualTo(jwtService.parseValidPrincipal(host.token()).orElseThrow().membershipId());
    }

    @Test
    @DisplayName("POST /api/room/join - Unknown room name returns 404")
    void joinRoom_UnknownRoomName_ReturnsNotFound() throws Exception {
        expectProblem(sendJoin(uniqueName("Missing"), PLAYER, null), HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    @DisplayName("POST /api/room/join - An expired lobby closes and the join gets 400")
    void joinRoom_ExpiredLobby_ClosesBeforeJoinAndReturnsBadRequest() throws Exception {
        String roomName = uniqueName("Expired");
        createRoom(roomName, HOST);
        clock.advanceByMillis(PAST_LOBBY_INACTIVITY_MS);

        expectProblem(sendJoin(roomName, PLAYER, null), HttpStatus.BAD_REQUEST,
                "Room has expired due to inactivity.");

        expectProblem(sendJoin(roomName, PLAYER, null), HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    void givenRoomWithPassword_whenJoiningWithTheRightPassword_thenJoined() throws Exception {
        String roomName = uniqueName("Locked");
        createRoom(roomName, HOST, " secret ");

        sendJoin(roomName, PLAYER, " secret ").andExpect(status().isOk());
    }

    @Test
    void givenRoomWithPassword_whenJoiningWithAWrongOrMissingPassword_thenInvalidPassword() throws Exception {
        String roomName = uniqueName("Locked");
        createRoom(roomName, HOST, "secret");

        expectProblem(sendJoin(roomName, PLAYER, "wrong"), HttpStatus.BAD_REQUEST, "Invalid password");
        expectProblem(sendJoin(roomName, PLAYER, null), HttpStatus.BAD_REQUEST, "Invalid password");
    }

    @Test
    void givenPasswordWithSurroundingSpaces_whenJoining_thenOnlyTheExactPasswordJoins() throws Exception {
        String roomName = uniqueName("Exact");
        createRoom(roomName, HOST, " Secret ");

        expectProblem(sendJoin(roomName, PLAYER, "Secret"), HttpStatus.BAD_REQUEST, "Invalid password");
        expectProblem(sendJoin(roomName, PLAYER, " secret "), HttpStatus.BAD_REQUEST, "Invalid password");
        expectProblem(sendJoin(roomName, PLAYER, "   "), HttpStatus.BAD_REQUEST, "Invalid password");
        sendJoin(roomName, PLAYER, " Secret ").andExpect(status().isOk());
    }

    @Test
    void givenNamesWithSurroundingSpaces_whenCreatingAndJoining_thenTheyAreTrimmed() throws Exception {
        String roomName = uniqueName("Trim");
        sendCreate(new CreateRoomRequest("  " + roomName + "  ", "  " + HOST + "  ", 6, 10, 20, 1000, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.playerName").value(HOST));

        sendJoin("  " + roomName + "  ", "  " + PLAYER + "  ", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.playerName").value(PLAYER));
    }

    @Test
    void givenBlankPasswordAtCreate_whenJoiningWithoutOne_thenJoined() throws Exception {
        String roomName = uniqueName("Open");
        createRoom(roomName, HOST, "   ");

        sendJoin(roomName, PLAYER, null).andExpect(status().isOk());
    }

    @Test
    @DisplayName("POST /api/room/join - Repeated wrong passwords lock the room for that IP until the budget refills")
    void joinRoom_RepeatedWrongPasswords_LockRoomForThatIp() throws Exception {
        String roomName = uniqueName("Guarded");
        String otherRoom = uniqueName("Other");
        createRoom(roomName, HOST, "secret");
        createRoom(otherRoom, HOST, "secret");
        for (int i = 0; i < RateLimitService.JOIN_PASSWORD_FAILURES; i++) {
            expectProblem(sendJoin(roomName, PLAYER, "wrong-" + i), HttpStatus.BAD_REQUEST, "Invalid password");
        }

        // Even the right password waits once the budget is spent; another room is not affected.
        sendJoin(roomName, PLAYER, "secret")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        sendJoin(otherRoom, PLAYER, "secret").andExpect(status().isOk());

        clock.advanceByMillis(RateLimitService.JOIN_PASSWORD_WINDOW.toMillis());
        sendJoin(roomName, PLAYER, "secret").andExpect(status().isOk());
    }

    @Test
    void givenFullRoom_whenJoiningMoreTimesThanTheWrongPasswordBudget_thenEveryAttemptIsRoomFull() throws Exception {
        String roomName = uniqueName("Full");
        sendCreate(new CreateRoomRequest(roomName, HOST, 2, 10, 20, 1000, "secret")).andExpect(status().isOk());
        sendJoin(roomName, PLAYER, "secret").andExpect(status().isOk());

        // Only a wrong password is charged, so a full room never turns into 429.
        for (int i = 0; i <= RateLimitService.JOIN_PASSWORD_FAILURES; i++) {
            expectProblem(sendJoin(roomName, "Late" + i, "secret"), HttpStatus.BAD_REQUEST, "Room is full");
        }
    }

    static Stream<Arguments> invalidCreateRequests() {
        return Stream.of(
                Arguments.of(new CreateRoomRequest("", HOST, 6, 10, 20, 1000, null), "Room name is required"),
                Arguments.of(new CreateRoomRequest("R".repeat(51), HOST, 6, 10, 20, 1000, null),
                        "Room name must be 50 characters or less"),
                Arguments.of(new CreateRoomRequest("<b>Room</b>", HOST, 6, 10, 20, 1000, null),
                        "Input contains illegal HTML tags."),
                Arguments.of(new CreateRoomRequest("Room", "", 6, 10, 20, 1000, null), "Player name is required"),
                Arguments.of(new CreateRoomRequest("Room", HOST, 1, 10, 20, 1000, null),
                        "Minimum 2 players required"),
                Arguments.of(new CreateRoomRequest("Room", HOST, 6, 10, 15, 1000, null),
                        "Big blind must be at least twice the small blind."),
                Arguments.of(new CreateRoomRequest("Room", HOST, 6, 50, 100, 50, null),
                        "Buy-in must be at least the big blind amount."),
                Arguments.of(new CreateRoomRequest("Room", HOST, 6, 10, 20, 1000, OVERSIZED_UNICODE_PASSWORD),
                        "Password must be at most 72 UTF-8 bytes."));
    }

    @ParameterizedTest
    @MethodSource("invalidCreateRequests")
    @DisplayName("POST /api/room/create - Invalid request returns 400 and creates nothing")
    void createRoom_InvalidRequest_ReturnsBadRequestBeforeServiceInvocation(CreateRoomRequest request,
            String detail) throws Exception {
        expectProblem(sendCreate(request), HttpStatus.BAD_REQUEST, detail);
    }

    @ParameterizedTest
    @EnumSource(InvalidJoin.class)
    @DisplayName("POST /api/room/join - Invalid request returns 400 before the room is looked up")
    void joinRoom_InvalidRequest_ReturnsBadRequestBeforeServiceInvocation(InvalidJoin invalid) throws Exception {
        String roomName = uniqueName("Valid");
        TokenResponse host = createRoom(roomName, HOST);

        expectProblem(invalid.send(this, roomName), HttpStatus.BAD_REQUEST, invalid.detail);

        mockMvc.perform(get("/api/room/{roomId}", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(jsonPath("$.players.length()").value(1));
    }

    @Test
    @DisplayName("POST /api/room/create - Malformed JSON returns 400")
    void createRoom_MalformedJson_ReturnsBadRequest() throws Exception {
        expectProblem(mockMvc.perform(post("/api/room/create")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{bad")), HttpStatus.BAD_REQUEST, "Malformed JSON request payload");
    }

    @Test
    void givenTakenRoomName_whenCreatingWithTheSameNameInAnotherCase_thenRoomNameTaken() throws Exception {
        String roomName = uniqueName("Taken");
        createRoom(roomName, HOST);

        expectProblem(sendCreate(new CreateRoomRequest(roomName.toLowerCase(), PLAYER, 6, 10, 20, 1000, null)),
                HttpStatus.BAD_REQUEST,
                "Room name '" + roomName.toLowerCase() + "' is already taken. Please choose a different name.");
    }

    @Test
    @DisplayName("POST /api/room/{roomId}/leave - A member leaves and gets 204")
    void leaveRoom_ValidMember_RemovesPlayerAndReturnsNoContent() throws Exception {
        String roomName = uniqueName("Leave");
        TokenResponse host = createRoom(roomName, HOST);
        TokenResponse player = joinRoom(roomName, PLAYER);

        sendLeave(host.roomId(), player).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/room/{roomId}", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(jsonPath("$.players.length()").value(1));
    }

    @Test
    @DisplayName("POST /api/room/{roomId}/leave - An expired lobby closes and the leave gets 404")
    void leaveRoom_ExpiredLobby_ClosesAndReturnsNotFound() throws Exception {
        String roomName = uniqueName("LeaveExpired");
        TokenResponse host = createRoom(roomName, HOST);
        clock.advanceByMillis(PAST_LOBBY_INACTIVITY_MS);

        expectProblem(sendLeave(host.roomId(), host), HttpStatus.NOT_FOUND, "Room not found");

        expectProblem(sendJoin(roomName, PLAYER, null), HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    @DisplayName("GET /api/room/{roomId} - A member reads the lobby")
    void getRoomInfo_Member_ReturnsRoomData() throws Exception {
        String roomName = uniqueName("Info");
        TokenResponse host = createRoom(roomName, HOST);
        joinRoom(roomName, PLAYER);

        mockMvc.perform(get("/api/room/{roomId}", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomId").value(host.roomId()))
                .andExpect(jsonPath("$.players.length()").value(2))
                .andExpect(jsonPath("$.canStartGame").value(true))
                .andExpect(jsonPath("$.gameStarted").value(false));
    }

    @Test
    @DisplayName("GET /api/room/{roomId} - A token for a room that does not exist gets 404")
    void getRoomInfo_UnknownRoom_ReturnsNotFound() throws Exception {
        String token = jwtService.generateToken(HOST, "no-such-room", "mem-1");

        expectProblem(mockMvc.perform(get("/api/room/{roomId}", "no-such-room")
                .header("Authorization", "Bearer " + token)), HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    @DisplayName("GET /api/room/{roomId} - An expired lobby closes and the read gets 404")
    void getRoomInfo_ExpiredLobby_ClosesAndReturnsNotFound() throws Exception {
        TokenResponse host = createRoom(uniqueName("InfoExpired"), HOST);
        clock.advanceByMillis(PAST_LOBBY_INACTIVITY_MS);

        expectProblem(mockMvc.perform(get("/api/room/{roomId}", host.roomId())
                .header("Authorization", bearer(host))), HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    @DisplayName("POST /api/room/{roomId}/start-game - The host starts the game and gets 204")
    void startGame_Host_ReturnsNoContent() throws Exception {
        String roomName = uniqueName("Start");
        TokenResponse host = createRoom(roomName, HOST);
        joinRoom(roomName, PLAYER);

        sendStartGame(host.roomId(), host).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/room/{roomId}", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(jsonPath("$.gameStarted").value(true));
        expectProblem(sendStartGame(host.roomId(), host), HttpStatus.BAD_REQUEST,
                "Game has already started for this room.");
        expectProblem(sendJoin(roomName, "Late", null), HttpStatus.BAD_REQUEST,
                "Cannot join room. The game has already started.");
    }

    @Test
    @DisplayName("POST /api/room/{roomId}/start-game - An expired lobby closes and the start gets 404")
    void startGame_ExpiredLobby_ClosesAndReturnsNotFound() throws Exception {
        String roomName = uniqueName("StartExpired");
        TokenResponse host = createRoom(roomName, HOST);
        joinRoom(roomName, PLAYER);
        clock.advanceByMillis(PAST_LOBBY_INACTIVITY_MS);

        expectProblem(sendStartGame(host.roomId(), host), HttpStatus.NOT_FOUND, "Room not found");
    }

    @Test
    @DisplayName("POST /api/room/{roomId}/start-game - A player who is not the host gets 403")
    void startGame_NonHost_ReturnsForbidden() throws Exception {
        String roomName = uniqueName("NonHost");
        TokenResponse host = createRoom(roomName, HOST);
        TokenResponse player = joinRoom(roomName, PLAYER);

        expectProblem(sendStartGame(host.roomId(), player), HttpStatus.FORBIDDEN,
                "Only the room host can start the game. Please ask the host to start.");
    }

    @Test
    void givenHostAlone_whenStartingTheGame_thenNotEnoughPlayers() throws Exception {
        TokenResponse host = createRoom(uniqueName("Alone"), HOST);

        expectProblem(sendStartGame(host.roomId(), host), HttpStatus.FORBIDDEN,
                "Need at least 2 players to start game. Please wait for more players to join.");
    }

    @ParameterizedTest
    @EnumSource(SecuredRoomEndpoint.class)
    @DisplayName("Secured room route - A token for another room gets 403 and changes nothing")
    void securedEndpoint_TokenForAnotherRoom_ReturnsForbiddenBeforeAnyServiceCall(SecuredRoomEndpoint endpoint)
            throws Exception {
        String roomName = uniqueName("Target");
        TokenResponse host = createRoom(roomName, HOST);
        joinRoom(roomName, PLAYER);
        TokenResponse outsider = createRoom(uniqueName("Elsewhere"), HOST);

        expectProblem(mockMvc.perform(endpoint.request(host.roomId()).header("Authorization", bearer(outsider))),
                HttpStatus.FORBIDDEN, "Token is not valid for this room.");

        mockMvc.perform(get("/api/room/{roomId}", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(jsonPath("$.players.length()").value(2))
                .andExpect(jsonPath("$.gameStarted").value(false));
    }

    @ParameterizedTest
    @EnumSource(SecuredRoomEndpoint.class)
    @DisplayName("Secured room route - A token from a membership that ended gets 401 and changes nothing")
    void securedEndpoint_StaleMembershipToken_ReturnsUnauthorizedAndStopsBeforeWork(SecuredRoomEndpoint endpoint)
            throws Exception {
        String roomName = uniqueName("Stale");
        TokenResponse host = createRoom(roomName, HOST);
        TokenResponse stale = joinRoom(roomName, PLAYER);
        sendLeave(host.roomId(), stale).andExpect(status().isNoContent());
        joinRoom(roomName, PLAYER);

        expectProblem(mockMvc.perform(endpoint.request(host.roomId()).header("Authorization", bearer(stale))),
                HttpStatus.UNAUTHORIZED, STALE_MEMBERSHIP);

        mockMvc.perform(get("/api/room/{roomId}", host.roomId()).header("Authorization", bearer(host)))
                .andExpect(jsonPath("$.players.length()").value(2))
                .andExpect(jsonPath("$.gameStarted").value(false));
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void givenShutdownBegun_whenCreatingJoiningOrLeaving_thenServiceUnavailable() throws Exception {
        String roomName = uniqueName("Closing");
        TokenResponse host = createRoom(roomName, HOST);

        roomService.stop();

        String shuttingDown = "The server is shutting down.";
        expectProblem(sendCreate(new CreateRoomRequest(uniqueName("Late"), HOST, 6, 10, 20, 1000, null)),
                HttpStatus.SERVICE_UNAVAILABLE, shuttingDown);
        expectProblem(sendJoin(roomName, PLAYER, null), HttpStatus.SERVICE_UNAVAILABLE, shuttingDown);
        expectProblem(sendLeave(host.roomId(), host), HttpStatus.SERVICE_UNAVAILABLE, shuttingDown);
    }

    /** A join request that fails Bean Validation, and the message it gets. */
    private enum InvalidJoin {
        HTML_ROOM_NAME("<i>Room</i>", RoomControllerIT.PLAYER, null, "Input contains illegal HTML tags."),
        BLANK_PLAYER_NAME(null, "", null, "Player name is required"),
        LONG_PASSWORD(null, RoomControllerIT.PLAYER, "p".repeat(51), "Password must be 50 characters or less"),
        OVERSIZED_PASSWORD(null, RoomControllerIT.PLAYER, RoomControllerIT.OVERSIZED_UNICODE_PASSWORD,
                "Password must be at most 72 UTF-8 bytes.");

        private final String roomName;
        private final String playerName;
        private final String password;
        private final String detail;

        InvalidJoin(String roomName, String playerName, String password, String detail) {
            this.roomName = roomName;
            this.playerName = playerName;
            this.password = password;
            this.detail = detail;
        }

        ResultActions send(RoomControllerIT test, String validRoomName)
                throws Exception {
            return test.sendJoin(roomName != null ? roomName : validRoomName, playerName, password);
        }
    }
}
