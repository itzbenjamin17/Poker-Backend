package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.DISCONNECT_GRACE;
import static com.pokergame.runtime.RuntimeTestData.GAME_END_DISPLAY;
import static com.pokergame.runtime.RuntimeTestData.LOBBY_INACTIVITY;
import static com.pokergame.runtime.RuntimeTestData.TIMINGS;
import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.pokergame.persistence.PersistenceException;
import com.pokergame.room.GameEnd;
import com.pokergame.room.GameEndReason;
import com.pokergame.room.LobbyPhase;
import com.pokergame.room.Member;
import com.pokergame.room.PlayerAction;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.runtime.RuntimeTestData.HeadsUp;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import com.pokergame.views.PublicGameStateResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Bringing saved rooms back when the server starts, through {@link RoomService#start()}: the live rooms, the name
 * index, the restart rule, quarantine, and the recovery flag.
 */
@Tag("unit")
class RoomServiceStartupTest {

    private static final Duration DOWNTIME = Duration.ofSeconds(5);

    private final TestRuntime before = buildRuntime();

    @Test
    void givenSavedLobby_whenTheServerStarts_thenTheRoomIsLiveAndFoundByNameWithItsMembers() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = before.join(alice.roomId(), "bob");
        TestRuntime after = before.restartAfter(DOWNTIME);

        after.service().start();

        assertThat(after.service().findRoomId("friday night")).contains(alice.roomId());
        assertThat(requireOk(after.service().readRoom(alice.roomId(), bob)).players())
                .extracting(player -> player.name())
                .containsExactly("alice", "bob");
    }

    @Test
    void givenSavedGame_whenTheServerStarts_thenEveryoneIsDisconnectedWithAFreshGraceAndItsTimersRunAgain() {
        HeadsUp players = before.startHeadsUp("Friday Night");
        String roomId = players.alice().roomId();
        before.service().onSocketConnected(players.alice(), "alice-tab-1");
        before.service().onSocketConnected(players.bob(), "bob-tab-1");
        Instant gameDeadline = before.timers().findRunning(roomId, ScheduledEventType.GAME_INACTIVITY)
                .orElseThrow().at();
        Instant turnDeadline = before.timers().findRunning(roomId, ScheduledEventType.TURN_TIMEOUT)
                .orElseThrow().at();
        TestRuntime after = before.restartAfter(DOWNTIME);
        Instant restartedAt = after.clock().instant();

        after.service().start();

        assertThat(after.disk().findSaved(roomId).orElseThrow().members())
                .extracting(Member::name, Member::connected)
                .containsExactly(tuple("alice", false), tuple("bob", false));
        assertThat(after.timers().getRunning(roomId))
                .filteredOn(event -> event.type() == ScheduledEventType.DISCONNECT_GRACE)
                .extracting(event -> event.playerName().orElseThrow(), ScheduledEvent::at)
                .containsExactlyInAnyOrder(
                        tuple("alice", restartedAt.plus(DISCONNECT_GRACE)),
                        tuple("bob", restartedAt.plus(DISCONNECT_GRACE)));
        assertThat(after.timers().findRunning(roomId, ScheduledEventType.TURN_TIMEOUT))
                .map(ScheduledEvent::at)
                .contains(turnDeadline);
        assertThat(after.timers().findRunning(roomId, ScheduledEventType.GAME_INACTIVITY))
                .map(ScheduledEvent::at)
                .contains(gameDeadline);
    }

    @Test
    void givenRestartedGame_whenBothPlayersOpenATab_thenThePlayerToActCanActOnTheSavedHand() {
        HeadsUp players = before.startHeadsUp("Friday Night");
        String roomId = players.alice().roomId();
        PublicGameStateResponse saved = requireOk(before.service().readPublicState(roomId, players.alice()));
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.service().start();

        after.service().onSocketConnected(players.alice(), "alice-tab-1");
        after.service().onSocketConnected(players.bob(), "bob-tab-1");
        Caller.Player actor = after.findPlayerToAct(players);
        Result<?> acted = after.service().submit(roomId, actor,
                new RoomCommand.PlayerActed(actor.name(), PlayerAction.CALL, 0));

        requireOk(acted);
        PublicGameStateResponse now = requireOk(after.service().readPublicState(roomId, players.alice()));
        assertThat(now.handNumber()).isEqualTo(saved.handNumber());
        assertThat(now.stateRevision()).isGreaterThan(saved.stateRevision());
        assertThat(after.timers().findRunningGrace(roomId, "alice")).isEmpty();
        assertThat(after.timers().findRunningGrace(roomId, "bob")).isEmpty();
    }

    @Test
    void givenRestartedGame_whenTheTurnTimerFires_thenThePlayerToActIsTakenOut() {
        HeadsUp players = before.startHeadsUp("Friday Night");
        String roomId = players.alice().roomId();
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.service().start();

        after.timers().fire(roomId, ScheduledEventType.TURN_TIMEOUT);

        Room room = after.disk().findSaved(roomId).orElseThrow();
        assertThat(room.phase()).isEqualTo(LobbyPhase.FINISHED);
        GameEnd gameEnd = room.game().orElseThrow().gameEnd().orElseThrow();
        assertThat(gameEnd.forfeit()).isTrue();
        assertThat(gameEnd.reason()).contains(GameEndReason.TURN_TIMEOUT);
    }

    @Test
    void givenSavedFinishedGameInItsReview_whenTheServerStarts_thenItsCleanupTimerRunsAgainAndItsNameStaysFree() {
        Caller.Player alice = before.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);
        Instant cleanupAt = before.timers().findRunning(alice.roomId(), ScheduledEventType.CLEANUP)
                .orElseThrow().at();
        TestRuntime after = before.restartAfter(DOWNTIME);

        after.service().start();

        assertThat(after.service().findRoomId("Friday Night")).isEmpty();
        assertThat(after.timers().findRunning(alice.roomId(), ScheduledEventType.CLEANUP))
                .map(ScheduledEvent::at)
                .contains(cleanupAt);
        assertThat(after.timers().findRunning(alice.roomId(), ScheduledEventType.GAME_INACTIVITY)).isEmpty();
        requireOk(after.service().readGameEndReview(alice.roomId(), alice));
    }

    @Test
    void givenRestartedFinishedGame_whenItsCleanupTimerFires_thenTheRoomIsDeleted() {
        Caller.Player alice = before.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.service().start();
        after.advance(GAME_END_DISPLAY);

        after.timers().fire(alice.roomId(), ScheduledEventType.CLEANUP);

        assertThat(after.disk().wasDeleted(alice.roomId())).isTrue();
        assertRejected(after.service().readRoom(alice.roomId(), alice), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenSavedFinishedGameWhoseReviewEndedDuringDowntime_whenTheServerStarts_thenTheRoomIsDeleted() {
        Caller.Player alice = before.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);
        TestRuntime after = before.restartAfter(GAME_END_DISPLAY);

        after.service().start();

        assertThat(after.disk().wasDeleted(alice.roomId())).isTrue();
        assertThat(after.timers().getRunning(alice.roomId())).isEmpty();
        assertRejected(after.service().readRoom(alice.roomId(), alice), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenSavedLobbyWhoseInactivityDeadlinePassedDuringDowntime_whenTheServerStarts_thenTheLobbyIsDeleted() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(LOBBY_INACTIVITY);

        after.service().start();

        assertThat(after.disk().wasDeleted(alice.roomId())).isTrue();
        assertThat(after.service().findRoomId("Friday Night")).isEmpty();
        assertThat(after.timers().getRunning(alice.roomId())).isEmpty();
    }

    @Test
    void givenSavedLobbyBeforeItsInactivityDeadline_whenTheServerStarts_thenItsLobbyTimerRunsAtTheSavedDeadline() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        Instant deadline = before.timers().findRunning(alice.roomId(), ScheduledEventType.LOBBY_INACTIVITY)
                .orElseThrow().at();
        TestRuntime after = before.restartAfter(LOBBY_INACTIVITY.minusSeconds(1));

        after.service().start();

        assertThat(after.disk().wasDeleted(alice.roomId())).isFalse();
        assertThat(after.timers().findRunning(alice.roomId(), ScheduledEventType.LOBBY_INACTIVITY))
                .map(ScheduledEvent::at)
                .contains(deadline);
    }

    @Test
    void givenExpiredLobbyWhoseDeleteFails_whenTheServerStarts_thenRecoveryFinishesWithTheRoomLeftUnsaved() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(LOBBY_INACTIVITY);
        after.faults().failWrites();

        after.service().start();

        assertThat(after.service().isRecoveryFinished()).isTrue();
        assertThat(after.disk().wasQuarantined(alice.roomId())).isFalse();
        assertThat(after.faults().unsavedRoomIds()).containsExactly(alice.roomId());
        assertThat(after.timers().getRunning(alice.roomId())).isEmpty();
        assertThat(after.service().findRoomId("Friday Night")).isEmpty();
        assertRejected(after.service().readRoom(alice.roomId(), alice), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenExpiredLobbyWhoseDeleteFailedAtStartup_whenTheRetryRunsAfterTheStoreHeals_thenTheRoomIsDeleted() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(LOBBY_INACTIVITY);
        after.faults().failWrites();
        after.service().start();
        after.faults().healWrites();

        after.service().retryUnsavedRooms();

        assertThat(after.disk().wasDeleted(alice.roomId())).isTrue();
    }

    @Test
    void givenTwoSavedOpenRoomsWithTheSameName_whenTheServerStarts_thenTheFirstLoadedKeepsTheName() {
        Caller.Player firstPlayer = before.createRoom(buildSettings("Friday Night"));
        TestRuntime elsewhere = buildRuntime();
        Caller.Player secondPlayer = elsewhere.createRoom(buildSettings("FRIDAY NIGHT"));
        before.disk().save(secondPlayer.roomId(), elsewhere.disk().findSaved(secondPlayer.roomId()).orElseThrow());
        List<String> loadOrder = sortInLoadOrder(firstPlayer.roomId(), secondPlayer.roomId());
        Caller.Player secondLoaded = loadOrder.get(1).equals(firstPlayer.roomId()) ? firstPlayer : secondPlayer;
        TestRuntime after = before.restartAfter(DOWNTIME);

        after.service().start();

        assertThat(after.service().findRoomId("friday night")).contains(loadOrder.get(0));
        assertThat(after.disk().findSaved(loadOrder.get(1))).isPresent();
        assertThat(requireOk(after.service().readRoom(loadOrder.get(1), secondLoaded)).roomName())
                .isEqualToIgnoringCase("Friday Night");
    }

    @Test
    void givenTwoSavedRoomsWithTheSameNameWhereTheFirstFailsToRestart_whenTheServerStarts_thenTheOtherKeepsTheName() {
        String first = before.createRoom(buildSettings("Friday Night")).roomId();
        TestRuntime elsewhere = buildRuntime();
        String second = elsewhere.createRoom(buildSettings("FRIDAY NIGHT")).roomId();
        before.disk().save(second, elsewhere.disk().findSaved(second).orElseThrow());
        List<String> loadOrder = sortInLoadOrder(first, second);
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.decks().failNextShuffle();

        after.service().start();

        assertThat(after.disk().wasQuarantined(loadOrder.get(0))).isTrue();
        assertThat(after.service().findRoomId("friday night")).contains(loadOrder.get(1));
    }

    @Test
    void givenRoomThatFailsToRestart_whenTheServerStarts_thenItIsQuarantinedAndTheOtherRoomComesBack() {
        String roomA = before.createRoom(buildSettings("Friday Night")).roomId();
        String roomB = before.createRoom("carol", buildSettings("Saturday Night")).roomId();
        List<String> loadOrder = sortInLoadOrder(roomA, roomB);
        String failing = loadOrder.get(0);
        String healthy = loadOrder.get(1);
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.decks().failNextShuffle();

        after.service().start();

        assertThat(after.disk().wasQuarantined(failing)).isTrue();
        assertThat(after.disk().wasQuarantined(healthy)).isFalse();
        assertThat(after.timers().getRunning(failing)).isEmpty();
        assertThat(after.timers().getRunning(healthy)).isNotEmpty();
        assertThat(after.service().isRecoveryFinished()).isTrue();
    }

    @Test
    void givenRoomThatFailsToRestartAndQuarantineFails_whenTheServerStarts_thenRecoveryFinishesAndTheRoomIsRemovedFromMemory() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        Caller.Player carol = before.createRoom("carol", buildSettings("Saturday Night"));
        List<String> loadOrder = sortInLoadOrder(alice.roomId(), carol.roomId());
        Caller.Player failing = loadOrder.get(0).equals(alice.roomId()) ? alice : carol;
        Caller.Player healthy = loadOrder.get(0).equals(alice.roomId()) ? carol : alice;
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.decks().failNextShuffle();
        after.faults().failQuarantine();

        after.service().start();

        assertThat(after.service().isRecoveryFinished()).isTrue();
        assertRejected(after.service().readRoom(failing.roomId(), failing), RejectionCode.ROOM_NOT_FOUND);
        assertThat(after.service().findRoomId(loadOrder.get(0).equals(alice.roomId()) ? "Friday Night" : "Saturday Night"))
                .isEmpty();
        requireOk(after.service().readRoom(healthy.roomId(), healthy));
        assertThat(after.timers().getRunning(healthy.roomId())).isNotEmpty();
    }

    @Test
    void givenPublisherFailingDuringRestart_whenTheServerStarts_thenTheRoomRecoversWithoutQuarantine() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.publisher().failSends();

        after.service().start();

        assertThat(after.disk().wasQuarantined(alice.roomId())).isFalse();
        requireOk(after.service().readRoom(alice.roomId(), alice));
        assertThat(after.timers().getRunning(alice.roomId())).isNotEmpty();
    }

    @Test
    void givenRoomThatFailsToRestart_whenTheServerStarts_thenItsNameIsFree() {
        before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.decks().failNextShuffle();

        after.service().start();

        assertThat(after.service().findRoomId("Friday Night")).isEmpty();
    }

    @Test
    void givenRoomThatFailedToRestart_whenAMemberReadsIt_thenRoomNotFound() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.decks().failNextShuffle();
        after.service().start();

        assertRejected(after.service().readRoom(alice.roomId(), alice), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenRoomThatFailedToRestart_whenSomeoneCreatesARoomWithItsName_thenItIsCreated() {
        before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.decks().failNextShuffle();
        after.service().start();

        requireOk(after.service().create(buildSettings("Friday Night"), "dave"));
    }

    @Test
    void givenSavedRoomsThatCannotBeLoaded_whenTheServerStarts_thenStartupStopsAndRecoveryNeverFinishes() {
        before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.faults().failLoads();

        assertThatThrownBy(() -> after.service().start()).isInstanceOf(PersistenceException.class);

        assertThat(after.service().isRecoveryFinished()).isFalse();
        assertThat(after.service().isRunning()).isFalse();
    }

    @Test
    void givenServerNotStartedYet_whenAskingWhetherRecoveryFinished_thenNo() {
        before.createRoom(buildSettings("Friday Night"));
        TestRuntime after = before.restartAfter(DOWNTIME);

        assertThat(after.service().isRecoveryFinished()).isFalse();
        assertThat(after.service().isRunning()).isFalse();
    }

    @Test
    void givenNothingSaved_whenTheServerStarts_thenRecoveryFinishes() {
        TestRuntime after = before.restartAfter(DOWNTIME);

        after.service().start();

        assertThat(after.service().isRecoveryFinished()).isTrue();
        assertThat(after.service().isRunning()).isTrue();
    }

    @Test
    void givenRestartedLobby_whenAMembersFirstTabOpens_thenTheyAreConnectedAndTheirGraceStops() {
        Caller.Player alice = before.createRoom(buildSettings("Friday Night"));
        before.service().onSocketConnected(alice, "alice-tab-1");
        TestRuntime after = before.restartAfter(DOWNTIME);
        after.service().start();

        after.service().onSocketConnected(alice, "alice-tab-1");

        assertThat(after.disk().findSaved(alice.roomId()).orElseThrow().members())
                .extracting(Member::connected)
                .containsExactly(true);
        assertThat(after.timers().findRunningGrace(alice.roomId(), "alice")).isEmpty();
    }

    private void finishByInactivity(Caller.Player player) {
        before.advance(TIMINGS.gameInactivityAllowance());
        before.timers().fire(player.roomId(), ScheduledEventType.GAME_INACTIVITY);
    }

    // The store loads rooms in room id order, so the restart reaches them in this order.
    private static List<String> sortInLoadOrder(String... roomIds) {
        return Stream.of(roomIds).sorted().toList();
    }
}
