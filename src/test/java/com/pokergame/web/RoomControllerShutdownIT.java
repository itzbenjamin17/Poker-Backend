package com.pokergame.web;

import com.pokergame.runtime.RoomService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Verifies HTTP responses once {@link RoomService#stop()} has run, isolated from {@link AbstractControllerSliceIT}
 * subclasses so shutting down the runtime never dirties the shared MockMvc context.
 */
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RoomControllerShutdownIT extends AbstractControllerSliceIT {

    @Autowired
    private RoomService roomService;

    @Test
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
}
