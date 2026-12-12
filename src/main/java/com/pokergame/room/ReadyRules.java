package com.pokergame.room;

import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerUnready;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The ready gate between hands: ready and unready. */
final class ReadyRules {

    private ReadyRules() {
    }

    /** Marks a player ready; the next hand starts once everyone who can play is ready. */
    static Outcome markReady(Room room, PlayerReady command, Instant now, Deck freshDeck, RoomTimings timings) {
        Optional<Rejected> refused = validateReady(room, command.playerName(), now);
        if (refused.isPresent()) {
            return refused.get();
        }
        Room ready = room.markReady(command.playerName(), now, timings);
        return new Applied(GameFlow.completeCountdownIfEveryoneReady(ready, now, freshDeck, timings), List.of());
    }

    /** Takes back a player's ready mark. */
    static Outcome markUnready(Room room, PlayerUnready command, Instant now, RoomTimings timings) {
        Optional<Rejected> refused = validateUnready(room, command.playerName(), now);
        if (refused.isPresent()) {
            return refused.get();
        }
        return new Applied(room.markUnready(command.playerName(), now, timings), List.of());
    }

    private static Optional<Rejected> validateReady(Room room, String playerName, Instant now) {
        Optional<Rejected> refused = validateCountdown(room, playerName, now);
        if (refused.isPresent()) {
            return refused;
        }
        Player player = room.game().orElseThrow().player(playerName).orElseThrow();
        if (room.isReadyEligible(player)) {
            return Optional.empty();
        }
        if (!room.isConnected(playerName)) {
            return Optional.of(new Rejected(RejectionCode.PLAYER_DISCONNECTED, "Reconnect before marking ready."));
        }
        return Optional.of(new Rejected(RejectionCode.NO_CHIPS, "You have no chips left, so you can't ready up."));
    }

    private static Optional<Rejected> validateUnready(Room room, String playerName, Instant now) {
        Optional<Rejected> refused = validateCountdown(room, playerName, now);
        if (refused.isPresent()) {
            return refused;
        }
        Player player = room.game().orElseThrow().player(playerName).orElseThrow();
        if (room.isReadyEligible(player)) {
            return Optional.empty();
        }
        return Optional.of(new Rejected(RejectionCode.ILLEGAL_ACTION, "You can't change your ready status right now."));
    }

    // Shared by ready and unready: the countdown must be running and the player still in the game.
    private static Optional<Rejected> validateCountdown(Room room, String playerName, Instant now) {
        if (room.game().isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found"));
        }
        if (room.hasGameExpired(now)) {
            return Optional.of(new Rejected(RejectionCode.GAME_EXPIRED, Room.GAME_EXPIRED_REASON));
        }
        Game game = room.game().get();
        if (!(game.stage() instanceof Stage.BetweenHands(_, ReadyGateState gate, _))
                || gate != ReadyGateState.COUNTING_DOWN) {
            return Optional.of(new Rejected(RejectionCode.READY_GATE_CLOSED, "The ready check has already closed."));
        }
        Optional<Player> player = game.player(playerName);
        if (player.isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.NOT_IN_GAME, "You are no longer part of this game."));
        }
        if (player.get().out()) {
            return Optional.of(new Rejected(RejectionCode.PLAYER_OUT, "You are out of this game."));
        }
        return Optional.empty();
    }
}
