package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.GAME_END_DISPLAY;
import static com.pokergame.runtime.RuntimeTestData.LOBBY_INACTIVITY;
import static com.pokergame.runtime.RuntimeTestData.START;
import static com.pokergame.runtime.RuntimeTestData.TIMINGS;
import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.RejectionCode;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.runtime.RuntimeTestData.HeadsUp;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import com.pokergame.views.PrivatePlayerState;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.views.RoomDataResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The read methods of {@link RoomService}: what may be viewed, and when. */
@Tag("unit")
class RoomServiceReadTest {

    private final TestRuntime runtime = buildRuntime();
    private final RoomService service = runtime.service();

    @Test
    void givenAMember_whenReadingTheRoom_thenItsLobbyDataAtTheCurrentTime() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.advance(Duration.ofSeconds(5));

        RoomDataResponse room = requireOk(service.readRoom(alice.roomId(), alice));

        assertThat(room.roomName()).isEqualTo("Friday Night");
        assertThat(room.serverTimeEpochMs()).isEqualTo(START.plusSeconds(5).toEpochMilli());
    }

    @Test
    void givenAStaleMembershipAndAnExpiredLobby_whenReadingTheRoom_thenMembershipEndedAndTheLobbyStaysOpen() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        Caller.Player stale = new Caller.Player("alice", alice.roomId(), "old-membership");
        runtime.advance(LOBBY_INACTIVITY);

        Result<RoomDataResponse> result = service.readRoom(alice.roomId(), stale);

        assertRejected(result, RejectionCode.MEMBERSHIP_ENDED);
        assertThat(runtime.disk().wasDeleted(alice.roomId())).isFalse();
    }

    @Test
    void givenAnExpiredLobby_whenAMemberReadsTheRoom_thenRoomExpiredAndTheLobbyCloses() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
        runtime.advance(LOBBY_INACTIVITY);

        Result<RoomDataResponse> result = service.readRoom(alice.roomId(), alice);

        assertRejected(result, RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
        assertThat(runtime.timers().getRunning(alice.roomId())).isEmpty();
    }

    @Test
    void givenAStaleMembership_whenReadingPublicPrivateOrReview_thenMembershipEnded() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
        Caller.Player stale = new Caller.Player("alice", alice.roomId(), "old-membership");

        assertRejected(service.readPublicState(alice.roomId(), stale), RejectionCode.MEMBERSHIP_ENDED);
        assertRejected(service.readPrivateState(alice.roomId(), stale), RejectionCode.MEMBERSHIP_ENDED);
        assertRejected(service.readGameEndReview(alice.roomId(), stale), RejectionCode.MEMBERSHIP_ENDED);
    }

    @Test
    void givenAnExpiredLobby_whenReadingPublicPrivateOrReview_thenRoomExpiredAndTheLobbyCloses() {
        Caller.Player publicRoom = runtime.createRoom(buildSettings("Public Expired"));
        Caller.Player privateRoom = runtime.createRoom(buildSettings("Private Expired"));
        Caller.Player reviewRoom = runtime.createRoom(buildSettings("Review Expired"));
        runtime.advance(LOBBY_INACTIVITY);

        assertRejected(service.readPublicState(publicRoom.roomId(), publicRoom), RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.disk().wasDeleted(publicRoom.roomId())).isTrue();

        assertRejected(service.readPrivateState(privateRoom.roomId(), privateRoom), RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.disk().wasDeleted(privateRoom.roomId())).isTrue();

        assertRejected(service.readGameEndReview(reviewRoom.roomId(), reviewRoom), RejectionCode.ROOM_EXPIRED);
        assertThat(runtime.disk().wasDeleted(reviewRoom.roomId())).isTrue();
    }

    @Test
    void givenNoSuchRoom_whenReading_thenRoomNotFound() {
        Caller.Player ghost = new Caller.Player("alice", "gone", "membership");

        assertRejected(service.readRoom("gone", ghost), RejectionCode.ROOM_NOT_FOUND);
        assertRejected(service.readPublicState("gone", ghost), RejectionCode.ROOM_NOT_FOUND);
        assertRejected(service.readPrivateState("gone", ghost), RejectionCode.ROOM_NOT_FOUND);
        assertRejected(service.readGameEndReview("gone", ghost), RejectionCode.ROOM_NOT_FOUND);
    }

    @Test
    void givenALobby_whenReadingTheGame_thenGameNotFound() {
        Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));

        assertRejected(service.readPublicState(alice.roomId(), alice), RejectionCode.GAME_NOT_FOUND);
        assertRejected(service.readPrivateState(alice.roomId(), alice), RejectionCode.GAME_NOT_FOUND);
        assertRejected(service.readGameEndReview(alice.roomId(), alice), RejectionCode.GAME_NOT_FOUND);
    }

    @Test
    void givenAGameBeingPlayed_whenReadingThePublicState_thenTheLiveHand() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();

        PublicGameStateResponse state = requireOk(service.readPublicState(alice.roomId(), alice));

        assertThat(state.handNumber()).isEqualTo(1);
        assertThat(state.gameEnd()).isNull();
    }

    @Test
    void givenAGameBeingPlayed_whenReadingThePrivateState_thenOnlyTheCallersHoleCards() {
        HeadsUp game = runtime.startHeadsUp("Friday Night");

        PrivatePlayerState aliceState = requireOk(service.readPrivateState(game.alice().roomId(), game.alice()));
        PrivatePlayerState bobState = requireOk(service.readPrivateState(game.alice().roomId(), game.bob()));

        assertThat(aliceState.holeCards()).isEqualTo(List.of("AS", "AH"));
        assertThat(bobState.holeCards()).isEqualTo(List.of("2S", "7H"));
    }

    @Test
    void givenAGameBeingPlayed_whenReadingTheReview_thenGameStillRunning() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();

        assertRejected(service.readGameEndReview(alice.roomId(), alice), RejectionCode.GAME_STILL_RUNNING);
    }

    @Test
    void givenAFinishedGame_whenReadingTheReview_thenTheFinalResult() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);

        PublicGameStateResponse review = requireOk(service.readGameEndReview(alice.roomId(), alice));

        assertThat(review.gameEnd()).isNotNull();
    }

    @Test
    void givenAFinishedGame_whenReadingThePublicState_thenGameNotFound() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);

        assertRejected(service.readPublicState(alice.roomId(), alice), RejectionCode.GAME_NOT_FOUND);
    }

    @Test
    void givenAFinishedGame_whenReadingThePrivateState_thenGameNotFound() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);

        assertRejected(service.readPrivateState(alice.roomId(), alice), RejectionCode.GAME_NOT_FOUND);
    }

    @Test
    void givenAFinishedGamePastItsCleanupDeadline_whenReadingTheReviewBeforeTheTimerFires_thenGameNotFound() {
        Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
        finishByInactivity(alice);
        runtime.advance(GAME_END_DISPLAY);

        assertRejected(service.readGameEndReview(alice.roomId(), alice), RejectionCode.GAME_NOT_FOUND);
        assertThat(runtime.timers().findRunning(alice.roomId(), ScheduledEventType.CLEANUP)).isPresent();
    }

    private void finishByInactivity(Caller.Player alice) {
        runtime.advance(TIMINGS.gameInactivityAllowance());
        runtime.timers().fire(alice.roomId(), ScheduledEventType.GAME_INACTIVITY);
    }
}
