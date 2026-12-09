package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class RoomLobbyTest {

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
