package com.pokergame.web.socket;

import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerUnready;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.web.PlayerFeedbackResponse;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.RefusalResponses;
import com.pokergame.web.RejectedAction;
import com.pokergame.web.UnauthorisedActionException;
import jakarta.validation.Valid;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;

/**
 * The STOMP game commands: an action, ready and unready. Each becomes one {@link RoomService#submit} call; a refusal
 * becomes feedback on the player's {@code /user/queue/private}, and the session stays open.
 */
@Controller
public class GameMessageController {
    private static final Logger logger = LoggerFactory.getLogger(GameMessageController.class);
    /** The private destination, under the {@code /user} prefix, that feedback goes to. */
    static final String PRIVATE_QUEUE = "/queue/private";
    private static final String WRONG_GAME = "Token is not valid for this game.";

    private final RoomService roomService;
    private final SimpMessagingTemplate messagingTemplate;

    public GameMessageController(RoomService roomService, SimpMessagingTemplate messagingTemplate) {
        this.roomService = roomService;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Plays a poker action for the caller.
     *
     * @throws UnauthorisedActionException if the destination names another game
     */
    @MessageMapping("/{gameId}/action")
    public void performAction(@DestinationVariable String gameId, @Payload @Valid PlayerActionRequest actionRequest,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        logger.info("Player action: {} {}", actionRequest.action(), actionRequest.amount());
        int amount = actionRequest.amount();
        Result<Optional<PublicGameStateResponse>> result = roomService.submit(gameId, playerPrincipal.toCaller(),
                new PlayerActed(playerPrincipal.playerName(), actionRequest.action(), amount));
        if (result instanceof Result.Refused<Optional<PublicGameStateResponse>> refused) {
            sendFeedback(playerPrincipal,
                    RefusalResponses.toActionFeedback(refused.code(), refused.reason(), actionRequest.action()));
        }
    }

    /**
     * Marks the caller ready for the next hand.
     *
     * @throws UnauthorisedActionException if the destination names another game
     */
    @MessageMapping("/{gameId}/ready")
    public void markReady(@DestinationVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        Result<Optional<PublicGameStateResponse>> result = roomService.submit(gameId, playerPrincipal.toCaller(),
                new PlayerReady(playerPrincipal.playerName()));
        if (result instanceof Result.Refused<Optional<PublicGameStateResponse>> refused) {
            sendFeedback(playerPrincipal,
                    RefusalResponses.toReadinessFeedback(refused.code(), refused.reason(), RejectedAction.READY));
        }
    }

    /**
     * Takes back the caller's ready mark.
     *
     * @throws UnauthorisedActionException if the destination names another game
     */
    @MessageMapping("/{gameId}/unready")
    public void unmarkReady(@DestinationVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        Result<Optional<PublicGameStateResponse>> result = roomService.submit(gameId, playerPrincipal.toCaller(),
                new PlayerUnready(playerPrincipal.playerName()));
        if (result instanceof Result.Refused<Optional<PublicGameStateResponse>> refused) {
            sendFeedback(playerPrincipal,
                    RefusalResponses.toReadinessFeedback(refused.code(), refused.reason(), RejectedAction.UNREADY));
        }
    }

    private void sendFeedback(PlayerPrincipal playerPrincipal, PlayerFeedbackResponse feedback) {
        logger.info("Command refused: {}", feedback.code());
        messagingTemplate.convertAndSendToUser(playerPrincipal.getName(), PRIVATE_QUEUE, feedback);
    }
}
