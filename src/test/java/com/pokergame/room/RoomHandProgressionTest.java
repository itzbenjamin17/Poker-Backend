package com.pokergame.room;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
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
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.PlayerUnready;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Dealing, streets, the button and the ready gate through {@link Room#handle}. */
@Tag("unit")
class RoomHandProgressionTest {

    private static final RoomTimings DELAYED_TIMINGS = new RoomTimings(Duration.ofSeconds(20), Duration.ofSeconds(3),
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(4), Duration.ofSeconds(6),
            Duration.ofMinutes(15), Duration.ofMinutes(2), Duration.ofMinutes(30));

    @Test
    void givenLobbyOfTwo_whenTheHostStarts_thenTheFirstHandIsDealtWithATurnTimer() {
        Deck deck = deck("AS KD QH JC 2S 3S 4S 5S 6S");

        Room room = RoomTestData.startedWith(deck, "bob");

        Game game = game(room);
        assertThat(room.phase()).isEqualTo(LobbyPhase.IN_GAME);
        assertThat(game.handNumber()).isEqualTo(1);
        assertThat(game.phase()).isEqualTo(GamePhase.PRE_FLOP);
        assertThat(player(room, "alice").holeCards()).containsExactlyElementsOf(RoomTestData.cards("AS KD"));
        assertThat(player(room, "bob").holeCards()).containsExactlyElementsOf(RoomTestData.cards("QH JC"));
        assertThat(game.deck().remaining()).isEqualTo(48);
        assertThat(game.communityCards()).isEmpty();
        assertThat(room.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.LOBBY_INACTIVITY));
        assertThat(room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT)).at())
                .isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.turnAllowance()));
    }

    @Test
    void givenHeadsUp_whenHandsAreDealt_thenTheButtonIsSmallBlindAndActsFirst() {
        Room first = RoomTestData.startedWith(deck(""), "bob");
        assertSeats(first, "bob", "bob", "alice", "bob");

        Room second = readyAll(act(first, "bob", FOLD));

        assertSeats(second, "alice", "alice", "bob", "alice");
        assertThat(game(second).handNumber()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4, 5, 6, 7, 8, 9, 10})
    void givenAnyTableSize_whenAFullOrbitIsPlayed_thenEveryoneHasTheButtonOnce(
            int tableSize) {
        List<String> names = new ArrayList<>(List.of("alice"));
        for (int i = 1; i < tableSize; i++) {
            names.add("player" + i);
        }
        Room room = handle(RoomTestData.lobbyOf(RoomTestData.settings(10, 200),
                names.subList(1, tableSize).toArray(String[]::new)), new RoomCommand.StartGame("alice"), deck(""));
        List<String> buttons = new ArrayList<>();

        for (int hand = 0; hand < tableSize; hand++) {
            int dealer = (1 + hand) % tableSize;
            int smallBlind = tableSize == 2 ? dealer : (dealer + 1) % tableSize;
            int bigBlind = (smallBlind + 1) % tableSize;
            int firstTurn = tableSize == 2 ? dealer : (dealer + 3) % tableSize;
            assertSeats(room, names.get(dealer), names.get(smallBlind), names.get(bigBlind), names.get(firstTurn));
            buttons.add(names.get(dealer));
            room = readyAll(foldAround(room));
        }

        assertThat(buttons).containsExactlyInAnyOrderElementsOf(names);
    }

    @Test
    void givenButtonLeft_whenTheNextHandStarts_thenTheButtonMovesToTheNextSeat() {
        // Four-handed: bob has the button and leaves while alice is first to act.
        Room room = handle(RoomTestData.startedWith(deck(""), "bob", "carol", "dave"), new LeaveRoom("bob"));
        room = act(act(room, "alice", FOLD), "carol", FOLD);

        Room next = RoomTestData.readyAll(room, deck(""));

        assertSeats(next, "carol", "dave", "alice", "carol");
    }

    @Test
    void givenTenPlayers_whenOneBustsEachHand_thenSeatsFollowTheRulesEveryHand() {
        List<String> names = new ArrayList<>(List.of("alice"));
        for (int i = 1; i < 10; i++) {
            names.add("player" + i);
        }
        Room room = handle(RoomTestData.lobbyOf(RoomTestData.settings(10, 200), names.subList(1, 10)
                .toArray(String[]::new)), new RoomCommand.StartGame("alice"), bustDeck(names, "player9"));

        for (int busting = 9; busting >= 2; busting--) {
            Optional<String> previousDealer = game(room).seating().dealer();
            room = runOut(playUntilAllInIsCalled(room, "player" + busting));
            assertThat(player(room, "player" + busting).chips()).isZero();
            room = RoomTestData.readyAll(room, bustDeck(names, "player" + (busting - 1)));
            assertThat(game(room).activePlayers()).hasSize(busting);
            assertSeatsFollowTheButton(room, names, previousDealer);
        }
    }

    @ParameterizedTest(name = "{0} seats")
    @ValueSource(ints = {2, 3, 4, 5, 6})
    void givenEveryMixOfActions_whenTheTurnMoves_thenItGoesToTheNextSeatThatCanAct(int seats) {
        List<String> names = List.of("alice", "bob", "carol", "dave", "erin", "frank").subList(0, seats);
        int combinations = (int) Math.pow(3, seats);
        for (int code = 0; code < combinations; code++) {
            Room room = startedTable(seats);
            int remaining = code;
            for (int step = 0; step < 4 * seats && game(room).phase() == GamePhase.PRE_FLOP
                    && !room.autoAdvancing(); step++) {
                Player actor = game(room).currentPlayer().orElseThrow();
                PlayerAction choice = step < seats ? List.of(FOLD, CALL, ALL_IN).get(remaining % 3) : CALL;
                remaining /= step < seats ? 3 : 1;
                Room next = act(room, actor.name(), playable(room, actor.name(), choice));
                if (game(next).phase() == GamePhase.PRE_FLOP && !next.autoAdvancing()) {
                    assertThat(game(next).currentPlayer()).map(Player::name)
                            .as("mix %d, after %s", code, actor.name())
                            .contains(nextSeatThatCanAct(next, names, actor.name()));
                }
                room = next;
            }
            assertThat(game(room).phase() != GamePhase.PRE_FLOP || room.autoAdvancing())
                    .as("mix %d ends the pre-flop round", code).isTrue();
        }
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    void givenRandomTournament_whenEveryHandStarts_thenSeatsFollowTheRules(long seed) {
        Random random = new Random(seed);
        List<String> names = List.of("alice", "bob", "carol", "dave", "erin");
        Room room = handle(RoomTestData.lobbyOf(RoomTestData.settings(6, 60), "bob", "carol", "dave", "erin"),
                new RoomCommand.StartGame("alice"), RoomTestData.shuffled(random));
        Optional<String> previousDealer = Optional.of("alice");

        for (int hand = 0; hand < 40 && !RoomTestData.decided(room); hand++) {
            assertSeatsFollowTheButton(room, names, previousDealer);
            previousDealer = game(room).seating().dealer();
            for (int move = 0; move < 200 && !game(room).handSettled(); move++) {
                room = RoomTestData.randomMove(room, random);
            }
            assertThat(game(room).handSettled()).isTrue();
            if (!RoomTestData.decided(room)) {
                room = RoomTestData.readyAll(room, RoomTestData.shuffled(random));
            }
        }
    }

    @Test
    void givenCheckedStreets_whenEachRoundEnds_thenTheNextStreetIsDealtAndBetsReset() {
        Room room = act(RoomTestData.startedWith(deck("2C 3D 4H 5S 7C 8D 9H JS QC"), "bob"), "bob", CALL);

        Room flop = act(room, "alice", CHECK);
        assertThat(game(flop).phase()).isEqualTo(GamePhase.FLOP);
        assertThat(game(flop).communityCards()).containsExactlyElementsOf(RoomTestData.cards("7C 8D 9H"));
        assertThat(player(flop, "bob").currentBet()).isZero();
        assertThat(game(flop).betting().currentHighestBet()).isZero();
        assertThat(game(flop).betting().actedPlayers()).isEmpty();
        assertThat(game(flop).currentPlayer()).map(Player::name).contains("alice");

        Room turn = act(act(flop, "alice", CHECK), "bob", CHECK);
        assertThat(game(turn).phase()).isEqualTo(GamePhase.TURN);
        assertThat(game(turn).communityCards()).containsExactlyElementsOf(RoomTestData.cards("7C 8D 9H JS"));

        Room river = act(act(turn, "alice", CHECK), "bob", CHECK);
        assertThat(game(river).phase()).isEqualTo(GamePhase.RIVER);
        assertThat(game(river).communityCards()).containsExactlyElementsOf(RoomTestData.cards("7C 8D 9H JS QC"));

        Room showdown = act(act(river, "alice", CHECK), "bob", CHECK);
        assertThat(game(showdown).phase()).isEqualTo(GamePhase.SHOWDOWN);
    }

    @Test
    void givenAFoldedPlayer_whenTheOthersHaveActed_thenTheNextStreetSkipsThem() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", CALL);
        room = act(room, "carol", FOLD);

        Room flop = act(room, "alice", CHECK);

        assertThat(game(flop).phase()).isEqualTo(GamePhase.FLOP);
        assertThat(game(flop).currentPlayer()).map(Player::name).contains("alice");
    }

    @Test
    void givenButtonLeftAndBlindFolded_whenANewStreetStarts_thenTheNextActiveSeatActs() {
        // Four-handed: bob has the button, carol is small blind, dave big blind and alice acts first.
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol", "dave"), "alice", CALL);
        room = act(room, "bob", CALL);
        room = act(room, "carol", FOLD);
        Room flop = act(room, "dave", CHECK);
        assertThat(game(flop).currentPlayer()).map(Player::name).contains("dave");
        Room bobsTurn = act(act(flop, "dave", CHECK), "alice", CHECK);

        Room turn = handle(bobsTurn, new LeaveRoom("bob"));

        assertThat(game(turn).phase()).isEqualTo(GamePhase.TURN);
        assertThat(game(turn).seating().dealer()).contains("bob");
        assertThat(game(turn).currentPlayer()).map(Player::name).contains("dave");
    }

    @Test
    void givenSmallBlindAllInFromTheBlind_whenTheHandStarts_thenTheCardsAreDealtOut() {
        // Buy-in 15: alice loses her big blind of 10 in hand 1, so she starts hand 2 as small blind with 5 chips.
        Room first = act(act(RoomTestData.startedWith(RoomTestData.settings(6, 15), deck(""), "bob"),
                "bob", CALL), "alice", FOLD);
        Room second = readyAll(first);

        assertThat(game(second).seating().smallBlind()).contains("alice");
        assertThat(player(second, "alice").allIn()).isTrue();
        assertThat(second.autoAdvancing()).isTrue();
        assertThat(second.legalActions("alice")).isEmpty();
    }

    @Test
    void givenAllInRunout_whenTheAutoAdvanceTimerFires_thenOneStreetIsDealtEachTime() {
        Room room = act(act(RoomTestData.startedWith(deck("AS AH KS KH 2C 7D 9C 3D 8S"), "bob"), "bob", ALL_IN),
                "alice", CALL);
        Instant at = room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.AUTO_ADVANCE)).at();
        assertThat(at).isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.autoAdvanceStepDelay()));

        Room flop = fire(room, ScheduledEventType.AUTO_ADVANCE);
        Room turn = fire(flop, ScheduledEventType.AUTO_ADVANCE);
        Room river = fire(turn, ScheduledEventType.AUTO_ADVANCE);
        Room showdown = fire(river, ScheduledEventType.AUTO_ADVANCE);

        assertThat(game(flop).communityCards()).hasSize(3);
        assertThat(game(turn).communityCards()).hasSize(4);
        assertThat(game(river).communityCards()).hasSize(5);
        assertThat(river.autoAdvancing()).isTrue();
        assertThat(game(showdown).phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(showdown.autoAdvancing()).isFalse();
        assertThat(game(showdown).handSettled()).isTrue();
    }

    @Test
    void givenAutoAdvanceTimerThatIsNoLongerWanted_whenItFires_thenNothingChanges() {
        Room room = act(act(RoomTestData.startedWith(deck(""), "bob"), "bob", ALL_IN), "alice", CALL);
        long staleVersion = room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.AUTO_ADVANCE))
                .timerVersion();
        Room flop = fire(room, ScheduledEventType.AUTO_ADVANCE);
        Room settled = fire(fire(fire(flop, ScheduledEventType.AUTO_ADVANCE), ScheduledEventType.AUTO_ADVANCE),
                ScheduledEventType.AUTO_ADVANCE);

        for (Room target : List.of(flop, settled)) {
            Outcome outcome = target.handle(
                    new TimerFired(ScheduledEventType.AUTO_ADVANCE, Optional.empty(), staleVersion),
                    RoomTestData.NOW, deck(""), RoomTestData.TIMINGS);
            assertThat(outcome).isEqualTo(new Applied(target, List.of()));
        }
    }

    @Test
    void givenRoundEndDelay_whenTheShowdownSettles_thenTheGateOpensWhenTheDelayEnds() {
        Room room = RoomTestData.startedWith(deck(""), "bob");

        Room settled = RoomTestData.applied(room.handle(new RoomCommand.PlayerActed("bob", FOLD, 0),
                RoomTestData.NOW, deck(""), DELAYED_TIMINGS));

        assertThat(game(settled).readyGate()).isEqualTo(ReadyGateState.CLOSED);
        ScheduledEvent readyOpen = settled.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.READY_OPEN));
        assertThat(readyOpen.at()).isEqualTo(RoomTestData.NOW.plusSeconds(3));

        Instant later = RoomTestData.NOW.plusSeconds(3);
        Room opened = RoomTestData.applied(settled.handle(new TimerFired(ScheduledEventType.READY_OPEN,
                Optional.empty(), readyOpen.timerVersion()), later, deck(""), DELAYED_TIMINGS));
        assertThat(game(opened).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(opened.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_OPEN));
        assertThat(opened.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT)).at())
                .isEqualTo(later.plus(DELAYED_TIMINGS.readyCountdown()));
    }

    @Test
    void givenRoundEndDelay_whenReadyingBeforeGateOpens_thenRefusedAsReadyGateClosed() {
        Room started = RoomTestData.startedWith(deck(""), "bob");
        Room settled = RoomTestData.applied(started.handle(new RoomCommand.PlayerActed("bob", FOLD, 0),
                RoomTestData.NOW, deck(""), DELAYED_TIMINGS));

        assertThat(ready(settled, "alice")).isEqualTo(
                new Rejected(RejectionCode.READY_GATE_CLOSED, "The ready check has already closed."));
    }

    @Test
    void givenRoundEndDelayAndOpenedGate_whenStaleReadyOpenFires_thenIgnored() {
        Room started = RoomTestData.startedWith(deck(""), "bob");
        Room settled = RoomTestData.applied(started.handle(new RoomCommand.PlayerActed("bob", FOLD, 0),
                RoomTestData.NOW, deck(""), DELAYED_TIMINGS));
        TimerFired readyOpen = RoomTestData.firing(settled, ScheduledEventKey.of(ScheduledEventType.READY_OPEN));
        Room opened = RoomTestData.applied(settled.handle(
                readyOpen, RoomTestData.NOW.plusSeconds(3), deck(""), DELAYED_TIMINGS));

        assertThat(opened.handle(readyOpen, RoomTestData.NOW.plusSeconds(4), deck(""), DELAYED_TIMINGS))
                .isEqualTo(new Applied(opened, List.of()));
    }

    @Test
    void givenRoundEndDelayWithFewerThanTwoEligible_whenReadyOpenFires_thenGateWaitsForPlayers() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        Room settled = RoomTestData.applied(room.handle(new RoomCommand.PlayerActed("bob", FOLD, 0),
                RoomTestData.NOW, deck(""), DELAYED_TIMINGS));
        settled = RoomTestData.applied(settled.handle(new RoomCommand.PlayerActed("carol", FOLD, 0),
                RoomTestData.NOW, deck(""), DELAYED_TIMINGS));
        Room twoDisconnected = handle(handle(settled, new PlayerDisconnected("bob")), new PlayerDisconnected("carol"));

        Room waiting = RoomTestData.applied(twoDisconnected.handle(
                RoomTestData.firing(twoDisconnected, ScheduledEventKey.of(ScheduledEventType.READY_OPEN)),
                RoomTestData.NOW.plusSeconds(3), deck(""), DELAYED_TIMINGS));

        assertThat(game(waiting).readyGate()).isEqualTo(ReadyGateState.WAITING_FOR_PLAYERS);
        assertThat(waiting.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
    }

    @Test
    void givenNoDisplayDelay_whenTheHandSettles_thenTheCountdownOpensWithMarksCleared() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);

        assertThat(game(room).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(game(room).players()).noneMatch(p -> game(room).isReadyForNextHand(p.name()));
        assertThat(room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT)).at())
                .isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.readyCountdown()));
        assertThat(room.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
    }

    @Test
    void givenCountdown_whenPlayersReadyAndUnready_thenOnlyTheSendersMarkChanges() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD);
        room = act(room, "carol", FOLD);

        Room aliceReady = handle(room, new PlayerReady("alice"));
        assertThat(game(aliceReady).isReadyForNextHand("alice")).isTrue();
        assertThat(game(aliceReady).isReadyForNextHand("bob")).isFalse();
        assertThat(game(aliceReady).handNumber()).isEqualTo(1);

        Room aliceUnready = handle(aliceReady, new PlayerUnready("alice"));
        assertThat(game(aliceUnready).isReadyForNextHand("alice")).isFalse();

        Room twoReady = handle(handle(aliceUnready, new PlayerReady("alice")), new PlayerReady("bob"));
        assertThat(game(twoReady).handNumber()).isEqualTo(1);
        assertThat(game(twoReady).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);

        Room nextHand = handle(twoReady, new PlayerReady("carol"));
        assertThat(game(nextHand).handNumber()).isEqualTo(2);
        assertThat(game(nextHand).stateRevision()).isEqualTo(1);
        assertThat(game(nextHand).readyGate()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(nextHand.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
    }

    @Test
    void givenPlayerNotReady_whenTheyMarkUnready_thenNothingChanges() {
        Room room = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);

        assertThat(unready(room, "alice")).isEqualTo(new Applied(room, List.of()));
    }

    @Test
    void givenCountdownBelowTwoEligible_whenItRunsOut_thenTheGateWaitsForPlayers() {
        Room left = handle(countdownWithAliceOffline(), new LeaveRoom("carol"));

        Room expired = fire(left, ScheduledEventType.READY_TIMEOUT);

        assertThat(game(expired).readyGate()).isEqualTo(ReadyGateState.WAITING_FOR_PLAYERS);
        assertThat(game(expired).handNumber()).isEqualTo(1);
        assertThat(expired.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
    }

    @Test
    void givenCountdown_whenItRunsOut_thenEveryoneEligibleIsReadiedAndTheHandStarts() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);
        long countdownVersion = room.scheduledEvents().get(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT))
                .timerVersion();

        Room nextHand = fire(room, ScheduledEventType.READY_TIMEOUT, deck("2C 3C 4C 5C"));

        assertThat(game(nextHand).handNumber()).isEqualTo(2);
        assertThat(player(nextHand, "alice").holeCards()).containsExactlyElementsOf(RoomTestData.cards("2C 3C"));
        Outcome stale = nextHand.handle(new TimerFired(ScheduledEventType.READY_TIMEOUT, Optional.empty(),
                countdownVersion), RoomTestData.NOW, deck(""), RoomTestData.TIMINGS);
        assertThat(stale).isEqualTo(new Applied(nextHand, List.of()));
    }

    @Test
    void givenNewHand_whenDealt_thenTheTableIsClearedStacksKeptAndTheButtonMoved() {
        Room settled = act(act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL), "alice", CHECK);
        settled = act(act(act(settled, "alice", CHECK), "bob", CHECK), "alice", ALL_IN);
        settled = act(settled, "bob", FOLD);
        assertThat(player(settled, "alice").chips()).isEqualTo(210);

        Room next = readyAll(settled);

        Game game = game(next);
        assertThat(game.communityCards()).isEmpty();
        assertThat(game.phase()).isEqualTo(GamePhase.PRE_FLOP);
        assertThat(game.lastHandPayout()).isEmpty();
        assertThat(game.carryOverPot()).isZero();
        assertThat(game.betting().actedPlayers()).isEmpty();
        assertThat(game.seating().dealer()).contains("alice");
        assertThat(player(settled, "alice").allIn()).isTrue();
        assertThat(player(settled, "bob").folded()).isTrue();
        assertThat(game.players()).noneMatch(Player::folded).noneMatch(p -> game.isReadyForNextHand(p.name()))
                .noneMatch(Player::allIn).noneMatch(Player::out)
                .allMatch(p -> p.holeCards().size() == 2).allMatch(p -> p.handRank() == HandRank.NO_HAND);
        assertThat(player(next, "alice").currentBet()).as("only the new small blind").isEqualTo(5);
        assertThat(player(next, "alice").chips()).isEqualTo(205);
        assertThat(player(next, "bob").chips()).isEqualTo(180);
    }

    @Test
    void givenAllInHand_whenTheCardsAreDealtOutAndThePotIsPaid_thenNobodyHasTheTurn() {
        Room room = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", ALL_IN), "carol", ALL_IN);
        room = act(room, "alice", ALL_IN);

        assertThat(room.autoAdvancing()).isTrue();
        assertThat(game(room).currentPlayer()).isEmpty();
        while (room.autoAdvancing()) {
            room = fire(room, ScheduledEventType.AUTO_ADVANCE);
            assertThat(game(room).currentPlayer()).isEmpty();
        }
        assertThat(game(room).handSettled()).isTrue();
    }

    @Test
    void givenHandWonByFolds_whenThePotIsPaid_thenNobodyHasTheTurn() {
        Room room = RoomTestData.startedWith(deck(""), "bob", "carol");
        room = act(room, game(room).currentPlayer().orElseThrow().name(), FOLD);
        room = act(room, game(room).currentPlayer().orElseThrow().name(), FOLD);

        assertThat(game(room).handSettled()).isTrue();
        assertThat(game(room).currentPlayer()).isEmpty();
    }

    @Test
    void givenAllInRunout_whenAPlayerLeaves_thenTheRoomKeepsGoing() {
        Room room = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", ALL_IN), "carol", ALL_IN);
        room = act(room, "alice", ALL_IN);

        Applied applied = (Applied) outcome(room, new LeaveRoom("carol"));
        Room next = applied.next();

        assertThat(applied.events()).containsExactly(new MembershipEnded("carol", "membership-carol"));
        assertThat(next.autoAdvancing()).isTrue();
        assertThat(game(next).player("carol")).isEmpty();
        assertThat(game(next).currentPlayer()).isEmpty();
        Room settled = runOut(next);
        assertThat(game(settled).handSettled()).isTrue();
        assertThat(player(settled, "alice").chips() + player(settled, "bob").chips()).isEqualTo(600);
    }

    @Test
    void givenNewGame_whenTheFirstHandIsDealt_thenStateRevisionIsOne() {
        assertThat(game(RoomTestData.startedWith(deck(""), "bob")).stateRevision()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void givenHand_whenACommandChangesTheGame_thenStateRevisionGoesUpByOne(int actions) {
        Room room = RoomTestData.startedWith(deck(""), "bob");
        List<PlayerAction> moves = List.of(CALL, CHECK, CHECK);
        List<String> players = List.of("bob", "alice", "alice");
        for (int i = 0; i < actions; i++) {
            room = act(room, players.get(i), moves.get(i));
        }

        assertThat(game(room).stateRevision()).isEqualTo(1 + actions);
    }

    @Test
    void givenHand_whenACommandChangesNothingInTheRoom_thenStateRevisionStays() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL);

        Room unchanged = handle(room, new PlayerReconnected("alice"));

        assertThat(game(unchanged).stateRevision()).isEqualTo(game(room).stateRevision());
    }

    @Test
    void givenHand_whenAPlayerDisconnects_thenStateRevisionGoesUpByOne() {
        Room room = act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL);

        Room disconnected = handle(room, new PlayerDisconnected("alice"));

        assertThat(game(disconnected).stateRevision()).isEqualTo(game(room).stateRevision() + 1);
    }

    @Test
    void givenDisconnectedPlayer_whenTheyReconnect_thenStateRevisionGoesUpByOne() {
        Room room = handle(act(RoomTestData.startedWith(deck(""), "bob"), "bob", CALL),
                new PlayerDisconnected("alice"));

        Room reconnected = handle(room, new PlayerReconnected("alice"));

        assertThat(game(reconnected).stateRevision()).isEqualTo(game(room).stateRevision() + 1);
    }

    @Test
    void givenSettledHand_whenTheNextHandStarts_thenStateRevisionIsOneAgain() {
        Room room = handle(act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD), new PlayerReady("alice"));
        assertThat(game(room).stateRevision()).isGreaterThan(1);

        Room nextHand = handle(room, new PlayerReady("bob"));

        assertThat(game(nextHand).handNumber()).isEqualTo(2);
        assertThat(game(nextHand).stateRevision()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @CsvSource(delimiter = '|', textBlock = """
            LOBBY               | READY   | alice   | GAME_NOT_FOUND    | Game not found
            LOBBY               | UNREADY | alice   | GAME_NOT_FOUND    | Game not found
            MID_HAND            | READY   | alice   | READY_GATE_CLOSED | The ready check has already closed.
            MID_HAND            | UNREADY | alice   | READY_GATE_CLOSED | The ready check has already closed.
            WAITING_FOR_PLAYERS | READY   | bob     | READY_GATE_CLOSED | The ready check has already closed.
            WAITING_FOR_PLAYERS | UNREADY | bob     | READY_GATE_CLOSED | The ready check has already closed.
            COUNTDOWN           | READY   | mallory | NOT_IN_GAME       | You are no longer part of this game.
            COUNTDOWN           | UNREADY | mallory | NOT_IN_GAME       | You are no longer part of this game.
            """)
    void givenNoCountdownOrNoSeat_whenChangingTheReadyMark_thenRefusedWithItsReason(
            String state, String command, String player, RejectionCode code, String reason) {
        Room room = switch (state) {
            case "LOBBY" -> RoomTestData.lobbyOf("bob");
            case "MID_HAND" -> RoomTestData.startedWith(deck(""), "bob");
            case "WAITING_FOR_PLAYERS" -> waitingForAlice();
            default -> act(RoomTestData.startedWith(deck(""), "bob"), "bob", FOLD);
        };

        Outcome outcome = command.equals("READY") ? ready(room, player) : unready(room, player);

        assertThat(outcome).isEqualTo(new Rejected(code, reason));
    }

    @Test
    void givenPlayerWithoutAWebSocket_whenReadyingUpInTheCountdown_thenToldToReconnect() {
        Room room = countdownWithAliceOffline();

        assertThat(ready(room, "alice")).isEqualTo(new Rejected(RejectionCode.PLAYER_DISCONNECTED,
                "Reconnect before marking ready."));
    }

    @Test
    void givenPlayerWithoutAWebSocket_whenTakingBackTheReadyMark_thenRefused() {
        Room room = countdownWithAliceOffline();

        assertThat(unready(room, "alice")).isEqualTo(new Rejected(RejectionCode.ILLEGAL_ACTION,
                "You can't change your ready status right now."));
    }

    @Test
    void givenDisconnectedPlayer_whenTheOthersReadyUp_thenTheNextHandDealsThemIn() {
        Room room = countdownWithAliceOffline();

        Room nextHand = handle(handle(room, new PlayerReady("bob")), new PlayerReady("carol"));

        assertThat(game(nextHand).handNumber()).isEqualTo(2);
        assertThat(player(nextHand, "alice").holeCards()).hasSize(2);
    }

    @Test
    void givenFewerThanTwoEligible_whenTheHandSettles_thenTheGateWaitsWithNoCountdown() {
        Room room = waitingForAlice();

        assertThat(game(room).readyGate()).isEqualTo(ReadyGateState.WAITING_FOR_PLAYERS);
        assertThat(room.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
    }

    @Test
    void givenGateWaitingForPlayers_whenASecondEligibleReconnects_thenTheCountdownOpens() {
        Room reconnected = handle(waitingForAlice(), new PlayerReconnected("alice"));

        assertThat(game(reconnected).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(deadline(reconnected, ScheduledEventType.READY_TIMEOUT))
                .isEqualTo(RoomTestData.NOW.plus(RoomTestData.TIMINGS.readyCountdown()));
    }

    @Test
    void givenPlayerWithNoChips_whenReadyingUp_thenRefusedForHavingNoChips() {
        Room reconnected = handle(waitingForAlice(), new PlayerReconnected("alice"));

        assertThat(ready(reconnected, "carol")).isEqualTo(new Rejected(RejectionCode.NO_CHIPS,
                "You have no chips left, so you can't ready up."));
    }

    @Test
    void givenPlayerWithNoChips_whenTakingBackTheReadyMark_thenRefused() {
        Room reconnected = handle(waitingForAlice(), new PlayerReconnected("alice"));

        assertThat(unready(reconnected, "carol")).isEqualTo(new Rejected(RejectionCode.ILLEGAL_ACTION,
                "You can't change your ready status right now."));
    }

    @Test
    void givenPlayerWithNoChips_whenTheNextHandStarts_thenTheyAreOutWithNoHandState() {
        Room reconnected = handle(waitingForAlice(), new PlayerReconnected("alice"));

        Room nextHand = fire(reconnected, ScheduledEventType.READY_TIMEOUT);

        assertThat(player(nextHand, "carol"))
                .extracting(Player::out, Player::holeCards, Player::currentBet, Player::allIn, Player::folded)
                .containsExactly(true, List.of(), 0, false, false);
    }

    @Test
    void givenThreePlayers_whenOneIsKnockedOut_thenTheNextHandUsesHeadsUpSeats() {
        Room reconnected = handle(waitingForAlice(), new PlayerReconnected("alice"));

        Room nextHand = fire(reconnected, ScheduledEventType.READY_TIMEOUT);

        assertSeats(nextHand, "alice", "alice", "bob", "alice");
    }

    @Test
    void givenPlayerKnockedOut_whenReadyingOrUnreadying_thenRefusedForBeingOut() {
        Room nextHand = fire(handle(waitingForAlice(), new PlayerReconnected("alice")), ScheduledEventType.READY_TIMEOUT);
        Room nextCountdown = act(nextHand, "alice", FOLD);

        assertThat(ready(nextCountdown, "carol")).isEqualTo(new Rejected(RejectionCode.PLAYER_OUT,
                "You are out of this game."));
        assertThat(unready(nextCountdown, "carol")).isEqualTo(new Rejected(RejectionCode.PLAYER_OUT,
                "You are out of this game."));
    }

    @Test
    void givenThreePlayers_whenTheButtonBusts_thenTheNextSurvivorGetsTheHeadsUpButton() {
        // Bob has the button and loses everything to alice; carol folds her small blind.
        Room room = RoomTestData.startedWith(deck("AS AH KS KH 2C 7D 9C 3D 8S 4H 5D"), "bob", "carol");
        room = act(room, "bob", ALL_IN);
        room = act(room, "carol", FOLD);
        room = runOut(act(room, "alice", CALL));
        assertThat(player(room, "bob").chips()).isZero();

        Room next = readyAll(room);

        assertThat(player(next, "bob").out()).isTrue();
        assertSeats(next, "carol", "carol", "alice", "carol");
    }

    @Test
    void givenCountdown_whenTheOnlyPlayerNotReadyLeaves_thenTheNextHandStartsAtOnce() {
        Room room = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);
        room = handle(room, new PlayerReady("alice"));
        room = handle(room, new PlayerReady("bob"));
        assertThat(game(room).lastHandPayout()).isPresent();

        Applied applied = (Applied) room.handle(new LeaveRoom("carol"), RoomTestData.NOW, deck(""),
                RoomTestData.TIMINGS);

        Room next = applied.next();
        assertThat(applied.events()).containsExactly(new MembershipEnded("carol", "membership-carol"));
        assertThat(game(next).handNumber()).isEqualTo(2);
        assertThat(game(next).players()).extracting(Player::name).containsExactly("alice", "bob");
        assertThat(next.scheduledEvents()).doesNotContainKey(ScheduledEventKey.of(ScheduledEventType.READY_TIMEOUT));
        assertThat(next.scheduledEvents()).containsKey(ScheduledEventKey.of(ScheduledEventType.TURN_TIMEOUT));
    }

    @Test
    void givenCountdown_whenNotTheLastUnreadyLeaves_thenTheHandAndCountdownStay() {
        Room room = act(act(RoomTestData.startedWith(deck(""), "bob", "carol"), "bob", FOLD), "carol", FOLD);
        room = handle(room, new PlayerReady("alice"));

        Room left = handle(room, new LeaveRoom("carol"));

        assertThat(game(left).handNumber()).isEqualTo(1);
        assertThat(game(left).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(game(left).lastHandPayout()).isEqualTo(game(room).lastHandPayout());
        assertThat(game(handle(left, new PlayerReady("bob"))).handNumber()).isEqualTo(2);
    }

    /**
     * A three-way tie on a royal flush board leaves everyone 10 chips and the countdown running. Alice never
     * opened a WebSocket.
     */
    private static Room countdownWithAliceOffline() {
        Room room = threeShortStacksWithAliceOffline(deck("2C 3C 2D 3D 2H 3H AS KS QS JS 10S"));
        room = runOut(act(act(room, "bob", CALL), "carol", CALL));
        assertThat(game(room).readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        return room;
    }

    /**
     * Alice and bob split with ten-high straights and carol loses everything. Alice never opened a WebSocket, so
     * only bob may ready up and the gate waits for players.
     */
    private static Room waitingForAlice() {
        Room room = threeShortStacksWithAliceOffline(deck("10C 2C 10D 2D 2H 3H 5H 6D 7C 8S 9H"));
        room = runOut(act(act(room, "bob", CALL), "carol", CALL));
        assertThat(player(room, "carol").chips()).isZero();
        return room;
    }

    private static void assertSeatsFollowTheButton(Room room, List<String> fixedSeats, Optional<String> previousDealer) {
        Game game = game(room);
        List<Player> active = clockwiseActive(game, fixedSeats, previousDealer);
        String dealer = active.getFirst().name();
        int n = active.size();
        int smallBlind = n == 2 ? 0 : 1;
        int firstTurn = n == 2 ? 0 : 3 % n;
        assertSeats(room, dealer, active.get(smallBlind).name(), active.get((smallBlind + 1) % n).name(),
                active.get(firstTurn).name());
    }

    /** Plays the hand with {@code target} going all-in, alice calling it and everyone else folding. */
    private static Room playUntilAllInIsCalled(Room room, String target) {
        Room next = room;
        while (game(next).phase() == GamePhase.PRE_FLOP && !next.autoAdvancing()) {
            String actor = game(next).currentPlayer().orElseThrow().name();
            List<PlayerAction> legal = next.legalActions(actor);
            PlayerAction action;
            if (actor.equals(target)) {
                action = ALL_IN;
            } else if (actor.equals("alice")) {
                action = legal.contains(CHECK) ? CHECK : legal.contains(CALL) ? CALL : ALL_IN;
            } else {
                action = FOLD;
            }
            next = act(next, actor, action);
        }
        return next;
    }

    /**
     * A deck where alice holds aces and {@code target} holds 2-3 offsuit on a board that gives them nothing;
     * everyone else gets cards that do not matter because they fold. Hole cards go to players in seat order.
     */
    private static Deck bustDeck(List<String> seatOrder, String target) {
        List<String> spare = new ArrayList<>(List.of(
                "4C 4D", "5C 5D", "8C 8D", "10C 10D", "JC JD", "4H 5H", "8H 10H", "JH 2H"));
        StringBuilder spec = new StringBuilder();
        for (String name : seatOrder) {
            if (name.equals("alice")) {
                spec.append("AS AH ");
            } else if (name.equals(target)) {
                spec.append("2C 3D ");
            } else if (Integer.parseInt(name.substring("player".length())) <= Integer.parseInt(
                    target.substring("player".length()))) {
                spec.append(spare.removeFirst()).append(' ');
            }
        }
        return deck(spec + "6S 7S 9H QC KD");
    }

    // The active players clockwise after the anchor in the fixed join order.
    private static List<Player> clockwiseActive(Game game, List<String> fixedSeats, Optional<String> anchor) {
        int start = anchor.map(fixedSeats::indexOf).orElse(-1);
        List<Player> clockwise = new ArrayList<>();
        for (int offset = 1; offset <= fixedSeats.size(); offset++) {
            game.player(fixedSeats.get(Math.floorMod(start + offset, fixedSeats.size())))
                    .filter(p -> !p.out())
                    .ifPresent(clockwise::add);
        }
        return clockwise;
    }

    private static Room startedTable(int seats) {
        String[] joiners = List.of("bob", "carol", "dave", "erin", "frank").subList(0, seats - 1).toArray(String[]::new);
        return RoomTestData.startedWith(deck(""), joiners);
    }

    // Uses the wanted action if the rules allow it now, else the closest allowed one.
    private static PlayerAction playable(Room room, String player, PlayerAction wanted) {
        List<PlayerAction> legal = room.legalActions(player);
        if (legal.contains(wanted)) {
            return wanted;
        }
        return legal.contains(CALL) ? CALL : legal.contains(CHECK) ? CHECK : legal.contains(ALL_IN) ? ALL_IN : FOLD;
    }

    private static String nextSeatThatCanAct(Room room, List<String> fixedSeats, String actor) {
        return clockwiseActive(game(room), fixedSeats, Optional.of(actor)).stream()
                .filter(Player::canAct)
                .findFirst()
                .orElseThrow()
                .name();
    }

    private static void assertSeats(Room room, String dealer, String smallBlind, String bigBlind, String first) {
        Seating seating = game(room).seating();
        assertThat(seating.dealer()).as("dealer").contains(dealer);
        assertThat(seating.smallBlind()).as("small blind").contains(smallBlind);
        assertThat(seating.bigBlind()).as("big blind").contains(bigBlind);
        assertThat(game(room).currentPlayer()).as("first turn").map(Player::name).contains(first);
    }

    /** Folds every player in turn until one is left, which settles the hand. */
    private static Room foldAround(Room room) {
        Room next = room;
        while (game(next).phase() != GamePhase.SHOWDOWN) {
            next = act(next, game(next).currentPlayer().orElseThrow().name(), FOLD);
        }
        return next;
    }

    private static Room readyAll(Room room) {
        return RoomTestData.readyAll(room, deck(""));
    }

    /**
     * A three-handed game with blinds 5/10 and a 10 buy-in where alice never opened a WebSocket: alice is big
     * blind and all-in, bob has the button and acts first, carol is small blind.
     */
    private static Room threeShortStacksWithAliceOffline(Deck deck) {
        Room room = RoomTestData.applied(Room.create(new CreateRoom("room-1", "alice", "m-alice",
                RoomTestData.settings(6, 10)), RoomTestData.NOW, RoomTestData.TIMINGS));
        for (String name : List.of("bob", "carol")) {
            room = handle(room, new JoinRoom(name, "m-" + name, true));
            room = handle(room, new PlayerReconnected(name));
        }
        return handle(room, new RoomCommand.StartGame("alice"), deck);
    }

    private static Outcome ready(Room room, String player) {
        return RoomTestData.outcome(room, new PlayerReady(player));
    }

    private static Outcome unready(Room room, String player) {
        return RoomTestData.outcome(room, new PlayerUnready(player));
    }
}
