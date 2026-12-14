package com.pokergame.web;

import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.views.PrivatePlayerState;
import com.pokergame.views.PublicGameStateResponse;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The game routes: the public and private state snapshots, the final review, and claiming a win. Each turns the
 * request into one {@link RoomService} call and its result into today's response. Actions, ready and unready arrive
 * over STOMP.
 */
@RestController
@RequestMapping("/api/game")
public class GameController {
    private static final Logger logger = LoggerFactory.getLogger(GameController.class);
    private static final String WRONG_GAME = "Token is not valid for this game.";

    private final RoomService roomService;

    public GameController(RoomService roomService) {
        this.roomService = roomService;
    }

    /** Returns the public state of the game being played. */
    @GetMapping("/{gameId}/state")
    public ResponseEntity<PublicGameStateResponse> getGameState(@PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        return switch (roomService.readPublicState(gameId, playerPrincipal.toCaller())) {
            case Result.Refused<PublicGameStateResponse> refused -> throw RefusalResponses.toException(refused);
            case Result.Ok<PublicGameStateResponse> ok -> ResponseEntity.ok(ok.value());
        };
    }

    /** Returns the caller's own hole cards in the game being played. */
    @GetMapping("/{gameId}/private-state")
    public ResponseEntity<PrivatePlayerState> getPrivateState(@PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        return switch (roomService.readPrivateState(gameId, playerPrincipal.toCaller())) {
            case Result.Refused<PrivatePlayerState> refused -> throw RefusalResponses.toException(refused);
            case Result.Ok<PrivatePlayerState> ok -> ResponseEntity.ok(ok.value());
        };
    }

    /** Returns the final state of a finished game, for its review. */
    @GetMapping("/{gameId}/review")
    public ResponseEntity<PublicGameStateResponse> getGameReview(@PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        return switch (roomService.readGameEndReview(gameId, playerPrincipal.toCaller())) {
            case Result.Refused<PublicGameStateResponse> refused -> throw RefusalResponses.toException(refused);
            case Result.Ok<PublicGameStateResponse> ok -> ResponseEntity.ok(ok.value());
        };
    }

    /**
     * Ends the game with the caller as winner when every other player still in it has gone, and returns its final
     * state.
     */
    @PostMapping("/{gameId}/claim-win")
    public ResponseEntity<PublicGameStateResponse> claimWin(@PathVariable String gameId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(gameId, WRONG_GAME);
        Result<Optional<PublicGameStateResponse>> result = roomService.submit(gameId, playerPrincipal.toCaller(),
                new ClaimWin(playerPrincipal.playerName()));
        return switch (result) {
            case Result.Refused<Optional<PublicGameStateResponse>> refused ->
                    throw RefusalResponses.toException(refused);
            case Result.Ok<Optional<PublicGameStateResponse>> ok -> {
                logger.info("Win claimed");
                // A claimed win finishes the game but keeps the room for its review, so the state is always there.
                yield ResponseEntity.ok(ok.value().orElseThrow());
            }
        };
    }
}
