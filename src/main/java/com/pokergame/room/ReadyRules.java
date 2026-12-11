package com.pokergame.room;

import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerUnready;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The ready gate between hands: ready, unready, the countdown and the start of the next hand. */
final class ReadyRules {

    private ReadyRules() {
    }

    /** Marks a player ready; the next hand starts once everyone who can play is ready. */
    static Outcome markReady(Room room, PlayerReady command, Instant now, Deck freshDeck, RoomTimings timings) {
        Optional<Rejected> refused = validateReady(room, command.playerName(), now);
        if (refused.isPresent()) {
            return refused.get();
        }
        Room ready = withReadyMark(room, command.playerName(), true, now, timings);
        return new Applied(completeCountdownIfEveryoneReady(ready, now, freshDeck, timings), List.of());
    }

    /** Takes back a player's ready mark. */
    static Outcome markUnready(Room room, PlayerUnready command, Instant now, RoomTimings timings) {
        Optional<Rejected> refused = validateUnready(room, command.playerName(), now);
        if (refused.isPresent()) {
            return refused.get();
        }
        return new Applied(withReadyMark(room, command.playerName(), false, now, timings), List.of());
    }

    /** Opens the ready countdown after the round-end pause, or starts the next hand when the countdown ends. */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, Deck freshDeck, RoomTimings timings) {
        if (!room.isCurrent(fired)) {
            return new Applied(room, List.of());
        }
        Room stopped = room.withoutEvent(fired.type());
        Room next = switch (fired.type()) {
            case READY_OPEN -> openReadyGate(stopped, now, timings);
            case READY_TIMEOUT -> expireCountdown(stopped, now, freshDeck, timings);
            default -> throw new IllegalArgumentException("Not a ready-gate timer: " + fired.type());
        };
        return new Applied(next, List.of());
    }

    /** Opens the ready gate after a settled hand, or ends the game a little later if one player has every chip. */
    static Room onHandSettled(Room room, Instant now, RoomTimings timings) {
        if (getGame(room).gameDecided()) {
            return room.withEventScheduled(ScheduledEventType.GAME_END, now.plus(timings.finalShowdownDisplayDelay()));
        }
        if (timings.roundEndDisplayDelay().isZero()) {
            return openReadyGate(room, now, timings);
        }
        return room.withEventScheduled(ScheduledEventType.READY_OPEN, now.plus(timings.roundEndDisplayDelay()));
    }

    /** Opens the ready countdown, or waits for players when fewer than two can play. */
    static Room openReadyGate(Room room, Instant now, RoomTimings timings) {
        if (countReadyEligiblePlayers(room) < 2) {
            return waitForPlayers(room).withoutEvent(ScheduledEventType.READY_TIMEOUT);
        }
        Game counting = getGame(room).withEachPlayer(player -> player.withReady(false))
                .withReadyGate(ReadyGateState.COUNTING_DOWN);
        return room.withGame(counting)
                .withEventScheduled(ScheduledEventType.READY_TIMEOUT, now.plus(timings.readyCountdown()));
    }

    /** Starts the next hand if everyone who can play is ready. */
    static Room completeCountdownIfEveryoneReady(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        if (getGame(room).readyGate() == ReadyGateState.COUNTING_DOWN && areAllEligiblePlayersReady(room)) {
            return completeCountdown(room, now, freshDeck, timings);
        }
        return room;
    }

    /** Counts the players who can play the next hand. */
    static int countReadyEligiblePlayers(Room room) {
        return (int) getGame(room).players().stream().filter(player -> isReadyEligible(room, player)).count();
    }

    /** Closes the countdown to wait for players, clearing every ready mark. */
    static Room waitForPlayers(Room room) {
        return room.withGame(getGame(room).withEachPlayer(player -> player.withReady(false))
                .withReadyGate(ReadyGateState.WAITING_FOR_PLAYERS));
    }

    // A change of mind counts as activity; marking the same thing twice does not.
    private static Room withReadyMark(Room room, String playerName, boolean ready, Instant now, RoomTimings timings) {
        if (getGame(room).player(playerName).orElseThrow().readyForNextHand() == ready) {
            return room;
        }
        Room marked = room.withGame(getGame(room).withPlayer(playerName, player -> player.withReady(ready)));
        return EndingRules.resetGameInactivity(marked, now, timings);
    }

    private static boolean isReadyEligible(Room room, Player player) {
        return !player.out() && room.isConnected(player.name()) && player.chips() > 0;
    }

    private static boolean areAllEligiblePlayersReady(Room room) {
        List<Player> eligible = getGame(room).players().stream().filter(player -> isReadyEligible(room, player))
                .toList();
        return eligible.size() >= 2 && eligible.stream().allMatch(Player::readyForNextHand);
    }

    private static Optional<Rejected> validateReady(Room room, String playerName, Instant now) {
        Optional<Rejected> outside = validateCountdown(room, playerName, now);
        if (outside.isPresent() || isReadyEligible(room, getGame(room).player(playerName).orElseThrow())) {
            return outside;
        }
        if (!room.isConnected(playerName)) {
            return Optional.of(new Rejected(RejectionCode.PLAYER_DISCONNECTED, "Reconnect before marking ready."));
        }
        return Optional.of(new Rejected(RejectionCode.NO_CHIPS, "You have no chips left, so you can't ready up."));
    }

    private static Optional<Rejected> validateUnready(Room room, String playerName, Instant now) {
        Optional<Rejected> outside = validateCountdown(room, playerName, now);
        if (outside.isPresent() || isReadyEligible(room, getGame(room).player(playerName).orElseThrow())) {
            return outside;
        }
        return Optional.of(new Rejected(RejectionCode.ILLEGAL_ACTION, "You can't change your ready status right now."));
    }

    // Shared by ready and unready: the countdown must be running and the player still in the game.
    private static Optional<Rejected> validateCountdown(Room room, String playerName, Instant now) {
        if (room.game().isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found"));
        }
        if (EndingRules.hasGameExpired(room, now)) {
            return Optional.of(new Rejected(RejectionCode.GAME_EXPIRED, EndingRules.GAME_EXPIRED_REASON));
        }
        Game game = room.game().get();
        if (game.readyGate() != ReadyGateState.COUNTING_DOWN) {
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

    private static Room expireCountdown(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        if (countReadyEligiblePlayers(room) < 2) {
            return waitForPlayers(room);
        }
        Room forced = room.withGame(getGame(room).withEachPlayer(player -> isReadyEligible(room, player)
                ? player.withReady(true) : player));
        return completeCountdown(forced, now, freshDeck, timings);
    }

    private static Room completeCountdown(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        Room closed = room.withGame(getGame(room).withReadyGate(ReadyGateState.CLOSED))
                .withoutEvent(ScheduledEventType.READY_TIMEOUT);
        return DealingRules.startNewHand(closed, now, freshDeck, timings);
    }

    private static Game getGame(Room room) {
        return room.game().orElseThrow();
    }
}
