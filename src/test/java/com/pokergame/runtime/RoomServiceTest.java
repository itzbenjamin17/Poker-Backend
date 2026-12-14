package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.DISCONNECT_GRACE;
import static com.pokergame.runtime.RuntimeTestData.LOBBY_INACTIVITY;
import static com.pokergame.runtime.RuntimeTestData.PASSWORD_HASH;
import static com.pokergame.runtime.RuntimeTestData.START;
import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static com.pokergame.runtime.RuntimeTestData.buildSettingsWithPassword;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.pokergame.room.ClosedReason;
import com.pokergame.room.DomainEvent;
import com.pokergame.room.Member;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.RoomSettings;
import com.pokergame.room.RoomTimings;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import com.pokergame.views.RoomDataResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Creating, finding and joining rooms, and the membership check, through
 * {@link RoomService}.
 */
@Tag("unit")
class RoomServiceTest {

    private static final long DISCONNECT_GRACE_MS = 121_000;
    private static final long LOBBY_INACTIVITY_MS = 1_801_000;
    private static final RoomSettings BROKEN_SETTINGS = new RoomSettings("Friday Night", 10, 5, 6, 200,
            Optional.empty());

    private final TestRuntime runtime = buildRuntime();
    private final RoomService service = runtime.service();

    @Test
    void givenValidSettings_whenCreating_thenHostIsTheOnlyMemberAndTheRoomIsSavedWithItsTimersRunning() {
        CreatedRoom created = requireOk(service.create(buildSettings("Friday Night"), "alice"));

        Room saved = runtime.disk().findSaved(created.roomId()).orElseThrow();
        assertThat(saved.host()).isEqualTo("alice");
        assertThat(saved.members())
                .extracting(Member::name, Member::membershipId)
                .containsExactly(tuple("alice", created.hostMembershipId()));
        assertThat(runtime.timers().getRunning(created.roomId()))
                .extracting(ScheduledEvent::type, ScheduledEvent::at)
                .containsExactlyInAnyOrder(
                        tuple(ScheduledEventType.LOBBY_INACTIVITY, START.plus(LOBBY_INACTIVITY)),
                        tuple(ScheduledEventType.DISCONNECT_GRACE, START.plus(DISCONNECT_GRACE)));
        RoomDataResponse roomData = runtime.publisher().getLastSent().broadcasts().roomData().orElseThrow();
        assertThat(roomData.roomName()).isEqualTo("Friday Night");
        assertThat(runtime.publisher().getLastSent().broadcasts().publicState()).isEmpty();
        assertThat(runtime.publisher().getLastSent().broadcasts().privateStates()).isEqualTo(List.of());
    }

    @Test
    void givenAnOpenRoom_whenCreatingOneWithTheSameNameInAnotherCase_thenRoomNameTaken() {
        runtime.createRoom(buildSettings("Friday Night"));

        Result<CreatedRoom> result = service.create(buildSettings("FRIDAY night"), "bob");

        assertRejected(result, RejectionCode.ROOM_NAME_TAKEN);
    }

    @Test
    void givenAnOpenRoom_whenCreatingOneWithTheSameName_thenNothingIsSavedOrSentForIt() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        int writes = runtime.faults().getWriteCount();
        int sends = runtime.publisher().getSent().size();

        service.create(buildSettings("Friday Night"), "bob");

        assertThat(service.findRoomId("Friday Night")).contains(alice.roomId());
        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.publisher().getSent()).hasSize(sends);
    }

    @Test
    void givenSettingsThatBreakAGameRule_whenCreating_thenInvalidRoomSettingsAndNothingIsSent() {
        Result<CreatedRoom> result = service.create(BROKEN_SETTINGS, "alice");

        assertRejected(result, RejectionCode.INVALID_ROOM_SETTINGS);
        assertThat(service.findRoomId("Friday Night")).isEmpty();
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenACreationRefusedForItsSettings_whenCreatingWithTheSameName_thenTheNameIsFreeAgain() {
        service.create(BROKEN_SETTINGS, "alice");

        Result<CreatedRoom> result = service.create(buildSettings("Friday Night"), "alice");

        assertThat(result).isInstanceOf(Result.Ok.class);
    }

    @Test
    void givenManyCallersCreatingTheSameNameAtOnce_whenCreating_thenExactlyOneRoomIsCreated() throws Exception {
        List<Result<CreatedRoom>> results = runConcurrently(8,
                i -> service.create(buildSettings("Friday Night"), "host" + i));

        assertThat(results).filteredOn(Result.Ok.class::isInstance).hasSize(1);
        assertThat(results).filteredOn(Result.Refused.class::isInstance)
                .allSatisfy(result -> assertThat(((Result.Refused<?>) result).code())
                        .isEqualTo(RejectionCode.ROOM_NAME_TAKEN));
    }

    @Test
    void givenMoreJoinersThanSeatsAtOnce_whenJoining_thenOnlyTheFreeSeatsAreTaken() throws Exception {
        Caller.Player alice = runtime.createRoom(new RoomSettings("Friday Night", 3, 5, 10, 200, Optional.empty()));

        List<Result<Joined>> results = runConcurrently(8,
                i -> service.join(alice.roomId(), "player" + i, false));

        assertThat(results).filteredOn(Result.Ok.class::isInstance).hasSize(2);
        assertThat(results).filteredOn(Result.Refused.class::isInstance)
                .allSatisfy(result -> assertThat(((Result.Refused<?>) result).code())
                        .isEqualTo(RejectionCode.ROOM_FULL));
        assertThat(requireOk(service.readRoom(alice.roomId(), alice)).players()).hasSize(3);
    }

    @Test
    void givenAnOpenRoom_whenFindingItsNameInAnotherCase_thenItsRoomId() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));

        assertThat(service.findRoomId("friday NIGHT")).contains(alice.roomId());
    }

    @Test
    void givenNoRoomWithTheName_whenFindingIt_thenEmpty() {
        runtime.createRoom(buildSettings("Friday Night"));

        assertThat(service.findRoomId("Saturday")).isEmpty();
    }

    @Test
    void givenALobby_whenJoining_thenTheJoinerIsAMemberWithANewMembershipAndTheRoomViewIsSent() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));

        Joined joined = requireOk(service.join(alice.roomId(), "bob", false));

        assertThat(joined.membershipId()).isNotBlank().isNotEqualTo(alice.membershipId());
        assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().members())
                .extracting(Member::name, Member::membershipId)
                .containsExactly(tuple("alice", alice.membershipId()), tuple("bob", joined.membershipId()));
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "bob").orElseThrow().at())
                .isEqualTo(START.plus(DISCONNECT_GRACE));
        assertThat(runtime.publisher().getLastSent().broadcasts().roomData().orElseThrow().players())
                .extracting(RoomDataResponse.RoomPlayer::name)
                .containsExactly("alice", "bob");
    }

    @Test
    void givenARoomWithAPassword_whenFindingItsPasswordHash_thenTheRoomsHash() {
        Caller.Player alice = runtime.createRoom(buildSettingsWithPassword("Friday Night"));

        assertThat(requireOk(service.findPasswordHash(alice.roomId()))).contains(PASSWORD_HASH);
    }

    @Test
    void givenARoomWithoutAPassword_whenFindingItsPasswordHash_thenEmpty() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));

        assertThat(requireOk(service.findPasswordHash(alice.roomId()))).isEmpty();
    }

    @Test
    void givenARoomWithAPassword_whenJoiningWithAWrongOne_thenWrongPasswordAndNoNewMember() {
        Caller.Player alice = runtime.createRoom(buildSettingsWithPassword("Friday Night"));

        Result<Joined> result = service.join(alice.roomId(), "bob", false);

        assertRejected(result, RejectionCode.WRONG_PASSWORD);
        assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().members()).hasSize(1);
    }

    @Test
    void givenARoomWithAPassword_whenJoiningWithTheRightOne_thenJoined() {
        Caller.Player alice = runtime.createRoom(buildSettingsWithPassword("Friday Night"));

        Result<Joined> result = service.join(alice.roomId(), "bob", true);

        assertThat(result).isInstanceOf(Result.Ok.class);
    }

    @Test
    void givenNoSuchRoom_whenFindingItsPasswordHashOrJoining_thenRoomNotFound() {
        assertRejected(service.findPasswordHash("no-such-room"), RejectionCode.ROOM_NOT_FOUND);
        assertRejected(service.join("no-such-room", "bob", true), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenAStartedGame_whenFindingItsPasswordHashOrJoiningWithTheRightPassword_thenGameAlreadyStarted() {
        Caller.Player alice = runtime.createRoom(buildSettingsWithPassword("Friday Night"));
        requireOk(service.join(alice.roomId(), "bob", true));
        requireOk(service.submit(alice.roomId(), alice, new RoomCommand.StartGame("alice")));

        assertRejected(service.findPasswordHash(alice.roomId()), RejectionCode.GAME_ALREADY_STARTED);
        assertRejected(service.join(alice.roomId(), "carol", true), RejectionCode.GAME_ALREADY_STARTED);
    }

    @Test
    void givenALobbyPastItsInactivityDeadline_whenFindingItsPasswordHash_thenRoomExpiredAndTheLobbyCloses() {
        Caller.Player alice = runtime.createRoom(buildSettingsWithPassword("Friday Night"));
        runtime.advance(LOBBY_INACTIVITY);

        assertRejected(service.findPasswordHash(alice.roomId()), RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
        assertThat(service.findRoomId("Friday Night")).isEmpty();
    }

    @Test
    void givenALobbyPastItsInactivityDeadline_whenJoining_thenRoomExpiredAndTheLobbyCloses() {
        Caller.Player alice = runtime.createRoom(buildSettingsWithPassword("Friday Night"));
        runtime.advance(LOBBY_INACTIVITY);
        Caller.Player carol = runtime.createRoom("carol", buildSettings("Saturday"));

        Result<Joined> result = service.join(alice.roomId(), "bob", true);

        assertRejected(result, RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
        assertThat(runtime.timers().getRunning(alice.roomId())).isEmpty();
        assertThat(service.findRoomId("Friday Night")).isEmpty();
        assertThat(service.findRoomId("Saturday")).contains(carol.roomId());
        assertThat(runtime.publisher().getLastSent().broadcasts().roomData().orElseThrow().closedReason())
                .isEqualTo("INACTIVITY");
        assertThat(runtime.publisher().getLastSent().events())
                .containsExactly(new DomainEvent.RoomClosed(Optional.of(ClosedReason.INACTIVITY)));
        assertRejected(service.readRoom(alice.roomId(), alice), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenSendingFails_whenJoining_thenTheJoinStillCounts() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.publisher().failSends();

        Result<Joined> result = service.join(alice.roomId(), "bob", false);

        assertThat(result).isInstanceOf(Result.Ok.class);
        assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().members())
                .extracting(Member::name)
                .containsExactly("alice", "bob");
        assertThat(requireOk(service.readRoom(alice.roomId(), alice)).players()).hasSize(2);
    }

    @Test
    void givenTheConfiguredLobbyInactivity_whenItHasNotPassed_thenTheLobbyIsStillOpenToJoin() {
        TestRuntime configured = buildRuntime(buildConfiguredTimings());
        Caller.Player alice = configured.createRoom(buildSettings("Friday Night"));
        configured.advance(Duration.ofMillis(LOBBY_INACTIVITY_MS - 1));

        assertThat(configured.service().join(alice.roomId(), "bob", false)).isInstanceOf(Result.Ok.class);
    }

    @Test
    void givenTheConfiguredLobbyInactivity_whenItHasPassedWithoutAJoin_thenTheLobbyExpires() {
        TestRuntime configured = buildRuntime(buildConfiguredTimings());
        Caller.Player alice = configured.createRoom(buildSettings("Friday Night"));
        configured.advance(Duration.ofMillis(LOBBY_INACTIVITY_MS));

        assertRejected(configured.service().join(alice.roomId(), "bob", false), RejectionCode.ROOM_EXPIRED);
    }

    @Test
    void givenTheConfiguredDisconnectGrace_whenAPlayerJoins_thenTheirGraceRunsForThatLong() {
        TestRuntime configured = buildRuntime(buildConfiguredTimings());
        Caller.Player alice = configured.createRoom(buildSettings("Friday Night"));

        configured.join(alice.roomId(), "bob");

        assertThat(configured.timers().findRunningGrace(alice.roomId(), "bob").orElseThrow().at())
                .isEqualTo(START.plusMillis(DISCONNECT_GRACE_MS));
    }

    @Test
    void givenTimingProperties_whenBuildingRoomTimings_thenEveryDurationMatches() {
        RoomTimings timings = buildConfiguredTimings();

        assertThat(timings.gameEndDisplayDelay()).isEqualTo(Duration.ofMillis(21_000));
        assertThat(timings.roundEndDisplayDelay()).isEqualTo(Duration.ofMillis(1_000));
        assertThat(timings.readyCountdown()).isEqualTo(Duration.ofMillis(31_000));
        assertThat(timings.turnAllowance()).isEqualTo(Duration.ofMillis(61_000));
        assertThat(timings.autoAdvanceStepDelay()).isEqualTo(Duration.ofMillis(4_100));
        assertThat(timings.finalShowdownDisplayDelay()).isEqualTo(Duration.ofMillis(6_100));
        assertThat(timings.gameInactivityAllowance()).isEqualTo(Duration.ofMillis(901_000));
        assertThat(timings.disconnectGracePeriod()).isEqualTo(Duration.ofMillis(DISCONNECT_GRACE_MS));
        assertThat(timings.lobbyInactivity()).isEqualTo(Duration.ofMillis(LOBBY_INACTIVITY_MS));
    }

    @Test
    void givenACurrentMember_whenCheckingMembership_thenOk() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));

        assertThat(service.checkMembership(alice.roomId(), alice)).isEqualTo(new Result.Ok<Void>(null));
    }

    @Test
    void givenAMembershipThatEnded_whenCheckingMembership_thenMembershipEnded() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        requireOk(service.submit(alice.roomId(), bob, new RoomCommand.LeaveRoom("bob")));
        Caller.Player rejoinedBob = runtime.join(alice.roomId(), "bob");

        assertRejected(service.checkMembership(alice.roomId(), bob), RejectionCode.MEMBERSHIP_ENDED);
        assertThat(service.checkMembership(alice.roomId(), rejoinedBob)).isInstanceOf(Result.Ok.class);
    }

    @Test
    void givenATokenForAnotherRoom_whenCheckingMembership_thenMembershipEnded() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player other = runtime.createRoom(buildSettings("Saturday"));
        Caller.Player aliceInOtherRoom = new Caller.Player("alice", other.roomId(), alice.membershipId());

        assertRejected(service.checkMembership(other.roomId(), alice), RejectionCode.MEMBERSHIP_ENDED);
        assertRejected(service.checkMembership(alice.roomId(), aliceInOtherRoom), RejectionCode.MEMBERSHIP_ENDED);
    }

    @Test
    void givenABlankMembershipId_whenCheckingMembership_thenMembershipEnded() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player blank = new Caller.Player("alice", alice.roomId(), "");

        assertRejected(service.checkMembership(alice.roomId(), blank), RejectionCode.MEMBERSHIP_ENDED);
    }

    @Test
    void givenARoomThatNoLongerExists_whenCheckingMembership_thenRoomNotFound() {
        assertRejected(service.checkMembership("gone", new Caller.Player("alice", "gone", "membership")),
                RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenALobbyPastItsInactivityDeadline_whenCheckingMembership_thenOkAndTheLobbyStaysOpen() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.advance(LOBBY_INACTIVITY);

        assertThat(service.checkMembership(alice.roomId(), alice)).isInstanceOf(Result.Ok.class);
        assertThat(runtime.disk().wasDeleted(alice.roomId())).isFalse();
        assertThat(service.findRoomId("Friday Night")).contains(alice.roomId());
    }

    // Starts every task at the same moment on its own thread and waits for all of
    // them.
    private static <T> List<T> runConcurrently(int count, IntFunction<T> task) throws Exception {
        CyclicBarrier start = new CyclicBarrier(count);
        try (ExecutorService pool = Executors.newFixedThreadPool(count)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return task.apply(index);
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(5, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    // The timings Spring would build from these settings, with every duration
    // different.
    private static RoomTimings buildConfiguredTimings() {
        GameTimingProperties game = new GameTimingProperties(21_000, 1_000, 31_000, 61_000, 4_100, 6_100, 901_000);
        RoomTimingProperties room = new RoomTimingProperties(DISCONNECT_GRACE_MS, LOBBY_INACTIVITY_MS);
        return new RuntimeConfiguration().roomTimings(game, room);
    }
}
