package com.pokergame.room;

import static com.pokergame.room.RoomTestData.outcome;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.StartGame;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class RoomLobbyTest {

    @Test
    void givenLobbyAndStartedGame_whenAskingIfTheGameCanStart_thenOnlyALobbyOfTwoCan() {
        Room alone = RoomTestData.lobbyOf();
        Room pair = RoomTestData.lobbyOf("bob");

        assertThat(alone.canStartGame()).isFalse();
        assertThat(pair.canStartGame()).isTrue();
        assertThat(RoomTestData.handle(pair, new StartGame("alice")).canStartGame()).isFalse();
    }

    @Test
    void givenValidSettings_whenCreating_thenLobbyWithHostAndFirstDeadlines() {
        Outcome outcome = Room.create(RoomTestData.createCommand(), RoomTestData.NOW, RoomTestData.TIMINGS);

        Room room = ((Applied) outcome).next();
        assertThat(room.roomId()).isEqualTo("room-1");
        assertThat(room.phase()).isEqualTo(LobbyPhase.LOBBY);
        assertThat(room.game()).isEmpty();
        assertThat(room.host()).isEqualTo("alice");
        assertThat(room.members()).containsExactly(new Member("alice", RoomTestData.ALICE_MEMBERSHIP_ID, false));
        assertThat(room.config().createdAt()).isEqualTo(RoomTestData.NOW);
        assertThat(room.config().settings()).isEqualTo(RoomTestData.createCommand().settings());
        assertThat(room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.LOBBY_INACTIVITY)).at())
                .isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.lobbyInactivity()));
        assertThat(room.scheduledEvents().get(ScheduledEventKey.disconnectGrace("alice")).at())
                .isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.disconnectGracePeriod()));
        assertThat(room.timerVersionCounter()).isEqualTo(2);
        assertThat(room.scheduledEvents().values()).extracting(ScheduledEvent::timerVersion)
                .containsExactlyInAnyOrder(1L, 2L);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            ' ', 6, 5, 10, 200, Room name is required.
            Name, 1, 5, 10, 200, Max players must be between 2 and 10.
            Name, 11, 5, 10, 200, Max players must be between 2 and 10.
            Name, 6, 0, 10, 200, Small blind must be at least 1.
            Name, 6, 5, 9, 200, Big blind must be at least twice the small blind.
            Name, 6, 5, 10, 9, Buy-in must be at least the big blind amount.
            """)
    void givenSettingsBreakingARule_whenCreating_thenRejected(
            String roomName, int maxPlayers, int smallBlind, int bigBlind, int buyIn, String reason) {
        CreateRoom command = new CreateRoom("r", "alice", "m",
                new RoomSettings(roomName, maxPlayers, smallBlind, bigBlind, buyIn, Optional.empty()));

        Outcome outcome = Room.create(command, RoomTestData.NOW, RoomTestData.TIMINGS);

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.INVALID_ROOM_SETTINGS, reason));
    }

    @ParameterizedTest
    @CsvSource({"2, 1, 2, 2", "10, 5, 10, 10"})
    void givenSettingsAtTheLimits_whenCreating_thenApplied(int maxPlayers, int smallBlind, int bigBlind, int buyIn) {
        CreateRoom command = new CreateRoom("r", "alice", "m",
                new RoomSettings("Name", maxPlayers, smallBlind, bigBlind, buyIn, Optional.empty()));

        Outcome outcome = Room.create(command, RoomTestData.NOW, RoomTestData.TIMINGS);

        assertThat(outcome).isInstanceOf(Applied.class);
    }

    @Test
    void givenOpenLobby_whenPlayersJoin_thenMembersInJoinOrderWithoutAWebSocket() {
        Room created = RoomTestData.lobby();

        Applied applied = (Applied) outcome(created, new JoinRoom("bob", RoomTestData.BOB_MEMBERSHIP_ID, true));
        Room third = RoomTestData.handle(applied.next(), new JoinRoom("carol", "membership-carol", true));

        assertThat(applied.events()).isEmpty();
        assertThat(applied.next().members()).containsExactly(
                new Member("alice", RoomTestData.ALICE_MEMBERSHIP_ID, false),
                new Member("bob", RoomTestData.BOB_MEMBERSHIP_ID, false));
        assertThat(third.members()).extracting(Member::name).containsExactly("alice", "bob", "carol");
    }

    @Test
    void givenPasswordRoom_whenPasswordDidNotMatch_thenWrongPasswordAndNotAdded() {
        Room room = RoomTestData.lobby();

        Outcome wrong = room.handle(new JoinRoom("bob", "m-bob", false), RoomTestData.NOW, RoomTestData.deck(""),
                RoomTestData.TIMINGS);
        Room joined = RoomTestData.handle(room, new JoinRoom("bob", "m-bob", true));

        assertThat(wrong).isEqualTo(new Rejected(RejectionCode.WRONG_PASSWORD, "Invalid password"));
        assertThat(joined.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenRoomWithoutPassword_whenPasswordDidNotMatch_thenJoins() {
        Room room = RoomTestData.lobbyOf();

        Room joined = RoomTestData.handle(room, new JoinRoom("bob", "m-bob", false));

        assertThat(joined.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenFullRoom_whenJoining_thenRoomFullUntilSomeoneLeaves() {
        Room full = RoomTestData.lobbyOf(RoomTestData.settings(2, 200), "bob");

        Outcome refused = outcome(full, new JoinRoom("carol", "m-carol", true));
        Room afterLeave = RoomTestData.handle(full, new LeaveRoom("bob"));
        Room rejoined = RoomTestData.handle(afterLeave, new JoinRoom("carol", "m-carol", true));

        assertThat(refused).isEqualTo(new Rejected(RejectionCode.ROOM_FULL, "Room is full"));
        assertThat(rejoined.members()).extracting(Member::name).containsExactly("alice", "carol");
    }

    @ParameterizedTest
    @CsvSource({"bob", "BOB", "Bob", "ALICE"})
    void givenNameDifferingOnlyByCase_whenJoining_thenNameTaken(String name) {
        Room room = RoomTestData.lobbyOf("bob");

        Outcome outcome = outcome(room, new JoinRoom(name, "m-other", true));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.NAME_TAKEN, "Player name already taken"));
    }

    @Test
    void givenLobbyAndStartedGame_whenAskingWhyNobodyCanJoin_thenOnlyAStartedGameHasAReason() {
        Room lobby = RoomTestData.lobbyOf("bob");
        Room started = RoomTestData.startedWith(RoomTestData.deck(""), "bob");

        assertThat(lobby.findJoinRefusal()).isEmpty();
        assertThat(started.findJoinRefusal()).contains(new Rejected(RejectionCode.GAME_ALREADY_STARTED,
                "Cannot join room. The game has already started."));
    }

    @Test
    void givenMembers_whenAskingIfSomeoneIsOne_thenTheExactNameAndMembershipIdMustMatch() {
        Room room = RoomTestData.lobbyOf("bob");

        assertThat(room.hasMember("bob", "membership-bob")).isTrue();
        assertThat(room.hasMember("bob", RoomTestData.ALICE_MEMBERSHIP_ID)).isFalse();
        assertThat(room.hasMember("BOB", "membership-bob")).isFalse();
        assertThat(room.hasMember("carol", "m-carol")).isFalse();
    }

    @Test
    void givenStartedGame_whenJoining_thenGameAlreadyStarted() {
        Room room = RoomTestData.startedWith(RoomTestData.deck(""), "bob");

        Outcome outcome = outcome(room, new JoinRoom("carol", "m-carol", true));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_ALREADY_STARTED,
                "Cannot join room. The game has already started."));
    }

    @Test
    void givenHostWithoutAWebSocket_whenOneOpens_thenConnectedAndGraceStopped() {
        Room room = RoomTestData.lobby();

        Room connected = RoomTestData.handle(room, new PlayerReconnected("alice"));

        assertThat(connected.members()).containsExactly(new Member("alice", RoomTestData.ALICE_MEMBERSHIP_ID, true));
        assertThat(connected.scheduledEvents()).doesNotContainKey(ScheduledEventKey.disconnectGrace("alice"));
    }

    @Test
    void givenConnectedMember_whenAnotherWebSocketReportsReconnected_thenNothingChanges() {
        Room connected = RoomTestData.handle(RoomTestData.lobby(), new PlayerReconnected("alice"));

        assertThat(outcome(connected, new PlayerReconnected("alice"))).isEqualTo(new Applied(connected, List.of()));
    }

    @Test
    void givenLobby_whenNonHostLeaves_thenRemovedWithTheirMembershipEnded() {
        Room room = RoomTestData.handle(RoomTestData.lobbyOf("bob"), new JoinRoom("carol", "m-carol", true));

        Applied applied = (Applied) outcome(room, new LeaveRoom("carol"));

        assertThat(applied.events()).containsExactly(new MembershipEnded("carol", "m-carol"));
        assertThat(applied.next().members()).extracting(Member::name).containsExactly("alice", "bob");
        assertThat(applied.next().host()).isEqualTo("alice");
    }

    @Test
    void givenLobby_whenHostLeaves_thenRoomClosesBecauseTheHostLeft() {
        Room room = RoomTestData.lobbyOf("bob");

        Applied applied = (Applied) outcome(room, new LeaveRoom("alice"));

        assertThat(applied.findRoomClosed()).contains(new RoomClosed(Optional.of(ClosedReason.HOST_LEFT)));
        assertThat(applied.events()).containsExactly(new RoomClosed(Optional.of(ClosedReason.HOST_LEFT)));
        assertThat(applied.next().scheduledEvents()).isEmpty();
        assertThat(applied.next().members()).isEqualTo(room.members());
        assertThat(applied.next().host()).isEqualTo("alice");
    }

    @ParameterizedTest
    @CsvSource({"carol", "BOB"})
    void givenSomeoneNotInTheRoom_whenLeaving_thenNothingChanges(String name) {
        Room room = RoomTestData.lobbyOf("bob");

        Outcome outcome = outcome(room, new LeaveRoom(name));

        assertThat(outcome).isEqualTo(new Applied(room, List.of()));
    }

    @Test
    void givenNonHost_whenStarting_thenNotHost() {
        Room room = RoomTestData.lobbyOf("bob");

        Outcome outcome = outcome(room, new StartGame("bob"));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.NOT_HOST,
                "Only the room host can start the game. Please ask the host to start."));
    }

    @Test
    void givenHostAlone_whenStarting_thenNotEnoughPlayersAndStillInLobby() {
        Room room = RoomTestData.lobbyOf();

        Outcome outcome = outcome(room, new StartGame("alice"));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.NOT_ENOUGH_PLAYERS,
                "Need at least 2 players to start game. Please wait for more players to join."));
    }

    @Test
    void givenStartedGame_whenTheHostStartsAgain_thenGameAlreadyStarted() {
        Room room = RoomTestData.startedWith(RoomTestData.deck(""), "bob");

        assertThat(outcome(room, new StartGame("alice"))).isEqualTo(
                new Rejected(RejectionCode.GAME_ALREADY_STARTED, "Game has already started for this room."));
    }

    @Test
    void givenStartedGame_whenAnotherPlayerStarts_thenNotHost() {
        Room room = RoomTestData.startedWith(RoomTestData.deck(""), "bob");

        assertThat(outcome(room, new StartGame("bob"))).isEqualTo(new Rejected(RejectionCode.NOT_HOST,
                "Only the room host can start the game. Please ask the host to start."));
    }

    @Test
    void givenHostInGame_whenHostLeaves_thenHostMovesToNextContenderAndPlayGoesOn() {
        // Three-handed: bob has the button and acts first, carol is small blind, alice big blind.
        Room room = RoomTestData.startedWith(RoomTestData.deck(""), "bob", "carol");

        Applied applied = (Applied) outcome(room, new LeaveRoom("alice"));

        Room next = applied.next();
        assertThat(applied.events()).containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
        assertThat(next.host()).isEqualTo("bob");
        assertThat(next.members()).extracting(Member::name).containsExactly("bob", "carol");
        assertThat(RoomTestData.game(next).players()).extracting(Player::name).containsExactly("bob", "carol");
        assertThat(RoomTestData.game(next).handContributions()).containsEntry("alice", 10);
        assertThat(RoomTestData.game(next).currentPlayer()).map(Player::name).contains("bob");
        assertThat(next.legalActions("bob")).contains(PlayerAction.CALL);
    }

    @Test
    void givenHostInGame_whenHostLeaves_thenPlayerWithoutWebSocketIsPassedOver() {
        Room room = RoomTestData.lobbyOf();
        for (String name : List.of("bob", "carol", "dave")) {
            room = RoomTestData.handle(room, new JoinRoom(name, "m-" + name, true));
        }
        room = RoomTestData.handle(room, new PlayerReconnected("carol"));
        room = RoomTestData.handle(room, new PlayerReconnected("dave"));
        Room started = RoomTestData.handle(room, new StartGame("alice"));

        Room next = RoomTestData.handle(started, new LeaveRoom("alice"));

        assertThat(next.host()).isEqualTo("carol");
    }

    @Test
    void givenNonHostInGame_whenLeaving_thenHostStays() {
        Room room = RoomTestData.startedWith(RoomTestData.deck(""), "bob", "carol");

        Room next = RoomTestData.handle(room, new LeaveRoom("carol"));

        assertThat(next.host()).isEqualTo("alice");
        assertThat(next.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenInGamePhaseWithoutGame_whenBuildingRoom_thenThrows() {
        Room lobby = RoomTestData.lobby();

        assertThatThrownBy(() -> roomWith(lobby, LobbyPhase.IN_GAME, Optional.empty(), lobby.scheduledEvents(),
                lobby.timerVersionCounter()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a game");
    }

    @Test
    void givenGameOverOutsideFinishedPhase_whenBuildingRoom_thenThrows() {
        Room lobby = RoomTestData.lobby();
        Optional<Game> gameOver = Optional.of(RoomTestData.game(Optional.of(RoomTestData.gameEnd())));

        assertThatThrownBy(() -> roomWith(lobby, LobbyPhase.IN_GAME, gameOver, lobby.scheduledEvents(),
                lobby.timerVersionCounter()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a finished room");
    }

    @Test
    void givenEventWithVersionAboveTheCounter_whenBuildingRoom_thenThrows() {
        Room lobby = RoomTestData.lobby();
        ScheduledEvent ahead = new ScheduledEvent(ScheduledEventType.CLEANUP, RoomTestData.NOW,
                lobby.timerVersionCounter() + 1, Optional.empty());

        assertThatThrownBy(() -> roomWith(lobby, LobbyPhase.LOBBY, Optional.empty(),
                Map.of(ahead.key(), ahead), lobby.timerVersionCounter()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timer version");
    }

    @Test
    void givenEventStoredUnderTheWrongKey_whenBuildingRoom_thenThrows() {
        Room lobby = RoomTestData.lobby();
        ScheduledEvent cleanup = new ScheduledEvent(ScheduledEventType.CLEANUP, RoomTestData.NOW, 1,
                Optional.empty());
        ScheduledEventKey wrongKey = ScheduledEventKey.of(ScheduledEventType.GAME_END);

        assertThatThrownBy(() -> roomWith(lobby, LobbyPhase.LOBBY, Optional.empty(),
                Map.of(wrongKey, cleanup), lobby.timerVersionCounter()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("wrong key");
    }

    private static Room roomWith(Room base, LobbyPhase phase, Optional<Game> game,
            Map<ScheduledEventKey, ScheduledEvent> events, long timerVersionCounter) {
        return new Room(base.roomId(), base.config(), base.members(), base.host(), phase, game, events,
                timerVersionCounter);
    }
}
