package com.pokergame.room;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.BET;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.RoomTestData.NOW;
import static com.pokergame.room.RoomTestData.TIMINGS;
import static com.pokergame.room.RoomTestData.act;
import static com.pokergame.room.RoomTestData.deadline;
import static com.pokergame.room.RoomTestData.deck;
import static com.pokergame.room.RoomTestData.fire;
import static com.pokergame.room.RoomTestData.firing;
import static com.pokergame.room.RoomTestData.game;
import static com.pokergame.room.RoomTestData.handle;
import static com.pokergame.room.RoomTestData.outcome;
import static com.pokergame.room.RoomTestData.player;
import static com.pokergame.room.RoomTestData.runOut;
import static com.pokergame.room.ScheduledEventType.AUTO_ADVANCE;
import static com.pokergame.room.ScheduledEventType.CLEANUP;
import static com.pokergame.room.ScheduledEventType.GAME_END;
import static com.pokergame.room.ScheduledEventType.GAME_INACTIVITY;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** How a game ends, what it keeps for the review, and the cleanup after it, through {@link Room#handle}. */
@Tag("unit")
class RoomGameEndTest {

    private static final Instant LATER = NOW.plusSeconds(30);
    // Heads-up, all in before the flop: alice's aces win every chip.
    private static final String ALICE_WINS_HEADS_UP = "AS AD 2C 7D KH 9S 4C 3D 8H";

    @Test
    void givenOnePlayerLeftWithChips_whenPaidOut_thenTheGameEndsAfterADelay() {
        Room allIn = act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"), "bob", ALL_IN), "alice", CALL);

        Room settled = runOut(allIn);

        assertThat(game(settled).handSettled()).isTrue();
        assertThat(player(settled, "bob").chips()).isZero();
        assertThat(game(settled).readyGate()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(settled.phase()).isEqualTo(LobbyPhase.IN_GAME);
        assertThat(deadline(settled, GAME_END)).isEqualTo(NOW.plus(TIMINGS.finalShowdownDisplayDelay()));
        assertThat(settled.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
    }

    @Test
    void givenDecidedGame_whenTheGameEndTimerFires_thenTheChipLeaderWinsAndResultIsKept() {
        Room settled = runOut(act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"), "bob", ALL_IN),
                "alice", CALL));

        Room ended = handle(settled, firing(settled, ScheduledEventKey.of(GAME_END)), LATER);

        Game game = game(ended);
        GameEnd end = game.gameEnd().orElseThrow();
        assertThat(ended.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(end).isEqualTo(new GameEnd(Optional.of("alice"), 400, false, false, Optional.empty(), List.of(),
                "alice wins the game with 400 chips!",
                List.of(new GameEnd.FinalStanding("alice", 400), new GameEnd.FinalStanding("bob", 0)),
                List.of("alice", "bob")));
        assertThat(game.currentPlayer()).isEmpty();
        assertThat(game.stateRevision()).isEqualTo(game(settled).stateRevision() + 1);
        assertThat(game.wentToShowdown()).isTrue();
        assertThat(player(ended, "bob").holeCards()).isEqualTo(player(settled, "bob").holeCards());
        assertThat(game.pot()).isZero();
        assertThat(game.carryOverPot()).isZero();
        assertThat(ended.scheduledEvents().keySet()).containsExactly(ScheduledEventKey.of(CLEANUP));
        assertThat(deadline(ended, CLEANUP)).isEqualTo(LATER.plus(TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenFinishedGame_whenTimersFromBeforeTheEndFire_thenNothingChanges() {
        Room allIn = act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"), "bob", ALL_IN), "alice", CALL);
        TimerFired autoAdvance = firing(allIn, ScheduledEventKey.of(AUTO_ADVANCE));
        Room settled = runOut(allIn);
        TimerFired gameEnd = firing(settled, ScheduledEventKey.of(GAME_END));
        Room ended = handle(settled, gameEnd);

        assertThat(outcome(ended, gameEnd)).isEqualTo(new Applied(ended, List.of()));
        assertThat(outcome(ended, autoAdvance)).isEqualTo(new Applied(ended, List.of()));
    }

    @Test
    void givenRunningGame_whenACleanupTimerItNeverStartedFires_thenNothingChanges() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        TimerFired cleanup = new TimerFired(CLEANUP, Optional.empty(), room.timerVersionCounter());

        assertThat(outcome(room, cleanup)).isEqualTo(new Applied(room, List.of()));
    }

    @Test
    void givenFinishedGame_whenItsCleanupTimerFires_thenTheRoomClosesWithNoReason() {
        Room ended = fire(RoomTestData.startedWith(deck(""), "bob"), ScheduledEventType.TURN_TIMEOUT);

        Applied applied = (Applied) outcome(ended, firing(ended, ScheduledEventKey.of(CLEANUP)));

        assertThat(applied.events()).containsExactly(new RoomClosed(Optional.empty()));
        assertThat(applied.next().scheduledEvents()).isEmpty();
    }

    @Test
    void givenIdleSecondHand_whenTheInactivityTimerFires_thenAbandonedWithThePotUnpaid() {
        Room firstHandWon = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);
        Room secondHand = RoomTestData.readyAll(firstHandWon, deck(""));

        Room abandoned = handle(secondHand, firing(secondHand, ScheduledEventKey.of(GAME_INACTIVITY)), LATER);

        Game game = game(abandoned);
        GameEnd end = game.gameEnd().orElseThrow();
        assertThat(abandoned.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(end).isEqualTo(new GameEnd(Optional.empty(), 0, false, true, Optional.of(GameEndReason.INACTIVITY),
                List.of(), "Game abandoned due to inactivity.",
                List.of(new GameEnd.FinalStanding("alice", 200), new GameEnd.FinalStanding("bob", 185)),
                List.of("alice", "bob")));
        assertThat(game.pot()).isEqualTo(15);
        assertThat(game.handSettled()).isFalse();
        assertThat(game.stateRevision()).isEqualTo(game(secondHand).stateRevision() + 1);
        assertThat(abandoned.scheduledEvents().keySet()).containsExactly(ScheduledEventKey.of(CLEANUP));
        assertThat(deadline(abandoned, CLEANUP)).isEqualTo(LATER.plus(TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenCountdown_whenTheInactivityTimerFires_thenTheReadyGateCloses() {
        Room countdown = handle(act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD), new PlayerReady("alice"));

        Room abandoned = handle(countdown, firing(countdown, ScheduledEventKey.of(GAME_INACTIVITY)), LATER);

        assertThat(abandoned.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(game(abandoned).readyGate()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(game(abandoned).gameEnd()).map(GameEnd::abandoned).contains(true);
        assertThat(abandoned.scheduledEvents().keySet()).containsExactly(ScheduledEventKey.of(CLEANUP));
        assertThat(deadline(abandoned, CLEANUP)).isEqualTo(LATER.plus(TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenAbandonedGame_whenItsInactivityTimerFiresAgain_thenNothingChanges() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        TimerFired inactivity = firing(room, ScheduledEventKey.of(GAME_INACTIVITY));
        Room abandoned = handle(room, inactivity);

        Outcome again = outcome(abandoned, inactivity);

        assertThat(again).isEqualTo(new Applied(abandoned, List.of()));
    }

    @Test
    void givenFinishedGame_whenAPlayerActs_thenGameFinished() {
        Outcome outcome = outcome(finishedGame(), new PlayerActed("alice", CHECK, 0));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_FINISHED, "This game has already ended."));
    }

    @Test
    void givenFinishedGame_whenAPlayerReadiesUp_thenTheReadyCheckHasClosed() {
        Outcome outcome = outcome(finishedGame(), new PlayerReady("alice"));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.READY_GATE_CLOSED, "The ready check has already closed."));
    }

    @Test
    void givenFoldedWinnerAndForfeitingOpponents_whenTheGameEnds_thenTheWinnerGetsThePot() {
        Room flop = act(act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", CALL), "carol", CALL),
                "alice", CHECK);
        Room turn = act(act(act(flop, "carol", BET, 20), "alice", FOLD), "bob", CALL);
        Room gone = handle(handle(turn, new PlayerDisconnected("bob")), new PlayerDisconnected("carol"));

        Room ended = handle(gone, new ClaimWin("alice"));

        Game game = game(ended);
        assertThat(player(turn, "alice").folded()).isTrue();
        assertThat(game(turn).pot()).isEqualTo(70);
        assertThat(game.gameEnd().orElseThrow().winnerChips()).isEqualTo(260);
        assertThat(player(ended, "alice").chips()).isEqualTo(260);
        assertThat(game.pot()).isZero();
        assertThat(game.carryOverPot()).isZero();
    }

    private static Room finishedGame() {
        Room settled = runOut(act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"), "bob", ALL_IN),
                "alice", CALL));
        return fire(settled, GAME_END);
    }
}
