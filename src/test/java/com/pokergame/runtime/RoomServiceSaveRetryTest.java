package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.DomainEvent;
import com.pokergame.room.Member;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.RoomCommand;
import com.pokergame.runtime.RecordingRoomPublisher.Sent;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Saves and deletes that failed, through {@link RoomService}: play goes on from memory, and the retry writes the
 * latest live state once the store heals.
 */
@Tag("unit")
class RoomServiceSaveRetryTest {

    private final TestRuntime runtime = buildRuntime();
    private final RoomService service = runtime.service();

    @Test
    void givenSaveThatFailed_whenTheRetryRunsAfterTheStoreHeals_thenTheLatestLiveStateIsSaved() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        runtime.join(alice.roomId(), "carol");
        runtime.faults().healWrites();

        service.retryUnsavedRooms();

        assertThat(findSavedNames(alice.roomId())).containsExactly("alice", "bob", "carol");
        assertThat(runtime.faults().unsavedRoomIds()).isEmpty();
    }

    @Test
    void givenSaveThatFailed_whenPlayGoesOn_thenTheAcceptedStateStaysLiveAndIsSentOnce() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        Caller.Player bob = runtime.join(alice.roomId(), "bob");

        requireOk(service.submit(alice.roomId(), bob, new RoomCommand.LeaveRoom("bob")));
        runtime.faults().healWrites();
        service.retryUnsavedRooms();

        assertThat(requireOk(service.readRoom(alice.roomId(), alice)).players())
                .extracting(player -> player.name())
                .containsExactly("alice");
        List<Sent> membershipEnds = runtime.publisher().getSent().stream()
                .filter(sent -> sent.events().stream().anyMatch(DomainEvent.MembershipEnded.class::isInstance))
                .toList();
        assertThat(membershipEnds).hasSize(1);
    }

    @Test
    void givenStoreStillFailing_whenTheRetryRuns_thenTheRoomStaysUnsaved() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        int writes = runtime.faults().getWriteCount();

        service.retryUnsavedRooms();

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes + 1);
        assertThat(runtime.faults().unsavedRoomIds()).containsExactly(alice.roomId());
        assertThat(findSavedNames(alice.roomId())).containsExactly("alice");
    }

    @Test
    void givenUnsavedLiveRoomAndUnsavedClosedRoom_whenTheRetryRunsAfterTheStoreHeals_thenOneIsSavedAndOneIsDeleted() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player carol = runtime.createRoom("carol", buildSettings("Saturday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        requireOk(service.submit(carol.roomId(), carol, new RoomCommand.LeaveRoom("carol")));
        runtime.faults().healWrites();

        service.retryUnsavedRooms();

        assertThat(findSavedNames(alice.roomId())).containsExactly("alice", "bob");
        assertThat(runtime.disk().wasDeleted(carol.roomId())).isTrue();
        assertThat(runtime.faults().unsavedRoomIds()).isEmpty();
    }

    @Test
    void givenRetryThatFailedAgain_whenSomeoneJoins_thenTheJoinIsAccepted() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        service.retryUnsavedRooms();

        runtime.join(alice.roomId(), "carol");

        assertThat(requireOk(service.readRoom(alice.roomId(), alice)).players()).hasSize(3);
    }

    @Test
    void givenDeleteThatFailed_whenTheRetryRunsAfterTheStoreHeals_thenTheClosedRoomIsDeleted() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        requireOk(service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("alice")));
        assertThat(runtime.disk().findSaved(alice.roomId())).isPresent();
        runtime.faults().healWrites();

        service.retryUnsavedRooms();

        assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
        assertThat(runtime.disk().findSaved(alice.roomId())).isEmpty();
        assertThat(runtime.faults().unsavedRoomIds()).isEmpty();
    }

    @Test
    void givenRecoveryNotFinished_whenTheRetryRuns_thenNothingIsWritten() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        runtime.faults().healWrites();
        int writes = runtime.faults().getWriteCount();

        service.retryUnsavedRooms();

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(findSavedNames(alice.roomId())).containsExactly("alice");
    }

    @Test
    void givenStoreFailing_whenACommandForAMissingRoomIsRefused_thenNothingIsWrittenOrLeftUnsaved() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player ghost = new Caller.Player("ghost", "no-such-room", alice.membershipId());
        runtime.faults().failWrites();
        int writes = runtime.faults().getWriteCount();

        assertRejected(service.submit("no-such-room", ghost, new RoomCommand.LeaveRoom("ghost")),
                RejectionCode.ROOM_NOT_FOUND);

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.faults().unsavedRoomIds()).isEmpty();
    }

    @Test
    void givenNothingUnsaved_whenTheRetryRuns_thenNothingIsWritten() {
        service.start();
        runtime.createRoom(buildSettings("Friday Night"));
        int writes = runtime.faults().getWriteCount();

        service.retryUnsavedRooms();

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
    }

    @Test
    void givenSaveThatFailed_whenALaterCommandFails_thenTheLatestAcceptedStateStaysLiveAndIsSavedOnceHealed() {
        service.start();
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.faults().failWrites();
        runtime.join(alice.roomId(), "bob");
        runtime.decks().failNextShuffle();

        assertThatThrownBy(() -> service.submit(alice.roomId(), alice, new RoomCommand.StartGame("alice")))
                .isInstanceOf(IllegalStateException.class);
        runtime.faults().healWrites();
        service.retryUnsavedRooms();

        assertThat(requireOk(service.readRoom(alice.roomId(), alice)).gameStarted()).isFalse();
        assertThat(findSavedNames(alice.roomId())).containsExactly("alice", "bob");
    }

    private List<String> findSavedNames(String roomId) {
        return runtime.disk().findSaved(roomId).orElseThrow().members().stream().map(Member::name).toList();
    }
}
