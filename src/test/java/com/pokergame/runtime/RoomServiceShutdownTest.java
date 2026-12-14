package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.LOBBY_INACTIVITY;
import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.LobbyPhase;
import com.pokergame.room.Member;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Shutting down through {@link RoomService#stop()}: new work is refused or ignored, every timer stops, and each unsaved
 * room is written one last time.
 */
@Tag("unit")
class RoomServiceShutdownTest {

    private final TestRuntime runtime = buildRuntime();
    private final RoomService service = runtime.service();

    @Test
    void givenUnsavedRoom_whenShuttingDown_thenItsLatestStateIsSavedOneLastTime() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        runtime.faults().healWrites();

        service.stop();

        assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().members())
                .extracting(Member::name)
                .containsExactly("alice", "bob");
        assertThat(runtime.faults().unsavedRoomIds()).isEmpty();
    }

    @Test
    void givenClosedRoomWhoseDeleteFailed_whenShuttingDown_thenItIsDeleted() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        requireOk(service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("alice")));
        runtime.faults().healWrites();

        service.stop();

        assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
    }

    @Test
    void givenUnsavedLiveRoomAndUnsavedClosedRoom_whenShuttingDown_thenOneIsSavedAndOneIsDeleted() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player carol = runtime.createRoom("carol", buildSettings("Saturday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        requireOk(service.submit(carol.roomId(), carol, new RoomCommand.LeaveRoom("carol")));
        runtime.faults().healWrites();

        service.stop();

        assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().members())
                .extracting(Member::name)
                .containsExactly("alice", "bob");
        assertThat(runtime.disk().wasDeleted(carol.roomId())).isTrue();
        assertThat(runtime.faults().unsavedRoomIds()).isEmpty();
    }

    @Test
    void givenInFlightCommandHoldingRoomLock_whenShuttingDown_thenStopWaitsUntilTheCommandFinishes() throws Exception {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.join(alice.roomId(), "bob");
        CountDownLatch inCommand = new CountDownLatch(1);
        CountDownLatch releaseCommand = new CountDownLatch(1);
        runtime.decks().blockNextShuffle(inCommand, releaseCommand);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> commandFuture = pool.submit(() -> requireOk(
                    service.submit(alice.roomId(), alice, new RoomCommand.StartGame("alice"))));
            assertThat(inCommand.await(2, TimeUnit.SECONDS)).isTrue();

            Future<?> stopFuture = pool.submit((Runnable) service::stop);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (true) {
                try {
                    service.create(buildSettings("Probe"), "dave");
                    if (System.nanoTime() > deadline) {
                        throw new AssertionError("stop() did not set shuttingDown in time");
                    }
                    Thread.onSpinWait();
                } catch (ServerShuttingDownException expected) {
                    break;
                }
            }

            assertThat(runtime.timers().wasCancelled()).isFalse();
            assertThat(stopFuture.isDone()).isFalse();

            releaseCommand.countDown();
            commandFuture.get(2, TimeUnit.SECONDS);
            stopFuture.get(2, TimeUnit.SECONDS);
        } finally {
            releaseCommand.countDown();
        }

        assertThat(runtime.timers().wasCancelled()).isTrue();
        assertThat(service.isRunning()).isFalse();
        assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().phase()).isEqualTo(LobbyPhase.IN_GAME);
    }

    @Test
    void givenSavedRooms_whenShuttingDown_thenOnlyUnsavedRoomsAreWritten() {
        service.start();
        runtime.createRoom(buildSettings("Friday Night"));
        int writes = runtime.faults().getWriteCount();

        service.stop();

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
    }

    @Test
    void givenRunningTimers_whenShuttingDown_thenEveryTimerIsStopped() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));

        service.stop();

        assertThat(runtime.timers().wasCancelled()).isTrue();
        assertThat(runtime.timers().getRunning(alice.roomId())).isEmpty();
        assertThat(service.isRunning()).isFalse();
    }

    @Test
    void givenShutdownBegun_whenAPlayersLastTabCloses_thenTheyStayConnectedAndNoGraceStarts() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        int writes = runtime.faults().getWriteCount();
        runtime.publisher().clear();
        service.stop();

        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "alice")).isEmpty();
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenShutdownBegun_whenAPlayersFirstTabOpens_thenNothingChanges() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        int writes = runtime.faults().getWriteCount();
        runtime.publisher().clear();
        service.stop();

        Result<Void> result = service.onSocketConnected(alice, "alice-tab-1");

        assertThat(result).isEqualTo(new Result.Ok<Void>(null));
        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenShutdownBegun_whenATimerFires_thenNothingChanges() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        int writes = runtime.faults().getWriteCount();
        ScheduledEvent lobbyTimer = runtime.timers().findRunning(alice.roomId(), ScheduledEventType.LOBBY_INACTIVITY)
                .orElseThrow();
        runtime.publisher().clear();
        service.stop();
        runtime.advance(LOBBY_INACTIVITY);

        runtime.timers().fire(alice.roomId(), lobbyTimer);

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.disk().wasDeleted(alice.roomId())).isFalse();
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenShutdownBegun_whenAPlayerSubmitsACommand_thenServerShuttingDownAndNothingIsSavedOrSent() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        int writes = runtime.faults().getWriteCount();
        runtime.publisher().clear();
        service.stop();

        assertThatThrownBy(() -> service.submit(alice.roomId(), bob, new RoomCommand.LeaveRoom("bob")))
                .isInstanceOf(ServerShuttingDownException.class);

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.publisher().getSent()).isEqualTo(List.of());
    }

    @Test
    void givenShutdownBegun_whenAMemberReadsAnExpiredLobby_thenRoomExpiredAndTheLobbyStaysSaved() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        int writes = runtime.faults().getWriteCount();
        runtime.advance(LOBBY_INACTIVITY);
        runtime.publisher().clear();
        service.stop();

        Result<?> result = service.readRoom(alice.roomId(), alice);

        assertRejected(result, RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.publisher().getSent()).isEqualTo(List.of());
    }

    @Test
    void givenShutdownBegun_whenCreatingARoom_thenServerShuttingDown() {
        service.start();
        service.stop();

        assertThatThrownBy(() -> service.create(buildSettings("Saturday Night"), "carol"))
                .isInstanceOf(ServerShuttingDownException.class);
    }

    @Test
    void givenShutdownBegun_whenJoiningARoom_thenServerShuttingDown() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.stop();

        assertThatThrownBy(() -> service.join(alice.roomId(), "dave", false))
                .isInstanceOf(ServerShuttingDownException.class);
    }

    @Test
    void givenShutdownBegun_whenFindingAPasswordHash_thenServerShuttingDown() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.stop();

        assertThatThrownBy(() -> service.findPasswordHash(alice.roomId()))
                .isInstanceOf(ServerShuttingDownException.class);
    }

    @Test
    void givenStoppedRuntime_whenStartingAgain_thenItRefusesToStart() {
        service.start();
        service.stop();

        assertThatThrownBy(service::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The runtime cannot start again after it stops.");
        assertThat(service.isRunning()).isFalse();
    }
}
