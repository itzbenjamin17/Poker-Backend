package com.pokergame.room;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.BET;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.PlayerAction.RAISE;
import static com.pokergame.room.RoomTestData.act;
import static com.pokergame.room.RoomTestData.deadline;
import static com.pokergame.room.RoomTestData.deck;
import static com.pokergame.room.RoomTestData.fire;
import static com.pokergame.room.RoomTestData.game;
import static com.pokergame.room.RoomTestData.handle;
import static com.pokergame.room.RoomTestData.outcome;
import static com.pokergame.room.RoomTestData.player;
import static com.pokergame.room.RoomTestData.runOut;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Leaving, passing the host on, forfeits and claiming the win, through {@link Room#handle}. */
@Tag("unit")
class RoomDepartureTest {

    private static final String ALICE_WINS_HEADS_UP = "AS AD 2C 7D KH 9S 4C 3D 8H";

    @Test
    void givenHeadsUpMidHand_whenAPlayerLeaves_thenTheOtherWinsByForfeitWithThePot() {
        Room raised = act(RoomTestData.startedWith(deck(""), "bob"), "bob", RAISE, 50);

        Applied applied = (Applied) outcome(raised, new LeaveRoom("alice"));

        Room ended = applied.next();
        GameEnd end = game(ended).gameEnd().orElseThrow();
        assertThat(applied.events()).containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
        assertThat(ended.phase()).isEqualTo(LobbyPhase.FINISHED);
        assertThat(ended.host()).isEqualTo("bob");
        assertThat(end.winner()).contains("bob");
        assertThat(end.winnerChips()).isEqualTo(210);
        assertThat(end.forfeit()).isTrue();
        assertThat(end.abandoned()).isFalse();
        assertThat(end.reason()).contains(GameEndReason.PLAYER_LEFT);
        assertThat(end.forfeitedPlayers()).containsExactly("alice");
        assertThat(end.message()).isEqualTo("bob wins the game with 210 chips!");
        assertThat(end.finalStandings()).containsExactly(
                new GameEnd.FinalStanding("alice", 190), new GameEnd.FinalStanding("bob", 210));
        assertThat(end.finalRoster()).containsExactly("alice", "bob");
        assertThat(player(ended, "alice").out()).isTrue();
        assertThat(game(ended).pot()).isZero();
        assertThat(deadline(ended, ScheduledEventType.CLEANUP))
                .isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.gameEndDisplayDelay()));
    }

    @Test
    void givenHeadsUpAllIn_whenTheOtherLeaves_thenTheAllInPlayerWinsThePot() {
        Room allIn = act(act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL), "alice", ALL_IN);

        Room ended = handle(allIn, new LeaveRoom("bob"));

        assertThat(player(allIn, "alice").chips()).isZero();
        assertThat(game(ended).gameEnd().orElseThrow().winner()).contains("alice");
        assertThat(player(ended, "alice").chips()).isEqualTo(210);
    }

    @Test
    void givenThreePlayers_whenANonActorLeaves_thenTheOthersFinishTheHand() {
        Room left = handle(RoomTestData.startedWith(deck(""), "bob", "carol"), new LeaveRoom("carol"));

        Room room = act(act(left, "bob", CALL), "alice", CHECK);
        while (game(room).phase() != GamePhase.SHOWDOWN) {
            room = act(room, game(room).currentPlayer().orElseThrow().name(), CHECK);
        }

        assertThat(game(left).handContributions()).containsEntry("carol", 5);
        assertThat(game(room).handSettled()).isTrue();
        assertThat(player(room, "alice").chips() + player(room, "bob").chips()).isEqualTo(405);
    }

    @Test
    void givenTheLastSeatsTurn_whenThatPlayerLeaves_thenTheTurnWrapsToTheFirstSeat() {
        // Three-handed: bob has the button, carol (last seat) is small blind and acts after bob.
        Room carolsTurn = act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", CALL);

        Room left = handle(carolsTurn, new LeaveRoom("carol"));

        assertThat(game(carolsTurn).currentPlayer()).map(Player::name).contains("carol");
        assertThat(game(left).currentPlayer()).map(Player::name).contains("alice");
        assertThat(left.legalActions("alice")).contains(CHECK);
    }

    @Test
    void givenNobodyElseCanAct_whenTheActorLeaves_thenTheCardsAreDealtOut() {
        // Four-handed: alice acts first, then bob, carol (small blind) and dave (big blind, last seat).
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol", "dave");
        room = act(act(act(room, "alice", FOLD), "bob", ALL_IN), "carol", ALL_IN);

        Room left = handle(room, new LeaveRoom("dave"));

        assertThat(left.autoAdvancing()).isTrue();
        assertThat(game(left).handContributions()).containsEntry("dave", 10);
        assertThat(game(runOut(left)).handSettled()).isTrue();
    }

    @Test
    void givenThreePlayers_whenTheOnlyOtherPlayerInTheHandLeaves_thenTheHandIsPaidOut() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD);

        Room left = handle(room, new LeaveRoom("carol"));

        assertThat(game(left).handSettled()).isTrue();
        assertThat(game(left).lastHandPayout().orElseThrow().winners()).containsExactly("alice");
        assertThat(player(left, "alice").chips()).isEqualTo(205);
    }

    @Test
    void givenSmallBlindLeftMidHand_whenPlayGoesOn_thenSeatsStayAndTheButtonMovesOn() {
        Room left = handle(RoomTestData.startedWith(deck(""), "bob", "carol"), new LeaveRoom("carol"));

        Room nextHand = RoomTestData.readyAll(act(left, "bob", FOLD), deck(""));

        Seating seating = game(left).seating();
        assertThat(seating.dealer()).contains("bob");
        assertThat(seating.smallBlind()).contains("carol");
        assertThat(seating.bigBlind()).contains("alice");
        Seating heads = game(nextHand).seating();
        assertThat(heads.dealer()).contains("alice");
        assertThat(heads.smallBlind()).contains("alice");
        assertThat(heads.bigBlind()).contains("bob");
        assertThat(game(nextHand).currentPlayer()).map(Player::name).contains("alice");
    }

    @Test
    void givenRiverBet_whenTheLastToActLeaves_thenTheShowdownPaysAndTheCountdownOpens() {
        Room room = act(act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", CALL), "carol", CALL),
                "alice", CHECK);
        while (game(room).phase() != GamePhase.RIVER) {
            room = act(room, game(room).currentPlayer().orElseThrow().name(), CHECK);
        }
        room = act(act(act(room, "carol", CHECK), "alice", BET, 20), "bob", CALL);

        Room left = handle(room, new LeaveRoom("carol"));

        assertThat(game(left).phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(game(left).handSettled()).isTrue();
        assertThat(game(left).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(game(left).lastHandPayout().orElseThrow().winners()).containsExactlyInAnyOrder("bob", "alice");
        assertThat(player(left, "bob").chips() + player(left, "alice").chips()).isEqualTo(410);
        assertThat(game(left).pot()).isZero();
    }

    @Test
    void givenNoConnectedContender_whenTheHostLeaves_thenAContenderBeatsASpectator() {
        Room busted = runOut(act(act(act(RoomTestData.startedWith(deck("AS AD 2C 3D 7H 8C KH 9S 4C 5D JH"),
                "bob", "carol"), "bob", FOLD), "carol", ALL_IN), "alice", CALL));
        Room nextHand = handle(RoomTestData.readyAll(busted, deck("")), new PlayerDisconnected("bob"));

        Room left = handle(nextHand, new LeaveRoom("alice"));

        assertThat(left.members()).contains(new Member("carol", "membership-carol", true));
        assertThat(left.host()).isEqualTo("bob");
    }

    @Test
    void givenHostInGame_whenHostLeaves_thenHostMovesToNextContenderAndPlayGoesOn() {
        // Three-handed: bob has the button and acts first, carol is small blind, alice big blind.
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");

        Applied applied = (Applied) outcome(room, new LeaveRoom("alice"));

        Room next = applied.next();
        assertThat(applied.events()).containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
        assertThat(next.host()).isEqualTo("bob");
        assertThat(next.members()).extracting(Member::name).containsExactly("bob", "carol");
        assertThat(game(next).players()).extracting(Player::name).containsExactly("bob", "carol");
        assertThat(game(next).handContributions()).containsEntry("alice", 10);
        assertThat(game(next).currentPlayer()).map(Player::name).contains("bob");
        assertThat(next.legalActions("bob")).contains(CALL);
    }

    @Test
    void givenHostInGame_whenHostLeaves_thenPlayerWithoutWebSocketIsPassedOver() {
        Room room = RoomTestData.lobbyOf();
        for (String name : List.of("bob", "carol", "dave")) {
            room = handle(room, new RoomCommand.JoinRoom(name, "m-" + name, true));
        }
        room = handle(room, new PlayerReconnected("carol"));
        room = handle(room, new PlayerReconnected("dave"));
        Room started = handle(room, new RoomCommand.StartGame("alice"));

        Room next = handle(started, new LeaveRoom("alice"));

        assertThat(next.host()).isEqualTo("carol");
    }

    @Test
    void givenNonHostInGame_whenLeaving_thenHostStays() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");

        Room next = handle(room, new LeaveRoom("carol"));

        assertThat(next.host()).isEqualTo("alice");
        assertThat(next.members()).extracting(Member::name).containsExactly("alice", "bob");
    }

    @Test
    void givenFinishedRoom_whenTheWinnerLeaves_thenTheHostPassesOnAndTheResultStays() {
        Room ended = fire(runOut(act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"),
                "bob", ALL_IN), "alice", CALL)), ScheduledEventType.GAME_END);

        Applied applied = (Applied) outcome(ended, new LeaveRoom("alice"));

        assertThat(applied.events()).containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
        assertThat(applied.next().members()).extracting(Member::name).containsExactly("bob");
        assertThat(applied.next().host()).isEqualTo("bob");
        assertThat(applied.next().game()).isEqualTo(ended.game());
        assertThat(applied.next().scheduledEvents()).isEqualTo(ended.scheduledEvents());
    }

    @Test
    void givenFinishedRoom_whenTheLastMemberLeaves_thenTheRoomStaysEmptyUntilItsCleanup() {
        Room ended = fire(RoomTestData.startedWith(deck(""), "bob"), ScheduledEventType.TURN_TIMEOUT);

        Applied applied = (Applied) outcome(ended, new LeaveRoom("alice"));

        assertThat(applied.events()).containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
        assertThat(applied.next().members()).isEmpty();
        assertThat(applied.next().game()).isEqualTo(ended.game());
        assertThat(applied.next().scheduledEvents()).isEqualTo(ended.scheduledEvents());
    }

    @Test
    void givenAbandonedGame_whenAPlayerLeaves_thenTheyGoAndThePotIsNotPaidOut() {
        Room abandoned = fire(RoomTestData.startedWith(deck(""), "bob"), ScheduledEventType.GAME_INACTIVITY);

        Room left = handle(abandoned, new LeaveRoom("bob"));

        assertThat(left.members()).extracting(Member::name).containsExactly("alice");
        assertThat(left.game()).isEqualTo(abandoned.game());
        assertThat(game(left).pot()).isEqualTo(15);
    }

    @Test
    void givenExpiredGame_whenAPlayerLeaves_thenItIsAbandonedAndThePlayerStillGoes() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        Applied applied = (Applied) outcome(room, new LeaveRoom("alice"),
                deadline(room, ScheduledEventType.GAME_INACTIVITY));

        Game game = game(applied.next());
        assertThat(game.gameEnd().orElseThrow().abandoned()).isTrue();
        assertThat(game.pot()).isEqualTo(15);
        assertThat(game.handSettled()).isFalse();
        assertThat(game.players()).extracting(Player::name).containsExactly("alice", "bob");
        assertThat(applied.next().members()).extracting(Member::name).containsExactly("bob");
        assertThat(applied.next().host()).isEqualTo("bob");
        assertThat(applied.events()).containsExactly(new MembershipEnded("alice", RoomTestData.ALICE_MEMBERSHIP_ID));
    }

    @Test
    void givenFirstSeatOut_whenTheLastSeatLeavesOnTheirTurn_thenTheTurnSkipsTheFirstSeat() {
        // Four-handed, alice moves all in first and loses to bob's aces; carol and dave fold their blinds.
        Room busted = runOut(act(act(act(act(RoomTestData.startedWith(
                        deck("2C 7D AS AD 5H 6H 5C 6C KH 9S 4C 3D 8H"), "bob", "carol", "dave"),
                "alice", ALL_IN), "bob", CALL), "carol", FOLD), "dave", FOLD));
        // Three-handed now: carol has the button and acts first, then dave in the last seat.
        Room davesTurn = act(RoomTestData.readyAll(busted, deck("")), "carol", CALL);

        Room left = handle(davesTurn, new LeaveRoom("dave"));

        assertThat(player(davesTurn, "alice").out()).isTrue();
        assertThat(game(davesTurn).currentPlayer()).map(Player::name).contains("dave");
        assertThat(game(left).currentPlayer()).map(Player::name).contains("bob");
    }

    @Test
    void givenAllInRunout_whenAPlayerLeaves_thenTheyForfeitAndTheRunoutTimerIsStale() {
        Room allIn = act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"), "bob", ALL_IN), "alice", CALL);
        RoomCommand.TimerFired nextStreet = RoomTestData.firing(allIn, ScheduledEventKey.of(ScheduledEventType.AUTO_ADVANCE));

        Room left = handle(allIn, new LeaveRoom("bob"));

        assertThat(game(left).gameEnd().orElseThrow().winner()).contains("alice");
        assertThat(outcome(left, nextStreet)).isEqualTo(new Applied(left, List.of()));
    }

    @Test
    void givenThreePlayers_whenOpponentsDisconnect_thenOnlyTheLastConnectedMayClaim() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        Room bobGone = handle(room, new PlayerDisconnected("bob"));
        Room bothGone = handle(bobGone, new PlayerDisconnected("carol"));

        assertThat(List.of("alice", "bob", "carol")).noneMatch(room::claimWinEligible);
        assertThat(List.of("alice", "bob", "carol")).noneMatch(bobGone::claimWinEligible);
        assertThat(bothGone.claimWinEligible("alice")).isTrue();
        assertThat(bothGone.claimWinEligible("bob")).isFalse();
        assertThat(bothGone.claimWinEligible("dave")).isFalse();
    }

    @Test
    void givenAllInRunout_whenTheOpponentDisconnects_thenClaimableUntilTheShowdown() {
        Room allIn = act(act(RoomTestData.startedWith(deck(ALICE_WINS_HEADS_UP), "bob"), "bob", ALL_IN), "alice", CALL);
        Room disconnected = handle(allIn, new PlayerDisconnected("bob"));

        Room decided = runOut(disconnected);
        Room ended = fire(decided, ScheduledEventType.GAME_END);

        assertThat(disconnected.autoAdvancing()).isTrue();
        assertThat(disconnected.claimWinEligible("alice")).isTrue();
        assertThat(decided.claimWinEligible("alice")).isFalse();
        assertThat(ended.claimWinEligible("alice")).isFalse();
    }

    @Test
    void givenDisconnectedOpponents_whenTheLastConnectedClaimsTheWin_thenTheyForfeit() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        room = handle(handle(room, new PlayerDisconnected("bob")), new PlayerDisconnected("carol"));

        Applied claimed = (Applied) outcome(room, new ClaimWin("alice"));

        Room ended = claimed.next();
        GameEnd end = game(ended).gameEnd().orElseThrow();
        assertThat(claimed.events()).containsExactly(new MembershipEnded("bob", "membership-bob"),
                new MembershipEnded("carol", "membership-carol"));
        assertThat(end.winner()).contains("alice");
        assertThat(end.reason()).contains(GameEndReason.DISCONNECTED);
        assertThat(end.forfeitedPlayers()).containsExactly("bob", "carol");
        assertThat(ended.members()).extracting(Member::name).containsExactly("alice");
        assertThat(player(ended, "alice").chips()).isEqualTo(205);
    }

    @Test
    void givenGameWonByAClaim_whenTheWinnerClaimsAgain_thenNothingChanges() {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        Room ended = handle(handle(room, new PlayerDisconnected("bob")), new ClaimWin("alice"));

        Outcome again = outcome(ended, new ClaimWin("alice"));

        assertThat(again).isEqualTo(new Applied(ended, List.of()));
    }

    @Test
    void givenOpponentWhoReconnected_whenClaimingTheWin_thenRefusedAndTheGameGoesOn() {
        Room room = handle(handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob")),
                new PlayerReconnected("bob"));

        Outcome outcome = outcome(room, new ClaimWin("alice"));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.CLAIM_WIN_NOT_AVAILABLE, "Cannot claim win right now."));
        assertThat(room.phase()).isEqualTo(LobbyPhase.IN_GAME);
    }

    @Test
    void givenAbandonedGame_whenClaimingTheWin_thenGameAbandoned() {
        Room abandoned = fire(handle(RoomTestData.startedWith(deck(""), "bob"), new PlayerDisconnected("bob")),
                ScheduledEventType.GAME_INACTIVITY);

        Outcome outcome = outcome(abandoned, new ClaimWin("alice"));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_ABANDONED, "Game was abandoned due to inactivity."));
    }

    @Test
    void givenLobby_whenClaimingTheWin_thenGameNotFound() {
        Outcome outcome = outcome(RoomTestData.lobbyOf("bob"), new ClaimWin("alice"));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found"));
    }

    @Test
    void givenFinishedGameJustBeforeItsCleanup_whenClaimingTheWin_thenNothingChanges() {
        Room ended = fire(RoomTestData.startedWith(deck(""), "bob"), ScheduledEventType.TURN_TIMEOUT);

        Outcome outcome = outcome(ended, new ClaimWin("alice"),
                deadline(ended, ScheduledEventType.CLEANUP).minusMillis(1));

        assertThat(outcome).isEqualTo(new Applied(ended, List.of()));
    }

    @Test
    void givenFinishedGameAtItsCleanupDeadline_whenClaimingTheWin_thenGameNotFound() {
        Room ended = fire(RoomTestData.startedWith(deck(""), "bob"), ScheduledEventType.TURN_TIMEOUT);

        Outcome outcome = outcome(ended, new ClaimWin("alice"), deadline(ended, ScheduledEventType.CLEANUP));

        assertThat(outcome).isEqualTo(new Rejected(RejectionCode.GAME_NOT_FOUND, "Game not found"));
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    void givenRandomGame_whenPlayersLeaveAtRandom_thenChipsAreKeptAndTheTurnStaysValid(
            long seed) {
        Random random = new Random(seed);
        Room room = RoomTestData.startedWith(RoomTestData.shuffled(random), "bob", "carol", "dave", "erin");
        int departedChips = 0;

        for (int step = 0; step < 400 && room.phase() == LobbyPhase.IN_GAME; step++) {
            Map<String, Integer> before = stacks(room);
            room = randomStep(room, random);
            Map<String, Integer> after = stacks(room);
            for (Map.Entry<String, Integer> stack : before.entrySet()) {
                if (!after.containsKey(stack.getKey())) {
                    departedChips += stack.getValue();
                }
            }
            Game game = game(room);
            assertThat(after.values().stream().mapToInt(Integer::intValue).sum() + game.pot() + departedChips)
                    .isEqualTo(1000);
            if (room.phase() == LobbyPhase.IN_GAME && game.phase() != GamePhase.SHOWDOWN && !room.autoAdvancing()) {
                assertThat(game.currentPlayer()).hasValueSatisfying(player -> assertThat(player.canAct()).isTrue());
            }
        }
        assertThat(room.phase()).isEqualTo(LobbyPhase.FINISHED);
    }

    private static Room randomStep(Room room, Random random) {
        if (random.nextInt(10) == 0) {
            List<Member> members = room.members();
            return handle(room, new LeaveRoom(members.get(random.nextInt(members.size())).name()));
        }
        if (room.autoAdvancing()) {
            return fire(room, ScheduledEventType.AUTO_ADVANCE);
        }
        if (room.scheduledEvents().containsKey(ScheduledEventKey.of(ScheduledEventType.GAME_END))) {
            return fire(room, ScheduledEventType.GAME_END);
        }
        if (game(room).readyGate() == ReadyGateState.COUNTING_DOWN) {
            return RoomTestData.readyAll(room, RoomTestData.shuffled(random));
        }
        return RoomTestData.randomMove(room, random);
    }

    private static Map<String, Integer> stacks(Room room) {
        return game(room).players().stream().collect(Collectors.toMap(Player::name, Player::chips));
    }
}
