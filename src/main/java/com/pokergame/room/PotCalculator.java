package com.pokergame.room;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Splits a hand's chips into main and side pots and uncalled refunds. */
final class PotCalculator {

    private PotCalculator() {
    }

    /** Adds a player's chips to the hand's contributions. */
    static Map<String, Integer> trackContribution(
            Map<String, Integer> handContributions,
            String playerName,
            int amount) {
        if (amount <= 0) {
            return handContributions;
        }
        Map<String, Integer> updated = new HashMap<>(handContributions);
        updated.merge(playerName, amount, Integer::sum);
        return Map.copyOf(updated);
    }

    /**
     * Splits the hand's chips into main and side pots, plus any uncalled bet that goes back.
     *
     * @throws IllegalStateException if the contributions plus carry-over do not equal {@code pot},
     *                               or if any chips are left without a pot or a refund owner
     */
    static PotAllocations allocatePots(
            int pot,
            int carryOverPot,
            Map<String, Integer> handContributions,
            List<Player> activePlayers,
            List<Player> tablePlayers) {
        List<PotAllocation> allocations = new ArrayList<>();
        Map<String, Integer> uncalledByPlayer = new HashMap<>();
        List<Player> contenders = activePlayers.stream().filter(Player::inHand).toList();
        Map<String, Integer> contributions = getPositiveContributions(handContributions);
        splitBetsIntoPots(contributions, tablePlayers, contenders, allocations, uncalledByPlayer);
        addCarryOverToMainPot(carryOverPot, contenders, allocations);
        PotAllocations result = new PotAllocations(allocations, uncalledByPlayer);
        verifyAllChipsAccountedFor(pot, carryOverPot, contributions, result);
        return result;
    }

    /** Returns the pot as players see it during a hand, main pot first. */
    static List<Integer> getPotBreakdown(PotInputs inputs) {
        if (inputs.pot() <= 0) {
            return List.of();
        }
        if (inputs.settled()) {
            return List.of(inputs.pot());
        }
        if (anyPlayerNeedsToCall(inputs.activePlayers(), inputs.currentHighestBet())) {
            return getPotBreakdownWhileCallIsOwed(inputs);
        }
        if (!inputs.hasAllIn()) {
            return List.of(inputs.pot());
        }
        return allocateCurrentPots(inputs).allocations().stream()
                .map(PotAllocation::amount)
                .toList();
    }

    /** Returns the chips that will go back to a bettor because nobody can call them. */
    static int getUncalledAmount(PotInputs inputs) {
        if (inputs.pot() <= 0 || inputs.settled() || !inputs.hasAllIn()) {
            return 0;
        }
        if (anyPlayerNeedsToCall(inputs.activePlayers(), inputs.currentHighestBet())) {
            return 0;
        }
        return allocateCurrentPots(inputs).uncalledTotal();
    }

    /** Tells whether any player who can still act has bet less than {@code highestBet} in this round. */
    static boolean anyPlayerNeedsToCall(List<Player> activePlayers, int highestBet) {
        return activePlayers.stream().anyMatch(p -> p.canAct() && p.currentBet() < highestBet);
    }

    private static Map<String, Integer> getPositiveContributions(Map<String, Integer> handContributions) {
        return handContributions.entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static void splitBetsIntoPots(
            Map<String, Integer> contributions,
            List<Player> tablePlayers,
            List<Player> contenders,
            List<PotAllocation> allocations,
            Map<String, Integer> uncalledByPlayer) {
        List<Integer> betLevels = contributions.values().stream()
                .distinct()
                .sorted()
                .toList();
        int previousLevel = 0;
        for (int level : betLevels) {
            int betSlice = level - previousLevel;
            previousLevel = level;
            // Count everyone who put chips in up to this level so chips from folded or departed players stay in the pot.
            Set<String> contributorNames = contributions.entrySet().stream()
                    .filter(entry -> entry.getValue() >= level)
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toSet());
            int amount = betSlice * contributorNames.size();
            List<Player> eligibleContributors = tablePlayers.stream()
                    .filter(player -> contributorNames.contains(player.name()) && player.inHand())
                    .toList();
            if (eligibleContributors.isEmpty()) {
                addUnclaimedChipsToTopPot(allocations, amount, contenders);
            } else if (contributorNames.size() == 1) {
                uncalledByPlayer.merge(contributorNames.iterator().next(), amount, Integer::sum);
            } else {
                mergeOrAddPot(allocations, amount, eligibleContributors);
            }
        }
    }

    private static void addCarryOverToMainPot(
            int carryOverPot,
            List<Player> contenders,
            List<PotAllocation> allocations) {
        if (carryOverPot <= 0 || contenders.isEmpty()) {
            return;
        }
        if (allocations.isEmpty()) {
            allocations.add(new PotAllocation(carryOverPot, contenders));
        } else {
            allocations.set(0, allocations.getFirst().plus(carryOverPot));
        }
    }

    private static void verifyAllChipsAccountedFor(
            int pot,
            int carryOverPot,
            Map<String, Integer> contributions,
            PotAllocations result) {
        if (sum(contributions) + carryOverPot != pot) {
            throw new IllegalStateException("Contribution ledger and carry-over do not match the committed pot.");
        }
        int contestedTotal = result.allocations().stream().mapToInt(PotAllocation::amount).sum();
        int unallocatedAmount = pot - (contestedTotal + result.uncalledTotal());
        if (unallocatedAmount != 0) {
            throw new IllegalStateException(
                    "Pot allocation left " + unallocatedAmount + " chips without a pot or a refund owner.");
        }
    }

    // Until the pending call is matched, chips above the highest all-in stay in one open top pot.
    private static List<Integer> getPotBreakdownWhileCallIsOwed(PotInputs inputs) {
        List<Integer> allInTotals = getSortedAllInTotals(inputs);
        if (allInTotals.isEmpty()) {
            return List.of(inputs.pot());
        }
        int highestAllIn = allInTotals.getLast();
        if (someoneOwesLessThan(inputs, highestAllIn)) {
            return List.of(inputs.pot());
        }
        List<Integer> pots = new ArrayList<>();
        int previousAllIn = 0;
        int allocatedTotal = 0;
        for (int allInTotal : allInTotals) {
            int potAmount = sumChipsBetween(inputs.handContributions().values(), previousAllIn, allInTotal);
            if (pots.isEmpty()) {
                potAmount += inputs.carryOverPot();
            }
            if (potAmount > 0) {
                pots.add(potAmount);
                allocatedTotal += potAmount;
            }
            previousAllIn = allInTotal;
        }
        int remainingTopPot = inputs.pot() - allocatedTotal;
        if (remainingTopPot > 0) {
            pots.add(remainingTopPot);
        }
        return List.copyOf(pots);
    }

    private static boolean someoneOwesLessThan(PotInputs inputs, int highestAllIn) {
        return inputs.activePlayers().stream().anyMatch(player -> player.canAct()
                && inputs.currentHighestBet() > player.currentBet()
                && inputs.handContributions().getOrDefault(player.name(), 0) < highestAllIn);
    }

    private static int sumChipsBetween(
            Collection<Integer> contributions,
            int lowerBound,
            int upperBound) {
        int sum = 0;
        for (int contributed : contributions) {
            if (contributed > lowerBound) {
                sum += Math.min(contributed, upperBound) - lowerBound;
            }
        }
        return sum;
    }

    private static List<Integer> getSortedAllInTotals(PotInputs inputs) {
        Set<String> allInNames = inputs.activePlayers().stream()
                .filter(player -> player.allIn() && player.inHand())
                .map(Player::name)
                .collect(Collectors.toSet());
        return inputs.handContributions().entrySet().stream()
                .filter(entry -> allInNames.contains(entry.getKey()))
                .map(Map.Entry::getValue)
                .distinct()
                .sorted()
                .toList();
    }

    private static PotAllocations allocateCurrentPots(PotInputs inputs) {
        return allocatePots(inputs.pot(), inputs.carryOverPot(), inputs.handContributions(),
                inputs.activePlayers(), inputs.tablePlayers());
    }

    private static int sum(Map<String, Integer> chipsByPlayer) {
        return chipsByPlayer.values().stream().mapToInt(Integer::intValue).sum();
    }

    // Every pot has at least one eligible player, so the top pot can always take chips nobody can claim.
    private static void addUnclaimedChipsToTopPot(
            List<PotAllocation> allocations,
            int amount,
            List<Player> contenders) {
        if (!allocations.isEmpty()) {
            allocations.set(allocations.size() - 1, allocations.getLast().plus(amount));
        } else if (!contenders.isEmpty()) {
            allocations.add(new PotAllocation(amount, contenders));
        }
    }

    private static void mergeOrAddPot(
            List<PotAllocation> allocations,
            int amount,
            List<Player> eligiblePlayers) {
        if (!allocations.isEmpty()) {
            PotAllocation previous = allocations.getLast();
            if (haveSamePlayerNames(previous.eligiblePlayers(), eligiblePlayers)) {
                allocations.set(allocations.size() - 1, previous.plus(amount));
                return;
            }
        }
        allocations.add(new PotAllocation(amount, eligiblePlayers));
    }

    private static boolean haveSamePlayerNames(List<Player> first, List<Player> second) {
        if (first.size() != second.size()) {
            return false;
        }
        Set<String> firstNames = first.stream().map(Player::name).collect(Collectors.toSet());
        return second.stream().allMatch(player -> firstNames.contains(player.name()));
    }

    /**
     * The pot state needed to show the pot layers.
     *
     * @param settled           whether the hand's pot has already been paid out
     */
    record PotInputs(
            int pot,
            int carryOverPot,
            Map<String, Integer> handContributions,
            List<Player> activePlayers,
            List<Player> tablePlayers,
            boolean settled,
            int currentHighestBet) {

        boolean hasAllIn() {
            return activePlayers.stream().anyMatch(player -> player.allIn() && player.inHand());
        }
    }

    /** A single main or side pot slice together with the contenders eligible to win it. */
    record PotAllocation(int amount, List<Player> eligiblePlayers) {

        PotAllocation {
            eligiblePlayers = List.copyOf(eligiblePlayers);
        }

        PotAllocation plus(int extra) {
            return new PotAllocation(amount + extra, eligiblePlayers);
        }
    }

    /** Result of layering hand contributions into pot allocations and uncalled chip refunds. */
    record PotAllocations(
            List<PotAllocation> allocations,
            Map<String, Integer> uncalledByPlayer) {

        PotAllocations {
            allocations = List.copyOf(allocations);
            uncalledByPlayer = Map.copyOf(uncalledByPlayer);
        }

        int uncalledTotal() {
            return sum(uncalledByPlayer);
        }
    }
}
