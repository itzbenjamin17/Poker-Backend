package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class DeckTest {

    @Test
    void givenDeck_whenDealing_thenCardListSharedAndOldDeckUnchanged() {
        Deck deck = new Deck(RoomTestData.cards(), 0);

        Deck.Dealt dealt = deck.deal();

        assertThat(dealt.card()).isEqualTo(deck.cards().get(0));
        assertThat(dealt.rest().next()).isEqualTo(1);
        assertThat(dealt.rest().cards()).isSameAs(deck.cards());
        assertThat(deck.next()).isZero();
    }

    @Test
    void givenDeckWithNoCardsLeft_whenDealing_thenThrows() {
        Deck empty = new Deck(List.of(new Card(Rank.ACE, Suit.SPADES)), 1);

        assertThatThrownBy(empty::deal).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 3})
    void givenPositionOutsideTheDeck_whenBuildingDeck_thenThrows(int next) {
        List<Card> twoCards = List.of(new Card(Rank.ACE, Suit.SPADES), new Card(Rank.KING, Suit.HEARTS));

        assertThatThrownBy(() -> new Deck(twoCards, next)).isInstanceOf(IllegalArgumentException.class);
    }
}
