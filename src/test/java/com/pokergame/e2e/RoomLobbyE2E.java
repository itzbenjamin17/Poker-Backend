package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * End-to-end black-box HTTP and STOMP tests for room creation, joining, leaving, host closure,
 * and concurrent room-name uniqueness.
 */
@Tag("e2e")
@DisplayName("Room lobby E2E")
class RoomLobbyE2E extends AbstractE2ESupport {

    @Nested
    @DisplayName("room lifecycle")
    class RoomLifecycle {

        @Test
        @DisplayName("should create a room, join it, and push updated room details")
        void givenCreatedRoom_whenPlayerJoins_thenRoomInfoReflectsBothPlayers() {
            String roomName = uniqueRoomName("LifecycleRoom");
            PlayerClient host = createPlayer(roomName, "HostAlpha", 6);
            assertThat(host.claims().playerName()).isEqualTo("HostAlpha");
            assertThat(host.claims().roomId()).isNotBlank();
            assertThat(host.claims().membershipId()).isNotBlank();

            host.connect().subscribeRoom();
            assertThat(host.roomState().path("players")).hasSize(1);
            assertThat(host.roomState().path("canStartGame").asBoolean()).isFalse();

            PlayerClient guest = joinPlayer(roomName, "PlayerBeta");
            assertThat(guest.roomId()).isEqualTo(host.roomId());
            assertThat(guest.membershipId()).isNotEqualTo(host.membershipId());

            JsonNode roomInfo = host.awaitRoomState(room -> room.path("players").size() == 2);
            assertThat(roomInfo.path("roomName").asString()).isEqualTo(roomName);
            assertThat(roomInfo.path("players")).hasSize(2);
            assertThat(roomInfo.path("canStartGame").asBoolean()).isTrue();
        }

        @Test
        @DisplayName("should keep a room open when a non-host player leaves")
        void givenNonHostLeaves_whenLeaveRoom_thenRoomRemainsAvailable() {
            String roomName = uniqueRoomName("LeaveNonHostRoom");
            PlayerClient host = createPlayer(roomName, "HostGamma", 6);
            host.connect().subscribeRoom();

            PlayerClient guest = joinPlayer(roomName, "PlayerDelta");
            host.awaitRoomState(room -> room.path("players").size() == 2);

            int leaveStatus = client.leaveRoom(host.roomId(), guest.token());

            JsonNode roomInfo = host.awaitRoomState(room -> room.path("players").size() == 1);
            assertThat(leaveStatus).isEqualTo(204);
            assertThat(roomInfo.path("players")).hasSize(1);
            assertThat(roomInfo.path("players").get(0).path("name").asString()).isEqualTo("HostGamma");
            assertThat(roomInfo.path("players").get(0).path("isHost").asBoolean()).isTrue();
        }

        @Test
        @DisplayName("should close the room and push closedReason when the host leaves")
        void givenHostLeaves_whenLeaveRoom_thenRoomIsClosed() {
            PlayerClient host = createPlayer(uniqueRoomName("HostLeaveRoom"), "HostEpsilon", 6);
            String roomId = host.roomId();
            host.connect().subscribeRoom();

            int leaveStatus = client.leaveRoom(roomId, host.token());

            JsonNode closed = host.awaitRoomState(room -> !isAbsent(room.path("closedReason")));
            assertThat(leaveStatus).isEqualTo(204);
            assertThat(closed.path("closedReason").asString()).isEqualTo("HOST_LEFT");
            client.getRoomRaw(roomId, host.token()).assertProblem(HttpStatus.NOT_FOUND, "Room not found");
        }

        @Test
        @DisplayName("should enforce room passwords and reject wrong or missing passwords")
        void givenPasswordProtectedRoom_whenJoiningWithWrongOrCorrectPassword_thenRejectWrongAndAdmitCorrect() {
            String roomName = uniqueRoomName("PasswordRoom");
            PlayerClient host = createPlayer(roomName, "PassHost", 6, "secret12");
            host.connect().subscribeRoom();

            client.joinRoomRaw(roomName, "PassGuest", "wrong")
                    .assertProblem(HttpStatus.BAD_REQUEST, "Invalid password");
            client.joinRoomRaw(roomName, "PassGuest", null)
                    .assertProblem(HttpStatus.BAD_REQUEST, "Invalid password");

            PlayerClient guest = joinPlayer(roomName, "PassGuest", "secret12");
            assertThat(guest.roomId()).isEqualTo(host.roomId());
            JsonNode updated = host.awaitRoomState(room -> room.path("players").size() == 2);
            assertThat(updated.path("players"))
                    .extracting(player -> player.path("name").asString())
                    .containsExactlyInAnyOrder("PassHost", "PassGuest");
        }

        @Test
        @DisplayName("should reject duplicate player names differing only by case")
        void givenExistingPlayer_whenJoiningWithSameNameDifferentCase_thenReturnBadRequest() {
            String roomName = uniqueRoomName("CaseNameRoom");
            createPlayer(roomName, "HostAlpha", 6);

            client.joinRoomRaw(roomName, "hostalpha")
                    .assertProblem(HttpStatus.BAD_REQUEST, "Player name already taken");
        }

        @Test
        @DisplayName("should allow only the host to start the game and reject late joins or double starts")
        void givenLobbyWithTwoPlayers_whenNonHostStartsAndAfterHostStarts_thenEnforceHostAndStartedBounds() {
            String roomName = uniqueRoomName("StartBoundsRoom");
            PlayerClient host = createPlayer(roomName, "StartHost", 6);
            PlayerClient guest = joinPlayer(roomName, "StartGuest");

            client.startGameRaw(host.roomId(), guest.token())
                    .assertProblem(
                            HttpStatus.FORBIDDEN,
                            "Only the room host can start the game. Please ask the host to start.");
            assertThat(client.getRoom(host.roomId(), host.token()).path("gameStarted").asBoolean()).isFalse();

            client.startGame(host.roomId(), host.token());
            assertThat(client.getRoom(host.roomId(), host.token()).path("gameStarted").asBoolean()).isTrue();

            client.joinRoomRaw(roomName, "LateJoiner")
                    .assertProblem(HttpStatus.BAD_REQUEST, "Cannot join room. The game has already started.");
            client.startGameRaw(host.roomId(), host.token())
                    .assertProblem(HttpStatus.BAD_REQUEST, "Game has already started for this room.");
        }
    }

    @Test
    @DisplayName("should reject HTML tags and keep trimmed or colon player names consistent with JWT claims")
    void givenHtmlOrSpecialNames_whenCreatingOrJoining_thenEnforceSanitizationAndPreserveIdentity() {
        String htmlDetail = "Input contains illegal HTML tags.";

        client.createRoomRaw("<script>alert('xss')</script>Room", "Player1", 6)
                .assertProblem(HttpStatus.BAD_REQUEST, htmlDetail);
        client.createRoomRaw(uniqueRoomName("ValidHtmlTest"), "<b>Player</b>", 6)
                .assertProblem(HttpStatus.BAD_REQUEST, htmlDetail);

        String roomName = uniqueRoomName("SanitizeJoinRoom");
        PlayerClient host = createPlayer(roomName, "SanitizeHost", 6);
        client.joinRoomRaw(roomName, "<i>Attacker</i>")
                .assertProblem(HttpStatus.BAD_REQUEST, htmlDetail);
        assertThat(client.getRoom(host.roomId(), host.token()).path("players")).hasSize(1);

        JsonNode colonCreated = client.createRoom(uniqueRoomName("ColonRoom"), "Alice:anything", 6);
        assertThat(colonCreated.path("playerName").asString()).isEqualTo("Alice:anything");
        assertThat(PokerTestClient.decodeToken(colonCreated.path("token").asString()).playerName())
                .isEqualTo("Alice:anything");

        JsonNode trimmedCreated = client.createRoomRaw(uniqueRoomName("SpaceRoom"), "  Bob  ", 6).json();
        assertThat(trimmedCreated.path("playerName").asString()).isEqualTo("Bob");
        assertThat(PokerTestClient.decodeToken(trimmedCreated.path("token").asString()).playerName())
                .isEqualTo("Bob");
    }

    @Test
    @DisplayName("should enforce maxPlayers cap when players join concurrently")
    void givenConcurrentJoins_whenRoomCapacityIsTwo_thenOnlyOneJoinSucceeds() throws Exception {
        String roomName = uniqueRoomName("ConcurrentJoin");
        PlayerClient host = createPlayer(roomName, "CapHost", 2);
        int attempts = 5;
        CyclicBarrier barrier = new CyclicBarrier(attempts);
        List<Future<String>> outcomes = new ArrayList<>();

        ExecutorService executor = Executors.newFixedThreadPool(attempts);
        try {
            for (int index = 0; index < attempts; index++) {
                String playerName = "Joiner" + index;
                outcomes.add(executor.submit(() -> {
                    barrier.await(DEFAULT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                    PokerTestClient.HttpResult result = client.joinRoomRaw(roomName, playerName);
                    if (result.statusCode() == HttpStatus.OK.value()) {
                        return playerName;
                    }
                    result.assertProblem(HttpStatus.BAD_REQUEST, "Room is full");
                    return null;
                }));
            }

            List<String> admitted = new ArrayList<>();
            for (Future<String> outcome : outcomes) {
                String player = outcome.get(DEFAULT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                if (player != null) {
                    admitted.add(player);
                }
            }
            assertThat(admitted).hasSize(1);
            JsonNode room = client.getRoom(host.roomId(), host.token());
            assertThat(room.path("players")).hasSize(2);
            assertThat(room.path("players"))
                    .extracting(player -> player.path("name").asString())
                    .containsExactlyInAnyOrder("CapHost", admitted.getFirst());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("should allow only one successful create when the same room name is submitted concurrently")
    void givenConcurrentDuplicateCreates_whenCreateRoom_thenOnlyOneRequestSucceeds() throws Exception {
        int attempts = 8;
        String roomName = uniqueRoomName("ConcurrentCreate");
        CyclicBarrier barrier = new CyclicBarrier(attempts);
        List<Future<Boolean>> outcomes = new ArrayList<>();

        ExecutorService executor = Executors.newFixedThreadPool(attempts);
        try {
            for (int index = 0; index < attempts; index++) {
                String host = "Host" + index;
                outcomes.add(executor.submit(() -> {
                    barrier.await(DEFAULT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                    PokerTestClient.HttpResult result = client.createRoomRaw(roomName, host, 6);
                    if (result.statusCode() == HttpStatus.OK.value()) {
                        JsonNode body = result.json();
                        assertThat(body.path("roomId").asString()).isNotBlank();
                        assertThat(body.path("token").asString()).isNotBlank();
                        return true;
                    }
                    result.assertProblem(
                            HttpStatus.BAD_REQUEST,
                            "Room name '" + roomName + "' is already taken. Please choose a different name.");
                    return false;
                }));
            }

            int successes = 0;
            for (Future<Boolean> outcome : outcomes) {
                if (outcome.get(DEFAULT_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertThat(successes).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }
}
