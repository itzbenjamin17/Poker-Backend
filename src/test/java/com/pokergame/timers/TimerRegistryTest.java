package com.pokergame.timers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.testutil.DeterministicTaskScheduler;
import com.pokergame.testutil.DeterministicTaskScheduler.ScheduledTask;
import com.pokergame.testutil.MutableClock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class TimerRegistryTest {

    private static final String ROOM = "room-1";

    private final MutableClock clock = new MutableClock(1_000_000L);
    private final DeterministicTaskScheduler scheduler = new DeterministicTaskScheduler(clock);
    private final TimerRegistry timers = new TimerRegistry(scheduler);
    private final List<ScheduledEvent> fired = new ArrayList<>();

    @Test
    void givenNoTimers_whenSynced_thenEachEventGetsATimerAtItsTime() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        ScheduledEvent inactivity = createEvent(ScheduledEventType.GAME_INACTIVITY, 90_000, 2);

        timers.sync(ROOM, List.of(turn, inactivity), fired::add);

        assertThat(scheduler.pendingTasks()).extracting(ScheduledTask::startTime)
                .containsExactlyInAnyOrder(turn.at(), inactivity.at());
    }

    @Test
    void givenRunningTimer_whenItsTimeArrives_thenItsEventIsFired() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        timers.sync(ROOM, List.of(turn), fired::add);

        clock.advanceByMillis(59_999);
        scheduler.runDueTasks();
        assertThat(fired).isEmpty();
        clock.advanceByMillis(1);
        scheduler.runDueTasks();

        assertThat(fired).containsExactly(turn);
    }

    @Test
    void givenEventAlreadyPast_whenSynced_thenTheSchedulerFiresItAndSyncDoesNot() {
        ScheduledEvent overdue = createEvent(ScheduledEventType.TURN_TIMEOUT, -5_000, 1);

        timers.sync(ROOM, List.of(overdue), fired::add);
        assertThat(fired).isEmpty();
        scheduler.runDueTasks();

        assertThat(fired).containsExactly(overdue);
    }

    @Test
    void givenRunningTimer_whenSyncedUnchanged_thenItKeepsRunning() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        timers.sync(ROOM, List.of(turn), fired::add);

        timers.sync(ROOM, List.of(turn), fired::add);

        assertThat(scheduler.scheduledTasks()).hasSize(1);
        assertThat(scheduler.pendingCount()).isEqualTo(1);
    }

    @Test
    void givenRunningTimers_whenOneIsNoLongerWanted_thenOnlyThatOneStops() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        ScheduledEvent inactivity = createEvent(ScheduledEventType.GAME_INACTIVITY, 90_000, 2);
        timers.sync(ROOM, List.of(turn, inactivity), fired::add);

        timers.sync(ROOM, List.of(inactivity), fired::add);
        assertThat(scheduler.cancelMayInterrupt(scheduler.scheduledTasks().getFirst())).contains(false);
        scheduler.runAllPending();

        assertThat(fired).containsExactly(inactivity);
    }

    @Test
    void givenRunningTimer_whenItsTimeChanges_thenItIsReplaced() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        ScheduledEvent later = createEvent(ScheduledEventType.TURN_TIMEOUT, 75_000, 1);
        timers.sync(ROOM, List.of(turn), fired::add);

        timers.sync(ROOM, List.of(later), fired::add);
        scheduler.runAllPending();

        assertThat(fired).containsExactly(later);
    }

    @Test
    void givenRunningTimer_whenItsVersionChanges_thenItIsReplaced() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        ScheduledEvent newer = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 2);
        timers.sync(ROOM, List.of(turn), fired::add);

        timers.sync(ROOM, List.of(newer), fired::add);
        scheduler.runAllPending();

        assertThat(fired).containsExactly(newer);
    }

    @Test
    void givenGracesForTwoPlayers_whenOneIsNoLongerWanted_thenTheOtherKeepsRunning() {
        ScheduledEvent alice = createGraceEvent("alice", 30_000, 1);
        ScheduledEvent bob = createGraceEvent("bob", 30_000, 2);
        timers.sync(ROOM, List.of(alice, bob), fired::add);
        assertThat(scheduler.pendingCount()).isEqualTo(2);

        timers.sync(ROOM, List.of(bob), fired::add);
        scheduler.runAllPending();

        assertThat(fired).containsExactly(bob);
    }

    @Test
    void givenTwoRoomsWithTheSameKindOfTimer_whenOneRoomWantsNone_thenTheOtherKeepsRunning() {
        ScheduledEvent first = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        ScheduledEvent second = createEvent(ScheduledEventType.TURN_TIMEOUT, 70_000, 1);
        timers.sync(ROOM, List.of(first), fired::add);
        timers.sync("room-2", List.of(second), fired::add);

        timers.sync(ROOM, List.of(), fired::add);
        scheduler.runAllPending();

        assertThat(fired).containsExactly(second);
    }

    @Test
    void givenTimerThatFired_whenTheSameEventIsStillWanted_thenItStartsAgain() {
        ScheduledEvent overdue = createEvent(ScheduledEventType.TURN_TIMEOUT, -5_000, 1);
        timers.sync(ROOM, List.of(overdue), fired::add);
        scheduler.runDueTasks();

        timers.sync(ROOM, List.of(overdue), fired::add);
        scheduler.runDueTasks();

        assertThat(fired).containsExactly(overdue, overdue);
    }

    @Test
    void givenTimerReplacedWhileItFires_whenItFinishes_thenTheNewTimerIsStillTracked() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 0, 1);
        ScheduledEvent next = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 2);
        timers.sync(ROOM, List.of(turn), _ -> timers.sync(ROOM, List.of(next), fired::add));

        scheduler.runDueTasks();
        timers.sync(ROOM, List.of(), fired::add);

        assertThat(scheduler.scheduledTasks()).hasSize(2);
        assertThat(scheduler.pendingCount()).isZero();
    }

    @Test
    void givenTimerThatFinishesInsideSchedule_whenItsCallbackStartsAReplacement_thenTheReplacementIsStillTracked() {
        ScheduledEvent overdue = createEvent(ScheduledEventType.TURN_TIMEOUT, -5_000, 1);
        ScheduledEvent next = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 2);
        scheduler.onNextSchedule(scheduler::runDueTasks);

        timers.sync(ROOM, List.of(overdue), _ -> timers.sync(ROOM, List.of(next), fired::add));
        assertThat(scheduler.pendingCount()).isEqualTo(1);
        timers.sync(ROOM, List.of(), fired::add);

        assertThat(scheduler.scheduledTasks()).hasSize(2);
        assertThat(scheduler.pendingCount()).isZero();
    }

    @Test
    void givenCallbackThatThrows_whenItsTimerFires_thenNothingEscapesAndTheEventCanStartAgain() {
        ScheduledEvent overdue = createEvent(ScheduledEventType.TURN_TIMEOUT, -5_000, 1);
        timers.sync(ROOM, List.of(overdue), _ -> {
            throw new IllegalStateException("boom");
        });

        assertThatCode(scheduler::runDueTasks).doesNotThrowAnyException();
        timers.sync(ROOM, List.of(overdue), fired::add);
        scheduler.runDueTasks();

        assertThat(fired).containsExactly(overdue);
    }

    @Test
    void givenTimersInTwoRooms_whenAllAreCancelled_thenNothingFires() {
        timers.sync(ROOM, List.of(createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1)), fired::add);
        timers.sync("room-2", List.of(createGraceEvent("alice", 30_000, 1)), fired::add);

        timers.cancelAll();
        scheduler.runAllPending();

        assertThat(fired).isEmpty();
    }

    @Test
    void givenTimerThatIsFiring_whenAllAreCancelled_thenTheOthersStop() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 0, 1);
        ScheduledEvent inactivity = createEvent(ScheduledEventType.GAME_INACTIVITY, 90_000, 2);
        timers.sync(ROOM, List.of(turn, inactivity), _ -> timers.cancelAll());

        assertThatCode(scheduler::runDueTasks).doesNotThrowAnyException();

        assertThat(scheduler.pendingCount()).isZero();
    }

    @Test
    void givenTimerStillBeingScheduled_whenAllAreCancelled_thenItDoesNotFire() {
        scheduler.onNextSchedule(timers::cancelAll);

        timers.sync(ROOM, List.of(createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1)), fired::add);
        scheduler.runAllPending();

        assertThat(fired).isEmpty();
    }

    @Test
    void givenShuttingDownScheduler_whenSynced_thenTheRefusedTimerIsDroppedAndTheOthersStart() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        ScheduledEvent inactivity = createEvent(ScheduledEventType.GAME_INACTIVITY, 90_000, 2);
        scheduler.setRejectNext(true);

        assertThatCode(() -> timers.sync(ROOM, List.of(turn, inactivity), fired::add)).doesNotThrowAnyException();
        scheduler.runAllPending();

        assertThat(fired).containsExactly(inactivity);
    }

    @Test
    void givenRefusedTimer_whenSyncedAgain_thenItStarts() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        scheduler.setRejectNext(true);
        timers.sync(ROOM, List.of(turn), fired::add);

        timers.sync(ROOM, List.of(turn), fired::add);
        scheduler.runAllPending();

        assertThat(fired).containsExactly(turn);
    }

    @Test
    void givenSchedulerThatFails_whenSynced_thenNothingIsThrownAndTheNextSyncStartsTheTimer() {
        ScheduledEvent turn = createEvent(ScheduledEventType.TURN_TIMEOUT, 60_000, 1);
        scheduler.setNextFailure(new IllegalStateException("boom"));

        assertThatCode(() -> timers.sync(ROOM, List.of(turn), fired::add)).doesNotThrowAnyException();
        assertThat(scheduler.pendingCount()).isZero();
        timers.sync(ROOM, List.of(turn), fired::add);

        assertThat(scheduler.pendingCount()).isEqualTo(1);
        scheduler.runAllPending();
        assertThat(fired).containsExactly(turn);
    }

    private ScheduledEvent createGraceEvent(String playerName, long delayMs, long version) {
        Instant at = clock.instant().plusMillis(delayMs);
        return new ScheduledEvent(ScheduledEventType.DISCONNECT_GRACE, at, version, Optional.of(playerName));
    }

    private ScheduledEvent createEvent(ScheduledEventType type, long delayMs, long version) {
        Instant at = clock.instant().plusMillis(delayMs);
        return new ScheduledEvent(type, at, version, Optional.empty());
    }
}
