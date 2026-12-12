package com.pokergame.room;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.Outcome.Applied;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Decides what happens next in a running game, and starts and stops the hand timers that go with it: settling
 * the hand, running the board out, dealing the next street, opening the ready gate, dealing the next hand, taking
 * players out and ending the game. It calls the consequences on {@link Room} and {@link Game}, and no rule class.
 */
final class GameFlow {

    private GameFlow() {
    }

    /** Deals the first hand of a game that has just started. */
    static Room dealFirstHand(Room room, Deck freshDeck, Instant now, RoomTimings timings) {
        return dealHand(room, room.game().orElseThrow().handNumber(), freshDeck, now, timings);
    }

    /**
     * Moves the hand on after the game changed: the showdown once the hand is over, an all-in runout once nobody
     * can bet, the next street once the round is complete, and otherwise the current player's turn.
     */
    static Room moveHandOn(Room room, Game game, Instant now, RoomTimings timings) {
        Game marked = game.markInitialTurnsDoneIfAllActed();
        if (marked.isHandOver()) {
            return settleHand(room, marked, now, timings);
        }
        if (marked.isRunoutDue()) {
            Room runout = room.withGame(marked.clearTurn()).stopTimer(ScheduledEventType.TURN_TIMEOUT);
            if (runout.autoAdvancing()) {
                return runout;
            }
            return runout.startTimer(ScheduledEventType.AUTO_ADVANCE, now.plus(timings.autoAdvanceStepDelay()));
        }
        Game next = marked.isRoundComplete() ? marked.dealNextStreet() : marked;
        return room.withGame(next).startTimer(ScheduledEventType.TURN_TIMEOUT, now.plus(timings.turnAllowance()));
    }

    /** Deals the next street of an all-in runout, or settles the hand after the river. */
    static Room dealRunoutStreet(Room room, Instant now, RoomTimings timings) {
        Game game = room.game().orElseThrow();
        if (game.phase() == GamePhase.RIVER) {
            return settleHand(room, game, now, timings);
        }
        // The runout deals every street with nobody to act, so no street hands out a turn.
        return room.withGame(game.dealNextStreet().clearTurn())
                .startTimer(ScheduledEventType.AUTO_ADVANCE, now.plus(timings.autoAdvanceStepDelay()));
    }

    /** Opens the ready countdown, or waits for players when fewer than two can play. */
    static Room openReadyGate(Room room, Instant now, RoomTimings timings) {
        if (room.countReadyEligiblePlayers() < 2) {
            return waitForPlayers(room).stopTimer(ScheduledEventType.READY_TIMEOUT);
        }
        return room.withGame(room.game().orElseThrow().openReadyGate())
                .startTimer(ScheduledEventType.READY_TIMEOUT, now.plus(timings.readyCountdown()));
    }

    /** Deals the next hand if the countdown is running and everyone who can play is ready. */
    static Room completeCountdownIfEveryoneReady(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        Game game = room.game().orElseThrow();
        if (game.readyGate() == ReadyGateState.COUNTING_DOWN && room.areAllEligiblePlayersReady()) {
            return completeCountdown(room, now, freshDeck, timings);
        }
        return room;
    }

    /** Ends the countdown: waits for players if fewer than two can play, otherwise deals the next hand. */
    static Room expireReadyCountdown(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        if (room.countReadyEligiblePlayers() < 2) {
            return waitForPlayers(room);
        }
        Game forced = room.game().orElseThrow().forceReady(room.getReadyEligiblePlayerNames());
        return completeCountdown(room.withGame(forced), now, freshDeck, timings);
    }

    /**
     * Decides what a player's return changes: a paused game's last contender wins it by forfeit, and a ready gate
     * waiting for players may open.
     */
    static Room resumeAfterReconnect(Room room, String playerName, Instant now, RoomTimings timings) {
        Game game = room.game().orElseThrow();
        if (game.disconnectedPause().isPresent()) {
            DisconnectedPause pause = game.disconnectedPause().get();
            if (game.getContenders().contains(playerName)) {
                return endByForfeit(room, playerName, pause.forfeitedPlayers(), pause.reason(), now, timings);
            }
            return room;
        }
        if (game.readyGate() == ReadyGateState.WAITING_FOR_PLAYERS && room.countReadyEligiblePlayers() >= 2) {
            return openReadyGate(room, now, timings);
        }
        return room;
    }

    /** Ends a game whose last hand is paid out: the chip leader wins and takes what is left in the pot. */
    static Room endGame(Room room, Instant now, RoomTimings timings) {
        return room.stopGameTimers().endGame(now, timings);
    }

    /**
     * Ends the game for the one player left after the others forfeited: they are marked out, any hand still open
     * is played out, and the pot goes to the winner.
     */
    static Room endByForfeit(Room room, String winnerName, List<String> forfeited, Optional<ForfeitReason> reason,
            Instant now, RoomTimings timings) {
        return room.stopGameTimers().endByForfeit(winnerName, forfeited, reason, now, timings);
    }

    /** Ends the game with no winner because nobody played in time. */
    static Room abandonGame(Room room, Instant now, RoomTimings timings) {
        return room.stopGameTimers().abandonGame(now, timings);
    }

    /**
     * Takes players out of a running game and the room, ending a game with nothing left to play first. If one
     * player who can still win is left, the others forfeit: that player wins, or the game waits if they are away.
     */
    static Applied removePlayers(Room room, List<String> names, ForfeitReason reason, Instant now, Deck freshDeck,
            RoomTimings timings) {
        Game game = room.game().orElseThrow();
        if (game.paused()) {
            return removePlayersWhilePaused(room, game, names);
        }
        if (game.isMatchConcluded()) {
            return removeMembersOrCloseRoom(endGame(room, now, timings), names);
        }
        List<String> leaving = game.players().stream().map(Player::name).filter(names::contains).toList();
        List<String> contenders = game.getContenders();
        List<String> staying = contenders.stream().filter(name -> !names.contains(name)).toList();
        boolean contenderLeaving = staying.size() < contenders.size();
        if (contenderLeaving && staying.size() == 1) {
            String survivor = staying.getFirst();
            if (room.isConnected(survivor)) {
                return removeMembersOrCloseRoom(endByForfeit(room, survivor, leaving, Optional.of(reason), now, timings), names);
            }
            Room paused = room.stopGameTimers().pauseForDisconnectedSurvivor(leaving, reason);
            return removeMembersOrCloseRoom(paused, names);
        }
        Applied detached = removeMembersOrCloseRoom(room.withGame(game.removePlayers(leaving)), names);
        Room next = detached.next();
        Game afterLeaving = next.game().orElseThrow();
        if (afterLeaving.phase() != GamePhase.SHOWDOWN) {
            next = moveHandOn(next, afterLeaving, now, timings);
        }
        return new Applied(completeCountdownIfEveryoneReady(next, now, freshDeck, timings), detached.events());
    }

    /**
     * Takes members out of a room whose game has started, passing the host on if they leave. A running game's
     * room closes once nobody is left; a finished room stays until its review cleanup.
     */
    static Applied removeMembersOrCloseRoom(Room room, List<String> names) {
        List<Member> leaving = room.getMembersNamed(names);
        boolean nobodyLeft = leaving.size() == room.members().size();
        if (nobodyLeft && room.phase() != LobbyPhase.FINISHED) {
            return room.closeRoom(Optional.of(ClosedReason.HOST_LEFT));
        }
        List<DomainEvent> events = leaving.stream()
                .<DomainEvent>map(member -> new MembershipEnded(member.name(), member.membershipId()))
                .toList();
        return new Applied(room.removeMembers(names), events);
    }

    private static Room dealNextHand(Room room, Deck freshDeck, Instant now, RoomTimings timings) {
        return dealHand(room, room.game().orElseThrow().handNumber() + 1, freshDeck, now, timings);
    }

    private static Room dealHand(Room room, long handNumber, Deck freshDeck, Instant now, RoomTimings timings) {
        Game dealt = room.game().orElseThrow().dealHand(freshDeck, room.config().settings(), handNumber);
        return moveHandOn(room, dealt, now, timings);
    }

    // The hand is paid out: the game ends a little later if one player has every chip, otherwise the ready gate
    // opens after the round-end pause.
    private static Room settleHand(Room room, Game game, Instant now, RoomTimings timings) {
        Game settled = game.settleHand();
        Room paid = room.withGame(settled)
                .stopTimer(ScheduledEventType.AUTO_ADVANCE)
                .stopTimer(ScheduledEventType.TURN_TIMEOUT);
        if (settled.isGameDecided()) {
            return paid.startTimer(ScheduledEventType.GAME_END, now.plus(timings.finalShowdownDisplayDelay()));
        }
        if (timings.roundEndDisplayDelay().isZero()) {
            return openReadyGate(paid, now, timings);
        }
        return paid.startTimer(ScheduledEventType.READY_OPEN, now.plus(timings.roundEndDisplayDelay()));
    }

    private static Room completeCountdown(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        Room closed = room.withGame(room.game().orElseThrow().closeReadyGate())
                .stopTimer(ScheduledEventType.READY_TIMEOUT);
        return dealNextHand(closed, freshDeck, now, timings);
    }

    // Closes the countdown to wait for players, clearing every ready mark.
    private static Room waitForPlayers(Room room) {
        return room.withGame(room.game().orElseThrow().waitForPlayers());
    }

    // While the game waits for its disconnected contender, anyone who leaves only leaves; once nobody can win
    // any more, the room closes.
    private static Applied removePlayersWhilePaused(Room room, Game game, List<String> names) {
        List<String> leavingContenders = game.getContenders().stream().filter(names::contains).toList();
        Game marked = game.markOut(leavingContenders);
        Room next = room.withGame(marked);
        if (marked.getContenders().isEmpty()) {
            return next.closeRoom(Optional.of(ClosedReason.HOST_LEFT));
        }
        return removeMembersOrCloseRoom(next, names);
    }
}
