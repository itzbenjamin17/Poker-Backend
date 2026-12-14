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

        Deck.DealtCards dealt = deck.deal(1);

        assertThat(dealt.cards()).containsExactly(deck.cards().get(0));
        assertThat(dealt.rest().next()).isEqualTo(1);
        assertThat(dealt.rest().cards()).isSameAs(deck.cards());
        assertThat(deck.next()).isZero();
    }

    @Test
    void givenNoDeck_whenListingAllCards_thenFiftyTwoDifferentCardsInANewModifiableList() {
        List<Card> cards = Deck.listAllCards();

        assertThat(cards).hasSize(52).doesNotHaveDuplicates();
        assertThat(cards.getFirst()).isEqualTo(new Card(Rank.TWO, Suit.values()[0]));
        cards.removeFirst();
        assertThat(Deck.listAllCards()).hasSize(52);
    }

    @Test
    void givenDeckWithFewerCardsThanRequested_whenDealing_thenThrows() {
        Deck deck = new Deck(RoomTestData.cards(), 51);

        assertThatThrownBy(() -> deck.deal(2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The deck has only 1 cards left.");
    }

    @Test
    void givenPartlyDealtDeck_whenDealingEveryCardLeft_thenTheyAreDealtAndNoneRemain() {
        Deck deck = new Deck(RoomTestData.cards(), 50);

        Deck.DealtCards dealt = deck.deal(2);

        assertThat(dealt.cards()).containsExactlyElementsOf(deck.cards().subList(50, 52));
        assertThat(dealt.rest().remaining()).isZero();
        assertThatThrownBy(() -> dealt.rest().deal(1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The deck has only 0 cards left.");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 3})
    void givenPositionOutsideTheDeck_whenBuildingDeck_thenThrows(int next) {
        List<Card> twoCards = List.of(new Card(Rank.ACE, Suit.SPADES), new Card(Rank.KING, Suit.HEARTS));

        assertThatThrownBy(() -> new Deck(twoCards, next)).isInstanceOf(IllegalArgumentException.class);
    }
}
