package com.pokergame.runtime;

import static com.pokergame.runtime.RuntimeTestData.assertRejected;
import static com.pokergame.runtime.RuntimeTestData.GAME_END_DISPLAY;
import static com.pokergame.runtime.RuntimeTestData.LOBBY_INACTIVITY;
import static com.pokergame.runtime.RuntimeTestData.START;
import static com.pokergame.runtime.RuntimeTestData.buildRuntime;
import static com.pokergame.runtime.RuntimeTestData.requireOk;
import static com.pokergame.runtime.RuntimeTestData.buildSettings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.pokergame.room.ClosedReason;
import com.pokergame.room.DomainEvent;
import com.pokergame.room.LobbyPhase;
import com.pokergame.room.PlayerAction;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.runtime.RecordingRoomPublisher.Sent;
import com.pokergame.runtime.RuntimeTestData.HeadsUp;
import com.pokergame.runtime.RuntimeTestData.TestRuntime;
import com.pokergame.views.PublicGameStateResponse;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Players' commands and fired timers through {@link RoomService}: what is kept,
 * saved, timed and sent.
 */
@Tag("unit")
class RoomServiceSubmitTest {

        private final TestRuntime runtime = buildRuntime();
        private final RoomService service = runtime.service();

        @Test
        void givenTheHost_whenStartingTheGame_thenTheHandIsDealtFromTheShuffledDeckAndEveryViewIsSent() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                Caller.Player bob = runtime.join(alice.roomId(), "bob");
                runtime.publisher().clear();
                runtime.decks().stack("AS AH 2S 7H");

                Optional<PublicGameStateResponse> publicState = requireOk(
                                service.submit(alice.roomId(), alice, new RoomCommand.StartGame("alice")));

                assertThat(publicState.orElseThrow().handNumber()).isEqualTo(1);
                Broadcasts sent = runtime.publisher().getLastSent().broadcasts();
                assertThat(sent.roomData().orElseThrow().gameStarted()).isTrue();
                assertThat(sent.publicState().orElseThrow().handNumber()).isEqualTo(1);
                assertThat(sent.privateStates())
                                .extracting(Broadcasts.PrivateState::getPrincipalName,
                                                state -> state.state().holeCards())
                                .containsExactly(
                                                tuple(
                                                                "alice:" + alice.roomId() + ":" + alice.membershipId(),
                                                                List.of("AS", "AH")),
                                                tuple(
                                                                "bob:" + alice.roomId() + ":" + bob.membershipId(),
                                                                List.of("2S", "7H")));
                assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().phase())
                                .isEqualTo(LobbyPhase.IN_GAME);
                assertThat(runtime.timers().findRunning(alice.roomId(), ScheduledEventType.TURN_TIMEOUT)).isPresent();
        }

        @Test
        void givenConfiguredGameTimings_whenTheGameStarts_thenTheTurnAndInactivityDeadlinesFollowThem() {
                GameTimingProperties game = new GameTimingProperties(21_000, 1_000, 31_000, 61_000, 4_100, 6_100,
                                901_000);
                RoomTimingProperties room = new RoomTimingProperties(121_000, 1_801_000);
                TestRuntime configured = buildRuntime(new RuntimeConfiguration().roomTimings(game, room));

                Caller.Player alice = configured.startHeadsUp("Friday Night").alice();

                assertThat(configured.timers().findRunning(alice.roomId(), ScheduledEventType.TURN_TIMEOUT)
                                .orElseThrow().at())
                                .isEqualTo(START.plusMillis(61_000));
                assertThat(configured.timers().findRunning(alice.roomId(), ScheduledEventType.GAME_INACTIVITY)
                                .orElseThrow()
                                .at()).isEqualTo(START.plusMillis(901_000));
        }

        @Test
        void givenAPlayerWhoIsNotTheHost_whenStartingTheGame_thenNotHostAndNothingIsSavedSentOrTimed() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                Caller.Player bob = runtime.join(alice.roomId(), "bob");
                Room before = runtime.disk().findSaved(alice.roomId()).orElseThrow();
                List<Sent> sent = runtime.publisher().getSent();
                List<ScheduledEvent> running = runtime.timers().getRunning(alice.roomId());

                Result<Optional<PublicGameStateResponse>> result = service.submit(alice.roomId(), bob,
                                new RoomCommand.StartGame("bob"));

                assertRejected(result, RejectionCode.NOT_HOST);
                assertThat(runtime.disk().findSaved(alice.roomId())).contains(before);
                assertThat(runtime.publisher().getSent()).isEqualTo(sent);
                assertThat(runtime.timers().getRunning(alice.roomId())).isEqualTo(running);
        }

        @Test
        void givenAStaleTimer_whenItFires_thenNothingChangesAndNothingIsSent() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                ScheduledEvent firstDeadline = runtime.timers()
                                .findRunning(alice.roomId(), ScheduledEventType.LOBBY_INACTIVITY)
                                .orElseThrow();
                runtime.join(alice.roomId(), "bob");
                Room before = runtime.disk().findSaved(alice.roomId()).orElseThrow();
                runtime.publisher().clear();

                runtime.timers().fire(alice.roomId(), firstDeadline);

                assertThat(runtime.disk().findSaved(alice.roomId())).contains(before);
                Broadcasts sent = runtime.publisher().getLastSent().broadcasts();
                assertThat(sent.roomData()).isEmpty();
                assertThat(sent.publicState()).isEmpty();
                assertThat(sent.privateStates()).isEmpty();
        }

        @Test
        void givenALobbyMember_whenLeaving_thenOnlyTheRoomViewIsSentAndNoGameStateIsReturned() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                Caller.Player bob = runtime.join(alice.roomId(), "bob");

                Optional<PublicGameStateResponse> publicState = requireOk(
                                service.submit(alice.roomId(), bob, new RoomCommand.LeaveRoom("bob")));

                assertThat(publicState).isEmpty();
                Sent sent = runtime.publisher().getLastSent();
                assertThat(sent.broadcasts().roomData().orElseThrow().players()).hasSize(1);
                assertThat(sent.broadcasts().publicState()).isEmpty();
                assertThat(sent.broadcasts().privateStates()).isEmpty();
                assertThat(sent.events()).containsExactly(new DomainEvent.MembershipEnded("bob", bob.membershipId()));
                assertThat(runtime.timers().findRunningGrace(alice.roomId(), "bob")).isEmpty();
        }

        @Test
        void givenTheHostOfALobby_whenLeaving_thenTheRoomClosesItsNameIsFreedAndItsTimersStop() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                runtime.join(alice.roomId(), "bob");

                Optional<PublicGameStateResponse> publicState = requireOk(
                                service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("alice")));

                assertThat(publicState).isEmpty();
                assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
                assertThat(runtime.timers().getRunning(alice.roomId())).isEmpty();
                assertThat(service.findRoomId("Friday Night")).isEmpty();
                Sent sent = runtime.publisher().getLastSent();
                assertThat(sent.broadcasts().roomData().orElseThrow().closedReason()).isEqualTo("HOST_LEFT");
                assertThat(sent.events()).contains(new DomainEvent.RoomClosed(Optional.of(ClosedReason.HOST_LEFT)));
                assertRejected(service.readRoom(alice.roomId(), alice), RejectionCode.ROOM_NOT_FOUND);
                assertThat(service.create(buildSettings("Friday Night"), "carol")).isInstanceOf(Result.Ok.class);
        }

        @Test
        void givenALobbyPastItsInactivityDeadline_whenItsTimerFires_thenTheLobbyCloses() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                runtime.advance(LOBBY_INACTIVITY);

                runtime.timers().fire(alice.roomId(), ScheduledEventType.LOBBY_INACTIVITY);

                assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
                assertThat(runtime.publisher().getLastSent().broadcasts().roomData().orElseThrow().closedReason())
                                .isEqualTo("INACTIVITY");
                assertThat(service.findRoomId("Friday Night")).isEmpty();
        }

        @Test
        void givenARoomThatClosed_whenAnOldTimerFires_thenNothingHappens() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                Consumer<ScheduledEvent> oldCallback = runtime.timers().getCallback(alice.roomId());
                ScheduledEvent deadline = runtime.timers()
                                .findRunning(alice.roomId(), ScheduledEventType.LOBBY_INACTIVITY)
                                .orElseThrow();
                requireOk(service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("alice")));
                int sends = runtime.publisher().getSent().size();

                oldCallback.accept(deadline);

                assertThat(runtime.publisher().getSent()).hasSize(sends);
        }

        @Test
        void givenAStaleMembershipAndAnExpiredLobby_whenSubmitting_thenMembershipEndedAndTheLobbyStaysOpen() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                Caller.Player bob = runtime.join(alice.roomId(), "bob");
                requireOk(service.submit(alice.roomId(), bob, new RoomCommand.LeaveRoom("bob")));
                runtime.advance(LOBBY_INACTIVITY);

                Result<Optional<PublicGameStateResponse>> result = service.submit(alice.roomId(), bob,
                                new RoomCommand.LeaveRoom("bob"));

                assertRejected(result, RejectionCode.MEMBERSHIP_ENDED);
                assertThat(runtime.disk().wasDeleted(alice.roomId())).isFalse();
                assertThat(service.findRoomId("Friday Night")).contains(alice.roomId());
        }

        @Test
        void givenAnExpiredLobby_whenAMemberSubmits_thenRoomExpiredAndTheLobbyCloses() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                runtime.join(alice.roomId(), "bob");
                runtime.advance(LOBBY_INACTIVITY);

                Result<Optional<PublicGameStateResponse>> result = service.submit(alice.roomId(), alice,
                                new RoomCommand.StartGame("alice"));

                assertRejected(result, RejectionCode.ROOM_EXPIRED);
                assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
                assertThat(runtime.timers().getRunning(alice.roomId())).isEmpty();
        }

        @Test
        void givenAnExpiredLobby_whenAMemberLeaves_thenRoomExpiredAndTheLobbyClosesWithItsMembers() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                Caller.Player bob = runtime.join(alice.roomId(), "bob");
                runtime.advance(LOBBY_INACTIVITY);

                Result<Optional<PublicGameStateResponse>> result = service.submit(alice.roomId(), bob,
                                new RoomCommand.LeaveRoom("bob"));

                assertRejected(result, RejectionCode.ROOM_EXPIRED);
                assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
                assertThat(runtime.publisher().getLastSent().events()).doesNotContain(
                                new DomainEvent.MembershipEnded("bob", bob.membershipId()));
        }

        @Test
        void givenNoSuchRoom_whenSubmitting_thenRoomNotFound() {
                Caller.Player ghost = new Caller.Player("alice", "gone", "membership");

                Result<Optional<PublicGameStateResponse>> result = service.submit("gone", ghost,
                                new RoomCommand.LeaveRoom("alice"));

                assertRejected(result, RejectionCode.ROOM_NOT_FOUND);
        }

        @Test
        void givenAGameThatEnds_whenItFinishes_thenTheNameIsFreedButTheRoomStaysForReview() {
                Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
                runtime.advance(RuntimeTestData.TIMINGS.gameInactivityAllowance());

                runtime.timers().fire(alice.roomId(), ScheduledEventType.GAME_INACTIVITY);

                assertThat(runtime.disk().findSaved(alice.roomId()).orElseThrow().phase())
                                .isEqualTo(LobbyPhase.FINISHED);
                assertThat(service.findRoomId("Friday Night")).isEmpty();
                assertThat(runtime.publisher().getLastSent().broadcasts().roomData().orElseThrow().gameFinished())
                                .isTrue();
                assertThat(service.readGameEndReview(alice.roomId(), alice)).isInstanceOf(Result.Ok.class);
        }

        @Test
        void givenAFinishedRoomWhoseNameWasReused_whenItsReviewIsCleanedUp_thenTheNewRoomKeepsTheName() {
                Caller.Player alice = runtime.startHeadsUp("Friday Night").alice();
                runtime.advance(RuntimeTestData.TIMINGS.gameInactivityAllowance());
                runtime.timers().fire(alice.roomId(), ScheduledEventType.GAME_INACTIVITY);
                Caller.Player carol = runtime.createRoom("carol", buildSettings("friday night"));
                assertThat(service.readGameEndReview(alice.roomId(), alice)).isInstanceOf(Result.Ok.class);
                runtime.advance(GAME_END_DISPLAY);

                runtime.timers().fire(alice.roomId(), ScheduledEventType.CLEANUP);

                assertThat(runtime.disk().wasDeleted(alice.roomId())).isTrue();
                assertThat(runtime.publisher().getLastSent().broadcasts().roomData()).isEmpty();
                assertThat(runtime.publisher().getLastSent().events())
                                .containsExactly(new DomainEvent.RoomClosed(Optional.empty()));
                assertThat(service.findRoomId("Friday Night")).contains(carol.roomId());
        }

        @Test
        void givenTheCommandFailsBeforeTheNewStateIsKept_whenStartingTheGame_thenTheLobbyStaysLive() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                runtime.join(alice.roomId(), "bob");
                Room before = runtime.disk().findSaved(alice.roomId()).orElseThrow();
                int sends = runtime.publisher().getSent().size();
                runtime.decks().failShuffles();

                assertThatThrownBy(() -> service.submit(alice.roomId(), alice, new RoomCommand.StartGame("alice")))
                                .isInstanceOf(IllegalStateException.class);

                assertThat(requireOk(service.readRoom(alice.roomId(), alice)).gameStarted()).isFalse();
                assertThat(runtime.disk().findSaved(alice.roomId())).contains(before);
                assertThat(runtime.publisher().getSent()).hasSize(sends);
        }

        @Test
        void givenACommandForAnotherPlayer_whenSubmitting_thenIllegalArgument() {
                Caller.Player alice = runtime.createRoom(buildSettings("Friday Night"));
                runtime.join(alice.roomId(), "bob");

                assertThatThrownBy(() -> service.submit(alice.roomId(), alice, new RoomCommand.LeaveRoom("bob")))
                                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void givenConnectedPlayersInAGame_whenThePlayerToActCalls_thenOnlyTheGameViewsAreSent() {
                HeadsUp players = runtime.startHeadsUp("Friday Night");
                service.onSocketConnected(players.alice(), "alice-tab-1");
                service.onSocketConnected(players.bob(), "bob-tab-1");
                Caller.Player actor = runtime.findPlayerToAct(players);
                runtime.publisher().clear();

                requireOk(service.submit(actor.roomId(), actor,
                                new RoomCommand.PlayerActed(actor.name(), PlayerAction.CALL, 0)));

                Broadcasts sent = runtime.publisher().getLastSent().broadcasts();
                assertThat(sent.roomData()).isEmpty();
                assertThat(sent.publicState()).isPresent();
                assertThat(sent.privateStates()).hasSize(2);
        }

        @Test
        void givenAGameBeingPlayed_whenAnActionFailsTwice_thenTheHandStaysAsItWas() {
                HeadsUp players = runtime.startHeadsUp("Friday Night");
                service.onSocketConnected(players.alice(), "alice-tab-1");
                service.onSocketConnected(players.bob(), "bob-tab-1");
                Caller.Player actor = runtime.findPlayerToAct(players);
                PublicGameStateResponse before = requireOk(service.readPublicState(actor.roomId(), actor));

                failCallTwice(actor);

                assertThat(requireOk(service.readPublicState(actor.roomId(), actor))).isEqualTo(before);
        }

        @Test
        void givenAnActionThatFailedTwice_whenItIsSentAgain_thenItCountsOnceAndIsSaved() {
                HeadsUp players = runtime.startHeadsUp("Friday Night");
                service.onSocketConnected(players.alice(), "alice-tab-1");
                service.onSocketConnected(players.bob(), "bob-tab-1");
                Caller.Player actor = runtime.findPlayerToAct(players);
                PublicGameStateResponse before = requireOk(service.readPublicState(actor.roomId(), actor));
                failCallTwice(actor);

                requireOk(service.submit(actor.roomId(), actor, buildCall(actor)));

                PublicGameStateResponse after = requireOk(service.readPublicState(actor.roomId(), actor));
                assertThat(after.stateRevision()).isEqualTo(before.stateRevision() + 1);
                assertThat(runtime.disk().findSaved(actor.roomId()).orElseThrow().game().orElseThrow()
                                .stateRevision()).isEqualTo(after.stateRevision());
        }

        private void failCallTwice(Caller.Player actor) {
                for (int attempt = 0; attempt < 2; attempt++) {
                        runtime.decks().failNextShuffle();
                        assertThatThrownBy(() -> service.submit(actor.roomId(), actor, buildCall(actor)))
                                        .isInstanceOf(IllegalStateException.class);
                }
        }

        private static RoomCommand.PlayerActed buildCall(Caller.Player actor) {
                return new RoomCommand.PlayerActed(actor.name(), PlayerAction.CALL, 0);
        }
}
