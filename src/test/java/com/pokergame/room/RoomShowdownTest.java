package com.pokergame.room;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.BET;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.PlayerAction.RAISE;
import static com.pokergame.room.RoomTestData.act;
import static com.pokergame.room.RoomTestData.deck;
import static com.pokergame.room.RoomTestData.fire;
import static com.pokergame.room.RoomTestData.game;
import static com.pokergame.room.RoomTestData.player;
import static com.pokergame.room.RoomTestData.stack;
import static com.pokergame.room.RoomTestData.withStacks;
import static com.pokergame.room.RoomTestData.runOut;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.StartGame;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Pots and showdown through {@link Room#handle} with stacked decks. Hole cards go two at a time to each player
 * in join order, then the flop, turn and river.
 */
@Tag("unit")
class RoomShowdownTest {

    @Test
    void givenEveryoneElseFolds_whenTheHandEnds_thenTheLastPlayerWinsWithoutCardsAndTheUncalledBetComesBack() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", RAISE, 45);

        Room settled = act(room, "alice", FOLD);

        Game game = game(settled);
        assertThat(game.phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(game.communityCards()).isEmpty();
        assertThat(game.wentToShowdown()).isFalse();
        HandPayout payout = game.lastHandPayout().orElseThrow();
        assertThat(payout.winners()).containsExactly("bob");
        assertThat(payout.potWinnings()).isEqualTo(Map.of("bob", 20));
        assertThat(payout.refunds()).isEqualTo(Map.of("bob", 40));
        assertThat(player(settled, "bob").chips()).isEqualTo(210);
        assertThat(player(settled, "bob").handRank()).isEqualTo(HandRank.NO_HAND);
        assertThat(player(settled, "alice").chips()).isEqualTo(190);
        assertThat(game.pot()).isZero();
    }

    @Test
    void givenHandCheckedDownHeadsUp_whenTheRiverIsChecked_thenTheHigherPairWinsThePot() {
        Room room = checkedDownHeadsUp(deck("KS KD QS QD 2C 7H 9D 3S 4C"));

        Game game = game(room);
        assertThat(game.phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(game.communityCards()).hasSize(5);
        assertThat(game.wentToShowdown()).isTrue();
        assertThat(game.lastHandPayout().orElseThrow().winners()).containsExactly("alice");
        assertThat(player(room, "alice").chips()).isEqualTo(210);
        assertThat(player(room, "bob").chips()).isEqualTo(190);
        assertThat(player(room, "alice").handRank()).isEqualTo(HandRank.ONE_PAIR);
        assertThat(player(room, "alice").bestHand()).containsExactlyInAnyOrderElementsOf(RoomTestData.cards("4C 7H 9D KS KD"));
        assertThat(player(room, "bob").handRank()).isEqualTo(HandRank.ONE_PAIR);
    }

    @Test
    void givenRiverCallThatEndsTheBetting_whenApplied_thenTheShowdownIsSettledAtOnce() {
        Room river = checkedToTheRiver(deck("KS KD QS QD 2C 7H 9D 3S 4C"));
        Room bet = act(river, "alice", BET, 20);

        Room called = act(bet, "bob", CALL);

        assertThat(game(called).phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(game(called).handSettled()).isTrue();
        assertThat(player(called, "alice").chips()).isEqualTo(230);
        assertThat(called.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
    }

    @Test
    void givenTiedHandsAndAnOddPot_whenSplitting_thenTheOddChipGoesToTheFirstWinnerLeftOfTheButton() {
        // Bob has the button; carol posts the small blind and folds, so the pot of 25 splits between alice and bob.
        Room room = RoomTestData.startedWith(deck("2C 3D 2D 3C 4H 5H AS KS QS JS 10S"), "bob", "carol");
        room = act(room, "bob", CALL);
        room = act(room, "carol", FOLD);
        room = act(room, "alice", CHECK);
        for (int street = 0; street < 3; street++) {
            room = act(act(room, "alice", CHECK), "bob", CHECK);
        }

        HandPayout payout = game(room).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("alice", 13, "bob", 12));
        assertThat(payout.remainder()).isZero();
        assertThat(player(room, "alice").chips()).isEqualTo(203);
        assertThat(player(room, "bob").chips()).isEqualTo(202);
        assertThat(player(room, "carol").chips()).isEqualTo(195);
        assertThat(game(room).pot()).isZero();
    }

    @Test
    void givenTiedOddPotsInTwoHands_whenTheButtonMoves_thenTheOddChipMovesWithIt() {
        String tieOnARoyalBoard = "2C 3D 2D 3C 4H 5H AS KS QS JS 10S";
        Room first = RoomTestData.startedWith(deck(tieOnARoyalBoard), "bob", "carol");
        first = act(act(act(first, "bob", CALL), "carol", FOLD), "alice", CHECK);
        for (int street = 0; street < 3; street++) {
            first = act(act(first, "alice", CHECK), "bob", CHECK);
        }
        assertThat(game(first).lastHandPayout().orElseThrow().potWinnings()).isEqualTo(Map.of("alice", 13, "bob", 12));

        // Second hand: carol has the button, alice posts the small blind and folds, bob and carol tie.
        Room second = RoomTestData.handle(RoomTestData.handle(first, new PlayerReady("alice")), new PlayerReady("bob"));
        second = RoomTestData.handle(second, new PlayerReady("carol"), deck(tieOnARoyalBoard));
        assertThat(game(second).seating().dealer()).contains("carol");
        second = act(act(act(second, "carol", CALL), "alice", FOLD), "bob", CHECK);
        for (int street = 0; street < 3; street++) {
            second = act(act(second, "bob", CHECK), "carol", CHECK);
        }

        HandPayout payout = game(second).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("bob", 13, "carol", 12));
        assertThat(payout.remainder()).isZero();
        assertThat(game(second).pot()).isZero();
        assertThat(game(second).carryOverPot()).isZero();
    }

    @Test
    void givenAllInsOfDifferentSizes_whenTheRunoutEnds_thenMainAndSidePotsGoToTheirBestEligibleHands() {
        // Carol (60) has the best hand, alice (190) the second best and bob the worst.
        Room room = withStacks(deck("KS KH QS QH AS AH 2C 7D 9C 3D 8S"),
                stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(room, "carol", ALL_IN);
        room = act(room, "alice", ALL_IN);
        room = act(room, "bob", CALL);

        assertThat(room.autoAdvancing()).isTrue();
        assertThat(game(room).potBreakdown()).containsExactly(180, 260);
        assertThat(game(room).uncalledAmount()).isZero();

        Room settled = runOut(room);

        HandPayout payout = game(settled).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("carol", 180, "alice", 260));
        assertThat(payout.refunds()).isEmpty();
        assertThat(player(settled, "carol").chips()).isEqualTo(180);
        assertThat(player(settled, "alice").chips()).isEqualTo(260);
        assertThat(player(settled, "bob").chips()).isEqualTo(160);
    }

    @Test
    void givenSplitSidePot_whenSettling_thenItSplitsWhileTheMainPotGoesToTheShortStack() {
        // Carol has a flush; alice and bob both have the same straight for the side pot.
        Room room = withStacks(deck("10H 3S 10S 3H AC KC 9C 8D 7C 6D 2C"),
                stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(room, "carol", ALL_IN);
        room = act(room, "alice", ALL_IN);
        room = act(room, "bob", CALL);

        Room settled = runOut(room);

        HandPayout payout = game(settled).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("carol", 180, "alice", 130, "bob", 130));
        assertThat(payout.winners()).containsExactlyInAnyOrder("carol", "alice", "bob");
    }

    @Test
    void givenUncalledShove_whenTheRunoutEnds_thenTheExcessIsRefundedAndLeftOutOfThePotBreakdown() {
        // Alice (205) shoves; bob (195) can only call all-in, so 10 of alice's chips are uncalled.
        Room room = withStacks(deck("2C 7D AS AH KD QC 9S 4H 3C"), stack("alice", 205), stack("bob", 195));
        room = act(act(room, "alice", ALL_IN), "bob", CALL);

        assertThat(game(room).potBreakdown()).containsExactly(390);
        assertThat(game(room).uncalledAmount()).isEqualTo(10);

        Room settled = runOut(room);

        HandPayout payout = game(settled).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("bob", 390));
        assertThat(payout.refunds()).isEqualTo(Map.of("alice", 10));
        assertThat(player(settled, "alice").chips()).isEqualTo(10);
        assertThat(player(settled, "bob").chips()).isEqualTo(390);
        assertThat(game(settled).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
    }

    @Test
    void givenFoldedPlayersDeadMoney_whenTheLastBetIsFolded_thenDeadMoneyIsWonAndOnlyTheUnmatchedBetComesBack() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", RAISE, 100);
        room = act(room, "carol", CALL);
        room = act(room, "alice", FOLD);
        room = act(room, "carol", BET, 50);

        Room settled = act(room, "bob", FOLD);

        HandPayout payout = game(settled).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("carol", 210));
        assertThat(payout.refunds()).isEqualTo(Map.of("carol", 50));
        assertThat(player(settled, "carol").chips()).isEqualTo(310);
        assertThat(player(settled, "bob").chips()).isEqualTo(100);
        assertThat(player(settled, "alice").chips()).isEqualTo(190);
    }

    @Test
    void givenAllInFacingAPendingCall_whenReadingThePot_thenLiveLayersShowAndNothingIsUncalled() {
        Room room = withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(room, "carol", ALL_IN);
        room = act(room, "alice", CALL);
        room = act(room, "bob", RAISE, 190);

        assertThat(game(room).potBreakdown()).containsExactly(180, 140);
        assertThat(game(room).uncalledAmount()).isZero();
    }

    @Test
    void givenPlayerWhoLeftMidHand_whenTheHandIsSettled_thenTheirChipsStayInThePot() {
        Room room = act(RoomTestData.startedWith(deck("2C 3D KS KD QS QD 4H 7S 9C JD 8H"), "bob", "carol"),
                "bob", CALL);
        room = act(room, "carol", CALL);
        room = act(room, "alice", CHECK);
        room = RoomTestData.handle(room, new LeaveRoom("alice"));
        for (int street = 0; street < 3; street++) {
            room = act(act(room, "carol", CHECK), "bob", CHECK);
        }

        HandPayout payout = game(room).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("bob", 30));
        assertThat(payout.refunds()).isEmpty();
        assertThat(player(room, "bob").chips()).isEqualTo(220);
        assertThat(player(room, "carol").chips()).isEqualTo(190);
    }

    @Test
    void givenOnePlayerWinsEveryChip_whenTheShowdownSettles_thenNoReadyGateOpens() {
        Room room = RoomTestData.startedWith(deck("AS AH KS KH 2C 7D 9C 3D 8S"), "bob");
        room = act(act(room, "bob", ALL_IN), "alice", CALL);

        Room settled = runOut(room);

        assertThat(player(settled, "alice").chips()).isEqualTo(400);
        assertThat(game(settled).readyGate()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(settled.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
    }

    @Test
    void givenFoldedChipsAtThreeLevels_whenTheTiedHandIsSplit_thenItIsOnePotWithNoOddChip() {
        // Six-handed: erin raises to 25, frank calls and folds on the flop, the blinds fold pre-flop, and alice
        // calls everything. Left unmerged, the 25 and 45 chip layers would each give out an odd chip.
        Room room = RoomTestData.startedWith(deck("2C 3D 2D 3C 4H 5H 4C 5C 6H 7H 6C 7C AS KS QS JS 10S"),
                "bob", "carol", "dave", "erin", "frank");
        room = act(act(room, "erin", RAISE, 25), "frank", CALL);
        room = act(act(act(act(room, "alice", CALL), "bob", FOLD), "carol", FOLD), "dave", FOLD);
        room = act(act(act(room, "erin", BET, 75), "frank", FOLD), "alice", CALL);
        for (int street = 0; street < 2; street++) {
            room = act(act(room, "erin", CHECK), "alice", CHECK);
        }

        HandPayout payout = game(room).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("erin", 120, "alice", 120));
        assertThat(payout.remainder()).isZero();
    }

    @Test
    void givenFoldedAndDepartedChipsAboveTheOnlyAllIn_whenSettling_thenTheyJoinTheAllInPlayersPot() {
        // Carol (60) goes all-in; alice and bob bet more, then alice folds and bob leaves.
        Room room = withStacks(deck("2C 3D AS AH 7D 8D 9C JS 4H 5S QC"),
                stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(act(act(room, "carol", ALL_IN), "alice", CALL), "bob", CALL);
        room = act(act(room, "alice", BET, 50), "bob", CALL);
        room = act(act(room, "alice", CHECK), "bob", BET, 100);
        room = act(room, "alice", FOLD);

        Room settled = RoomTestData.handle(room, new LeaveRoom("bob"));

        HandPayout payout = game(settled).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("carol", 380));
        assertThat(payout.refunds()).isEmpty();
        assertThat(player(settled, "carol").chips()).isEqualTo(380);
        assertThat(player(settled, "alice").chips()).isEqualTo(80);
    }

    @Test
    void givenFourAllInsOfDifferentSizes_whenTheRunoutEnds_thenThreePotsGoToTheirBestHandsAndTheExcessIsRefunded() {
        Room room = withStacks(deck("QS QH AS AH JS JH KS KH 2C 7D 9H 3S 4C"),
                stack("alice", 200), stack("bob", 170), stack("carol", 240), stack("dave", 190));
        room = act(act(act(act(room, "bob", ALL_IN), "carol", ALL_IN), "dave", ALL_IN), "alice", ALL_IN);
        assertThat(game(room).potBreakdown()).containsExactly(680, 60, 20);
        assertThat(game(room).uncalledAmount()).isEqualTo(40);

        Room settled = runOut(room);

        HandPayout payout = game(settled).lastHandPayout().orElseThrow();
        assertThat(payout.potWinnings()).isEqualTo(Map.of("bob", 680, "dave", 60, "alice", 20));
        assertThat(payout.refunds()).isEqualTo(Map.of("carol", 40));
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {11, 12, 13, 14, 15, 16, 17, 18})
    void givenRandomHandsWithAllInsFoldsAndDepartures_whenPlayed_thenThePotLayersAddUpAndNoChipIsLost(long seed) {
        Random random = new Random(seed);
        Room room = RoomTestData.handle(RoomTestData.lobbyOf(RoomTestData.settings(6, 80), "bob", "carol", "dave",
                "erin", "frank"), new StartGame("alice"), RoomTestData.shuffled(random));
        int total = 6 * 80;
        int departedChips = 0;

        for (int hand = 0; hand < 30 && !RoomTestData.decided(room); hand++) {
            for (int move = 0; move < 200 && !game(room).handSettled(); move++) {
                Game game = game(room);
                if (game.activePlayers().size() > 3 && random.nextInt(25) == 0) {
                    Player leaving = game.activePlayers().get(random.nextInt(game.activePlayers().size()));
                    departedChips += leaving.chips();
                    room = RoomTestData.handle(room, new LeaveRoom(leaving.name()));
                } else {
                    room = RoomTestData.randomMove(room, random);
                }
                assertChipsAddUp(room, total - departedChips);
            }
            if (!RoomTestData.decided(room)) {
                room = RoomTestData.readyAll(room, RoomTestData.shuffled(random));
            }
        }
    }

    private static void assertChipsAddUp(Room room, int expectedTotal) {
        Game game = game(room);
        int stacks = game.players().stream().mapToInt(Player::chips).sum();
        assertThat(stacks + game.pot()).as("chips on the table").isEqualTo(expectedTotal);
        if (game.pot() > 0) {
            int layers = game.potBreakdown().stream().mapToInt(Integer::intValue).sum();
            assertThat(layers + game.uncalledAmount()).as("pot layers plus uncalled").isEqualTo(game.pot());
        }
    }


    private static Room checkedToTheRiver(Deck deck) {
        Room room = act(RoomTestData.startedWith(deck, "bob"), "bob", CALL);
        room = act(room, "alice", CHECK);
        for (int street = 0; street < 2; street++) {
            room = act(act(room, "alice", CHECK), "bob", CHECK);
        }
        assertThat(game(room).phase()).isEqualTo(GamePhase.RIVER);
        return room;
    }

    private static Room checkedDownHeadsUp(Deck deck) {
        return act(act(checkedToTheRiver(deck), "alice", CHECK), "bob", CHECK);
    }

}
