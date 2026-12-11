package com.pokergame.room;

import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Game end, game and lobby inactivity, and closing the room. */
final class EndingRules {

    // The refusal table gives the action feedback this text without the full stop that REST and ready refusals have.
    static final String GAME_EXPIRED_ACTION_REASON = "Game has expired due to inactivity";
    static final String GAME_EXPIRED_REASON = "Game has expired due to inactivity.";
    private static final String ABANDONED_MESSAGE = "Game abandoned due to inactivity.";

    private EndingRules() {
    }

    /** Ends the game after the final showdown, abandons an idle game, or closes an idle lobby or a reviewed room. */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, RoomTimings timings) {
        if (!room.isCurrent(fired)) {
            return new Applied(room, List.of());
        }
        return switch (fired.type()) {
            case GAME_END -> new Applied(endGame(room, now, timings), List.of());
            case GAME_INACTIVITY -> new Applied(abandonGame(room, now, timings), List.of());
            case LOBBY_INACTIVITY -> room.closeExpiredLobby();
            case CLEANUP -> closeRoom(room, Optional.empty());
            default -> throw new IllegalArgumentException("Not an ending timer: " + fired.type());
        };
    }

    /** Closes the room; it keeps its members and host but wants no more timers. */
    static Applied closeRoom(Room room, Optional<ClosedReason> reason) {
        return new Applied(room.withScheduledEvents(Map.of()), List.of(new RoomClosed(reason)));
    }

    /** Ends a game whose last hand is paid out: the chip leader wins and takes what is left in the pot. */
    static Room endGame(Room room, Instant now, RoomTimings timings) {
        Game settled = getGame(room);
        String winnerName = findChipLeader(settled).name();
        Game paid = payWinner(settled, winnerName);
        Player winner = paid.player(winnerName).orElseThrow();
        return finish(room, paid, new GameEnd(Optional.of(winner.name()), winner.chips(), false, false,
                Optional.empty(), List.of(), buildWinMessage(winner), buildFinalStandings(paid),
                buildFinalRoster(paid)), now, timings);
    }

    /**
     * Ends the game for the one player left after the others forfeited: they are marked out, any hand still open
     * is played out, and the pot goes to the winner.
     */
    static Room endByForfeit(Room room, String winnerName, List<String> forfeited, Optional<ForfeitReason> reason,
            Instant now, RoomTimings timings) {
        Game marked = getGame(room).withEachPlayer(player ->
                forfeited.contains(player.name()) && !player.out() ? player.markedOut() : player);
        Game paid = payWinner(marked.handSettled() ? marked : BettingRules.conductShowdown(marked), winnerName);
        Player winner = paid.player(winnerName).orElseThrow();
        return finish(room, paid, new GameEnd(Optional.of(winnerName), winner.chips(), true, false,
                reason.map(r -> GameEndReason.valueOf(r.name())), forfeited, buildWinMessage(winner),
                buildFinalStandings(paid), buildFinalRoster(paid)), now, timings);
    }

    /** Ends the game with no winner because nobody played in time; the pot is not paid out. */
    static Room abandonGame(Room room, Instant now, RoomTimings timings) {
        Game game = getGame(room);
        return finish(room, game, new GameEnd(Optional.empty(), 0, false, true, Optional.of(GameEndReason.INACTIVITY),
                List.of(), ABANDONED_MESSAGE, buildFinalStandings(game), buildFinalRoster(game)), now, timings);
    }

    /** Tells whether the game's inactivity deadline has been reached. */
    static boolean hasGameExpired(Room room, Instant now) {
        return room.isDue(ScheduledEventType.GAME_INACTIVITY, now);
    }

    /** Gives the game a fresh inactivity deadline after a player did something. */
    static Room resetGameInactivity(Room room, Instant now, RoomTimings timings) {
        return room.withEventScheduled(ScheduledEventType.GAME_INACTIVITY, now.plus(timings.gameInactivityAllowance()));
    }

    /** Gives the lobby a fresh inactivity deadline after someone joined or left. */
    static Room resetLobbyInactivity(Room room, Instant now, RoomTimings timings) {
        return room.withEventScheduled(ScheduledEventType.LOBBY_INACTIVITY, now.plus(timings.lobbyInactivity()));
    }

    private static Game payWinner(Game game, String winner) {
        return game.withPlayer(winner, player -> player.withChips(player.chips() + game.pot())).withFinalPotSettled();
    }

    // The player still in the game with the most chips; a tie goes to the earliest seat.
    private static Player findChipLeader(Game game) {
        return game.players().stream()
                .filter(player -> !player.out())
                .max(Comparator.comparingInt(Player::chips)
                        .thenComparing(Comparator.comparingInt((Player p) -> game.players().indexOf(p)).reversed()))
                .orElseThrow(() -> new IllegalStateException("No player is left to win the game."));
    }

    private static String buildWinMessage(Player winner) {
        return winner.name() + " wins the game with " + winner.chips() + " chips!";
    }

    private static List<GameEnd.FinalStanding> buildFinalStandings(Game game) {
        return game.players().stream().map(player -> new GameEnd.FinalStanding(player.name(), player.chips())).toList();
    }

    private static List<String> buildFinalRoster(Game game) {
        return game.players().stream().map(Player::name).toList();
    }

    // Disconnect graces keep running, so a finished room has the same timers whether or not the server has
    // restarted (a restart starts one for every member); one that fires now changes nothing.
    private static Room finish(Room room, Game game, GameEnd end, Instant now, RoomTimings timings) {
        Game over = game.withReadyGate(ReadyGateState.CLOSED)
                .withoutTurn()
                .withDisconnectedPause(Optional.empty())
                .withGameEnd(end);
        return room.withPhase(LobbyPhase.FINISHED, Optional.of(over))
                .withGameTimersStopped()
                .withEventScheduled(ScheduledEventType.CLEANUP, now.plus(timings.gameEndDisplayDelay()));
    }

    private static Game getGame(Room room) {
        return room.game().orElseThrow();
    }
}
