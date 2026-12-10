package com.pokergame.room;

import com.pokergame.room.PotCalculator.PotAllocation;
import com.pokergame.room.PotCalculator.PotAllocations;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stateless showdown logic: hand evaluation, winner determination and pot payout. */
final class ShowdownResolver {

    private static final HandEvaluator HAND_EVALUATOR = new HandEvaluator();

    private ShowdownResolver() {
    }

    /** Returns the players with each one's best hand and its rank filled in. */
    static List<Player> evaluateHands(List<Card> communityCards, List<Player> players) {
        return players.stream()
                .map(player -> {
                    HandEvaluationResult result = HAND_EVALUATOR.getBestHand(communityCards, player.holeCards());
                    return player.withBestHand(result.bestHand(), result.handRank());
                })
                .toList();
    }

    /**
     * Pays each pot to its best hand and refunds uncalled bets, returning every player's new stack.
     * Odd chips on a split go one per winner, clockwise from the dealer's left.
     */
    static Distribution distribute(
            PotAllocations potAllocations, List<Player> players, Seating seating, boolean wentToShowdown) {
        Map<String, Integer> refunds = potAllocations.uncalledByPlayer();
        Map<String, Integer> potWinnings = new HashMap<>();
        Set<String> winners = new HashSet<>();
        int remainder = 0;
        for (PotAllocation allocation : potAllocations.allocations()) {
            List<Player> potWinners = determineWinners(allocation.eligiblePlayers());
            if (potWinners.isEmpty()) {
                // No contender is eligible for this layer (e.g. everyone eligible folded/left); carry it forward.
                remainder += allocation.amount();
                continue;
            }
            int baseShare = allocation.amount() / potWinners.size();
            int oddChips = allocation.amount() % potWinners.size();
            List<Player> payoutOrder = seating.clockwiseAfter(potWinners, seating.dealer());
            for (int w = 0; w < payoutOrder.size(); w++) {
                String winner = payoutOrder.get(w).name();
                potWinnings.merge(winner, baseShare + (w < oddChips ? 1 : 0), Integer::sum);
                winners.add(winner);
            }
        }
        List<Player> paid = players.stream()
                .map(player -> player.withChips(player.chips()
                        + refunds.getOrDefault(player.name(), 0)
                        + potWinnings.getOrDefault(player.name(), 0)))
                .toList();
        return new Distribution(paid, new HandPayout(potWinnings, refunds, winners, remainder, wentToShowdown));
    }

    /** Returns the winning player(s) by hand, several on a tie (in the given order) and none if none are given. */
    static List<Player> determineWinners(List<Player> players) {
        List<Player> winners = new ArrayList<>();
        for (Player player : players) {
            int comparison = winners.isEmpty() ? 1 : compareHands(player, winners.getFirst());
            if (comparison > 0) {
                winners.clear();
            }
            if (comparison >= 0) {
                winners.add(player);
            }
        }
        return winners;
    }

    private static int compareHands(Player first, Player second) {
        int byRank = first.handRank().compareTo(second.handRank());
        return byRank != 0
                ? byRank
                : HAND_EVALUATOR.compareSameRank(first.bestHand(), second.bestHand(), first.handRank());
    }

    /**
     * The result of paying out the pot at showdown.
     *
     * @param players every seated player with refunds and winnings added
     */
    record Distribution(List<Player> players, HandPayout payout) {

        Distribution {
            players = List.copyOf(players);
        }
    }
}
