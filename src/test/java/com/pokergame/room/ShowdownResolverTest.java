package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.PotCalculator.PotAllocation;
import com.pokergame.room.PotCalculator.PotAllocations;
import com.pokergame.room.ShowdownResolver.Distribution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ShowdownResolverTest {

    private static final List<Card> FLUSH_HAND = List.of(
            new Card(Rank.TWO, Suit.SPADES),
            new Card(Rank.FIVE, Suit.SPADES),
            new Card(Rank.SEVEN, Suit.SPADES),
            new Card(Rank.JACK, Suit.SPADES),
            new Card(Rank.ACE, Suit.SPADES));
    private static final List<Card> STRAIGHT_HAND = List.of(
            new Card(Rank.FOUR, Suit.SPADES),
            new Card(Rank.FIVE, Suit.HEARTS),
            new Card(Rank.SIX, Suit.DIAMONDS),
            new Card(Rank.SEVEN, Suit.CLUBS),
            new Card(Rank.EIGHT, Suit.SPADES));
    private static final List<Card> PAIR_ACES_HAND = List.of(
            new Card(Rank.TWO, Suit.SPADES),
            new Card(Rank.FIVE, Suit.CLUBS),
            new Card(Rank.SEVEN, Suit.DIAMONDS),
            new Card(Rank.ACE, Suit.HEARTS),
            new Card(Rank.ACE, Suit.SPADES));
    private static final List<Card> PAIR_TWOS_HAND = List.of(
            new Card(Rank.TWO, Suit.SPADES),
            new Card(Rank.TWO, Suit.HEARTS),
            new Card(Rank.FIVE, Suit.CLUBS),
            new Card(Rank.SEVEN, Suit.DIAMONDS),
            new Card(Rank.KING, Suit.CLUBS));

    @Test
    void givenHigherRank_whenDeterminingWinners_thenHigherRankWins() {
        Player a = player("a", HandRank.ONE_PAIR);
        Player b = player("b", HandRank.FLUSH);

        assertThat(ShowdownResolver.determineWinners(List.of(a, b))).containsExactly(b);
    }

    @Test
    void givenSameRankAndCards_whenDeterminingWinners_thenBothWin() {
        Player a = player("a", HandRank.FLUSH);
        Player b = player("b", HandRank.FLUSH);

        assertThat(ShowdownResolver.determineWinners(List.of(a, b))).containsExactly(a, b);
    }

    @Test
    void givenSameRankBetterPair_whenDeterminingWinners_thenBetterHandWins() {
        Player a = player("a", HandRank.ONE_PAIR, PAIR_ACES_HAND);
        Player b = player("b", HandRank.ONE_PAIR, PAIR_TWOS_HAND);

        assertThat(ShowdownResolver.determineWinners(List.of(a, b))).containsExactly(a);
    }

    @Test
    void givenThreeHandsOfSameRank_whenDeterminingWinners_thenBestHandsShareInSeatOrder() {
        Player weakest = player("a", HandRank.ONE_PAIR, PAIR_TWOS_HAND);
        Player best = player("b", HandRank.ONE_PAIR, PAIR_ACES_HAND);
        Player alsoBest = player("c", HandRank.ONE_PAIR, PAIR_ACES_HAND);

        assertThat(ShowdownResolver.determineWinners(List.of(weakest, best, alsoBest)))
                .containsExactly(best, alsoBest);
    }

    @Test
    void givenEmptyContenders_whenDeterminingWinners_thenReturnsEmpty() {
        assertThat(ShowdownResolver.determineWinners(List.of())).isEmpty();
    }

    @Test
    void givenSingleWinner_whenDistributing_thenWholePotAndShowdownFlagRecorded() {
        Player a = player("a", HandRank.FLUSH);
        Player b = player("b", HandRank.ONE_PAIR);
        PotAllocations pots = new PotAllocations(List.of(new PotAllocation(200, List.of(a, b))), Map.of());

        Distribution d = ShowdownResolver.distribute(pots, List.of(a, b), seating("a", "a", "b"), true);

        assertThat(chips(d, "a")).isEqualTo(200);
        assertThat(chips(d, "b")).isZero();
        assertThat(d.payout().remainder()).isZero();
        assertThat(d.payout().winners()).containsExactly("a");
        assertThat(d.payout().potWinnings()).containsEntry("a", 200);
        assertThat(d.payout().wentToShowdown()).isTrue();
    }

    @Test
    void givenFoldWinner_whenDistributing_thenWholePotWonWithoutShowdown() {
        Player foldSurvivor = player("s", HandRank.NO_HAND);
        PotAllocations foldPot = new PotAllocations(List.of(new PotAllocation(50, List.of(foldSurvivor))), Map.of());

        Distribution uncontested = ShowdownResolver.distribute(foldPot, List.of(foldSurvivor), seating("s", "s"),
                false);

        assertThat(chips(uncontested, "s")).isEqualTo(50);
        assertThat(uncontested.payout().winners()).containsExactly("s");
        assertThat(uncontested.payout().wentToShowdown()).isFalse();
    }

    @Test
    void givenPotWithNoEligibleWinners_whenDistributing_thenPotBecomesRemainder() {
        Player a = player("a", HandRank.FLUSH);
        PotAllocations pots = new PotAllocations(List.of(new PotAllocation(75, List.of())), Map.of());

        Distribution d = ShowdownResolver.distribute(pots, List.of(a), seating("a", "a"), true);

        assertThat(d.payout().remainder()).isEqualTo(75);
        assertThat(d.payout().winners()).isEmpty();
        assertThat(d.payout().potWinnings()).isEmpty();
        assertThat(chips(d, "a")).isZero();
    }

    @Test
    void givenOddChipSplit_whenDistributing_thenOddChipGoesClockwiseFromDealer() {
        Player a = player("a", HandRank.FLUSH);
        Player b = player("b", HandRank.FLUSH);
        PotAllocations pots = new PotAllocations(List.of(new PotAllocation(101, List.of(a, b))), Map.of());

        Distribution d = ShowdownResolver.distribute(pots, List.of(a, b), seating("a", "a", "b"), true);

        assertThat(chips(d, "a")).isEqualTo(50);
        assertThat(chips(d, "b")).isEqualTo(51);
        assertThat(d.payout().remainder()).isZero();
        assertThat(d.payout().winners()).containsExactlyInAnyOrder("a", "b");
        assertThat(d.payout().potWinnings()).isEqualTo(Map.of("a", 50, "b", 51));
    }

    @Test
    void givenDealerMissingFromSeatOrder_whenSplittingOddChip_thenSeatOrderIsUsed() {
        Player a = player("a", HandRank.FLUSH);
        Player b = player("b", HandRank.FLUSH);
        PotAllocations pots = new PotAllocations(List.of(new PotAllocation(101, List.of(a, b))), Map.of());

        Distribution d = ShowdownResolver.distribute(pots, List.of(a, b), seating("departed-dealer", "a", "b"), true);

        assertThat(chips(d, "a")).isEqualTo(51);
        assertThat(chips(d, "b")).isEqualTo(50);
        assertThat(d.payout().potWinnings()).isEqualTo(Map.of("a", 51, "b", 50));
    }

    @Test
    void givenThreeWaySplitTwoOddChips_whenDistributing_thenFirstTwoAfterDealerGetThem() {
        Player a = player("a", HandRank.STRAIGHT);
        Player b = player("b", HandRank.STRAIGHT);
        Player c = player("c", HandRank.STRAIGHT);
        PotAllocations pots = new PotAllocations(List.of(new PotAllocation(101, List.of(a, b, c))), Map.of());

        Distribution d = ShowdownResolver.distribute(pots, List.of(a, b, c), seating("b", "a", "b", "c"), true);

        assertThat(chips(d, "c")).isEqualTo(34);
        assertThat(chips(d, "a")).isEqualTo(34);
        assertThat(chips(d, "b")).isEqualTo(33);
        assertThat(d.payout().remainder()).isZero();
        assertThat(d.payout().potWinnings()).isEqualTo(Map.of("a", 34, "b", 33, "c", 34));
    }

    @Test
    void givenHoleCardsAndBoard_whenEvaluatingHands_thenEachPlayerGetsTheirOwnBestHand() {
        Player a = withHoleCards("a", new Card(Rank.JACK, Suit.DIAMONDS), new Card(Rank.FOUR, Suit.DIAMONDS));
        Player b = withHoleCards("b", new Card(Rank.KING, Suit.CLUBS), new Card(Rank.THREE, Suit.SPADES));
        List<Card> board = List.of(
                new Card(Rank.TWO, Suit.HEARTS),
                new Card(Rank.FIVE, Suit.DIAMONDS),
                new Card(Rank.SEVEN, Suit.CLUBS),
                new Card(Rank.NINE, Suit.SPADES),
                new Card(Rank.JACK, Suit.HEARTS));

        List<Player> evaluated = ShowdownResolver.evaluateHands(board, List.of(a, b));

        assertThat(evaluated.get(0).handRank()).isEqualTo(HandRank.ONE_PAIR);
        assertThat(evaluated.get(0).bestHand()).containsExactly(
                new Card(Rank.FIVE, Suit.DIAMONDS),
                new Card(Rank.SEVEN, Suit.CLUBS),
                new Card(Rank.NINE, Suit.SPADES),
                new Card(Rank.JACK, Suit.DIAMONDS),
                new Card(Rank.JACK, Suit.HEARTS));
        assertThat(evaluated.get(1).handRank()).isEqualTo(HandRank.HIGH_CARD);
        assertThat(evaluated.get(1).bestHand()).containsExactly(
                new Card(Rank.FIVE, Suit.DIAMONDS),
                new Card(Rank.SEVEN, Suit.CLUBS),
                new Card(Rank.NINE, Suit.SPADES),
                new Card(Rank.JACK, Suit.HEARTS),
                new Card(Rank.KING, Suit.CLUBS));
        assertThat(a.handRank()).isEqualTo(HandRank.NO_HAND);
    }

    @Test
    void givenMainAndSidePotWithRefund_whenDistributing_thenWinningsAndRefundCombine() {
        Player a = player("a", HandRank.FLUSH);
        Player b = player("b", HandRank.ONE_PAIR, PAIR_TWOS_HAND);
        Player c = player("c", HandRank.ONE_PAIR, PAIR_ACES_HAND);
        PotAllocations pots = new PotAllocations(List.of(
                new PotAllocation(90, List.of(a, b, c)),
                new PotAllocation(40, List.of(b, c))), Map.of("c", 12));

        Distribution d = ShowdownResolver.distribute(pots, List.of(a, b, c), seating("a", "a", "b", "c"), true);

        assertThat(d.payout().winners()).containsExactlyInAnyOrder("a", "c");
        assertThat(d.payout().potWinnings()).isEqualTo(Map.of("a", 90, "c", 40));
        assertThat(d.payout().refunds()).isEqualTo(Map.of("c", 12));
        assertThat(chips(d, "a")).isEqualTo(90);
        assertThat(chips(d, "b")).isZero();
        assertThat(chips(d, "c")).isEqualTo(52);
        assertThat(d.payout().remainder()).isZero();
    }

    private static Player player(String name, HandRank rank) {
        List<Card> bestHand = switch (rank) {
            case FLUSH -> FLUSH_HAND;
            case STRAIGHT -> STRAIGHT_HAND;
            case ONE_PAIR -> PAIR_ACES_HAND;
            default -> List.of();
        };
        return player(name, rank, bestHand);
    }

    private static Player player(String name, HandRank rank, List<Card> bestHand) {
        return new Player(name, 0, 0, false, false, false, List.of(), bestHand, rank);
    }

    private static Player withHoleCards(String name, Card first, Card second) {
        return new Player(name, 100, 0, false, false, false, List.of(first, second), List.of(), HandRank.NO_HAND);
    }

    private static Seating seating(String dealer, String... seatOrder) {
        return new Seating(List.of(seatOrder), Optional.of(dealer), Optional.empty(), Optional.empty());
    }

    private static int chips(Distribution distribution, String name) {
        return distribution.players().stream().filter(p -> p.name().equals(name)).findFirst().orElseThrow().chips();
    }
}
