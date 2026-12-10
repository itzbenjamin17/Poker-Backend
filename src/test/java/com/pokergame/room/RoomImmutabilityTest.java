package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every {@code List}, {@code Set} and {@code Map} component in {@code room} must refuse changes. A new
 * collection component adds a row to the matching source below.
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

    static Stream<Arguments> listAndSetFields() {
        Room room = RoomTestData.everyPartFilled(List.of(new Card(Rank.ACE, Suit.CLUBS)));
        Game game = room.game().orElseThrow();
        Player alice = game.players().getFirst();
        GameEnd gameEnd = game.gameEnd().orElseThrow();
        return Stream.of(
                Arguments.of("Room.members", room.members()),
                Arguments.of("Game.players", game.players()),
                Arguments.of("Game.communityCards", game.communityCards()),
                Arguments.of("Player.holeCards", alice.holeCards()),
                Arguments.of("Player.bestHand", alice.bestHand()),
                Arguments.of("Seating.handSeatOrder", game.seating().handSeatOrder()),
                Arguments.of("BettingRound.actedPlayers", game.betting().actedPlayers()),
                Arguments.of("HandPayout.winners", game.lastHandPayout().orElseThrow().winners()),
                Arguments.of("DisconnectedPause.forfeitedPlayers",
                        game.disconnectedPause().orElseThrow().forfeitedPlayers()),
                Arguments.of("GameEnd.forfeitedPlayers", gameEnd.forfeitedPlayers()),
                Arguments.of("GameEnd.finalStandings", gameEnd.finalStandings()),
                Arguments.of("GameEnd.finalRoster", gameEnd.finalRoster()),
                Arguments.of("Deck.cards", game.deck().cards()),
                Arguments.of("Deck.DealtCards.cards", game.deck().deal(2).cards()),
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
