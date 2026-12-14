package com.pokergame.room;

import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.PlayerAction.RAISE;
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
import static com.pokergame.room.ScheduledEventType.CLEANUP;
import static com.pokergame.room.ScheduledEventType.GAME_INACTIVITY;
import static com.pokergame.room.ScheduledEventType.LOBBY_INACTIVITY;
import static com.pokergame.room.ScheduledEventType.READY_TIMEOUT;
import static com.pokergame.room.ScheduledEventType.TURN_TIMEOUT;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.PlayerUnready;
import com.pokergame.room.RoomCommand.ServerRestarted;
import com.pokergame.room.RoomCommand.StartGame;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Timers, deadlines that have already passed, and the room after a server restart, through {@link Room#handle}. */
@Tag("unit")
class RoomTimeTest {

    private static final Instant LATER = NOW.plusSeconds(30);

    @Test
    void givenLobby_whenSomeoneJoins_thenTheDeadlineMovesAndTheirGraceStarts() {
        Room room = RoomTestData.lobby();

        Room joined = handle(room, new JoinRoom("bob", RoomTestData.BOB_MEMBERSHIP_ID, true), LATER);

        assertThat(deadline(joined, LOBBY_INACTIVITY)).isEqualTo(LATER.plus(TIMINGS.lobbyInactivity()));
        assertThat(joined.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob")).at())
                .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
    }

    @Test
    void givenLobby_whenAGuestLeavesLater_thenTheLobbyDeadlineMoves() {
        Room room = RoomTestData.lobbyOf("bob", "carol");

        Room left = handle(room, new LeaveRoom("carol"), LATER);

        assertThat(deadline(left, LOBBY_INACTIVITY)).isEqualTo(LATER.plus(TIMINGS.lobbyInactivity()));
    }

    @Test
    void givenLobby_whenAskedAtAroundItsDeadline_thenItHasExpiredFromTheExactMillisecond() {
        Room room = RoomTestData.lobby();
        Instant deadline = deadline(room, LOBBY_INACTIVITY);

        assertThat(room.lobbyExpired(deadline.minusMillis(1))).isFalse();
        assertThat(room.lobbyExpired(deadline)).isTrue();
        assertThat(room.lobbyExpired(deadline.plusSeconds(1))).isTrue();
    }

    @Test
    void givenFinishedRoom_whenAskedAroundItsCleanupDeadline_thenItsReviewIsOverFromTheExactMillisecond() {
        Room ended = fire(RoomTestData.startedWith(deck(""), "bob"), TURN_TIMEOUT);
        Instant deadline = deadline(ended, CLEANUP);

        assertThat(ended.isReviewOver(deadline.minusMillis(1))).isFalse();
        assertThat(ended.isReviewOver(deadline)).isTrue();
        assertThat(ended.isReviewOver(deadline.plusSeconds(1))).isTrue();
    }

    @Test
    void givenRoomWithoutACleanupDeadline_whenAskedMuchLater_thenItsReviewIsNotOver() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        assertThat(room.isReviewOver(NOW.plus(Duration.ofDays(1)))).isFalse();
    }

    @Test
    void givenStartedGame_whenAskedAfterTheLobbyDeadline_thenTheLobbyHasNotExpired() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        assertThat(room.lobbyExpired(NOW.plus(Duration.ofDays(1)))).isFalse();
    }

    @Test
    void givenExpiredLobby_whenClosed_thenTheOutcomeMatchesItsTimerFiring() {
        Room room = RoomTestData.lobbyOf("bob");

        Applied closed = room.closeExpiredLobby();

        assertThat(closed).isEqualTo(outcome(room, firing(room, ScheduledEventKey.of(LOBBY_INACTIVITY))));
        assertThat(closed.events()).containsExactly(new RoomClosed(Optional.of(ClosedReason.INACTIVITY)));
        assertThat(closed.next().scheduledEvents()).isEmpty();
        assertThat(closed.next().members()).isEqualTo(room.members());
    }

    @Test
    void givenJoinAfterTheLobbyTimerStarted_whenTheOldTimerFires_thenTheLobbyStaysOpen() {
        Room room = RoomTestData.lobby();
        TimerFired oldTimer = firing(room, ScheduledEventKey.of(LOBBY_INACTIVITY));
        Room joined = handle(room, new JoinRoom("bob", "m-bob", true), LATER);

        Outcome outcome = outcome(joined, oldTimer, deadline(room, LOBBY_INACTIVITY));

        assertThat(outcome).isEqualTo(new Applied(joined, List.of()));
    }

    @Test
    void givenLobby_whenTheGameStarts_thenAFifteenMinuteGameDeadlineReplacesIt() {
        Room started = handle(RoomTestData.lobbyOf("bob"), new StartGame("alice"), LATER);

        assertThat(started.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(LOBBY_INACTIVITY));
        assertThat(deadline(started, GAME_INACTIVITY)).isEqualTo(LATER.plus(TIMINGS.gameInactivityAllowance()));
    }

    @Test
    void givenNewGame_whenItsFirstInactivityTimerFires_thenTheGameIsAbandoned() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        Room fired = fire(room, GAME_INACTIVITY);

        assertThat(fired.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(game(fired).gameEnd()).map(GameEnd::abandoned).contains(true);
    }

    @Test
    void givenGame_whenAPlayerActs_thenTheTurnTimerAndGameDeadlineRestart() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        ScheduledEvent turnBefore = room.scheduledEvents().get(ScheduledEventKey.of(TURN_TIMEOUT));

        Room acted = handle(room, new PlayerActed("bob", CALL, 0), LATER);

        ScheduledEvent turnAfter = acted.scheduledEvents().get(ScheduledEventKey.of(TURN_TIMEOUT));
        assertThat(turnAfter.at()).isEqualTo(LATER.plus(TIMINGS.turnAllowance()));
        assertThat(turnAfter.timerVersion()).isGreaterThan(turnBefore.timerVersion());
        assertThat(deadline(acted, GAME_INACTIVITY)).isEqualTo(LATER.plus(TIMINGS.gameInactivityAllowance()));
    }

    @Test
    void givenCountdown_whenAPlayerReadiesUp_thenTheGameDeadlineMoves() {
        Room countdown = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);

        Room ready = handle(countdown, new PlayerReady("alice"), LATER);

        assertThat(deadline(ready, GAME_INACTIVITY)).isEqualTo(LATER.plus(TIMINGS.gameInactivityAllowance()));
    }

    @Test
    void givenReadyPlayer_whenTheyTakeTheirMarkBack_thenTheGameDeadlineMoves() {
        Room ready = handle(act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD), new PlayerReady("alice"));

        Room unready = handle(ready, new PlayerUnready("alice"), LATER);

        assertThat(deadline(unready, GAME_INACTIVITY)).isEqualTo(LATER.plus(TIMINGS.gameInactivityAllowance()));
    }

    @Test
    void givenDeadlineMovedByReady_whenTheOldInactivityTimerFires_thenNothingChanges() {
        Room countdown = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);
        TimerFired oldTimer = firing(countdown, ScheduledEventKey.of(GAME_INACTIVITY));
        Room ready = handle(countdown, new PlayerReady("alice"), LATER);

        Outcome outcome = outcome(ready, oldTimer);

        assertThat(outcome).isEqualTo(new Applied(ready, List.of()));
    }

    @Test
    void givenPlayerAlreadyReady_whenTheyMarkReadyAgain_thenTheGameDeadlineStays() {
        Room countdown = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);
        Room ready = handle(countdown, new PlayerReady("alice"));

        Outcome again = outcome(ready, new PlayerReady("alice"), LATER);

        assertThat(again).isEqualTo(new Applied(ready, List.of()));
    }

    @Test
    void givenReadyMarkChanged_whenTheNextHandStarts_thenItKeepsTheNewDeadline() {
        Room countdown = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);
        Room ready = handle(countdown, new PlayerReady("alice"), LATER);

        Room nextHand = handle(ready, new PlayerReady("bob"), LATER.plusSeconds(5));

        assertThat(game(nextHand).handNumber()).isEqualTo(2);
        assertThat(deadline(nextHand, GAME_INACTIVITY))
                .isEqualTo(LATER.plusSeconds(5).plus(TIMINGS.gameInactivityAllowance()));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1000})
    void givenExpiredGame_whenAPlayerActs_thenGameExpiredUntilTheTimerAbandonsIt(
            long millisLate) {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        Instant late = deadline(room, GAME_INACTIVITY).plusMillis(millisLate);

        Outcome outcome = outcome(room, new PlayerActed("bob", CALL, 0), late);
        Room abandoned = handle(room, firing(room, ScheduledEventKey.of(GAME_INACTIVITY)), late);

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_EXPIRED, "Game has expired due to inactivity"));
        assertThat(game(abandoned).gameEnd()).map(GameEnd::reason).contains(Optional.of(GameEndReason.INACTIVITY));
    }

    @Test
    void givenCountdownPastTheInactivityDeadline_whenAPlayerReadiesUp_thenGameExpired() {
        Room countdown = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);

        Outcome outcome = outcome(countdown, new PlayerReady("alice"), deadline(countdown, GAME_INACTIVITY));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_EXPIRED, "Game has expired due to inactivity."));
    }

    @Test
    void givenExpiredCountdown_whenAReadyPlayerUnreadies_thenGameExpired() {
        Room ready = handle(act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD), new PlayerReady("bob"));

        Outcome outcome = outcome(ready, new PlayerUnready("bob"), deadline(ready, GAME_INACTIVITY));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_EXPIRED, "Game has expired due to inactivity."));
    }

    @Test
    void givenExpiredGame_whenClaimingTheWin_thenGameExpired() {
        Room room = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));

        Outcome outcome = outcome(room, new ClaimWin("alice"), deadline(room, GAME_INACTIVITY));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_EXPIRED, "Game has expired due to inactivity."));
    }

    @Test
    void givenExpiredGame_whenTheTurnTimerFires_thenItIsAbandonedAndNobodyIsRemoved() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        Room fired = handle(room, firing(room, ScheduledEventKey.of(TURN_TIMEOUT)), deadline(room, GAME_INACTIVITY));

        assertThat(game(fired).gameEnd()).map(GameEnd::abandoned).contains(true);
        assertThat(fired.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenTurnDeadline_whenActingJustBefore_thenAcceptedAndTheNextGetsSixtySeconds() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        Instant justBefore = deadline(room, TURN_TIMEOUT).minusMillis(1);

        Room acted = handle(room, new PlayerActed("bob", CALL, 0), justBefore);

        assertThat(game(acted).currentPlayer()).map(Player::name).contains("alice");
        assertThat(deadline(acted, TURN_TIMEOUT)).isEqualTo(justBefore.plus(TIMINGS.turnAllowance()));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void givenTurnDeadline_whenActingAtOrAfterIt_thenTurnExpiredAndNothingChanges(long millisLate) {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        Outcome outcome = outcome(room, new PlayerActed("bob", CALL, 0), deadline(room, TURN_TIMEOUT).plusMillis(millisLate));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.TURN_EXPIRED, "Your time ran out for this turn."));
    }

    @Test
    void givenThreePlayers_whenTheActorsTurnRunsOut_thenTheyLeaveAndPlayGoesOn() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        Room raised = act(room, "bob", RAISE, 30);

        Applied applied = (Applied) outcome(raised, firing(raised, ScheduledEventKey.of(TURN_TIMEOUT)), LATER);

        Room next = applied.next();
        assertThat(applied.events()).containsExactly(new MembershipEnded("carol", "membership-carol"));
        assertThat(game(next).pot()).isEqualTo(game(raised).pot());
        assertThat(game(next).handContributions()).containsEntry("carol", 5);
        assertThat(game(next).currentPlayer()).map(Player::name).contains("alice");
        assertThat(deadline(next, TURN_TIMEOUT)).isEqualTo(LATER.plus(TIMINGS.turnAllowance()));
    }

    @Test
    void givenHeadsUp_whenTheActorsTurnRunsOut_thenTheOtherWinsByForfeit() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        Applied applied = (Applied) outcome(room, firing(room, ScheduledEventKey.of(TURN_TIMEOUT)), LATER);
        Room fired = applied.next();

        GameEnd end = game(fired).gameEnd().orElseThrow();
        assertThat(applied.events()).containsExactly(new MembershipEnded("bob", "membership-bob"));
        assertThat(fired.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(fired.members()).extracting(Member::name).containsExactly("alice");
        assertThat(player(fired, "alice").chips()).isEqualTo(205);
        assertThat(game(fired).pot()).isZero();
        assertThat(end.winner()).contains("alice");
        assertThat(end.winnerChips()).isEqualTo(205);
        assertThat(end.reason()).contains(GameEndReason.TURN_TIMEOUT);
        assertThat(end.forfeitedPlayers()).containsExactly("bob");
        assertThat(fired.scheduledEvents().keySet()).containsExactly(ScheduledEventKey.of(CLEANUP));
        assertThat(deadline(fired, CLEANUP)).isEqualTo(LATER.plus(TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenTurnTimerFromAnEarlierTurn_whenItFires_thenNothingChanges() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        TimerFired firstTurn = firing(room, ScheduledEventKey.of(TURN_TIMEOUT));
        Room laterTurn = act(room, "bob", CALL);

        Outcome outcome = outcome(laterTurn, firstTurn);

        assertThat(outcome).isEqualTo(new Applied(laterTurn, List.of()));
    }

    @Test
    void givenTurnTimerFromAnEarlierHand_whenItFires_thenNothingChanges() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        TimerFired firstTurn = firing(room, ScheduledEventKey.of(TURN_TIMEOUT));
        Room laterHand = RoomTestData.readyAll(act(room, "bob", FOLD), deck(""));

        Outcome outcome = outcome(laterHand, firstTurn);

        assertThat(game(laterHand).handNumber()).isEqualTo(2);
        assertThat(outcome).isEqualTo(new Applied(laterHand, List.of()));
    }

    @Test
    void givenTurnTimerThatAlreadyFired_whenItFiresAgain_thenNothingChanges() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        TimerFired timer = firing(room, ScheduledEventKey.of(TURN_TIMEOUT));
        Room fired = handle(room, timer);

        assertThat(outcome(fired, timer)).isEqualTo(new Applied(fired, List.of()));
    }

    @Test
    void givenRaise_whenTheTurnComesBackToAnEarlierPlayer_thenTheyGetAFreshSixtySeconds() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", CALL);
        room = act(room, "carol", CALL);

        Room raised = handle(room, new PlayerActed("alice", RAISE, 20), LATER);

        assertThat(game(raised).currentPlayer()).map(Player::name).contains("bob");
        assertThat(deadline(raised, TURN_TIMEOUT)).isEqualTo(LATER.plus(TIMINGS.turnAllowance()));
    }

    @Test
    void givenReopenedCountdown_whenTheFirstCountdownTimerFires_thenNothingChanges() {
        Room countdown = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);
        TimerFired firstCountdown = firing(countdown, ScheduledEventKey.of(READY_TIMEOUT));
        Room waiting = handle(handle(countdown, new PlayerDisconnected("bob")), firstCountdown);
        Room reopened = handle(waiting, new PlayerReconnected("bob"));

        assertThat(game(waiting).readyGate()).isEqualTo(ReadyGateState.WAITING_FOR_PLAYERS);
        assertThat(game(reopened).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(outcome(reopened, firstCountdown)).isEqualTo(new Applied(reopened, List.of()));
    }

    @Test
    void givenReconnect_whenDisconnectingAgain_thenGraceGetsANewVersion() {
        Room firstDisconnect = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));
        Room reconnected = handle(firstDisconnect, new PlayerReconnected("bob"));

        Room secondDisconnect = handle(reconnected, new PlayerDisconnected("bob"));

        ScheduledEvent grace = secondDisconnect.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob"));
        assertThat(grace.timerVersion()).isGreaterThan(reconnected.timerVersionCounter());
        assertThat(secondDisconnect.scheduledEvents().values()).extracting(ScheduledEvent::timerVersion)
                .doesNotHaveDuplicates();
    }

    @Test
    void givenTimers_whenAnotherIsStartedOrStopped_thenTheOthersStayAsTheyWere() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        ScheduledEvent inactivity = room.scheduledEvents().get(ScheduledEventKey.of(GAME_INACTIVITY));

        Room disconnected = handle(room, new PlayerDisconnected("carol"));
        Room reconnected = handle(disconnected, new PlayerReconnected("carol"));

        assertThat(disconnected.scheduledEvents().get(ScheduledEventKey.of(TURN_TIMEOUT)))
                .isEqualTo(room.scheduledEvents().get(ScheduledEventKey.of(TURN_TIMEOUT)));
        assertThat(reconnected.scheduledEvents()).doesNotContainKey(ScheduledEventKey.disconnectGrace("carol"));
        assertThat(reconnected.scheduledEvents().get(ScheduledEventKey.of(GAME_INACTIVITY))).isEqualTo(inactivity);
    }

    @Test
    void givenLobby_whenTheServerRestarts_thenEveryoneGetsGraceAndTheDeadlineStays() {
        Room room = RoomTestData.lobbyOf("bob");

        Room restarted = handle(room, new ServerRestarted(), LATER);

        assertThat(restarted.members()).noneMatch(Member::connected);
        for (String name : List.of("alice", "bob")) {
            assertThat(restarted.scheduledEvents().get(ScheduledEventKey.disconnectGrace(name)).at())
                    .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
        }
        assertThat(deadline(restarted, LOBBY_INACTIVITY)).isEqualTo(deadline(room, LOBBY_INACTIVITY));
    }

    @Test
    void givenRestartedLobby_whenOneMemberDoesNotReturn_thenOnlyTheyAreRemoved() {
        Room restarted = handle(RoomTestData.lobbyOf("bob", "carol"), new ServerRestarted());
        Room back = handle(handle(restarted, new PlayerReconnected("alice")), new PlayerReconnected("bob"));

        Room expired = RoomTestData.fireGrace(back, "carol");

        assertThat(expired.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenReadyMarks_whenTheServerRestarts_thenEveryoneGetsGraceAndNoReadyMark() {
        Room countdown = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);
        Room ready = handle(countdown, new PlayerReady("alice"));

        Room restarted = handle(ready, new ServerRestarted(), LATER);

        assertThat(restarted.members()).noneMatch(Member::connected);
        assertThat(game(restarted).players()).noneMatch(p -> game(restarted).isReadyForNextHand(p.name()));
        assertThat(restarted.scheduledEvents().get(ScheduledEventKey.disconnectGrace("carol")).at())
                .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
        assertThat(restarted.scheduledEvents()).containsKey(ScheduledEventKey.of(READY_TIMEOUT));
    }

    @Test
    void givenRestartedGame_whenOnePlayerDoesNotReturn_thenOnlyTheyAreRemoved() {
        Room restarted = handle(RoomTestData.startedWith(deck(""), "bob", "carol"), new ServerRestarted());
        Room back = handle(handle(restarted, new PlayerReconnected("alice")), new PlayerReconnected("bob"));

        Room expired = RoomTestData.fireGrace(back, "carol");

        assertThat(expired.members()).extracting(Member::name).containsExactly("alice", "bob");
        assertThat(game(expired).players()).extracting(Player::name).containsExactly("alice", "bob");
        assertThat(expired.phase()).isEqualTo(LobbyPhase.IN_GAME);
    }

    @Test
    void givenGraceShorterThanAFreshOne_whenTheServerRestarts_thenTheGraceDeadlineIsExtended() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"), NOW);

        Room restarted = handle(disconnected, new ServerRestarted(), LATER);

        assertThat(restarted.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob")).at())
                .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
        assertThat(restarted.scheduledEvents().get(ScheduledEventKey.disconnectGrace("alice")).at())
                .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
    }

    @Test
    void givenGraceLongerThanAFreshOne_whenTheServerRestarts_thenTheLaterDeadlineIsKept() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"), LATER);

        Room restarted = handle(disconnected, new ServerRestarted(), NOW);

        assertThat(restarted.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob")).at())
                .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
        assertThat(restarted.scheduledEvents().get(ScheduledEventKey.disconnectGrace("alice")).at())
                .isEqualTo(NOW.plus(TIMINGS.disconnectGracePeriod()));
    }

    @Test
    void givenLobbyExpiredWhileDown_whenTheServerRestarts_thenItClosesForInactivity() {
        Room room = RoomTestData.lobbyOf("bob");

        Applied applied = (Applied) outcome(room, new ServerRestarted(), deadline(room, LOBBY_INACTIVITY));

        assertThat(applied.events()).containsExactly(new RoomClosed(Optional.of(ClosedReason.INACTIVITY)));
        assertThat(applied.next().scheduledEvents()).isEmpty();
    }

    @Test
    void givenGameExpiredWhileDown_whenTheServerRestarts_thenItIsAbandoned() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL);
        Instant late = deadline(room, GAME_INACTIVITY).plusSeconds(1);

        Room restarted = handle(room, new ServerRestarted(), late);

        assertThat(game(restarted).gameEnd()).map(GameEnd::abandoned).contains(true);
        assertThat(restarted.scheduledEvents().keySet()).extracting(ScheduledEventKey::type)
                .containsOnly(CLEANUP, ScheduledEventType.DISCONNECT_GRACE);
        assertThat(deadline(restarted, CLEANUP)).isEqualTo(late.plus(TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenFinishedRoom_whenTheServerRestarts_thenItKeepsItsCleanupAndGivesGrace() {
        Room finished = fire(RoomTestData.startedWith(deck(""), "bob"), TURN_TIMEOUT);

        Room restarted = handle(finished, new ServerRestarted());

        assertThat(deadline(restarted, CLEANUP)).isEqualTo(deadline(finished, CLEANUP));
        assertThat(restarted.scheduledEvents()).containsKey(ScheduledEventKey.disconnectGrace("alice"));
        assertThat(restarted.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(GAME_INACTIVITY));
        assertThat(restarted.game()).isEqualTo(finished.game());
    }

    @Test
    void givenFinishedRoomPastItsCleanup_whenTheServerRestarts_thenItClosesQuietly() {
        Room finished = fire(RoomTestData.startedWith(deck(""), "bob"), TURN_TIMEOUT);

        Applied applied = (Applied) outcome(finished, new ServerRestarted(), deadline(finished, CLEANUP));

        assertThat(applied.events()).containsExactly(new RoomClosed(Optional.empty()));
        assertThat(applied.next().scheduledEvents()).isEmpty();
    }

    @Test
    void givenRestartedGame_whenItsSavedTurnTimerFires_thenTheActorIsRemoved() {
        Room restarted = handle(RoomTestData.startedWith(deck(""), "bob", "carol"), new ServerRestarted());

        Applied applied = (Applied) outcome(restarted, firing(restarted, ScheduledEventKey.of(TURN_TIMEOUT)));
        Room fired = applied.next();

        assertThat(applied.events()).containsExactly(new MembershipEnded("bob", "membership-bob"));
        assertThat(fired.members()).extracting(Member::name).containsExactly("alice", "carol");
        assertThat(game(fired).currentPlayer()).map(Player::name).contains("carol");
        assertThat(fired.scheduledEvents()).containsKey(ScheduledEventKey.of(TURN_TIMEOUT));
    }
}
