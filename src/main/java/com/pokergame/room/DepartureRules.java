package com.pokergame.room;

import com.pokergame.room.BettingRules.Moved;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.ServerRestarted;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Players who disconnect, reconnect, time out, forfeit or claim the win, and the room after a restart. */
final class DepartureRules {

    private DepartureRules() {
    }

    /** Lets the one connected player left in the game win it. */
    static Outcome claimWin(Room room, ClaimWin command, Instant now, Deck freshDeck, RoomTimings timings) {
        if (room.game().isEmpty() || room.isDue(ScheduledEventType.CLEANUP, now)) {
            return new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found");
        }
        if (EndingRules.hasGameExpired(room, now)) {
            return new Rejected(RejectionCode.GAME_EXPIRED, EndingRules.GAME_EXPIRED_REASON);
        }
        Game game = room.game().get();
        if (game.gameOver()) {
            return game.gameEnd().orElseThrow().abandoned()
                    ? new Rejected(RejectionCode.GAME_ABANDONED, "Game was abandoned due to inactivity.")
                    : new Applied(room, List.of());
        }
        String claimant = command.playerName();
        if (!room.claimWinEligible(claimant)) {
            return new Rejected(RejectionCode.CLAIM_WIN_NOT_AVAILABLE, "Cannot claim win right now.");
        }
        List<String> opponents = game.contenders().stream().filter(name -> !name.equals(claimant)).toList();
        return removePlayersFromGame(room, opponents, ForfeitReason.DISCONNECTED, now, freshDeck, timings);
    }

    /** Starts a player's disconnect grace when their last WebSocket closes. */
    static Outcome disconnect(Room room, PlayerDisconnected command, Instant now, Deck freshDeck,
            RoomTimings timings) {
        String name = command.playerName();
        if (room.phase() == LobbyPhase.FINISHED || !room.isConnected(name)) {
            return new Applied(room, List.of());
        }
        Room next = room.withMemberConnected(name, false)
                .withGraceStarted(name, now.plus(timings.disconnectGracePeriod()));
        if (next.game().flatMap(game -> game.player(name)).isPresent()) {
            Game game = next.game().orElseThrow();
            next = ReadyRules.completeCountdownIfEveryoneReady(
                    next.withGame(game.withPlayer(name, player -> player.withReady(false))), now, freshDeck, timings);
        }
        return new Applied(next, List.of());
    }

    /**
     * Marks a player connected and stops their grace; a paused game's last contender wins it by forfeit, and a
     * ready gate waiting for players may open. Nothing changes once the game is over.
     */
    static Outcome reconnect(Room room, PlayerReconnected command, Instant now, RoomTimings timings) {
        String name = command.playerName();
        if (room.phase() == LobbyPhase.FINISHED || room.member(name).isEmpty() || room.isConnected(name)) {
            return new Applied(room, List.of());
        }
        Room connected = room.withMemberConnected(name, true).withoutEvent(ScheduledEventKey.disconnectGrace(name));
        if (connected.game().isEmpty()) {
            return new Applied(connected, List.of());
        }
        Game game = connected.game().get();
        if (game.disconnectedPause().isPresent()) {
            DisconnectedPause pause = game.disconnectedPause().get();
            boolean lastContender = game.player(name).filter(game::isContender).isPresent();
            return new Applied(lastContender
                    ? EndingRules.endByForfeit(connected, name, pause.forfeitedPlayers(), pause.reason(), now, timings)
                    : connected, List.of());
        }
        boolean gateCanOpen = game.readyGate() == ReadyGateState.WAITING_FOR_PLAYERS
                && ReadyRules.countReadyEligiblePlayers(connected) >= 2;
        return new Applied(gateCanOpen ? ReadyRules.openReadyGate(connected, now, timings) : connected, List.of());
    }

    /**
     * Marks everyone disconnected with a fresh disconnect grace, keeping a later deadline they already had. A
     * deadline that passed while the server was down closes the lobby, abandons the game or ends the review first.
     */
    static Outcome onServerRestarted(Room room, ServerRestarted command, Instant now, RoomTimings timings) {
        if (room.lobbyExpired(now)) {
            return room.closeExpiredLobby();
        }
        if (room.phase() == LobbyPhase.FINISHED && room.isDue(ScheduledEventType.CLEANUP, now)) {
            return EndingRules.closeRoom(room, Optional.empty());
        }
        Room next = room.phase() == LobbyPhase.IN_GAME && EndingRules.hasGameExpired(room, now)
                ? EndingRules.abandonGame(room, now, timings)
                : room;
        Instant fresh = now.plus(timings.disconnectGracePeriod());
        for (Member member : next.members()) {
            Instant at = next.graceDeadline(member.name()).filter(fresh::isBefore).orElse(fresh);
            next = next.withMemberConnected(member.name(), false).withGraceStarted(member.name(), at);
        }
        if (next.phase() == LobbyPhase.IN_GAME) {
            next = next.withGame(next.game().orElseThrow().withEachPlayer(player -> player.withReady(false)));
        }
        return new Applied(next, List.of());
    }

    /**
     * Takes out the player whose turn ran out, or whose disconnect grace ran out. A turn running out after the
     * game's inactivity deadline abandons the game instead; a grace running out after the game ended changes
     * nothing.
     */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, Deck freshDeck, RoomTimings timings) {
        if (!room.isCurrent(fired)) {
            return new Applied(room, List.of());
        }
        Room stopped = room.withoutEvent(new ScheduledEventKey(fired.type(), fired.playerName()));
        if (fired.type() == ScheduledEventType.TURN_TIMEOUT) {
            if (EndingRules.hasGameExpired(stopped, now)) {
                return new Applied(EndingRules.abandonGame(stopped, now, timings), List.of());
            }
            String actor = stopped.game().orElseThrow().currentPlayer().orElseThrow().name();
            return removePlayersFromGame(stopped, List.of(actor), ForfeitReason.TURN_TIMEOUT, now, freshDeck, timings);
        }
        String name = fired.playerName().orElseThrow();
        return switch (stopped.phase()) {
            case LOBBY -> LobbyRules.leaveLobby(stopped, stopped.member(name).orElseThrow(), now, timings);
            case IN_GAME -> removePlayersFromGame(stopped, List.of(name), ForfeitReason.DISCONNECTED, now, freshDeck,
                    timings);
            case FINISHED -> new Applied(stopped, List.of());
        };
    }

    /**
     * Takes players out of a running game and the room, ending a game with nothing left to play first. If one
     * player who can still win is left, the others forfeit: that player wins, or the game waits if they are away.
     */
    static Outcome removePlayersFromGame(Room room, List<String> names, ForfeitReason reason, Instant now,
            Deck freshDeck, RoomTimings timings) {
        Game game = room.game().orElseThrow();
        if (game.paused()) {
            return removePlayersWhilePaused(room, game, names);
        }
        if (game.matchConcluded()) {
            return LobbyRules.removeMembers(EndingRules.endGame(room, now, timings), names);
        }
        List<String> leaving = game.players().stream().map(Player::name).filter(names::contains).toList();
        List<String> contenders = game.contenders();
        List<String> staying = contenders.stream().filter(name -> !names.contains(name)).toList();
        if (staying.size() == 1 && staying.size() < contenders.size()) {
            String survivor = staying.getFirst();
            Room ended = room.isConnected(survivor)
                    ? EndingRules.endByForfeit(room, survivor, leaving, Optional.of(reason), now, timings)
                    : pauseForDisconnectedSurvivor(room, game, leaving, reason);
            return LobbyRules.removeMembers(ended, names);
        }
        Room left = room;
        for (String name : leaving) {
            left = left.withGame(BettingRules.withoutPlayer(left.game().orElseThrow(), name));
        }
        Applied detached = LobbyRules.removeMembers(left, names);
        Room next = detached.next();
        Game afterLeaving = next.game().orElseThrow();
        if (afterLeaving.phase() != GamePhase.SHOWDOWN) {
            Moved moved = BettingRules.moveOnAfterRemoval(afterLeaving);
            next = BettingRules.applyHandProgressionEvent(next.withGame(moved.game()), moved.event(), now, timings);
        }
        return new Applied(ReadyRules.completeCountdownIfEveryoneReady(next, now, freshDeck, timings),
                detached.events());
    }

    // While the game waits for its disconnected contender, anyone who leaves only leaves; once nobody can win
    // any more, the room closes.
    private static Outcome removePlayersWhilePaused(Room room, Game game, List<String> names) {
        List<String> contenders = game.contenders();
        Game marked = game.withEachPlayer(player ->
                names.contains(player.name()) && contenders.contains(player.name()) ? player.markedOut() : player);
        Room next = room.withGame(marked);
        if (marked.countContenders() == 0) {
            return EndingRules.closeRoom(next, Optional.of(ClosedReason.HOST_LEFT));
        }
        return LobbyRules.removeMembers(next, names);
    }

    // Nothing may happen in the game until its last contender returns or their grace runs out, so its timers stop.
    private static Room pauseForDisconnectedSurvivor(Room room, Game game, List<String> forfeited,
            ForfeitReason reason) {
        Game paused = game.withEachPlayer(player -> forfeited.contains(player.name()) ? player.markedOut() : player)
                .withDisconnectedPause(Optional.of(new DisconnectedPause(Optional.of(reason), forfeited)));
        return ReadyRules.waitForPlayers(room.withGame(paused))
                .withGameTimersStopped();
    }
}
