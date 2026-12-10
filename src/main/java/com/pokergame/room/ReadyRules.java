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
        Optional<Rejected> refused = validateReady(room, command.playerName());
        if (refused.isPresent()) {
            return refused.get();
        }
        Room ready = withReadyMark(room, command.playerName(), true);
        return new Applied(completeCountdownIfEveryoneReady(ready, now, freshDeck, timings), List.of());
    }

    /** Takes back a player's ready mark. */
    static Outcome markUnready(Room room, PlayerUnready command) {
        Optional<Rejected> refused = validateUnready(room, command.playerName());
        if (refused.isPresent()) {
            return refused.get();
        }
        return new Applied(withReadyMark(room, command.playerName(), false), List.of());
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

    /** Opens the ready gate after a settled hand. */
    static Room afterShowdown(Room room, Instant now, RoomTimings timings) {
        if (game(room).gameDecided()) {
            // ticket 07: one player holds every chip, so the game ends instead
            return room;
        }
        if (timings.roundEndDisplayDelay().isZero()) {
            return openReadyGate(room, now, timings);
        }
        return room.withEventScheduled(ScheduledEventType.READY_OPEN, now.plus(timings.roundEndDisplayDelay()));
    }

    /** Opens the ready countdown, or waits for players when fewer than two can play. */
    static Room openReadyGate(Room room, Instant now, RoomTimings timings) {
        if (readyEligibleCount(room) < 2) {
            return waitForPlayers(room).withoutEvent(ScheduledEventType.READY_TIMEOUT);
        }
        Game counting = game(room).withEachPlayer(player -> player.withReady(false))
                .withReadyGate(ReadyGateState.COUNTING_DOWN);
        return room.withGame(counting)
                .withEventScheduled(ScheduledEventType.READY_TIMEOUT, now.plus(timings.readyCountdown()));
    }

    /** Starts the next hand if everyone who can play is ready. */
    static Room completeCountdownIfEveryoneReady(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        if (game(room).readyGate() == ReadyGateState.COUNTING_DOWN && allEligiblePlayersReady(room)) {
            return completeCountdown(room, now, freshDeck, timings);
        }
        return room;
    }

    /** Counts the players who can play the next hand. */
    static int readyEligibleCount(Room room) {
        return (int) game(room).players().stream().filter(player -> isReadyEligible(room, player)).count();
    }

    private static Room withReadyMark(Room room, String playerName, boolean ready) {
        return room.withGame(game(room).withPlayer(playerName, player -> player.withReady(ready)));
    }

    private static boolean isReadyEligible(Room room, Player player) {
        return !player.out() && isConnected(room, player.name()) && player.chips() > 0;
    }

    private static boolean isConnected(Room room, String playerName) {
        return room.member(playerName).filter(Member::connected).isPresent();
    }

    private static boolean allEligiblePlayersReady(Room room) {
        List<Player> eligible = game(room).players().stream().filter(player -> isReadyEligible(room, player))
                .toList();
        return eligible.size() >= 2 && eligible.stream().allMatch(Player::readyForNextHand);
    }

    private static Room waitForPlayers(Room room) {
        return room.withGame(game(room).withEachPlayer(player -> player.withReady(false))
                .withReadyGate(ReadyGateState.WAITING_FOR_PLAYERS));
    }

    private static Optional<Rejected> validateReady(Room room, String playerName) {
        Optional<Rejected> outside = validateCountdown(room, playerName);
        if (outside.isPresent() || isReadyEligible(room, game(room).player(playerName).orElseThrow())) {
            return outside;
        }
        if (!isConnected(room, playerName)) {
            return Optional.of(new Rejected(RejectionCode.PLAYER_DISCONNECTED, "Reconnect before marking ready."));
        }
        return Optional.of(new Rejected(RejectionCode.NO_CHIPS, "You have no chips left, so you can't ready up."));
    }

    private static Optional<Rejected> validateUnready(Room room, String playerName) {
        Optional<Rejected> outside = validateCountdown(room, playerName);
        if (outside.isPresent() || isReadyEligible(room, game(room).player(playerName).orElseThrow())) {
            return outside;
        }
        return Optional.of(new Rejected(RejectionCode.ILLEGAL_ACTION, "You can't change your ready status right now."));
    }

    // Shared by ready and unready: the countdown must be running and the player still in the game.
    private static Optional<Rejected> validateCountdown(Room room, String playerName) {
        if (room.game().isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found"));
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
        if (readyEligibleCount(room) < 2) {
            return waitForPlayers(room);
        }
        Room forced = room.withGame(game(room).withEachPlayer(player -> isReadyEligible(room, player)
                ? player.withReady(true) : player));
        return completeCountdown(forced, now, freshDeck, timings);
    }

    private static Room completeCountdown(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        Room closed = room.withGame(game(room).withReadyGate(ReadyGateState.CLOSED))
                .withoutEvent(ScheduledEventType.READY_TIMEOUT);
        return DealingRules.startNewHand(closed, now, freshDeck, timings);
    }

    private static Game game(Room room) {
        return room.game().orElseThrow();
    }
}
