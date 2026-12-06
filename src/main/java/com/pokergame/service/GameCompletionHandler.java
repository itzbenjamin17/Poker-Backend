package com.pokergame.service;

import com.pokergame.config.GameTimingProperties;
import com.pokergame.dto.response.PublicGameStateResponse;
import com.pokergame.enums.ForfeitReason;
import com.pokergame.exception.BadRequestException;
import com.pokergame.exception.ConflictException;
import com.pokergame.exception.ResourceNotFoundException;
import com.pokergame.exception.UnauthorisedActionException;
import com.pokergame.model.Game;
import com.pokergame.model.Player;
import com.pokergame.model.Room;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles settling completed games, abandoning inactive games, retrieving post-game review
 * results, and deleting finished games and rooms.
 */
@Component
class GameCompletionHandler {
    private static final Logger logger = LoggerFactory.getLogger(GameCompletionHandler.class);
    private final ActiveGameRegistry activeGames;
    private final RoomService roomService;
    private final GameStateService gameStateService;
    private final GameTimerRegistry timerRegistry;
    private final GameTaskScheduler taskScheduler;
    private final Clock clock;
    private final GameTimingProperties timings;

    GameCompletionHandler(
            ActiveGameRegistry activeGames,
            RoomService roomService,
            GameStateService gameStateService,
            GameTimerRegistry timerRegistry,
            GameTaskScheduler taskScheduler,
            Clock clock,
            GameTimingProperties timings) {
        this.activeGames = activeGames;
        this.roomService = roomService;
        this.gameStateService = gameStateService;
        this.timerRegistry = timerRegistry;
        this.taskScheduler = taskScheduler;
        this.clock = clock;
        this.timings = timings;
    }

    /**
     * Settles a finished non-forfeit game and broadcasts the final winner result before scheduling
     * cleanup.
     *
     * @param gameId the unique ID of the game
     */
    void handleGameEnd(String gameId) {
        handleGameEndInternal(gameId, SettlementMode.STANDARD);
    }

    /**
     * Settles a forfeited game while keeping the full player roster intact in the final result.
     *
     * @param gameId           the unique ID of the game
     * @param forfeitWinner    the player declared winner, if determined before settlement
     * @param forfeitedPlayers names of players who forfeited, in seat order
     * @param reason           why they forfeited, or {@code null} when it is no longer known
     */
    void handleGameEndWithForfeits(
            String gameId, Player forfeitWinner, List<String> forfeitedPlayers, ForfeitReason reason) {
        handleGameEndInternal(gameId, new SettlementMode.Forfeit(forfeitWinner, forfeitedPlayers, reason));
    }

    /**
     * Abandons an active game due to inactivity only if {@code expectedDeadlineEpochMs} still
     * matches the room's current deadline and has expired.
     *
     * @param gameId                  the unique ID of the game
     * @param expectedDeadlineEpochMs the inactivity deadline captured when the timer was scheduled
     */
    void abandonGameIfInactive(String gameId, long expectedDeadlineEpochMs) {
        Room room = roomService.getRoom(gameId);
        if (room == null) {
            return;
        }
        // This method is called asynchronously by a background thread.
        // The inactivity deadline may have changed since the timer was scheduled (because a player acted).
        if (!room.hasInactivityDeadline(expectedDeadlineEpochMs)) {
            logger.debug("Skipping inactivity abandonment: deadline changed for game {}", gameId);
            return;
        }
        if (!room.isInactivityExpired(clock.millis())) {
            logger.debug("Skipping inactivity abandonment: deadline has not elapsed for game {}", gameId);
            return;
        }
        abandonGameDueToInactivity(gameId);
    }

    /**
     * Ends an active game due to inactivity, cancels active hand timers, broadcasts an
     * abandonment result, and schedules room cleanup.
     *
     * @param gameId the unique ID of the game
     */
    void abandonGameDueToInactivity(String gameId) {
        Game game = activeGames.get(gameId);
        if (game == null) {
            return;
        }
        Room room = roomService.getRoom(gameId);
        if (game.isGameOver() && game.getGameEndResult() != null) {
            return;
        }
        game.abandonDueToInactivity();
        timerRegistry.cancelAllForGame(gameId, true);
        PublicGameStateResponse event = gameStateService.advanceRevisionAndBuildAbandonment(game);
        game.setGameEndResult(event);

        if (room != null) {
            room.setFinished(true);
        }
        gameStateService.sendGameEnd(gameId, event);
        long displayDelayMs = timings.gameEndDisplayDelayMs();
        taskScheduler.scheduleGameCleanup(gameId, displayDelayMs);
        logger.info("Game {} abandoned due to inactivity; scheduled {}ms cleanup", gameId, displayDelayMs);
    }

    /**
     * Cancels all timers for {@code gameId}, removes the game from memory, and destroys its room.
     *
     * @param gameId the unique ID of the game and room to delete
     */
    void deleteGameAndRoom(String gameId) {
        timerRegistry.cancelAllForGame(gameId, false);
        activeGames.remove(gameId);
        roomService.destroyRoom(gameId);
        logger.info("Game {} and associated room deleted", gameId);
    }

    /**
     * Returns the saved final game summary for {@code playerName} after verifying that the game
     * is finished and the player participated in it.
     *
     * @param gameId     the unique ID of the game
     * @param playerName the requesting player's name
     * @return the final {@link PublicGameStateResponse}
     * @throws ResourceNotFoundException   if the game does not exist or has expired
     * @throws ConflictException           if the game has not finished yet
     * @throws UnauthorisedActionException if {@code playerName} was not in the finished game
     * @throws IllegalStateException       if the finished game has no stored game end result
     */
    PublicGameStateResponse getGameReview(String gameId, String playerName) {
        Game game = activeGames.get(gameId);
        if (game == null || isGameExpired(game)) {
            throw new ResourceNotFoundException("Game not found");
        }
        if (!game.isGameOver()) {
            throw new ConflictException("Game has not finished");
        }

        PublicGameStateResponse result = game.getGameEndResult();
        if (result == null) {
            throw new IllegalStateException("Finished game " + gameId + " has no stored game end result");
        }
        if (!wasPlayerInGame(game, result, playerName)) {
            throw new UnauthorisedActionException("You are not part of this game's game result.");
        }
        return result;
    }

    /**
     * Returns whether {@code game} is missing or has passed its cleanup deadline.
     *
     * @param game the game instance to check, or {@code null}
     * @return {@code true} if {@code game} is {@code null} or its cleanup timer has expired
     */
    boolean isGameExpired(Game game) {
        return game == null || game.isCleanupExpired(clock.millis());
    }

    /**
     * Rejects late player activity when the room's game inactivity deadline has already expired
     * without mutating room or game state.
     *
     * @param gameId the unique ID of the game; does nothing if its room no longer exists
     * @throws BadRequestException if the room's inactivity deadline has elapsed
     */
    void rejectExpiredActivity(String gameId) {
        Room room = roomService.getRoom(gameId);
        if (room != null && room.isInactivityExpired(clock.millis())) {
            logger.warn("Rejecting activity for expired game {} (now={})", gameId, clock.millis());
            throw new BadRequestException(
                    "Game has expired due to inactivity.",
                    "GAME_EXPIRED",
                    "Game has expired due to inactivity");
        }
    }

    /**
     * Clears and removes an abandoned game from memory once no non-eliminated players or room members remain.
     *
     * @param gameId the unique ID of the game
     * @param room   the backing room
     * @param game   the game instance
     */
    void cleanupAbandonedGameIfRoomEmpty(String gameId, Room room, Game game) {
        if (game.countContenders() != 0 || !room.getPlayers().isEmpty()) {
            return;
        }
        game.clearReadyCountdownAndScheduledTasks();
        timerRegistry.cancelAllForGame(gameId, false);
        activeGames.remove(gameId);
    }

    private void handleGameEndInternal(String gameId, SettlementMode mode) {
        Game game = activeGames.get(gameId);
        if (game == null) {
            return;
        }
        if (game.isPausedForDisconnectedSurvivor() && !mode.hasDeclaredWinner()) {
            return;
        }
        if (game.isGameOver() && (game.isFinalPotSettled() || game.isAbandoned())) {
            return;
        }

        Player winner = switch (mode) {
            case SettlementMode.Standard() -> game.settleGameEnd(null, Set.of());
            case SettlementMode.Forfeit(var forfeitWinner, var forfeitedPlayers, _) ->
                    game.settleGameEnd(forfeitWinner, Set.copyOf(forfeitedPlayers));
        };
        timerRegistry.cancelAllForGame(gameId, true);

        Room room = roomService.getRoom(gameId);
        if (room != null) {
            room.setFinished(true);
        }

        PublicGameStateResponse event = game.getGameEndResult();
        if (event == null) {
            event = switch (mode) {
                case SettlementMode.Standard() ->
                        gameStateService.advanceRevisionAndBuildGameEnd(game, winner, false);
                case SettlementMode.Forfeit(_, var forfeitedPlayers, var reason) when reason != null ->
                        gameStateService.advanceRevisionAndBuildForfeitEnd(game, winner, reason, forfeitedPlayers);
                case SettlementMode.Forfeit(_, _, _) ->
                        gameStateService.advanceRevisionAndBuildGameEnd(game, winner, true);
            };
            game.setGameEndResult(event);
        }
        gameStateService.sendGameEnd(gameId, event);
        taskScheduler.scheduleGameCleanup(gameId, timings.gameEndDisplayDelayMs());
    }

    private static boolean wasPlayerInGame(Game game, PublicGameStateResponse result, String playerName) {
        boolean inFinalState = result.players() != null
                && result.players().stream().anyMatch(p -> p.name().equals(playerName));
        boolean inGameRoster = game.getPlayers().stream().anyMatch(p -> p.getName().equals(playerName));
        return inFinalState || inGameRoster;
    }

    private sealed interface SettlementMode permits SettlementMode.Standard, SettlementMode.Forfeit {
        Standard STANDARD = new Standard();

        default boolean hasDeclaredWinner() {
            return this instanceof Forfeit(var winner, _, _) && winner != null;
        }

        record Standard() implements SettlementMode {
        }

        record Forfeit(Player winner, List<String> forfeitedPlayers, ForfeitReason reason) implements SettlementMode {
            public Forfeit {
                forfeitedPlayers = List.copyOf(forfeitedPlayers);
            }
        }
    }
}
