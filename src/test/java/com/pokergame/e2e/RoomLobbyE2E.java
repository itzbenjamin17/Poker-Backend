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
