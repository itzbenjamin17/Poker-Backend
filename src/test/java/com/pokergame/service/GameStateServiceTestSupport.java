package com.pokergame.service;

import com.pokergame.util.RoomCoordinator;
import java.time.Clock;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/** Builds real {@link GameStateService} instances for tests outside {@code com.pokergame.service}. */
public final class GameStateServiceTestSupport {

    private GameStateServiceTestSupport() {
    }

    /** Creates a {@link GameStateService} backed by an isolated in-memory game registry. */
    public static GameStateService create(
            RoomService roomService, SimpMessagingTemplate messagingTemplate, Clock clock) {
        return new GameStateService(
                roomService, new ActiveGameRegistry(new RoomCoordinator()), messagingTemplate, clock);
    }
}
