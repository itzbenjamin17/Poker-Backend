package com.pokergame.controller;

import com.pokergame.dto.request.PlayerActionRequest;
import com.pokergame.dto.response.PrivatePlayerState;
import com.pokergame.dto.response.PublicGameStateResponse;
import com.pokergame.security.PlayerPrincipal;
import com.pokergame.service.GameLifecycleService;
import com.pokergame.service.GameStateService;
import com.pokergame.service.PlayerActionService;
import com.pokergame.service.RoomService;
import com.pokergame.util.LockLease;
import com.pokergame.util.RoomCoordinator;
import jakarta.validation.Valid;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST and STOMP controller for active poker game operations: gameplay actions,
 * public and private state snapshots, disconnect win claims, and post-game review.
 * Room departures live in {@link RoomController}.
 * Secured operations hold the room lock from membership validation through completion.
 */
@RestController
@RequestMapping("/api/game")
public class GameController {
    private static final Logger logger = LoggerFactory.getLogger(GameController.class);

    private final RoomService roomService;
    private final GameLifecycleService gameLifecycleService;
    private final GameStateService gameStateService;
    private final PlayerActionService playerActionService;
    private final RoomCoordinator roomCoordinator;

    /** Creates the controller with the shared room coordination boundary. */
    public GameController(
            RoomService roomService,
            PlayerActionService playerActionService,
            GameLifecycleService gameLifecycleService,
            GameStateService gameStateService,
            RoomCoordinator roomCoordinator) {
        this.roomService = roomService;
        this.playerActionService = playerActionService;
        this.gameLifecycleService = gameLifecycleService;
        this.gameStateService = gameStateService;
        this.roomCoordinator = roomCoordinator;
    }

    /**
     * Fetches current public game state for authenticated players who are still in
     * the game.
     * SECURED ENDPOINT - Requires JWT token.
     *
     * @param gameId          game identifier
     * @param playerPrincipal authenticated player principal
     * @return latest game-state snapshot
     */
    @GetMapping("/{gameId}/state")
    public ResponseEntity<PublicGameStateResponse> getGameState(
            @PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.debug("Player {} requested game state for {}", playerName, gameId);

        return withAuthorisedGame(gameId, playerPrincipal,
                () -> ResponseEntity.ok(gameStateService.getLivePublicGameState(gameId, playerName)));
    }

    /**
     * Fetches the private state for the authenticated player (hole cards).
     * SECURED ENDPOINT - Requires JWT token.
     *
     * @param gameId          game identifier
     * @param playerPrincipal authenticated player principal
     * @return private player-state snapshot
     */
    @GetMapping("/{gameId}/private-state")
    public ResponseEntity<PrivatePlayerState> getPrivateState(
            @PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.debug("Player {} requested private state for {}", playerName, gameId);

        return withAuthorisedGame(gameId, playerPrincipal,
                () -> ResponseEntity.ok(gameStateService.getLivePrivatePlayerState(gameId, playerName)));
    }

    /**
     * Processes a player action (fold, check, call, raise, all-in).
     * Now primarily handled via direct WebSocket communication.
     *
     * @param gameId          game identifier
     * @param actionRequest   action type and amount
     * @param playerPrincipal authenticated player principal
     */
    @MessageMapping("/{gameId}/action")
    public void performAction(
            @DestinationVariable String gameId,
            @Payload @Valid PlayerActionRequest actionRequest,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.info("Processing player action for game {} by {}: {}", gameId, playerName, actionRequest);

        withAuthorisedGame(gameId, playerPrincipal, () -> {
            playerActionService.processPlayerAction(gameId, actionRequest, playerName);
            logger.debug("Player action processed successfully for game {}", gameId);
        });
    }

    /**
     * Marks the authenticated player as READY during the post-round countdown.
     *
     * @param gameId          game identifier
     * @param playerPrincipal authenticated player principal
     */
    @MessageMapping("/{gameId}/ready")
    public void markReady(
            @DestinationVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.info("Processing READY confirmation for game {} by {}", gameId, playerName);

        withAuthorisedGame(gameId, playerPrincipal,
                () -> gameLifecycleService.markPlayerReadyForNextHand(gameId, playerName));
    }

    /**
     * Unmarks the authenticated player as READY during the post-round countdown.
     *
     * @param gameId          game identifier
     * @param playerPrincipal authenticated player principal
     */
    @MessageMapping("/{gameId}/unready")
    public void unmarkReady(
            @DestinationVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.info("Processing UNREADY for game {} by {}", gameId, playerName);

        withAuthorisedGame(gameId, playerPrincipal,
                () -> gameLifecycleService.unmarkPlayerReadyForNextHand(gameId, playerName));
    }

    /**
     * Fetches the frozen final game result for post-game review.
     * SECURED ENDPOINT - Requires JWT token.
     *
     * @param gameId          game identifier
     * @param playerPrincipal authenticated player principal
     * @return direct completed {@link PublicGameStateResponse}
     */
    @GetMapping("/{gameId}/review")
    public ResponseEntity<PublicGameStateResponse> getGameReview(
            @PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.debug("Player {} requested game review for {}", playerName, gameId);

        return withAuthorisedGame(gameId, playerPrincipal,
                () -> ResponseEntity.ok(gameLifecycleService.getGameReview(gameId, playerName)));
    }

    /**
     * Allows the remaining connected player to claim a win immediately when all
     * other non-out players are disconnected.
     * SECURED ENDPOINT - Requires JWT token.
     *
     * @param gameId          game identifier
     * @param playerPrincipal authenticated player principal
     * @return completed {@link PublicGameStateResponse}
     */
    @PostMapping("/{gameId}/claim-win")
    public ResponseEntity<PublicGameStateResponse> claimWin(
            @PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        String playerName = playerPrincipal.playerName();
        logger.info("Player {} attempting to claim win in game {}", playerName, gameId);

        return withAuthorisedGame(gameId, playerPrincipal, () -> {
            PublicGameStateResponse result = gameLifecycleService.claimWin(gameId, playerName);
            logger.info("Player {} successfully claimed win in game {}", playerName, gameId);
            return ResponseEntity.ok(result);
        });
    }

    private <T> T withAuthorisedGame(String gameId, PlayerPrincipal principal, Supplier<T> action) {
        principal.assertBoundTo(gameId, "Token is not valid for this game.");
        try (LockLease _ = roomCoordinator.acquire(gameId)) {
            roomService.validatePlayerMembership(gameId, principal.playerName(), principal.membershipId());
            return action.get();
        }
    }

    private void withAuthorisedGame(String gameId, PlayerPrincipal principal, Runnable action) {
        withAuthorisedGame(gameId, principal, () -> {
            action.run();
            return null;
        });
    }
}
