package com.pokergame.room;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.BET;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.PlayerAction.RAISE;
import static com.pokergame.room.RoomTestData.act;
import static com.pokergame.room.RoomTestData.deck;
import static com.pokergame.room.RoomTestData.game;
import static com.pokergame.room.RoomTestData.player;
import static com.pokergame.room.RoomTestData.stack;
import static com.pokergame.room.RoomTestData.withStacks;
import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.StartGame;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Betting through {@link Room#handle}. Heads-up, bob has the button and the small blind; alice is big blind. */
@Tag("unit")
class RoomBettingTest {

    @Test
    void givenHeadsUpStart_whenBlindsArePosted_thenBlindsPaidAndHighestBetSet() {
        Room room = headsUp();

        Game game = game(room);
        assertThat(player(room, "bob").chips()).isEqualTo(195);
        assertThat(player(room, "bob").currentBet()).isEqualTo(5);
        assertThat(player(room, "alice").chips()).isEqualTo(190);
        assertThat(player(room, "alice").currentBet()).isEqualTo(10);
        assertThat(game.pot()).isEqualTo(15);
        assertThat(game.betting().currentHighestBet()).isEqualTo(10);
        assertThat(game.handContributions()).containsEntry("bob", 5).containsEntry("alice", 10);
    }

    @Test
    void givenStackNoBiggerThanTheBigBlind_whenBlindsArePosted_thenThatPlayerIsAllInAndTheOtherOwesTheCall() {
        Room room = RoomTestData.startedWith(RoomTestData.settings(6, 10), deck(""), "bob");

        assertThat(player(room, "alice").allIn()).isTrue();
        assertThat(player(room, "alice").chips()).isZero();
        assertThat(game(room).currentPlayer()).map(Player::name).contains("bob");
        assertThat(room.legalActions("bob")).containsExactly(FOLD, ALL_IN);
        assertThat(room.autoAdvancing()).isFalse();
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
            FACING_BLIND     | bob     | FOLD CALL RAISE ALL_IN
            FACING_BLIND     | alice   |
            FACING_BLIND     | mallory |
            BIG_BLIND_OPTION | alice   | FOLD CHECK RAISE ALL_IN
            FLOP             | alice   | FOLD CHECK BET ALL_IN
            SETTLED          | alice   |
            SETTLED          | bob     |
            """)
    void givenTableState_whenListingLegalActions_thenOnlyTheCurrentPlayerHasChoicesThatFollowTheBet(
            Table table, String player, String expected) {
        Room room = table.build();

        assertThat(room.legalActions(player)).containsExactlyElementsOf(actions(expected));
    }

    @Test
    void givenNoGame_whenActing_thenGameNotFound() {
        Room lobby = RoomTestData.lobbyOf("bob");

        assertThat(refusal(lobby, "alice", CHECK, 0))
                .isEqualTo(new Rejected(RejectionCode.GAME_NOT_FOUND, "This game is no longer available."));
    }

    @Test
    void givenOtherPlayersTurn_whenActing_thenNotYourTurnForEveryAction() {
        Room room = headsUp();

        for (PlayerAction action : PlayerAction.values()) {
            assertThat(refusal(room, "alice", action, action == BET || action == RAISE ? 20 : 0))
                    .isEqualTo(new Rejected(RejectionCode.NOT_YOUR_TURN, "It's not your turn yet."));
        }
    }

    @Test
    void givenCurrentPlayerHasNoWebSocket_whenActing_thenPlayerDisconnected() {
        Room started = startedWithBobOffline();

        assertThat(refusal(started, "bob", CALL, 0)).isEqualTo(new Rejected(RejectionCode.PLAYER_DISCONNECTED,
                "You're disconnected. Reconnect to take your turn."));
    }

    @Test
    void givenCurrentPlayerOpensTheirFirstWebSocket_whenActing_thenAccepted() {
        Room reconnected = RoomTestData.handle(startedWithBobOffline(), new PlayerReconnected("bob"));

        assertThat(RoomTestData.outcome(reconnected, new PlayerActed("bob", CALL, 0))).isInstanceOf(Applied.class);
    }

    @Test
    void givenSettledHand_whenActing_thenHandComplete() {
        Room room = act(headsUp(), "bob", FOLD);

        assertThat(refusal(room, "alice", CHECK, 0))
                .isEqualTo(new Rejected(RejectionCode.HAND_COMPLETE, "This hand is over. Wait for the next one."));
    }

    @Test
    void givenCardsBeingDealtOut_whenActing_thenHandAdvancing() {
        Room room = act(act(headsUp(), "bob", ALL_IN), "alice", CALL);

        assertThat(room.autoAdvancing()).isTrue();
        assertThat(refusal(room, "alice", CHECK, 0)).isEqualTo(new Rejected(RejectionCode.HAND_ADVANCING,
                "The next cards are being dealt. Wait for your turn."));
    }

    @Test
    void givenFold_whenApplied_thenFoldedWithoutChipsMovingAndTheOtherPlayerTakesThePot() {
        Room room = act(headsUp(), "bob", FOLD);

        assertThat(player(room, "bob").folded()).isTrue();
        assertThat(player(room, "bob").chips()).isEqualTo(195);
        assertThat(player(room, "alice").chips()).isEqualTo(205);
        assertThat(game(room).phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(game(room).communityCards()).isEmpty();
    }

    @Test
    void givenCall_whenApplied_thenOwedChipsMoveAndTheBigBlindGetsTheOption() {
        Room room = act(headsUp(), "bob", CALL);

        assertThat(player(room, "bob").chips()).isEqualTo(190);
        assertThat(player(room, "bob").currentBet()).isEqualTo(10);
        assertThat(game(room).pot()).isEqualTo(20);
        assertThat(game(room).phase()).isEqualTo(GamePhase.PRE_FLOP);
        assertThat(game(room).currentPlayer()).map(Player::name).contains("alice");
    }

    @Test
    void givenCheckWithNothingOwed_whenApplied_thenNoChipsMoveAndTheTurnPasses() {
        Room flop = act(act(headsUp(), "bob", CALL), "alice", CHECK);

        Room checked = act(flop, "alice", CHECK);

        assertThat(player(checked, "alice").chips()).isEqualTo(190);
        assertThat(player(checked, "alice").currentBet()).isZero();
        assertThat(player(checked, "alice").folded()).isFalse();
        assertThat(game(checked).pot()).isEqualTo(20);
        assertThat(game(checked).currentPlayer()).map(Player::name).contains("bob");
    }

    @Test
    void givenBetOnTheFlop_whenApplied_thenChipsGoInAndTheBetIsTheHighest() {
        Room flop = act(act(headsUp(), "bob", CALL), "alice", CHECK);

        Room bet = act(flop, "alice", BET, 30);

        assertThat(player(bet, "alice").chips()).isEqualTo(160);
        assertThat(game(bet).pot()).isEqualTo(50);
        assertThat(game(bet).betting().currentHighestBet()).isEqualTo(30);
        assertThat(game(bet).currentPlayer()).map(Player::name).contains("bob");
        assertThat(bet.legalActions("bob")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
    }

    @Test
    void givenRaise_whenApplied_thenRaiseChipsGoInAndTheNextMinimumRaiseIsTheFullIncrement() {
        Room room = act(headsUp(), "bob", RAISE, 45);

        assertThat(player(room, "bob").currentBet()).isEqualTo(50);
        assertThat(player(room, "bob").chips()).isEqualTo(150);
        assertThat(game(room).pot()).isEqualTo(60);
        assertThat(game(room).betting().currentHighestBet()).isEqualTo(50);
        assertThat(room.minRaise("alice")).isEqualTo(80);

        assertThat(refusal(room, "alice", RAISE, 79)).isEqualTo(new Rejected(RejectionCode.MIN_RAISE,
                "The minimum raise is 80 chips (you entered 79)."));
        Room reRaised = act(room, "alice", RAISE, 80);
        assertThat(game(reRaised).betting().currentHighestBet()).isEqualTo(90);
        assertThat(reRaised.minRaise("bob")).isEqualTo(80);
    }

    @Test
    void givenFirstRaiseOfTheHand_whenAskingTheMinimumRaise_thenItIsWhatIsOwedPlusTheBigBlind() {
        assertThat(headsUp().minRaise("bob")).isEqualTo(15);
    }

    @Test
    void givenRaiseAtTheExactMinimum_whenApplied_thenAccepted() {
        Room raised = act(headsUp(), "bob", RAISE, 15);

        assertThat(game(raised).betting().currentHighestBet()).isEqualTo(20);
    }

    @Test
    void givenRaiseThatDoesNotBeatTheHighestBet_whenActing_thenMinRaiseWithTheFullIncrementalMinimum() {
        Room room = act(headsUp(), "bob", RAISE, 25);

        assertThat(refusal(room, "alice", RAISE, 20)).isEqualTo(new Rejected(RejectionCode.MIN_RAISE,
                "The minimum raise is 40 chips (you entered 20)."));
    }

    @Test
    void givenAllIn_whenApplied_thenTheWholeStackGoesInAndTheOpponentMayOnlyFoldOrGoAllIn() {
        Room room = act(headsUp(), "bob", ALL_IN);

        assertThat(player(room, "bob").chips()).isZero();
        assertThat(player(room, "bob").allIn()).isTrue();
        assertThat(player(room, "bob").currentBet()).isEqualTo(200);
        assertThat(game(room).pot()).isEqualTo(210);
        assertThat(room.legalActions("alice")).containsExactly(FOLD, ALL_IN);
    }

    @ParameterizedTest(name = "{0} {1} {2} {3}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            FACING_BLIND | bob   | CHECK | 0   | CHECK_NOT_AVAILABLE | You can't check: there's 5 to call. Call, raise or fold.
            FACING_BLIND | bob   | BET   | 20  | BET_NOT_AVAILABLE   | There's already a bet of 10. Call or raise instead.
            FACING_BLIND | bob   | RAISE | 500 | INSUFFICIENT_CHIPS  | You only have 195 chips (you entered 500).
            FACING_BLIND | bob   | RAISE | 0   | ILLEGAL_ACTION      | Enter a raise greater than 0.
            FACING_BLIND | bob   | RAISE | 14  | MIN_RAISE           | The minimum raise is 15 chips (you entered 14).
            FACING_BLIND | bob   | CALL  | -1  | ILLEGAL_ACTION      | Amount must be positive.
            FLOP         | alice | CALL  | 0   | CALL_NOT_AVAILABLE  | There's nothing to call. Check instead.
            FLOP         | alice | RAISE | 20  | RAISE_NOT_AVAILABLE | There's no bet to raise. Bet instead.
            FLOP         | alice | BET   | 0   | ILLEGAL_ACTION      | Enter a bet greater than 0.
            FLOP         | alice | BET   | 5   | MIN_BET             | The minimum bet is 10 chips (you entered 5).
            FLOP         | alice | BET   | 191 | INSUFFICIENT_CHIPS  | You only have 190 chips (you entered 191).
            FACING_BET   | bob   | CHECK | 0   | CHECK_NOT_AVAILABLE | You can't check: there's 20 to call. Call, raise or fold.
            """)
    void givenActionTheRulesDoNotAllow_whenActing_thenRefusedWithItsCodeAndPlainWordsReason(
            Table table, String player, PlayerAction action, int amount, RejectionCode code, String reason) {
        Room room = table.build();

        assertThat(refusal(room, player, action, amount)).isEqualTo(new Rejected(code, reason));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Table.class,
            names = {"FACING_BLIND", "BIG_BLIND_OPTION", "SHORT_STACK", "CLOSED_RAISE", "UNCONTESTABLE"})
    void givenTableState_whenTryingEveryAction_thenOfferedActionsAreAcceptedAndOthersRefused(Table table) {
        Room room = table.build();
        Player player = game(room).currentPlayer().orElseThrow();
        List<PlayerAction> offered = room.legalActions(player.name());
        int owed = game(room).betting().currentHighestBet() - player.currentBet();

        for (PlayerAction action : PlayerAction.values()) {
            int amount = switch (action) {
                case BET -> Math.min(10, player.chips());
                case RAISE -> Math.min(room.minRaise(player.name()), player.chips());
                default -> 0;
            };
            Outcome outcome = RoomTestData.outcome(room, new PlayerActed(player.name(), action, amount));
            // A call the stack cannot cover is not offered, but it is still accepted as an all-in.
            boolean shortCall = action == CALL && player.chips() <= owed;
            Class<?> expected = offered.contains(action) || shortCall ? Applied.class : Rejected.class;
            assertThat(outcome).as("%s %s", action, amount).isInstanceOf(expected);
        }
    }

    @Test
    void givenEveryOpponentAllIn_whenBettingOrRaising_thenRefusedBecauseNobodyCanContestIt() {
        // After bob folds the first hand, alice has 205 and bob 195; in the second hand alice has the button.
        Room table = withStacks(deck(""), stack("alice", 205), stack("bob", 195));
        Room room = act(act(table, "alice", CALL), "bob", ALL_IN);

        assertThat(room.legalActions("alice")).containsExactly(FOLD, CALL);
        Rejected everyoneAllIn = new Rejected(RejectionCode.RAISE_NOT_AVAILABLE,
                "Everyone else is all in. Call or fold.");
        assertThat(refusal(room, "alice", ALL_IN, 0)).isEqualTo(everyoneAllIn);
        assertThat(refusal(room, "alice", RAISE, 190)).isEqualTo(everyoneAllIn);
        assertThat(refusal(room, "alice", BET, 20)).isEqualTo(new Rejected(RejectionCode.BET_NOT_AVAILABLE,
                "Everyone else is all in. Call or fold."));
    }

    @Test
    void givenCallBiggerThanTheStack_whenCalling_thenItBecomesAnAllInWithANotice() {
        Room room = act(withStacks(deck(""), stack("alice", 205), stack("bob", 195)), "alice", ALL_IN);

        assertThat(room.legalActions("bob")).containsExactly(FOLD, ALL_IN);
        Applied applied = (Applied) room.handle(new PlayerActed("bob", CALL, 0), RoomTestData.NOW, deck(""),
                RoomTestData.TIMINGS);

        assertThat(applied.events())
                .containsExactly(new PlayerNotice("bob", "Not enough chips to call. You're all in."));
        assertThat(player(applied.next(), "bob").allIn()).isTrue();
        assertThat(player(applied.next(), "bob").chips()).isZero();
        assertThat(player(applied.next(), "bob").currentBet()).isEqualTo(195);
    }

    @Test
    void givenRaiseAboveAnAllIn_whenRaising_thenItStaysARaiseWithNoNotice() {
        Room table = withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60));
        Room carolAllIn = act(table, "carol", ALL_IN);

        Applied applied = (Applied) carolAllIn.handle(new PlayerActed("alice", RAISE, 105), RoomTestData.NOW,
                deck(""), RoomTestData.TIMINGS);

        assertThat(applied.events()).isEmpty();
        assertThat(game(applied.next()).betting().currentHighestBet()).isEqualTo(110);
        assertThat(applied.next().legalActions("bob")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
    }

    @Test
    void givenShortAllInAfterAFullRaise_whenTheRaiserActsAgain_thenBettingStaysClosedForThem() {
        Room room = withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(room, "carol", CALL);
        room = act(room, "alice", RAISE, 35);
        room = act(room, "bob", CALL);

        Room shortAllIn = act(room, "carol", ALL_IN);

        assertThat(game(shortAllIn).betting().currentHighestBet()).isEqualTo(60);
        assertThat(shortAllIn.minRaise("alice")).as("the short raise keeps the 30 increment").isEqualTo(50);
        assertThat(shortAllIn.legalActions("alice")).containsExactly(FOLD, CALL);
        Rejected closed = new Rejected(RejectionCode.RAISE_NOT_REOPENED,
                "Betting hasn't reopened for you. Call or fold.");
        assertThat(refusal(shortAllIn, "alice", RAISE, 60)).isEqualTo(closed);
        assertThat(refusal(shortAllIn, "alice", ALL_IN, 0)).isEqualTo(closed);
        assertThat(act(shortAllIn, "alice", CALL)).isNotNull();
    }

    @Test
    void givenFullRaiseAfterAPlayerActed_whenTheyActAgain_thenBettingReopens() {
        Room room = act(threeHanded(), "bob", CALL);
        room = act(room, "carol", CALL);
        room = act(room, "alice", RAISE, 20);

        assertThat(room.legalActions("bob")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
    }

    @Test
    void givenStackThatOnlyCoversTheCall_whenListingActions_thenAllInWithoutCallOrRaise() {
        Room room = withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(room, "carol", CALL);
        room = act(room, "alice", RAISE, 55);
        room = act(room, "bob", FOLD);

        assertThat(player(room, "carol").chips()).isEqualTo(50);
        assertThat(room.legalActions("carol")).containsExactly(FOLD, ALL_IN);
    }

    @Test
    void givenStackOneChipAboveTheCall_whenListingActions_thenCallRaiseAndAllIn() {
        Room room = withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60));
        room = act(room, "carol", CALL);
        room = act(room, "alice", RAISE, 54);
        room = act(room, "bob", FOLD);

        assertThat(room.legalActions("carol")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
        Room shortRaise = act(room, "carol", ALL_IN);
        assertThat(game(shortRaise).betting().currentHighestBet()).isEqualTo(60);
    }

    @Test
    void givenStackSmallerThanTheBigBlind_whenBetting_thenTheWholeStackIsAllowedButLessIsNot() {
        Room flop = tinyStacksOnTheFlop();

        assertThat(player(flop, "carol").chips()).isEqualTo(5);
        assertThat(refusal(flop, "carol", BET, 3)).isEqualTo(new Rejected(RejectionCode.MIN_BET,
                "The minimum bet is 10 chips (you entered 3)."));
        Room shortBet = act(flop, "carol", BET, 5);
        assertThat(player(shortBet, "carol").allIn()).isTrue();
        assertThat(shortBet.legalActions("bob")).containsExactly(FOLD, ALL_IN);
    }

    @Test
    void givenAllInAndAFold_whenAPlayerStillOwesACall_thenBettingGoesOnUntilTheyCall() {
        Room room = act(threeHanded(), "bob", ALL_IN);
        room = act(room, "carol", FOLD);

        assertThat(room.autoAdvancing()).isFalse();
        assertThat(game(room).currentPlayer()).map(Player::name).contains("alice");

        Room called = act(room, "alice", CALL);
        assertThat(called.autoAdvancing()).isTrue();
        assertThat(called.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
    }

    @Test
    void givenAcceptedAction_whenApplied_thenTheNextPlayersTurnTimerStartsAgain() {
        Room room = headsUp();
        ScheduledEvent before = room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
        Instant later = RoomTestData.NOW.plusSeconds(10);

        Room next = RoomTestData.applied(room.handle(new PlayerActed("bob", CALL, 0), later, deck(""),
                RoomTestData.TIMINGS));

        ScheduledEvent turn = next.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
        assertThat(turn.at()).isEqualTo(later.plus(RoomTestData.TIMINGS.turnAllowance()));
        assertThat(turn.timerVersion()).isGreaterThan(before.timerVersion());
    }

    @Test
    void givenTwoShortAllInsThatAddUpToAFullRaise_whenTheRaiserActsAgain_thenBettingReopens() {
        Room table = withStacks(deck(""), stack("alice", 200), stack("bob", 490), stack("carol", 50),
                stack("dave", 60));
        Room room = act(table, "bob", RAISE, 35);
        room = act(room, "carol", ALL_IN);
        assertThat(game(room).betting().currentHighestBet()).isEqualTo(50);
        room = act(room, "dave", ALL_IN);
        room = act(room, "alice", CALL);

        assertThat(game(room).betting().currentHighestBet()).isEqualTo(60);
        assertThat(room.legalActions("bob")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
    }

    @Test
    void givenRaisingClosedByAShortAllIn_whenAShortStackGoesAllInForNoMoreThanTheBet_thenAllowedButADeepStackIsNot() {
        Room table = withStacks(deck(""), stack("alice", 200), stack("bob", 490), stack("carol", 50),
                stack("dave", 60));
        Room room = act(table, "bob", RAISE, 45);
        room = act(room, "carol", CALL);
        room = act(room, "dave", ALL_IN);
        room = act(room, "alice", FOLD);

        assertThat(refusal(room, "bob", ALL_IN, 0)).isEqualTo(new Rejected(RejectionCode.RAISE_NOT_REOPENED,
                "Betting hasn't reopened for you. Call or fold."));
        room = act(room, "bob", CALL);
        assertThat(room.legalActions("carol")).containsExactly(FOLD, ALL_IN);
        Room carolAllIn = act(room, "carol", ALL_IN);
        assertThat(player(carolAllIn, "carol").allIn()).isTrue();
        assertThat(player(carolAllIn, "carol").currentBet()).isEqualTo(50);
    }

    @Test
    void givenFullRaise_whenTheStreetEnds_thenTheMinimumRaiseFallsBackToTheBigBlind() {
        Room raised = act(headsUp(), "bob", RAISE, 45);
        assertThat(raised.minRaise("alice")).isEqualTo(80);

        Room flop = act(raised, "alice", CALL);

        assertThat(game(flop).phase()).isEqualTo(GamePhase.FLOP);
        assertThat(flop.minRaise("alice")).isEqualTo(10);
    }

    @Test
    void givenBigBlindAllInFromTheBlindAndNothingOwed_whenTheHandStarts_thenTheCardsAreDealtOutWithoutATurn() {
        // Buy-in 10: after bob folds the first hand, alice has 15 and bob 5, so bob's big blind is all of it.
        Room first = RoomTestData.startedWith(RoomTestData.settings(6, 10), deck(""), "bob");
        Room settled = act(first, "bob", FOLD);
        Room second = RoomTestData.handle(RoomTestData.handle(settled, new PlayerReady("alice")),
                new PlayerReady("bob"));

        assertThat(player(second, "bob").allIn()).isTrue();
        assertThat(game(second).betting().currentHighestBet()).isEqualTo(5);
        assertThat(second.autoAdvancing()).isTrue();
        assertThat(second.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
    }

    @Test
    void givenBettorLeaves_whenOnlyOnePlayerCanStillAct_thenTheHighestBetIsCappedAndTheHandIsSettled() {
        Room room = act(threeHanded(), "bob", RAISE, 100);
        room = act(room, "carol", FOLD);

        Room left = RoomTestData.handle(room, new LeaveRoom("bob"));

        assertThat(game(left).betting().currentHighestBet()).isEqualTo(10);
        assertThat(game(left).phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(player(left, "alice").chips()).isEqualTo(305);
    }

    @Test
    void givenBettorLeaves_whenTwoPlayersCanStillAct_thenTheHighestBetStays() {
        // Four-handed: bob has the button, carol is small blind, dave big blind and alice acts first.
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol", "dave"), "alice", RAISE, 100);
        room = act(room, "bob", FOLD);
        room = act(room, "carol", CALL);

        Room left = RoomTestData.handle(room, new LeaveRoom("alice"));

        assertThat(game(left).betting().currentHighestBet()).isEqualTo(100);
        assertThat(game(left).currentPlayer()).map(Player::name).contains("dave");
        assertThat(left.legalActions("dave")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
    }

    @Test
    void givenLastPlayerWhoCouldActLeaves_whenEveryoneLeftIsAllIn_thenTheCardsAreDealtOut() {
        Room room = act(threeHanded(), "bob", RAISE, 100);
        room = act(act(room, "carol", ALL_IN), "alice", CALL);

        Room left = RoomTestData.handle(room, new LeaveRoom("bob"));

        assertThat(left.autoAdvancing()).isTrue();
        assertThat(left.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
    }

    @Test
    void givenOpponentLeaves_whenTheOnlyOneLeftToFaceIsAllIn_thenRaisingIsBlockedAndOnlyTheAllInIsOwed() {
        Room table = withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60));
        Room room = act(table, "carol", ALL_IN);
        room = act(room, "alice", RAISE, 145);
        assertThat(room.legalActions("bob")).containsExactly(FOLD, CALL, RAISE, ALL_IN);
        assertThat(game(room).betting().currentHighestBet()).isEqualTo(150);

        Room left = RoomTestData.handle(room, new LeaveRoom("alice"));

        assertThat(game(left).betting().currentHighestBet()).isEqualTo(60);
        assertThat(left.legalActions("bob")).containsExactly(FOLD, CALL);
        assertThat(player(act(left, "bob", CALL), "bob").currentBet()).isEqualTo(60);
    }

    @Test
    void givenSettledHandAfterARaise_whenAskingTheMinimumRaise_thenItFallsBackToTheBigBlind() {
        Room room = act(headsUp(), "bob", RAISE, 45);
        assertThat(room.minRaise("bob")).isEqualTo(40);

        Room settled = act(room, "alice", FOLD);

        assertThat(settled.minRaise("bob")).isEqualTo(10);
    }

    private static Room startedWithBobOffline() {
        Room room = RoomTestData.handle(RoomTestData.lobbyOf(), new JoinRoom("bob", "m-bob", true));
        return RoomTestData.handle(room, new StartGame("alice"));
    }

    private static List<PlayerAction> actions(String names) {
        if (names == null) {
            return List.of();
        }
        return Arrays.stream(names.trim().split("\\s+")).map(PlayerAction::valueOf).toList();
    }

    private static Room headsUp() {
        return RoomTestData.startedWith(deck(""), "bob");
    }

    private static Room threeHanded() {
        return RoomTestData.startedWith(deck(""), "bob", "carol");
    }

    /** The flop of a three-handed hand where bob and carol put in all but 5 chips each and alice folded. */
    private static Room tinyStacksOnTheFlop() {
        Room room = act(threeHanded(), "bob", RAISE, 195);
        room = act(room, "carol", CALL);
        room = act(room, "alice", FOLD);
        assertThat(game(room).phase()).isEqualTo(GamePhase.FLOP);
        return room;
    }

    private static Outcome refusal(Room room, String player, PlayerAction action, int amount) {
        Outcome outcome = RoomTestData.outcome(room, new PlayerActed(player, action, amount));
        assertThat(outcome).isInstanceOf(Rejected.class);
        return outcome;
    }

    /** Table states the parameterized tests start from; each names the player whose turn it is. */
    enum Table {
        FACING_BLIND(RoomBettingTest::headsUp),
        BIG_BLIND_OPTION(() -> act(headsUp(), "bob", CALL)),
        FLOP(() -> act(BIG_BLIND_OPTION.build(), "alice", CHECK)),
        FACING_BET(() -> act(FLOP.build(), "alice", BET, 20)),
        SETTLED(() -> act(FACING_BET.build(), "bob", FOLD)),
        SHORT_STACK(() -> act(act(act(withStacks(deck(""), stack("alice", 190), stack("bob", 350), stack("carol", 60)),
                "carol", CALL), "alice", RAISE, 55), "bob", FOLD)),
        CLOSED_RAISE(() -> act(act(act(act(withStacks(deck(""), stack("alice", 190), stack("bob", 350),
                stack("carol", 60)), "carol", CALL), "alice", RAISE, 35), "bob", CALL),
                "carol", ALL_IN)),
        UNCONTESTABLE(() -> act(act(withStacks(deck(""), stack("alice", 205), stack("bob", 195)), "alice", CALL),
                "bob", ALL_IN));

        private final Supplier<Room> builder;

        Table(Supplier<Room> builder) {
            this.builder = builder;
        }

        Room build() {
            return builder.get();
        }
    }
}