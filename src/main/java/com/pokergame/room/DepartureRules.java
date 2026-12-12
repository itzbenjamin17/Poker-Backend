package com.pokergame.room;

import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.ServerRestarted;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Players who disconnect, reconnect, time out, forfeit or claim the win, and the room after a restart. */
final class DepartureRules {

    private DepartureRules() {
    }

    /** Lets the one connected player left in the game win it. */
    static Outcome claimWin(Room room, ClaimWin command, Instant now, Deck freshDeck, RoomTimings timings) {
        if (room.game().isEmpty() || room.isReviewOver(now)) {
            return new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found");
        }
        if (room.hasGameExpired(now)) {
            return new Rejected(RejectionCode.GAME_EXPIRED, Room.GAME_EXPIRED_REASON);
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
        List<String> opponents = game.getContenders().stream().filter(name -> !name.equals(claimant)).toList();
        return GameFlow.removePlayers(room, opponents, ForfeitReason.DISCONNECTED, now, freshDeck, timings);
    }

    /** Starts a player's disconnect grace when their last WebSocket closes. */
    static Outcome disconnect(Room room, PlayerDisconnected command, Instant now, Deck freshDeck,
            RoomTimings timings) {
        String name = command.playerName();
        if (room.phase() == LobbyPhase.FINISHED || !room.isConnected(name)) {
            return new Applied(room, List.of());
        }
        Room disconnected = room.markDisconnected(name, now, timings);
        if (!disconnected.isSeatedInGame(name)) {
            return new Applied(disconnected, List.of());
        }
        return new Applied(GameFlow.completeCountdownIfEveryoneReady(disconnected, now, freshDeck, timings),
                List.of());
    }

    /**
     * Marks a player connected and stops their grace; a paused game's last contender wins it by forfeit, and a
     * ready gate waiting for players may open. Nothing changes once the game is over.
     */
    static Outcome reconnect(Room room, PlayerReconnected command, Instant now, RoomTimings timings) {
        String name = command.playerName();
        if (room.phase() == LobbyPhase.FINISHED || room.findMember(name).isEmpty() || room.isConnected(name)) {
            return new Applied(room, List.of());
        }
        Room connected = room.markConnected(name);
        if (connected.game().isEmpty()) {
            return new Applied(connected, List.of());
        }
        return new Applied(GameFlow.resumeAfterReconnect(connected, name, now, timings), List.of());
    }

    /**
     * Marks everyone disconnected with a fresh disconnect grace, keeping a later deadline they already had. A
     * deadline that passed while the server was down closes the lobby, abandons the game or ends the review first.
     */
    static Outcome onServerRestarted(Room room, ServerRestarted command, Instant now, RoomTimings timings) {
        if (room.lobbyExpired(now)) {
            return room.closeExpiredLobby();
        }
        if (room.phase() == LobbyPhase.FINISHED && room.isReviewOver(now)) {
            return room.closeRoom(Optional.empty());
        }
        Room next = room;
        if (room.phase() == LobbyPhase.IN_GAME && room.hasGameExpired(now)) {
            next = GameFlow.abandonGame(room, now, timings);
        }
        return new Applied(next.markEveryoneDisconnected(now, timings), List.of());
    }

    /**
     * Takes out the player whose turn ran out. A turn running out after the game's inactivity deadline abandons
     * the game instead.
     */
    static Outcome onTurnTimeout(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        if (room.hasGameExpired(now)) {
            return new Applied(GameFlow.abandonGame(room, now, timings), List.of());
        }
        String actor = room.game().orElseThrow().currentPlayer().orElseThrow().name();
        return GameFlow.removePlayers(room, List.of(actor), ForfeitReason.TURN_TIMEOUT, now, freshDeck, timings);
    }

    /** Takes a player out of the game when their disconnect grace has run out; once it ended, nothing changes. */
    static Outcome onGraceExpired(Room room, String playerName, Instant now, Deck freshDeck, RoomTimings timings) {
        if (room.phase() != LobbyPhase.IN_GAME) {
            return new Applied(room, List.of());
        }
        return GameFlow.removePlayers(room, List.of(playerName), ForfeitReason.DISCONNECTED, now, freshDeck, timings);
    }
}
