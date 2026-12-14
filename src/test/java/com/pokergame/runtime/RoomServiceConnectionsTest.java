package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.DISCONNECT_GRACE;
import static com.pokergame.runtime.RuntimeTestData.START;
import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.Member;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.runtime.RuntimeTestData.HeadsUp;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import com.pokergame.views.PublicGameStateResponse;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Open WebSocket tabs through {@link RoomService}: only a membership's first tab opening and its last tab closing
 * change the room.
 */
@Tag("unit")
class RoomServiceConnectionsTest {

    private final TestRuntime runtime = buildRuntime();
    private final RoomService service = runtime.service();

    @Test
    void givenJoinerWithNoTab_whenTheirFirstTabOpens_thenTheyAreConnectedAndTheGraceFromTheJoinStops() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        runtime.publisher().clear();

        Result<Void> result = service.onSocketConnected(bob, "bob-tab-1");

        assertThat(result).isEqualTo(new Result.Ok<Void>(null));
        assertThat(findMember(alice.roomId(), "bob").connected()).isTrue();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "bob")).isEmpty();
        assertThat(runtime.publisher().getLastSent().broadcasts().roomData()).isPresent();
    }

    @Test
    void givenOneTabOpen_whenASecondTabOpens_thenNothingChangesOrIsSent() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        int writes = runtime.faults().getWriteCount();
        runtime.publisher().clear();

        Result<Void> result = service.onSocketConnected(alice, "alice-tab-2");

        assertThat(result).isEqualTo(new Result.Ok<Void>(null));
        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenTwoTabsOpen_whenOneCloses_thenThePlayerStaysConnectedWithNoGrace() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        service.onSocketConnected(alice, "alice-tab-2");
        runtime.publisher().clear();

        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(findMember(alice.roomId(), "alice").connected()).isTrue();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "alice")).isEmpty();
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenOneTabOpen_whenItCloses_thenThePlayerIsDisconnectedAndTheirGraceStarts() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        runtime.advance(Duration.ofSeconds(10));

        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(findMember(alice.roomId(), "alice").connected()).isFalse();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "alice"))
                .map(ScheduledEvent::at)
                .contains(START.plusSeconds(10).plus(DISCONNECT_GRACE));
    }

    @Test
    void givenTwoTabsOpenThenBothClosed_whenOneOpensAgain_thenThePlayerIsConnectedAgain() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        service.onSocketConnected(alice, "alice-tab-2");
        service.onSocketDisconnected(alice, "alice-tab-2");
        service.onSocketDisconnected(alice, "alice-tab-1");

        service.onSocketConnected(alice, "alice-tab-3");

        assertThat(findMember(alice.roomId(), "alice").connected()).isTrue();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "alice")).isEmpty();
    }

    @Test
    void givenTabThatAlreadyClosed_whenItsDisconnectArrivesAgain_thenTheOtherTabStillCounts() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        service.onSocketConnected(alice, "alice-tab-2");
        service.onSocketDisconnected(alice, "alice-tab-1");

        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(findMember(alice.roomId(), "alice").connected()).isTrue();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "alice")).isEmpty();
    }

    @Test
    void givenLastTabAlreadyClosed_whenItsDisconnectArrivesAgain_thenNothingIsWrittenOrSent() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        service.onSocketDisconnected(alice, "alice-tab-1");
        int writes = runtime.faults().getWriteCount();
        runtime.publisher().clear();

        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenTabCountedOnce_whenTheSameSessionConnectsAgain_thenClosingItOnceDisconnectsThePlayer() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");

        service.onSocketConnected(alice, "alice-tab-1");
        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(findMember(alice.roomId(), "alice").connected()).isFalse();
    }

    @Test
    void givenSessionThatNeverConnected_whenItDisconnects_thenNothingChanges() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        runtime.publisher().clear();

        service.onSocketDisconnected(alice, "unknown-tab");

        assertThat(findMember(alice.roomId(), "alice").connected()).isTrue();
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenMembershipThatEnded_whenItsTabConnects_thenMembershipEndedAndNothingChanges() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        requireOk(service.submit(alice.roomId(), bob, new RoomCommand.LeaveRoom("bob")));
        runtime.publisher().clear();

        Result<Void> result = service.onSocketConnected(bob, "bob-tab-1");

        assertRejected(result, RejectionCode.MEMBERSHIP_ENDED);
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenRejoinedPlayer_whenTheOldMembershipsTabCloses_thenTheNewMembershipStaysConnected() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player oldBob = runtime.join(alice.roomId(), "bob");
        service.onSocketConnected(oldBob, "bob-tab-1");
        requireOk(service.submit(alice.roomId(), oldBob, new RoomCommand.LeaveRoom("bob")));
        Caller.Player newBob = runtime.join(alice.roomId(), "bob");
        service.onSocketConnected(newBob, "bob-tab-2");
        runtime.publisher().clear();

        service.onSocketDisconnected(oldBob, "bob-tab-1");

        assertThat(findMember(alice.roomId(), "bob").connected()).isTrue();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "bob")).isEmpty();
        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenRejoinedPlayer_whenTheirFirstNewTabOpens_thenTheOldMembershipsTabDidNotCount() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player oldBob = runtime.join(alice.roomId(), "bob");
        service.onSocketConnected(oldBob, "bob-tab-1");
        requireOk(service.submit(alice.roomId(), oldBob, new RoomCommand.LeaveRoom("bob")));
        Caller.Player newBob = runtime.join(alice.roomId(), "bob");

        service.onSocketConnected(newBob, "bob-tab-2");

        assertThat(findMember(alice.roomId(), "bob").connected()).isTrue();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "bob")).isEmpty();
    }

    @Test
    void givenRoomThatClosed_whenATabConnects_thenRoomNotFound() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        requireOk(service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("alice")));

        Result<Void> result = service.onSocketConnected(alice, "alice-tab-2");

        assertRejected(result, RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenRoomThatClosed_whenItsLastTabCloses_thenNothingIsSent() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        service.onSocketConnected(alice, "alice-tab-1");
        requireOk(service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("alice")));
        runtime.publisher().clear();

        service.onSocketDisconnected(alice, "alice-tab-1");

        assertThat(runtime.publisher().getSent()).isEmpty();
    }

    @Test
    void givenReconnectThatFails_whenTheTabConnects_thenTheMemberStaysDisconnectedAndTheGraceKeepsRunning() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        runtime.decks().failNextShuffle();

        assertThatThrownBy(() -> service.onSocketConnected(bob, "bob-tab-1"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(findMember(alice.roomId(), "bob").connected()).isFalse();
        assertThat(runtime.timers().findRunningGrace(alice.roomId(), "bob")).isPresent();
    }

    @Test
    void givenTabWhoseReconnectFailed_whenItConnectsAgain_thenTheMemberIsConnected() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        runtime.decks().failNextShuffle();
        assertThatThrownBy(() -> service.onSocketConnected(bob, "bob-tab-1"))
                .isInstanceOf(IllegalStateException.class);

        service.onSocketConnected(bob, "bob-tab-1");

        assertThat(findMember(alice.roomId(), "bob").connected()).isTrue();
    }

    @Test
    void givenDisconnectThatFails_whenLastTabCloses_thenSessionIsStillForgottenBeforeCommandRuns() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player bob = runtime.join(alice.roomId(), "bob");
        service.onSocketConnected(bob, "bob-tab-1");
        runtime.decks().failNextShuffle();

        assertThatThrownBy(() -> service.onSocketDisconnected(bob, "bob-tab-1"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(findMember(alice.roomId(), "bob").connected()).isTrue();
        int writes = runtime.faults().getWriteCount();
        service.onSocketDisconnected(bob, "bob-tab-1");
        assertThat(runtime.faults().getWriteCount()).isEqualTo(writes);

        service.onSocketConnected(bob, "bob-tab-2");
        service.onSocketDisconnected(bob, "bob-tab-2");
        assertThat(findMember(alice.roomId(), "bob").connected()).isFalse();
    }

    @Test
    void givenGameWithBothPlayersConnected_whenOnePlayersLastTabCloses_thenThePublicViewShowsThemDisconnected() {
        HeadsUp players = runtime.startHeadsUp("Friday Night");
        service.onSocketConnected(players.alice(), "alice-tab-1");
        service.onSocketConnected(players.bob(), "bob-tab-1");
        runtime.publisher().clear();

        service.onSocketDisconnected(players.bob(), "bob-tab-1");

        PublicGameStateResponse sent = runtime.publisher().getLastSent().broadcasts().publicState().orElseThrow();
        assertThat(sent.players())
                .filteredOn(player -> player.name().equals("bob"))
                .extracting(PublicGameStateResponse.PlayerState::status)
                .containsExactly("DISCONNECTED");
        assertThat(runtime.timers().findRunningGrace(players.alice().roomId(), "bob")).isPresent();
    }

    private Member findMember(String roomId, String name) {
        return runtime.disk().findSaved(roomId).orElseThrow().members().stream()
                .filter(member -> member.name().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
