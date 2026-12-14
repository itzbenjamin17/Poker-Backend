package com.pokergame.views;

import static com.pokergame.views.ViewsTestData.NOW;
import static com.pokergame.views.ViewsTestData.PASSWORD_HASH;
import static com.pokergame.views.ViewsTestData.TIMINGS;
import static com.pokergame.views.ViewsTestData.buildLobby;
import static com.pokergame.views.ViewsTestData.buildLobbyOf;
import static com.pokergame.views.ViewsTestData.buildStartedGame;
import static com.pokergame.views.ViewsTestData.deck;
import static com.pokergame.views.ViewsTestData.fieldNames;
import static com.pokergame.views.ViewsTestData.toJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.ClosedReason;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.views.RoomDataResponse.RoomPlayer;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("unit")
class ViewsRoomTest {

    private static final Instant LATER = NOW.plusSeconds(5);

    @Test
    void givenLobby_whenBuildingRoomView_thenItShowsTheSettingsMembersAndHost() {
        Room room = buildLobbyOf("bob");

        RoomDataResponse view = Views.roomView(room, LATER);

        assertThat(view.roomId()).isEqualTo("room-1");
        assertThat(view.roomName()).isEqualTo("Friday Night");
        assertThat(view.maxPlayers()).isEqualTo(10);
        assertThat(view.buyIn()).isEqualTo(200);
        assertThat(view.smallBlind()).isEqualTo(5);
        assertThat(view.bigBlind()).isEqualTo(10);
        assertThat(view.players()).containsExactly(new RoomPlayer("alice", true), new RoomPlayer("bob", false));
        assertThat(view.gameStarted()).isFalse();
        assertThat(view.gameFinished()).isFalse();
        assertThat(view.serverTimeEpochMs()).isEqualTo(LATER.toEpochMilli());
        assertThat(view.inactivityDeadlineEpochMs()).isEqualTo(NOW.plus(TIMINGS.lobbyInactivity()).toEpochMilli());
        assertThat(view.closedReason()).isNull();
    }

    @Test
    void givenLobby_whenBuildingRoomView_thenTheGameCanStartOnlyWithTwoPlayers() {
        assertThat(Views.roomView(buildLobby(), LATER).canStartGame()).isFalse();
        assertThat(Views.roomView(buildLobbyOf("bob"), LATER).canStartGame()).isTrue();
    }

    @Test
    void givenGameInProgress_whenBuildingRoomView_thenItIsStartedAndCannotBeStartedAgain() {
        Room room = buildStartedGame(deck(""), "bob", "carol");

        RoomDataResponse view = Views.roomView(room, LATER);

        assertThat(view.gameStarted()).isTrue();
        assertThat(view.gameFinished()).isFalse();
        assertThat(view.canStartGame()).isFalse();
        assertThat(view.inactivityDeadlineEpochMs())
                .isEqualTo(NOW.plus(TIMINGS.gameInactivityAllowance()).toEpochMilli());
    }

    @Test
    void givenFinishedGame_whenBuildingRoomView_thenItIsMarkedFinished() {
        Room room = ViewsTestData.buildForfeitedGame();

        RoomDataResponse view = Views.roomView(room, LATER);

        assertThat(view.gameStarted()).isTrue();
        assertThat(view.gameFinished()).isTrue();
        assertThat(view.canStartGame()).isFalse();
        assertThat(view.inactivityDeadlineEpochMs()).isNull();
    }

    @Test
    void givenHostChange_whenBuildingRoomView_thenTheHostFlagFollowsTheRoom() {
        Room started = buildStartedGame(deck(""), "bob", "carol");
        Room disconnected = ViewsTestData.handle(started, new RoomCommand.PlayerDisconnected("bob"));
        Room left = ViewsTestData.handle(disconnected, new RoomCommand.LeaveRoom("alice"));

        RoomDataResponse view = Views.roomView(left, LATER);

        assertThat(view.players()).containsExactly(new RoomPlayer("bob", false), new RoomPlayer("carol", true));
    }

    @Test
    void givenClosingRoom_whenBuildingRoomView_thenItCarriesTheReason() {
        Room room = buildLobbyOf("bob");

        JsonNode closing = toJson(Views.roomView(room, LATER, ClosedReason.HOST_LEFT));
        JsonNode open = toJson(Views.roomView(room, LATER));

        assertThat(closing.path("closedReason").asString()).isEqualTo("HOST_LEFT");
        assertThat(open.has("closedReason")).isFalse();
    }

    @Test
    void givenRoomView_whenSerializing_thenTheKeysAreTheOnesTheFrontendReads() {
        JsonNode json = toJson(Views.roomView(buildLobbyOf("bob"), LATER));

        assertThat(fieldNames(json)).containsExactly("roomId", "roomName", "maxPlayers", "buyIn", "smallBlind",
                "bigBlind", "players", "canStartGame", "gameStarted", "gameFinished", "inactivityDeadlineEpochMs",
                "serverTimeEpochMs");
        assertThat(fieldNames(json.path("players").get(0))).containsExactly("name", "isHost");
    }

    @Test
    void givenRoomWithAPasswordAndMembers_whenSerializingTheRoomView_thenNoSecretAppears() {
        String json = toJson(Views.roomView(buildLobbyOf("bob"), LATER)).toString();

        assertThat(json).doesNotContain(PASSWORD_HASH).doesNotContain("membership-").doesNotContain("password");
    }

    @Test
    void givenRoomView_whenChangingItsPlayers_thenTheListRefusesChanges() {
        RoomDataResponse view = Views.roomView(buildLobbyOf("bob"), LATER);

        assertThatThrownBy(view.players()::clear).isInstanceOf(UnsupportedOperationException.class);
    }
}
