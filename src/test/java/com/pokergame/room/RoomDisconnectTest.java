package com.pokergame.room;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.RoomTestData.NOW;
import static com.pokergame.room.RoomTestData.TIMINGS;
import static com.pokergame.room.RoomTestData.act;
import static com.pokergame.room.RoomTestData.deck;
import static com.pokergame.room.RoomTestData.fire;
import static com.pokergame.room.RoomTestData.fireGrace;
import static com.pokergame.room.RoomTestData.firing;
import static com.pokergame.room.RoomTestData.game;
import static com.pokergame.room.RoomTestData.handle;
import static com.pokergame.room.RoomTestData.outcome;
import static com.pokergame.room.RoomTestData.player;
import static com.pokergame.room.RoomTestData.runOut;
import static com.pokergame.room.ScheduledEventType.DISCONNECT_GRACE;
import static com.pokergame.room.ScheduledEventType.GAME_INACTIVITY;
import static com.pokergame.room.ScheduledEventType.TURN_TIMEOUT;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.StartGame;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Disconnect grace, reconnecting, and the win of a player who is away when their last opponent goes. */
@Tag("unit")
class RoomDisconnectTest {

    private static final Instant LATER = NOW.plusSeconds(30);
    // Three-handed, alice wins a showdown against carol's all-in and carol is left with no chips.
    private static final String CAROL_BUSTS = "AS AD 2C 3D 7H 8C KH 9S 4C 5D JH";

    @Test
    void givenReadyPlayer_whenTheyDisconnect_thenGraceStartsAndTheirReadyMarkGoes() {
        Room countdown = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);
        Room ready = handle(countdown, new PlayerReady("alice"));

        Room disconnected = handle(ready, new PlayerDisconnected("alice"), LATER);

        assertThat(disconnected.isConnected("alice")).isFalse();
        assertThat(player(disconnected, "alice").readyForNextHand()).isFalse();
        assertThat(disconnected.scheduledEvents().get(ScheduledEventKey.disconnectGrace("alice")).at())
                .isEqualTo(LATER.plus(TIMINGS.disconnectGracePeriod()));
        assertThat(game(disconnected).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
    }

    @Test
    void givenDisconnectedPlayer_whenTheirLastWebSocketClosesAgain_thenNothingChanges() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));

        assertThat(outcome(disconnected, new PlayerDisconnected("bob"), LATER))
                .isEqualTo(new Applied(disconnected, List.of()));
    }

    @Test
    void givenDisconnectedPlayersTurn_whenTheyAct_thenRefusedAndThePotStays() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));

        Outcome outcome = outcome(disconnected, new PlayerActed("bob", CALL, 0));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.PLAYER_DISCONNECTED,
                "You're disconnected. Reconnect to take your turn."));
    }

    @Test
    void givenDisconnectedPlayer_whenTheyReturnInTime_thenTheGraceStopsAndTheyPlayOn() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));
        TimerFired grace = firing(disconnected, ScheduledEventKey.disconnectGrace("bob"));

        Room back = handle(disconnected, new PlayerReconnected("bob"));
        Room flop = act(act(back, "bob", CALL), "alice", CHECK);

        assertThat(back.isConnected("bob")).isTrue();
        assertThat(back.scheduledEvents()).doesNotContainKey(ScheduledEventKey.disconnectGrace("bob"));
        assertThat(outcome(back, grace)).isEqualTo(new Applied(back, List.of()));
        assertThat(game(flop).phase()).isEqualTo(GamePhase.FLOP);
    }

    @Test
    void givenSecondDisconnect_whenTheFirstGraceFires_thenOnlyTheNewGraceRemovesThem() {
        Room first = handle(RoomTestData.startedWith(deck(""), "bob", "carol"), new PlayerDisconnected("carol"));
        TimerFired firstGrace = firing(first, ScheduledEventKey.disconnectGrace("carol"));
        Room again = handle(handle(first, new PlayerReconnected("carol")), new PlayerDisconnected("carol"), LATER);

        Outcome stale = outcome(again, firstGrace);
        Room removed = fireGrace(again, "carol");

        assertThat(stale).isEqualTo(new Applied(again, List.of()));
        assertThat(removed.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenJoinerWhoNeverOpensAWebSocket_whenTheirGraceRunsOut_thenTheyLeaveTheLobby() {
        Room joined = handle(RoomTestData.lobbyOf(), new JoinRoom("bob", RoomTestData.BOB_MEMBERSHIP_ID, true));

        Applied applied = (Applied) outcome(joined, firing(joined, ScheduledEventKey.disconnectGrace("bob")));

        assertThat(applied.events()).containsExactly(new MembershipEnded("bob", RoomTestData.BOB_MEMBERSHIP_ID));
        assertThat(applied.next().members()).extracting(Member::name).containsExactly("alice");
    }

    @Test
    void givenHostWhoNeverOpensAWebSocket_whenTheirGraceRunsOut_thenTheLobbyCloses() {
        Room lobby = RoomTestData.lobby();

        Applied applied = (Applied) outcome(lobby, firing(lobby, ScheduledEventKey.disconnectGrace("alice")));

        assertThat(applied.events()).containsExactly(new RoomClosed(Optional.of(ClosedReason.HOST_LEFT)));
    }

    @Test
    void givenPlayerNeverConnected_whenTheGameStarts_thenTheirGraceKeepsRunning() {
        Room lobby = handle(RoomTestData.lobbyOf(), new JoinRoom("bob", "m-bob", true));
        ScheduledEvent grace = lobby.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob"));

        Room started = handle(lobby, new StartGame("alice"));

        assertThat(started.isConnected("bob")).isFalse();
        assertThat(started.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob"))).isEqualTo(grace);
    }

    @Test
    void givenThreePlayers_whenAGraceRunsOut_thenThatPlayerLeavesAndPlayGoesOn() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob", "carol"), new PlayerDisconnected("carol"));

        Applied applied = (Applied) outcome(disconnected,
                firing(disconnected, ScheduledEventKey.disconnectGrace("carol")));

        Room next = applied.next();
        assertThat(applied.events()).containsExactly(new MembershipEnded("carol", "membership-carol"));
        assertThat(game(next).players()).extracting(Player::name).containsExactly("alice", "bob");
        assertThat(next.phase()).isEqualTo(LobbyPhase.IN_GAME);
        assertThat(next.legalActions("bob")).contains(CALL);
    }

    @Test
    void givenKnockedOutPlayer_whenTheirGraceRunsOut_thenTheyLeaveRoomAndGame() {
        Room busted = runOut(act(act(act(RoomTestData.startedWith(deck(CAROL_BUSTS), "bob", "carol"),
                "bob", FOLD), "carol", ALL_IN), "alice", CALL));
        Room nextHand = RoomTestData.readyAll(busted, deck(""));
        Room disconnected = handle(nextHand, new PlayerDisconnected("carol"));

        Room removed = fireGrace(disconnected, "carol");

        assertThat(player(nextHand, "carol").out()).isTrue();
        assertThat(removed.members()).extracting(Member::name).containsExactly("alice", "bob");
        assertThat(game(removed).players()).extracting(Player::name).containsExactly("alice", "bob");
        assertThat(removed.phase()).isEqualTo(LobbyPhase.IN_GAME);
    }

    @Test
    void givenHeadsUp_whenTheOpponentsGraceRunsOut_thenTheOtherWinsByForfeit() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));

        Room fired = fireGrace(disconnected, "bob");

        GameEnd end = game(fired).gameEnd().orElseThrow();
        assertThat(end.winner()).contains("alice");
        assertThat(end.reason()).contains(GameEndReason.DISCONNECTED);
        assertThat(end.forfeitedPlayers()).containsExactly("bob");
        assertThat(fired.members()).extracting(Member::name).containsExactly("alice");
    }

    @Test
    void givenDisconnectedOpponent_whenTheOthersTurnRunsOut_thenTheDisconnectedPlayerWinsAtOnce() {
        Room room = timeOutAliceWhileBobIsAway();

        Game game = game(room);
        GameEnd end = game.gameEnd().orElseThrow();
        assertThat(room.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(end.winner()).contains("bob");
        assertThat(end.forfeit()).isTrue();
        assertThat(end.reason()).contains(GameEndReason.TURN_TIMEOUT);
        assertThat(end.forfeitedPlayers()).containsExactly("alice");
        assertThat(player(room, "alice").out()).isTrue();
        assertThat(player(room, "bob").chips()).isEqualTo(210);
        assertThat(game.pot()).isZero();
        assertThat(room.members()).extracting(Member::name).containsExactly("bob");
        assertThat(room.host()).isEqualTo("bob");
        assertThat(room.isConnected("bob")).isFalse();
        assertThat(room.scheduledEvents().keySet()).containsExactlyInAnyOrder(
                ScheduledEventKey.disconnectGrace("bob"), ScheduledEventKey.of(ScheduledEventType.CLEANUP));
        assertThat(RoomTestData.deadline(room, ScheduledEventType.CLEANUP))
                .isEqualTo(NOW.plus(TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenDisconnectedOpponent_whenTheOtherLeaves_thenTheDisconnectedPlayerWinsAtOnce() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));
        ScheduledEvent grace = disconnected.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob"));

        Room ended = handle(disconnected, new LeaveRoom("alice"));

        GameEnd end = game(ended).gameEnd().orElseThrow();
        assertThat(ended.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(end.winner()).contains("bob");
        assertThat(end.reason()).contains(GameEndReason.PLAYER_LEFT);
        assertThat(end.forfeitedPlayers()).containsExactly("alice");
        assertThat(ended.members()).extracting(Member::name).containsExactly("bob");
        assertThat(ended.scheduledEvents().get(ScheduledEventKey.disconnectGrace("bob"))).isEqualTo(grace);
    }

    @Test
    void givenBothPlayersDisconnected_whenOnesGraceRunsOut_thenTheOtherWinsAtOnce() {
        Room started = RoomTestData.startedWith(deck(""), "bob");
        Room bothAway = handle(handle(started, new PlayerDisconnected("alice")), new PlayerDisconnected("bob"));

        Room ended = fireGrace(bothAway, "alice");

        GameEnd end = game(ended).gameEnd().orElseThrow();
        assertThat(ended.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(end.winner()).contains("bob");
        assertThat(end.reason()).contains(GameEndReason.DISCONNECTED);
        assertThat(end.forfeitedPlayers()).containsExactly("alice");
        assertThat(ended.members()).extracting(Member::name).containsExactly("bob");
    }

    @Test
    void givenDisconnectedOpponentAndABustedPlayer_whenTheOthersTurnRunsOut_thenTheBustedPlayerStays() {
        Room busted = runOut(act(act(act(RoomTestData.startedWith(deck(CAROL_BUSTS), "bob", "carol"),
                "bob", FOLD), "carol", ALL_IN), "alice", CALL));
        // Heads-up now: alice has the button and acts first.
        Room nextHand = handle(RoomTestData.readyAll(busted, deck("")), new PlayerDisconnected("bob"));

        Applied applied = (Applied) outcome(nextHand, firing(nextHand, ScheduledEventKey.of(TURN_TIMEOUT)));

        Room ended = applied.next();
        assertThat(game(nextHand).currentPlayer()).map(Player::name).contains("alice");
        assertThat(game(ended).gameEnd().orElseThrow().winner()).contains("bob");
        assertThat(applied.events())
                .containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
        assertThat(ended.members()).extracting(Member::name).containsExactly("bob", "carol");
        assertThat(ended.phase()).isEqualTo(LobbyPhase.FINISHED);
    }

    @Test
    void givenDisconnectedWinner_whenTheyReconnect_thenTheyAreStillTheWinnerOfTheFinishedGame() {
        Room ended = timeOutAliceWhileBobIsAway();

        Room back = handle(ended, new PlayerReconnected("bob"), LATER);

        GameEnd end = game(back).gameEnd().orElseThrow();
        assertThat(back).isEqualTo(ended);
        assertThat(back.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(end.winner()).contains("bob");
        assertThat(end.finalRoster()).contains("bob");
        assertThat(back.members()).extracting(Member::name).containsExactly("bob");
    }

    @Test
    void givenDisconnectedWinner_whenTheirGraceRunsOut_thenOnlyTheGraceTimerGoes() {
        Room ended = timeOutAliceWhileBobIsAway();

        Room fired = fireGrace(ended, "bob");

        assertThat(fired.members()).isEqualTo(ended.members());
        assertThat(fired.game()).isEqualTo(ended.game());
        assertThat(fired.scheduledEvents().keySet())
                .containsExactly(ScheduledEventKey.of(ScheduledEventType.CLEANUP));
    }

    @Test
    void givenDisconnectedWinner_whenTheCleanupTimerFires_thenTheRoomClosesWithNoReason() {
        Room ended = timeOutAliceWhileBobIsAway();

        Applied applied = (Applied) outcome(ended, firing(ended, ScheduledEventKey.of(ScheduledEventType.CLEANUP)));

        assertThat(applied.events()).containsExactly(new RoomClosed(Optional.empty()));
        assertThat(applied.next().scheduledEvents()).isEmpty();
    }

    @Test
    void givenCountdown_whenTheOnlyUnreadyPlayerDisconnects_thenTheNextHandStarts() {
        Room countdown = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);
        Room ready = handle(handle(countdown, new PlayerReady("alice")), new PlayerReady("bob"));

        Room next = handle(ready, new PlayerDisconnected("carol"));

        assertThat(game(next).handNumber()).isEqualTo(2);
        assertThat(game(next).activePlayers()).extracting(Player::name).contains("carol");
    }

    @Test
    void givenDecidedGame_whenADisconnectedPlayersGraceRunsOut_thenTheGameEndsAtOnce() {
        Room decided = runOut(act(act(RoomTestData.startedWith(deck("AS AD 2C 7D KH 9S 4C 3D 8H"), "bob"),
                "bob", ALL_IN), "alice", CALL));
        Room disconnected = handle(decided, new PlayerDisconnected("bob"));

        Room fired = fireGrace(disconnected, "bob");

        assertThat(disconnected.scheduledEvents()).containsKey(ScheduledEventKey.of(ScheduledEventType.GAME_END));
        assertThat(fired.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(game(fired).gameEnd().orElseThrow().winner()).contains("alice");
        assertThat(game(fired).gameEnd().orElseThrow().forfeit()).isFalse();
        assertThat(fired.members()).extracting(Member::name).containsExactly("alice");
    }

    @Test
    void givenAbandonedGame_whenAPlayersGraceRunsOut_thenOnlyTheGraceTimerGoes() {
        Room abandoned = abandonedWithBobDisconnected();

        Room fired = fireGrace(abandoned, "bob");

        assertThat(fired.members()).isEqualTo(abandoned.members());
        assertThat(fired.game()).isEqualTo(abandoned.game());
        assertThat(fired.scheduledEvents().keySet()).extracting(ScheduledEventKey::type)
                .doesNotContain(DISCONNECT_GRACE);
    }

    @Test
    void givenAbandonedGame_whenADisconnectedPlayerReconnects_thenNothingChanges() {
        Room abandoned = abandonedWithBobDisconnected();

        Outcome outcome = outcome(abandoned, new PlayerReconnected("bob"));

        assertThat(outcome).isEqualTo(new Applied(abandoned, List.of()));
    }

    @Test
    void givenAbandonedGame_whenAConnectedPlayerDisconnects_thenNothingChanges() {
        Room abandoned = abandonedWithBobDisconnected();

        Outcome outcome = outcome(abandoned, new PlayerDisconnected("alice"));

        assertThat(outcome).isEqualTo(new Applied(abandoned, List.of()));
    }

    private static Room abandonedWithBobDisconnected() {
        Room disconnected = handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob"));
        return fire(disconnected, GAME_INACTIVITY);
    }

    // Heads-up: bob calls and disconnects, then alice's turn runs out, so bob is the one contender left.
    private static Room timeOutAliceWhileBobIsAway() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL);
        room = handle(room, new PlayerDisconnected("bob"));
        return fire(room, TURN_TIMEOUT);
    }
}
