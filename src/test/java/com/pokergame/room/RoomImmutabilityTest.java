package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every {@code List}, {@code Set} and {@code Map} component in {@code room} must copy on construction and
 * refuse changes. A new collection component adds a row to the matching source below.
 */
@Tag("unit")
class RoomImmutabilityTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("listAndSetFields")
    void givenCollectionBuiltFromModifiableInput_whenChecked_thenUnmodifiable(String field,
            Collection<?> collection) {
        assertThat(collection).isUnmodifiable();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mapFields")
    void givenMapBuiltFromModifiableInput_whenChecked_thenUnmodifiable(String field, Map<?, ?> map) {
        assertThat(map).isUnmodifiable();
    }

    @Test
    void givenModifiableInputs_whenMutatedAfterConstruction_thenRecordCollectionsStayIsolated() {
        List<Card> all = RoomTestData.cards();
        List<Card> holeCards = new ArrayList<>(List.of(all.get(0), all.get(1)));
        List<Card> bestHand = new ArrayList<>(all.subList(4, 9));
        List<Card> board = new ArrayList<>(List.of(all.get(2)));
        List<Card> deckCards = new ArrayList<>(all);
        List<Card> dealtCards = new ArrayList<>(List.of(all.get(0), all.get(1)));
        Set<String> readyPlayers = new HashSet<>(List.of("alice"));
        Set<String> actedPlayers = new HashSet<>(List.of("alice"));
        Map<String, Integer> contributions = new HashMap<>(Map.of("alice", 10));
        Map<String, Integer> previousBets = new HashMap<>(Map.of("alice", 0));

        Player alice = new Player("alice", 190, 10, false, false, false, holeCards, bestHand, HandRank.ONE_PAIR);
        Deck deck = new Deck(deckCards, 2);
        Deck.DealtCards dealt = new Deck.DealtCards(dealtCards, deck);
        Stage.BetweenHands betweenHands = new Stage.BetweenHands(
                new HandPayout(Map.of("alice", 10), Map.of(), Set.of("alice"), 1, true),
                ReadyGateState.COUNTING_DOWN, readyPlayers);
        BettingRound betting = new BettingRound(10, false, actedPlayers, 5, previousBets);
        Game game = new Game(1, 1, betweenHands, List.of(alice),
                new Seating(List.of("alice"), Optional.empty(), Optional.empty(), Optional.empty()),
                deck, board, 10, 0, contributions, betting);

        holeCards.clear();
        bestHand.clear();
        board.clear();
        deckCards.clear();
        dealtCards.clear();
        readyPlayers.clear();
        actedPlayers.clear();
        contributions.put("alice", 999);
        previousBets.put("alice", 999);

        assertThat(alice.holeCards()).hasSize(2);
        assertThat(alice.bestHand()).hasSize(5);
        assertThat(game.communityCards()).hasSize(1);
        assertThat(deck.cards()).hasSize(52);
        assertThat(dealt.cards()).hasSize(2);
        assertThat(betweenHands.readyPlayers()).containsExactly("alice");
        assertThat(betting.actedPlayers()).containsExactly("alice");
        assertThat(game.handContributions()).containsEntry("alice", 10);
        assertThat(betting.previousBets()).containsEntry("alice", 0);
    }

    static Stream<Arguments> listAndSetFields() {
        Room room = RoomTestData.everyPartFilled(List.of(new Card(Rank.ACE, Suit.CLUBS)));
        Game game = room.game().orElseThrow();
        Player alice = game.players().getFirst();
        GameEnd gameEnd = game.gameEnd().orElseThrow();
        HandPayout payout = game.lastHandPayout().orElseThrow();
        Stage.BetweenHands betweenHands = new Stage.BetweenHands(
                payout, ReadyGateState.COUNTING_DOWN, new HashSet<>(List.of("alice")));
        List<Card> dealtInput = new ArrayList<>(RoomTestData.cards().subList(0, 2));
        return Stream.of(
                Arguments.of("Room.members", room.members()),
                Arguments.of("Game.players", game.players()),
                Arguments.of("Game.communityCards", game.communityCards()),
                Arguments.of("Player.holeCards", alice.holeCards()),
                Arguments.of("Player.bestHand", alice.bestHand()),
                Arguments.of("Seating.handSeatOrder", game.seating().handSeatOrder()),
                Arguments.of("BettingRound.actedPlayers", game.betting().actedPlayers()),
                Arguments.of("Stage.BetweenHands.readyPlayers", betweenHands.readyPlayers()),
                Arguments.of("HandPayout.winners", payout.winners()),
                Arguments.of("GameEnd.forfeitedPlayers", gameEnd.forfeitedPlayers()),
                Arguments.of("GameEnd.finalStandings", gameEnd.finalStandings()),
                Arguments.of("GameEnd.finalRoster", gameEnd.finalRoster()),
                Arguments.of("Deck.cards", game.deck().cards()),
                Arguments.of("Deck.DealtCards.cards", new Deck.DealtCards(dealtInput, game.deck()).cards()),
                Arguments.of("Outcome.Applied.events", RoomTestData.appliedWithEvents().events()));
    }

    static Stream<Arguments> mapFields() {
        Room room = RoomTestData.everyPartFilled(List.of());
        Game game = room.game().orElseThrow();
        HandPayout payout = game.lastHandPayout().orElseThrow();
        return Stream.of(
                Arguments.of("Room.scheduledEvents", room.scheduledEvents()),
                Arguments.of("Game.handContributions", game.handContributions()),
                Arguments.of("BettingRound.previousBets", game.betting().previousBets()),
                Arguments.of("HandPayout.potWinnings", payout.potWinnings()),
                Arguments.of("HandPayout.refunds", payout.refunds()));
    }
}
