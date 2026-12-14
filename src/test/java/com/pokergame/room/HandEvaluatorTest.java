package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link HandEvaluator}. */
@Tag("unit")
class HandEvaluatorTest {

    private final HandEvaluator evaluator = new HandEvaluator();

    @Test
    void givenNullInputs_whenFindingBestHand_thenThrows() {
        List<Card> twoCards = RoomTestData.cards("2S 4H");

        assertThatThrownBy(() -> evaluator.getBestHand(null, twoCards)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> evaluator.getBestHand(twoCards, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void givenFewerThanFiveCards_whenFindingBestHand_thenThrows() {
        List<Card> twoCards = RoomTestData.cards("2S 4H");
        List<Card> twoMore = RoomTestData.cards("KC 9D");

        assertThatThrownBy(() -> evaluator.getBestHand(twoCards, twoMore))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5");
    }

    @Test
    void givenWrongCardCount_whenComparingSameRank_thenThrows() {
        List<Card> five = RoomTestData.cards("2S 5H 7D 9C KS");

        assertThatThrownBy(() -> evaluator.compareSameRank(List.of(), five, HandRank.HIGH_CARD))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> evaluator.compareSameRank(five, RoomTestData.cards("2S 5H 7D 9C"), HandRank.HIGH_CARD))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void givenMismatchedRank_whenComparingSameRank_thenThrows() {
        List<Card> highCard = RoomTestData.cards("2S 5H 7D 9C KS");
        List<Card> onePair = RoomTestData.cards("2S 2H 7D 9C KS");

        assertThatThrownBy(() -> evaluator.compareSameRank(highCard, onePair, HandRank.HIGH_CARD))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> evaluator.compareSameRank(onePair, highCard, HandRank.HIGH_CARD))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void givenNoHandRank_whenComparingSameRank_thenReturnsTie() {
        List<Card> highCard = RoomTestData.cards("2S 5H 7D 9C KS");
        List<Card> onePair = RoomTestData.cards("2S 2H 7D 9C KS");

        assertThat(evaluator.compareSameRank(highCard, onePair, HandRank.NO_HAND)).isZero();
        assertThat(evaluator.compareSameRank(onePair, highCard, HandRank.NO_HAND)).isZero();
    }

    @Test
    void givenExactlyFiveCards_whenFindingBestHand_thenEvaluatesThatCombination() {
        List<Card> communityCards = RoomTestData.cards("10H JH QH");
        List<Card> holeCards = RoomTestData.cards("KH AH");

        HandEvaluationResult result = evaluator.getBestHand(communityCards, holeCards);

        assertThat(result.handRank()).isEqualTo(HandRank.ROYAL_FLUSH);
        assertThat(result.bestHand()).containsExactlyElementsOf(RoomTestData.cards("10H JH QH KH AH"));
    }

    @Test
    void givenSevenHighCardHands_whenComparing_thenKickersDecideOrTieWithoutMutatingInputs() {
        List<Card> board = RoomTestData.cards("2S 5H 7D JC KS");
        List<Card> aceQueenHole = new ArrayList<>(RoomTestData.cards("AH QD"));
        List<Card> holeBefore = List.copyOf(aceQueenHole);

        HandEvaluationResult aceQueen = evaluator.getBestHand(board, aceQueenHole);
        HandEvaluationResult aceTen = evaluator.getBestHand(board, RoomTestData.cards("AC 10D"));
        HandEvaluationResult aceQueenTie = evaluator.getBestHand(board, RoomTestData.cards("AD QC"));

        assertThat(aceQueen.handRank()).isEqualTo(HandRank.HIGH_CARD);
        assertThat(ranksOf(aceQueen.bestHand())).containsExactly(Rank.SEVEN, Rank.JACK, Rank.QUEEN, Rank.KING, Rank.ACE);
        assertThat(ranksOf(aceTen.bestHand())).containsExactly(Rank.SEVEN, Rank.TEN, Rank.JACK, Rank.KING, Rank.ACE);
        assertThat(compare(aceQueen.bestHand(), aceTen.bestHand(), HandRank.HIGH_CARD)).isPositive();
        assertThat(compare(aceTen.bestHand(), aceQueen.bestHand(), HandRank.HIGH_CARD)).isNegative();
        assertThat(compare(aceQueen.bestHand(), aceQueenTie.bestHand(), HandRank.HIGH_CARD)).isZero();
        assertThat(compare(aceQueenTie.bestHand(), aceQueen.bestHand(), HandRank.HIGH_CARD)).isZero();
        assertThat(aceQueenHole).isEqualTo(holeBefore);
    }

    @Test
    void givenRoyalFlushes_whenComparing_thenTie() {
        List<Card> spades = RoomTestData.cards("10S JS QS KS AS");
        List<Card> hearts = RoomTestData.cards("10H JH QH KH AH");

        assertThat(rankOf(spades)).isEqualTo(HandRank.ROYAL_FLUSH);
        assertThat(rankOf(hearts)).isEqualTo(HandRank.ROYAL_FLUSH);
        assertThat(compare(spades, hearts, HandRank.ROYAL_FLUSH)).isZero();
        assertThat(compare(hearts, spades, HandRank.ROYAL_FLUSH)).isZero();

        HandEvaluationResult first = evaluator.getBestHand(spades, RoomTestData.cards("2H 3D"));
        HandEvaluationResult second = evaluator.getBestHand(spades, RoomTestData.cards("4C 9D"));

        assertThat(first.handRank()).isEqualTo(HandRank.ROYAL_FLUSH);
        assertThat(second.handRank()).isEqualTo(HandRank.ROYAL_FLUSH);
        assertThat(first.bestHand()).isEqualTo(second.bestHand());
        assertThat(compare(first.bestHand(), second.bestHand(), first.handRank())).isZero();
    }

    @Test
    void givenWheelAndSixHighStraight_whenEvaluating_thenHigherStraightChosen() {
        List<Card> wheelBoard = RoomTestData.cards("2S 3H 4D 5C KS");
        HandEvaluationResult wheelResult = evaluator.getBestHand(wheelBoard, RoomTestData.cards("AH 9D"));
        assertThat(wheelResult.handRank()).isEqualTo(HandRank.STRAIGHT);
        assertThat(ranksOf(wheelResult.bestHand())).containsExactly(Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.ACE);

        List<Card> sixHighBoard = RoomTestData.cards("2S 3H 4D 5C 6S");
        HandEvaluationResult sixHighResult = evaluator.getBestHand(sixHighBoard, RoomTestData.cards("AH KD"));
        assertThat(sixHighResult.handRank()).isEqualTo(HandRank.STRAIGHT);
        assertThat(ranksOf(sixHighResult.bestHand())).containsExactly(Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.SIX);
    }

    @Test
    void givenWheelStraightFlushAndSixHighStraightFlush_whenFindingBestHand_thenHigherStraightFlushChosenOverFlush() {
        HandEvaluationResult wheelFlush = evaluator.getBestHand(
                RoomTestData.cards("2D 3D 4D 5D KD"), RoomTestData.cards("AD 9D"));
        assertThat(wheelFlush.handRank()).isEqualTo(HandRank.STRAIGHT_FLUSH);
        assertThat(wheelFlush.bestHand()).containsExactlyElementsOf(RoomTestData.cards("2D 3D 4D 5D AD"));

        HandEvaluationResult sixHighFlush = evaluator.getBestHand(
                RoomTestData.cards("2D 3D 4D 5D 6D"), RoomTestData.cards("AD KD"));
        assertThat(sixHighFlush.handRank()).isEqualTo(HandRank.STRAIGHT_FLUSH);
        assertThat(sixHighFlush.bestHand()).containsExactlyElementsOf(RoomTestData.cards("2D 3D 4D 5D 6D"));
    }

    @Test
    void givenWrapAroundRanks_whenEvaluating_thenDoesNotFormStraight() {
        HandEvaluationResult result = evaluator.getBestHand(
                RoomTestData.cards("QS KH AD 2C 3S"), RoomTestData.cards("7C 9D"));

        assertThat(result.handRank()).isEqualTo(HandRank.HIGH_CARD);
    }

    @Test
    void givenStraights_whenComparing_thenTopCardDecides() {
        List<Card> broadway = RoomTestData.cards("10S JH QD KC AS");
        List<Card> broadwayOtherSuits = RoomTestData.cards("10H JD QC KS AH");
        List<Card> nineHigh = RoomTestData.cards("5S 6H 7D 8C 9S");
        List<Card> sixHigh = RoomTestData.cards("2D 3C 4S 5H 6D");
        List<Card> wheel = RoomTestData.cards("2H 3S 4D 5C AH");
        List<Card> wheelOtherSuits = RoomTestData.cards("2S 3H 4C 5D AS");

        assertThat(compare(broadway, nineHigh, HandRank.STRAIGHT)).isPositive();
        assertThat(compare(nineHigh, broadway, HandRank.STRAIGHT)).isNegative();
        assertThat(compare(broadway, wheel, HandRank.STRAIGHT)).isPositive();
        assertThat(compare(wheel, broadway, HandRank.STRAIGHT)).isNegative();
        assertThat(compare(sixHigh, wheel, HandRank.STRAIGHT)).isPositive();
        assertThat(compare(wheel, sixHigh, HandRank.STRAIGHT)).isNegative();
        assertThat(compare(broadway, broadwayOtherSuits, HandRank.STRAIGHT)).isZero();
        assertThat(compare(wheel, wheelOtherSuits, HandRank.STRAIGHT)).isZero();
    }

    @Test
    void givenStraightFlushes_whenComparing_thenTopCardDecides() {
        List<Card> nineHighFlush = RoomTestData.cards("5S 6S 7S 8S 9S");
        List<Card> nineHighFlushOtherSuit = RoomTestData.cards("5H 6H 7H 8H 9H");
        List<Card> sixHighFlush = RoomTestData.cards("2S 3S 4S 5S 6S");
        List<Card> wheelFlush = RoomTestData.cards("2D 3D 4D 5D AD");

        assertThat(compare(nineHighFlush, wheelFlush, HandRank.STRAIGHT_FLUSH)).isPositive();
        assertThat(compare(wheelFlush, nineHighFlush, HandRank.STRAIGHT_FLUSH)).isNegative();
        assertThat(compare(sixHighFlush, wheelFlush, HandRank.STRAIGHT_FLUSH)).isPositive();
        assertThat(compare(wheelFlush, sixHighFlush, HandRank.STRAIGHT_FLUSH)).isNegative();
        assertThat(compare(nineHighFlush, nineHighFlushOtherSuit, HandRank.STRAIGHT_FLUSH)).isZero();
    }

    @Test
    void givenTwoPairHands_whenComparing_thenTopPairBottomPairThenKicker() {
        List<Card> acesAndKingsQueen = RoomTestData.cards("AS AH KD KC QS");
        List<Card> acesAndKingsJack = RoomTestData.cards("AD AC KS KH JH");
        List<Card> acesAndKingsQueenTie = RoomTestData.cards("AD AC KS KH QH");
        List<Card> acesAndQueens = RoomTestData.cards("AD AC QH QD JS");
        List<Card> kingsAndQueens = RoomTestData.cards("KS KH QD QC JS");

        assertThat(compare(acesAndKingsQueen, kingsAndQueens, HandRank.TWO_PAIR)).isPositive();
        assertThat(compare(kingsAndQueens, acesAndKingsQueen, HandRank.TWO_PAIR)).isNegative();
        assertThat(compare(acesAndKingsQueen, acesAndQueens, HandRank.TWO_PAIR)).isPositive();
        assertThat(compare(acesAndQueens, acesAndKingsQueen, HandRank.TWO_PAIR)).isNegative();
        assertThat(compare(acesAndKingsQueen, acesAndKingsJack, HandRank.TWO_PAIR)).isPositive();
        assertThat(compare(acesAndKingsJack, acesAndKingsQueen, HandRank.TWO_PAIR)).isNegative();
        assertThat(compare(acesAndKingsQueen, acesAndKingsQueenTie, HandRank.TWO_PAIR)).isZero();
        assertThat(compare(acesAndKingsQueenTie, acesAndKingsQueen, HandRank.TWO_PAIR)).isZero();
    }

    @Test
    void givenThreePairs_whenEvaluating_thenHighestRemainingCardIsKicker() {
        List<Card> board = RoomTestData.cards("KS KH QD QC JS");

        HandEvaluationResult aceKicker = evaluator.getBestHand(board, RoomTestData.cards("JH AD"));
        HandEvaluationResult jackKicker = evaluator.getBestHand(board, RoomTestData.cards("JD 2C"));

        assertThat(aceKicker.handRank()).isEqualTo(HandRank.TWO_PAIR);
        assertThat(ranksOf(aceKicker.bestHand())).contains(Rank.ACE).doesNotContain(Rank.JACK);
        assertThat(jackKicker.handRank()).isEqualTo(HandRank.TWO_PAIR);
        assertThat(ranksOf(jackKicker.bestHand()).stream().filter(Rank.JACK::equals).count()).isEqualTo(1);
        assertThat(compare(aceKicker.bestHand(), jackKicker.bestHand(), HandRank.TWO_PAIR)).isPositive();
        assertThat(compare(jackKicker.bestHand(), aceKicker.bestHand(), HandRank.TWO_PAIR)).isNegative();
    }

    @Test
    void givenFlushes_whenComparing_thenFirstDifferingCardDecides() {
        List<Card> aceKingNine = RoomTestData.cards("3S 7S 9S KS AS");
        List<Card> aceKingNineHearts = RoomTestData.cards("3H 7H 9H KH AH");
        List<Card> aceKingEight = RoomTestData.cards("3H 7H 8H KH AH");
        List<Card> aceQueen = RoomTestData.cards("3C 7C 9C QC AC");
        List<Card> lowestCardDiffers = RoomTestData.cards("2D 7D 9D KD AD");

        assertThat(compare(aceKingNine, aceKingNineHearts, HandRank.FLUSH)).isZero();
        assertThat(compare(aceKingNineHearts, aceKingNine, HandRank.FLUSH)).isZero();
        assertThat(compare(aceKingNine, aceKingEight, HandRank.FLUSH)).isPositive();
        assertThat(compare(aceKingEight, aceKingNine, HandRank.FLUSH)).isNegative();
        assertThat(compare(aceKingNine, aceQueen, HandRank.FLUSH)).isPositive();
        assertThat(compare(aceQueen, aceKingNine, HandRank.FLUSH)).isNegative();
        assertThat(compare(aceKingNine, lowestCardDiffers, HandRank.FLUSH)).isPositive();
        assertThat(compare(lowestCardDiffers, aceKingNine, HandRank.FLUSH)).isNegative();
    }

    @Test
    void givenSixSuitedCards_whenEvaluating_thenFlushUsesFiveHighest() {
        List<Card> board = RoomTestData.cards("2S 7S 9S KS 3H");

        HandEvaluationResult result = evaluator.getBestHand(board, RoomTestData.cards("AS 4S"));

        assertThat(result.handRank()).isEqualTo(HandRank.FLUSH);
        assertThat(ranksOf(result.bestHand())).containsExactly(Rank.FOUR, Rank.SEVEN, Rank.NINE, Rank.KING, Rank.ACE);
    }

    @Test
    void givenFourOfAKindHands_whenComparing_thenQuadRankThenKicker() {
        List<Card> quadAcesKing = RoomTestData.cards("AS AH AD AC KS");
        List<Card> quadKingsAce = RoomTestData.cards("KS KH KD KC AH");
        assertThat(compare(quadAcesKing, quadKingsAce, HandRank.FOUR_OF_A_KIND)).isPositive();
        assertThat(compare(quadKingsAce, quadAcesKing, HandRank.FOUR_OF_A_KIND)).isNegative();

        List<Card> board = RoomTestData.cards("AS AH AD AC 2S");
        HandEvaluationResult kingKicker = evaluator.getBestHand(board, RoomTestData.cards("KH QD"));
        HandEvaluationResult fourKicker = evaluator.getBestHand(board, RoomTestData.cards("3D 4D"));
        HandEvaluationResult alsoKingKicker = evaluator.getBestHand(board, RoomTestData.cards("KC 9C"));

        assertThat(kingKicker.handRank()).isEqualTo(HandRank.FOUR_OF_A_KIND);
        assertThat(fourKicker.handRank()).isEqualTo(HandRank.FOUR_OF_A_KIND);
        assertThat(compare(kingKicker.bestHand(), fourKicker.bestHand(), HandRank.FOUR_OF_A_KIND)).isPositive();
        assertThat(compare(fourKicker.bestHand(), kingKicker.bestHand(), HandRank.FOUR_OF_A_KIND)).isNegative();
        assertThat(compare(kingKicker.bestHand(), alsoKingKicker.bestHand(), HandRank.FOUR_OF_A_KIND)).isZero();
        assertThat(compare(alsoKingKicker.bestHand(), kingKicker.bestHand(), HandRank.FOUR_OF_A_KIND)).isZero();
    }

    @Test
    void givenFullHouses_whenComparing_thenTripletThenPair() {
        List<Card> acesOverKings = RoomTestData.cards("AS AH AD KC KS");
        List<Card> kingsOverAces = RoomTestData.cards("KD KH KC AC AS");
        assertThat(compare(acesOverKings, kingsOverAces, HandRank.FULL_HOUSE)).isPositive();
        assertThat(compare(kingsOverAces, acesOverKings, HandRank.FULL_HOUSE)).isNegative();

        List<Card> kingsOverQueens = RoomTestData.cards("QS QH KS KH KD");
        List<Card> kingsOverJacks = RoomTestData.cards("JS JH KS KH KD");
        List<Card> kingsOverQueensOtherSuits = RoomTestData.cards("QD QC KS KH KC");

        assertThat(compare(kingsOverQueens, kingsOverJacks, HandRank.FULL_HOUSE)).isPositive();
        assertThat(compare(kingsOverJacks, kingsOverQueens, HandRank.FULL_HOUSE)).isNegative();
        assertThat(compare(kingsOverQueens, kingsOverQueensOtherSuits, HandRank.FULL_HOUSE)).isZero();
        assertThat(compare(kingsOverQueensOtherSuits, kingsOverQueens, HandRank.FULL_HOUSE)).isZero();

        List<Card> twoTripletBoard = RoomTestData.cards("KS KH KD QC QS");
        HandEvaluationResult result = evaluator.getBestHand(twoTripletBoard, RoomTestData.cards("QH 2D"));
        assertThat(result.handRank()).isEqualTo(HandRank.FULL_HOUSE);
        assertThat(ranksOf(result.bestHand()).stream().filter(Rank.KING::equals).count()).isEqualTo(3);
        assertThat(ranksOf(result.bestHand()).stream().filter(Rank.QUEEN::equals).count()).isEqualTo(2);
    }

    @Test
    void givenOnePairHands_whenComparing_thenPairThenKickers() {
        List<Card> acesPair = RoomTestData.cards("AS AH KD QC JS");
        List<Card> kingsPair = RoomTestData.cards("KS KH QD JC 10S");
        List<Card> acesPairTie = RoomTestData.cards("AD AC KS QH JD");
        assertThat(compare(acesPair, kingsPair, HandRank.ONE_PAIR)).isPositive();
        assertThat(compare(kingsPair, acesPair, HandRank.ONE_PAIR)).isNegative();
        assertThat(compare(acesPair, acesPairTie, HandRank.ONE_PAIR)).isZero();
        assertThat(compare(acesPairTie, acesPair, HandRank.ONE_PAIR)).isZero();

        List<Card> aceKingFive = RoomTestData.cards("5S 9S 9H KD AC");
        List<Card> aceKingFour = RoomTestData.cards("4H 9D 9C KS AH");
        List<Card> aceQueenFive = RoomTestData.cards("5H 9S 9C QD AS");
        List<Card> kingQueenJack = RoomTestData.cards("9S 9D JH QC KH");

        assertThat(compare(aceKingFive, aceKingFour, HandRank.ONE_PAIR)).isPositive();
        assertThat(compare(aceKingFour, aceKingFive, HandRank.ONE_PAIR)).isNegative();
        assertThat(compare(aceKingFive, aceQueenFive, HandRank.ONE_PAIR)).isPositive();
        assertThat(compare(aceQueenFive, aceKingFive, HandRank.ONE_PAIR)).isNegative();
        assertThat(compare(aceQueenFive, kingQueenJack, HandRank.ONE_PAIR)).isPositive();
        assertThat(compare(kingQueenJack, aceQueenFive, HandRank.ONE_PAIR)).isNegative();
    }

    @Test
    void givenThreeOfAKindHands_whenComparing_thenTripletThenKickers() {
        List<Card> tripAces = RoomTestData.cards("AS AH AD KC QS");
        List<Card> tripKings = RoomTestData.cards("KS KH KD AC QH");
        assertThat(compare(tripAces, tripKings, HandRank.THREE_OF_A_KIND)).isPositive();
        assertThat(compare(tripKings, tripAces, HandRank.THREE_OF_A_KIND)).isNegative();

        List<Card> aceThree = RoomTestData.cards("3S 7S 7H 7D AC");
        List<Card> kingQueen = RoomTestData.cards("7S 7H 7C QD KH");
        List<Card> kingFive = RoomTestData.cards("5S 7S 7H 7D KC");
        List<Card> kingFiveTie = RoomTestData.cards("5H 7S 7H 7C KD");
        List<Card> kingFour = RoomTestData.cards("4H 7S 7H 7C KD");

        assertThat(compare(aceThree, kingQueen, HandRank.THREE_OF_A_KIND)).isPositive();
        assertThat(compare(kingQueen, aceThree, HandRank.THREE_OF_A_KIND)).isNegative();
        assertThat(compare(kingFive, kingFour, HandRank.THREE_OF_A_KIND)).isPositive();
        assertThat(compare(kingFour, kingFive, HandRank.THREE_OF_A_KIND)).isNegative();
        assertThat(compare(kingFive, kingFiveTie, HandRank.THREE_OF_A_KIND)).isZero();
        assertThat(compare(kingFiveTie, kingFive, HandRank.THREE_OF_A_KIND)).isZero();
    }

    @Test
    void givenEveryHandRank_whenEvaluating_thenRecognisedAndOutranksLowerRanks() {
        String[][] sevenCardHands = {
                {"HIGH_CARD", "AS KD 9C 7H 5S", "3D 2C"},
                {"ONE_PAIR", "AS AD 9C 7H 5S", "3D 2C"},
                {"TWO_PAIR", "AS AD 9C 9H 5S", "3D 2C"},
                {"THREE_OF_A_KIND", "AS AD AC 9H 5S", "3D 2C"},
                {"STRAIGHT", "9S 8D 7C 6H 5S", "5D 2C"},
                {"FLUSH", "AS 9S 7S 5S 3S", "KD KH"},
                {"FULL_HOUSE", "KS KD KC 5H 5S", "5D 2C", "5H 5S KS KD KC"},
                {"FOUR_OF_A_KIND", "9S 9D 9C 9H 5S", "5D 5C", "5S 9S 9D 9C 9H"},
                {"STRAIGHT_FLUSH", "9H 8H 7H 6H 5H", "5S 5D"},
                {"ROYAL_FLUSH", "AS KS QS JS 10S", "9S 2D"}};
        HandRank previous = null;
        for (String[] row : sevenCardHands) {
            HandRank expected = HandRank.valueOf(row[0]);
            HandEvaluationResult result = best(row[1], row[2]);
            assertThat(result.handRank()).as(row[0]).isEqualTo(expected);
            if (row.length > 3) {
                assertThat(ranksOf(result.bestHand())).as(row[0]).isEqualTo(ranksOf(RoomTestData.cards(row[3])));
            }
            if (previous != null) {
                assertThat(expected.beats(previous)).as("%s should beat %s", row[0], previous).isTrue();
            }
            previous = expected;
        }
    }

    @Test
    void givenBothPlayersPlayTheBoard_whenComparing_thenTie() {
        String[][] boardsAndHoles = {
                {"STRAIGHT", "5S 6H 7D 8C 9S", "2H 2D", "KC 3C"},
                {"FLUSH", "KS QS 9S 6S 3S", "2H 4D", "5C 7D"},
                {"FULL_HOUSE", "KS KD KC QH QS", "2H 3D", "4C 5D"},
                {"HIGH_CARD", "AS KD JC 9H 7S", "2H 3D", "4C 3S"}};
        for (String[] row : boardsAndHoles) {
            HandEvaluationResult first = best(row[1], row[2]);
            HandEvaluationResult second = best(row[1], row[3]);
            assertThat(first.handRank()).as(row[0]).isEqualTo(HandRank.valueOf(row[0]));
            assertThat(second.handRank()).as(row[0]).isEqualTo(first.handRank());
            assertThat(compare(first.bestHand(), second.bestHand(), first.handRank())).as(row[0]).isZero();
            assertThat(compare(second.bestHand(), first.bestHand(), second.handRank())).as(row[0]).isZero();
        }
    }

    @Test
    void givenHandRanks_whenComparing_thenWeakestFirstAndBeatsAgrees() {
        assertThat(List.of(HandRank.values())).containsExactly(
                HandRank.NO_HAND, HandRank.HIGH_CARD, HandRank.ONE_PAIR, HandRank.TWO_PAIR,
                HandRank.THREE_OF_A_KIND, HandRank.STRAIGHT, HandRank.FLUSH, HandRank.FULL_HOUSE,
                HandRank.FOUR_OF_A_KIND, HandRank.STRAIGHT_FLUSH, HandRank.ROYAL_FLUSH);
        HandRank[] values = HandRank.values();
        for (int i = 0; i < values.length; i++) {
            for (int j = 0; j < values.length; j++) {
                assertThat(values[i].beats(values[j])).isEqualTo(i > j);
            }
        }
    }

    private HandRank rankOf(List<Card> fiveCards) {
        return evaluator.getBestHand(List.of(), fiveCards).handRank();
    }

    private static List<Rank> ranksOf(List<Card> cards) {
        return cards.stream().map(Card::rank).toList();
    }

    private int compare(List<Card> first, List<Card> second, HandRank rank) {
        return Integer.signum(evaluator.compareSameRank(first, second, rank));
    }

    private HandEvaluationResult best(String board, String hole) {
        return evaluator.getBestHand(RoomTestData.cards(board), RoomTestData.cards(hole));
    }
}
