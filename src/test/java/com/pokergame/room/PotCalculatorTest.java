package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests for the package-private {@link PotCalculator} collaborator. */
@Tag("unit")
class PotCalculatorTest {

    @Test
    void givenContributions_whenTracking_thenReturnsTotalsAndLeavesInputUnchanged() {
        Map<String, Integer> ledger = Map.of("p1", 50);

        assertThat(PotCalculator.trackContribution(ledger, "p1", 25)).isEqualTo(Map.of("p1", 75));
        assertThat(PotCalculator.trackContribution(ledger, "p2", 30)).isEqualTo(Map.of("p1", 50, "p2", 30));
        assertThat(PotCalculator.trackContribution(ledger, "p1", 0)).isEqualTo(ledger);
        assertThat(PotCalculator.trackContribution(ledger, "p1", -20)).isEqualTo(ledger);
        assertThat(ledger).isEqualTo(Map.of("p1", 50));
    }

    @Test
    void givenEqualHeadsUpContributions_whenAllocating_thenOneContestedPot() {
        Player p1 = player("p1", 900);
        Player p2 = player("p2", 900);
        List<Player> allPlayers = List.of(p1, p2);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                200, 0, Map.of("p1", 100, "p2", 100), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(200);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(p1, p2);
        assertThat(result.uncalledTotal()).isZero();
        assertThat(result.uncalledByPlayer()).isEmpty();
    }

    @Test
    void givenShortStackAllIn_whenAllocating_thenMainAndSidePots() {
        Player shortStack = allInPlayer("s1", 0);
        Player midStack = player("m1", 150);
        Player deepStack = player("d1", 150);
        List<Player> allPlayers = List.of(shortStack, midStack, deepStack);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                350, 0, Map.of("s1", 50, "m1", 150, "d1", 150), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(2);
        assertThat(result.allocations().get(0).amount()).isEqualTo(150);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(shortStack, midStack, deepStack);
        assertThat(result.allocations().get(1).amount()).isEqualTo(200);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(midStack, deepStack);
        assertThat(result.uncalledTotal()).isZero();
    }

    @Test
    void givenSeveralAllInStacks_whenAllocating_thenLayeredSidePots() {
        Player p1 = allInPlayer("p1", 0);
        Player p2 = allInPlayer("p2", 0);
        Player p3 = player("p3", 100);
        Player p4 = player("p4", 100);
        List<Player> allPlayers = List.of(p1, p2, p3, p4);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                550, 0, Map.of("p1", 50, "p2", 100, "p3", 200, "p4", 200), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(3);
        assertThat(result.allocations().get(0).amount()).isEqualTo(200);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(p1, p2, p3, p4);
        assertThat(result.allocations().get(1).amount()).isEqualTo(150);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(p2, p3, p4);
        assertThat(result.allocations().get(2).amount()).isEqualTo(200);
        assertThat(result.allocations().get(2).eligiblePlayers()).containsExactly(p3, p4);
        assertThat(result.uncalledTotal()).isZero();
    }

    @Test
    void givenUncalledShove_whenAllocating_thenRefundForTheShover() {
        Player shover = allInPlayer("a1", 0);
        Player sb = player("s1", 990);
        Player bb = player("b1", 980);
        List<Player> allPlayers = List.of(shover, sb, bb);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                510, 0, Map.of("a1", 480, "s1", 10, "b1", 20), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(2);
        assertThat(result.allocations().get(0).amount()).isEqualTo(30);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(shover, sb, bb);
        assertThat(result.allocations().get(1).amount()).isEqualTo(20);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(shover, bb);
        assertThat(result.uncalledTotal()).isEqualTo(460);
        assertThat(result.uncalledByPlayer()).containsEntry("a1", 460);
    }

    @Test
    void givenFoldedChipsAboveEveryCap_whenAllocating_thenRolledIntoNearestLowerPot() {
        Player a = player("a", 0);
        Player b = player("b", 0);
        Player c = foldedPlayer("c", 0);
        Player d = foldedPlayer("d", 0);
        List<Player> allPlayers = List.of(a, b, c, d);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                550, 0, Map.of("a", 50, "b", 100, "c", 200, "d", 200), List.of(a, b), allPlayers);

        assertThat(result.allocations().get(0).amount()).isEqualTo(200);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(a, b);
        assertThat(result.allocations().get(1).amount()).isEqualTo(350);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(b);
        assertThat(result.uncalledTotal()).isZero();
    }

    @Test
    void givenDeadBlindsAndZeroChipContender_whenAllocating_thenContenderCanWinThem() {
        Player contender = player("a", 100);
        Player foldedSB = foldedPlayer("b", 90);
        Player foldedBB = foldedPlayer("c", 80);
        List<Player> allPlayers = List.of(contender, foldedSB, foldedBB);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                30, 0, Map.of("b", 10, "c", 20), List.of(contender), allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(30);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(contender);
        assertThat(result.uncalledTotal()).isZero();
    }

    @Test
    void givenDepartedContributor_whenAllocating_thenChipsStayInSidePot() {
        Player shortPlayer = player("s", 0);
        Player midPlayer = player("m", 150);
        List<Player> allPlayers = List.of(shortPlayer, midPlayer);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                350, 0, Map.of("s", 50, "m", 150, "departed", 150), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(2);
        assertThat(result.allocations().get(0).amount()).isEqualTo(150);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(shortPlayer, midPlayer);
        assertThat(result.allocations().get(1).amount()).isEqualTo(200);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(midPlayer);
        assertThat(result.uncalledTotal()).isZero();
        assertThat(result.uncalledByPlayer()).doesNotContainKey("departed");
    }

    @Test
    void givenFoldedContributionLevels_whenAllocating_thenSameEligibilityMerges() {
        Player a = player("a", 900);
        Player b = player("b", 900);
        Player f1 = foldedPlayer("f1", 995);
        Player f2 = foldedPlayer("f2", 990);
        Player f3 = foldedPlayer("f3", 985);
        List<Player> allPlayers = List.of(a, b, f1, f2, f3);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                230, 0, Map.of("a", 100, "b", 100, "f1", 5, "f2", 10, "f3", 15), List.of(a, b), allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(230);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(a, b);
        assertThat(result.uncalledTotal()).isZero();
    }

    @Test
    void givenCarryOver_whenAllocating_thenAddedToMainPot() {
        Player a = player("a", 950);
        Player b = player("b", 950);
        List<Player> allPlayers = List.of(a, b);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                110, 10, Map.of("a", 50, "b", 50), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(110);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(a, b);
    }

    @Test
    void givenOnlyCarryOver_whenAllocating_thenMainPotCreated() {
        Player a = player("a", 1000);
        Player b = player("b", 1000);
        List<Player> allPlayers = List.of(a, b);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                50, 50, Map.of(), allPlayers, allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(50);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(a, b);
    }

    @Test
    void givenLedgerNotMatchingPot_whenAllocating_thenThrows() {
        Player a = player("a", 950);
        Player b = player("b", 950);
        List<Player> allPlayers = List.of(a, b);

        assertThatThrownBy(() -> PotCalculator.allocatePots(
                200, 0, Map.of("a", 50, "b", 50), allPlayers, allPlayers))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void givenContestedLayerWithNoClaimant_whenAllocating_thenThrows() {
        Player a = foldedPlayer("a", 950);
        Player b = foldedPlayer("b", 950);
        List<Player> allPlayers = List.of(a, b);

        assertThatThrownBy(() -> PotCalculator.allocatePots(
                100, 0, Map.of("a", 50, "b", 50), allPlayers, allPlayers))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void givenCarryOverWithNoClaimant_whenAllocating_thenThrows() {
        Player a = foldedPlayer("a", 950);
        Player b = foldedPlayer("b", 950);
        List<Player> allPlayers = List.of(a, b);

        assertThatThrownBy(() -> PotCalculator.allocatePots(
                30, 30, Map.of(), allPlayers, allPlayers))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void givenEmptyPot_whenBreakingDown_thenEmpty() {
        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                0, 0, Map.of(), List.of(), List.of(), false, 0));

        assertThat(breakdown).isEmpty();
    }

    @Test
    void givenSettledHand_whenBreakingDown_thenWholePot() {
        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                100, 0, Map.of(), List.of(), List.of(), true, 0));

        assertThat(breakdown).containsExactly(100);
    }

    @Test
    void givenLiveHandWithoutAllIn_whenBreakingDown_thenWholePot() {
        Player p1 = playerWithBet("p1", 1000, 50);
        Player p2 = playerWithBet("p2", 1000, 50);
        List<Player> active = List.of(p1, p2);

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                100, 0, Map.of("p1", 50, "p2", 50), active, active, false, 50));

        assertThat(breakdown).containsExactly(100);
    }

    @Test
    void givenAllInAndPendingCall_whenBreakingDown_thenProjectsLiveCaps() {
        Player shortStack = allInPlayerWithBet("short", 50);
        Player bettor = playerWithBet("bettor", 800, 250);
        Player owing = playerWithBet("owing", 950, 50);
        List<Player> active = List.of(shortStack, bettor, owing);

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                350, 0, Map.of("short", 50, "bettor", 250, "owing", 50), active, active, false, 250));

        assertThat(breakdown).containsExactly(150, 200);
    }

    @Test
    void givenCallOwedBelowAllInCap_whenBreakingDown_thenWholePot() {
        Player shover = allInPlayerWithBet("a1", 480);
        Player sb = playerWithBet("s1", 990, 10);
        Player bb = playerWithBet("b1", 980, 20);
        List<Player> active = List.of(shover, sb, bb);

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                510, 0, Map.of("a1", 480, "s1", 10, "b1", 20), active, active, false, 480));

        assertThat(breakdown).containsExactly(510);
    }

    @Test
    void givenFoldedBlindAndCarryOver_whenBreakingDown_thenInMainPot() {
        Player shortStack = allInPlayerWithBet("short", 50);
        Player bettor = playerWithBet("bettor", 800, 250);
        Player owing = playerWithBet("owing", 950, 50);
        Player folded = foldedPlayerWithBet("folded", 980, 20);
        List<Player> active = List.of(shortStack, bettor, owing, folded);

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                380, 10, Map.of("short", 50, "bettor", 250, "owing", 50, "folded", 20), active, active, false, 250));

        assertThat(breakdown).containsExactly(180, 200);
    }

    @Test
    void givenPendingCallOnLaterStreet_whenBreakingDown_thenCapUsesWholeHand() {
        Player allIn = allInPlayerWithBet("a", 0);
        Player owing = playerWithBet("b", 900, 0);
        Player bettor = playerWithBet("c", 860, 40);
        List<Player> active = List.of(allIn, owing, bettor);
        PotCalculator.PotInputs inputs = new PotCalculator.PotInputs(
                340, 0, Map.of("a", 100, "b", 100, "c", 140), active, active, false, 40);

        assertThat(PotCalculator.getPotBreakdown(inputs)).containsExactly(300, 40);
        assertThat(PotCalculator.getUncalledAmount(inputs)).isZero();
    }

    @Test
    void givenActionCompleteWithAllIn_whenBreakingDown_thenMainAndSidePots() {
        Player shortStack = allInPlayerWithBet("short", 50);
        Player midStack = playerWithBet("mid", 850, 150);
        Player deepStack = playerWithBet("deep", 850, 150);
        List<Player> active = List.of(shortStack, midStack, deepStack);

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                350, 0, Map.of("short", 50, "mid", 150, "deep", 150), active, active, false, 150));

        assertThat(breakdown).containsExactly(150, 200);
    }

    @Test
    void givenActionCompleteWithUncalledShove_whenBreakingDown_thenUncalledLeftOut() {
        Player shover = allInPlayerWithBet("a1", 480);
        Player sb = allInPlayerWithBet("s1", 10);
        Player bb = allInPlayerWithBet("b1", 20);
        List<Player> active = List.of(shover, sb, bb);

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                510, 0, Map.of("a1", 480, "s1", 10, "b1", 20), active, active, false, 480));

        assertThat(breakdown).containsExactly(30, 20);
    }

    @Test
    void givenOutPlayerMarkedAllIn_whenBreakingDown_thenOnePot() {
        Player outAllIn = new Player("o1", 0, 0, false, true, true, List.of(), List.of(), HandRank.NO_HAND);
        Player p1 = playerWithBet("p1", 900, 100);
        Player p2 = playerWithBet("p2", 900, 100);
        List<Player> active = List.of(outAllIn, p1, p2);
        PotCalculator.PotInputs inputs = new PotCalculator.PotInputs(
                220, 0, Map.of("o1", 20, "p1", 100, "p2", 100), active, active, false, 100);

        assertThat(PotCalculator.getPotBreakdown(inputs)).containsExactly(220);
        assertThat(PotCalculator.getUncalledAmount(inputs)).isZero();
    }

    @Test
    void givenEmptyOrSettledPot_whenGettingUncalled_thenZero() {
        assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                0, 0, Map.of(), List.of(), List.of(), false, 0))).isZero();
        assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                100, 0, Map.of(), List.of(), List.of(), true, 0))).isZero();
    }

    @Test
    void givenLiveHandWithNoAllInOrPendingCall_whenGettingUncalled_thenZero() {
        Player p1 = playerWithBet("p1", 1000, 50);
        Player p2 = playerWithBet("p2", 1000, 50);
        assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                100, 0, Map.of("p1", 50, "p2", 50), List.of(p1, p2), List.of(p1, p2), false, 50))).isZero();

        Player shortStack = allInPlayerWithBet("short", 50);
        Player bettor = playerWithBet("bettor", 800, 250);
        Player owing = playerWithBet("owing", 950, 50);
        List<Player> active = List.of(shortStack, bettor, owing);
        assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                350, 0, Map.of("short", 50, "bettor", 250, "owing", 50), active, active, false, 250))).isZero();
    }

    @Test
    void givenActionCompleteWithUncalledShove_whenGettingUncalled_thenExcess() {
        Player shover = allInPlayerWithBet("a1", 480);
        Player sb = allInPlayerWithBet("s1", 10);
        Player bb = allInPlayerWithBet("b1", 20);
        List<Player> active = List.of(shover, sb, bb);

        assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                510, 0, Map.of("a1", 480, "s1", 10, "b1", 20), active, active, false, 480))).isEqualTo(460);
    }

    @Test
    void givenFoldsAtSeveralLevels_whenAllocating_thenAllRollDown() {
        Player a = allInPlayer("a", 0);
        Player e = allInPlayer("e", 0);
        Player b = foldedPlayer("b", 0);
        Player c = foldedPlayer("c", 0);
        Player d = foldedPlayer("d", 0);
        List<Player> allPlayers = List.of(a, b, c, d, e);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                400, 0, Map.of("a", 25, "e", 25, "b", 50, "c", 100, "d", 200), List.of(a, e), allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(400);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(a, e);
        assertThat(result.uncalledTotal()).isZero();
        assertThat(result.uncalledByPlayer()).isEmpty();
    }

    @Test
    void givenFoldedChipsBetweenAllInTiers_whenAllocating_thenSidePotKept() {
        Player a = allInPlayer("a", 0);
        Player b = player("b", 100);
        Player c = foldedPlayer("c", 0);
        Player d = foldedPlayer("d", 0);
        List<Player> allPlayers = List.of(a, b, c, d);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                550, 0, Map.of("a", 50, "b", 150, "c", 100, "d", 250), List.of(a, b), allPlayers);

        assertThat(result.allocations()).hasSize(2);
        assertThat(result.allocations().get(0).amount()).isEqualTo(200);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(a, b);
        assertThat(result.allocations().get(1).amount()).isEqualTo(350);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(b);
        assertThat(result.uncalledTotal()).isZero();
    }

    @Test
    void givenSoleFoldedTopBet_whenAllocating_thenNotRefunded() {
        Player a = player("a", 900);
        Player b = player("b", 900);
        Player c = foldedPlayer("c", 700);
        List<Player> allPlayers = List.of(a, b, c);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                500, 0, Map.of("a", 100, "b", 100, "c", 300), List.of(a, b), allPlayers);

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(500);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(a, b);
        assertThat(result.uncalledTotal()).isZero();
        assertThat(result.uncalledByPlayer()).isEmpty();
    }

    @Test
    void givenFoldedContributionsInAnySeatOrder_whenAllocating_thenSamePots() {
        Player p1 = player("p1", 1000);
        Player p2 = player("p2", 1000);
        Player p3 = allInPlayer("p3", 0);
        Player f1 = foldedPlayer("f1", 1000);
        Map<String, Integer> contributions = Map.of("p1", 100, "p2", 100, "p3", 50, "f1", 20);
        List<List<Player>> orders = List.of(
                List.of(p1, p2, p3, f1),
                List.of(f1, p3, p2, p1),
                List.of(p3, f1, p1, p2),
                List.of(p2, f1, p3, p1));

        for (List<Player> allPlayers : orders) {
            List<Player> contenders = allPlayers.stream().filter(p -> !p.folded()).toList();
            PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                    270, 0, contributions, contenders, allPlayers);

            assertThat(result.allocations()).hasSize(2);
            assertThat(result.allocations().get(0).amount()).isEqualTo(170);
            assertThat(result.allocations().get(0).eligiblePlayers()).containsExactlyInAnyOrder(p1, p2, p3);
            assertThat(result.allocations().get(1).amount()).isEqualTo(100);
            assertThat(result.allocations().get(1).eligiblePlayers()).containsExactlyInAnyOrder(p1, p2);
        }
    }

    @Test
    void givenSeveralAllInCapsAndOwedCall_whenBreakingDown_thenAllPotsProjected() {
        Player p1 = allInPlayerWithBet("p1", 50);
        Player p2 = allInPlayerWithBet("p2", 100);
        Player owing = playerWithBet("owing", 900, 100);
        Player bettor = playerWithBet("bettor", 700, 300);
        List<Player> active = List.of(p1, p2, owing, bettor);
        Map<String, Integer> contributions = Map.of("p1", 50, "p2", 100, "owing", 100, "bettor", 300);
        int totalPot = 550;

        assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                totalPot, 0, contributions, active, active, false, 300))).isZero();

        List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                totalPot, 0, contributions, active, active, false, 300));
        assertThat(breakdown).containsExactly(200, 150, 200);
        assertThat(breakdown.stream().mapToInt(Integer::intValue).sum()).isEqualTo(totalPot);
    }

    @Test
    void givenDepartedTopContributor_whenAllocating_thenRolledDownWithoutRefund() {
        Player activeA = player("a", 50);
        Player activeB = player("b", 100);
        List<Player> tablePlayers = List.of(activeA, activeB);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                400, 0, Map.of("a", 50, "b", 100, "departed", 250), tablePlayers, tablePlayers);

        assertThat(result.allocations()).hasSize(2);
        assertThat(result.allocations().get(0).amount()).isEqualTo(150);
        assertThat(result.allocations().get(0).eligiblePlayers()).containsExactly(activeA, activeB);
        assertThat(result.allocations().get(1).amount()).isEqualTo(250);
        assertThat(result.allocations().get(1).eligiblePlayers()).containsExactly(activeB);
        assertThat(result.uncalledTotal()).isZero();
        assertThat(result.uncalledByPlayer()).doesNotContainKey("departed");
    }

    @Test
    void givenOutTopContributor_whenAllocating_thenRolledDownWithoutRefund() {
        Player activeA = player("a", 50);
        Player outP = outPlayer("outP", 0);

        PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                400, 0, Map.of("a", 100, "outP", 300), List.of(activeA), List.of(activeA, outP));

        assertThat(result.allocations()).hasSize(1);
        assertThat(result.allocations().getFirst().amount()).isEqualTo(400);
        assertThat(result.allocations().getFirst().eligiblePlayers()).containsExactly(activeA);
        assertThat(result.uncalledTotal()).isZero();
        assertThat(result.uncalledByPlayer()).doesNotContainKey("outP");
    }

    @Nested
    class PotAllocationEdgeCases {

        @Test
        void givenTenAllInsAtDistinctTiers_whenAllocating_thenNinePotsAndOneRefund() {
            List<Player> players = new ArrayList<>();
            Map<String, Integer> contributions = new LinkedHashMap<>();
            int totalPot = 0;

            for (int i = 1; i <= 10; i++) {
                String id = "p" + i;
                int amount = i * 10;
                players.add(allInPlayer(id, 0));
                contributions.put(id, amount);
                totalPot += amount;
            }
            assertThat(totalPot).isEqualTo(550);

            PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                    totalPot, 0, contributions, players, players);

            int allocatedSum = result.allocations().stream().mapToInt(PotCalculator.PotAllocation::amount).sum();
            assertThat(allocatedSum + result.uncalledTotal()).isEqualTo(550);
            assertThat(result.uncalledTotal()).isEqualTo(10);
            assertThat(result.uncalledByPlayer()).containsEntry("p10", 10);
            assertThat(result.allocations()).hasSize(9);

            for (int i = 0; i < 9; i++) {
                PotCalculator.PotAllocation alloc = result.allocations().get(i);
                assertThat(alloc.amount()).isEqualTo((10 - i) * 10);
                assertThat(alloc.eligiblePlayers()).hasSize(10 - i);
                String expectedId = "p" + (i + 1);
                assertThat(alloc.eligiblePlayers()).anyMatch(p -> p.name().equals(expectedId));
            }

            List<Integer> breakdown = PotCalculator.getPotBreakdown(new PotCalculator.PotInputs(
                    totalPot, 0, contributions, players, players, false, 100));
            assertThat(breakdown).containsExactly(100, 90, 80, 70, 60, 50, 40, 30, 20);
            assertThat(PotCalculator.getUncalledAmount(new PotCalculator.PotInputs(
                    totalPot, 0, contributions, players, players, false, 100))).isEqualTo(10);
        }

        @Test
        void givenTenAlternatingFolds_whenAllocating_thenTopRefundedAndDeadChipsRouted() {
            List<Player> allPlayers = new ArrayList<>();
            List<Player> contenders = new ArrayList<>();
            Map<String, Integer> contributions = new LinkedHashMap<>();
            int totalPot = 0;

            for (int i = 1; i <= 10; i++) {
                String id = "p" + i;
                int amount = i * 10;
                boolean fold = (i % 2 == 0 && i != 10);
                Player p = fold ? foldedPlayer(id, 0) : allInPlayer(id, 0);
                allPlayers.add(p);
                if (!fold) {
                    contenders.add(p);
                }
                contributions.put(id, amount);
                totalPot += amount;
            }
            assertThat(totalPot).isEqualTo(550);

            PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                    totalPot, 0, contributions, contenders, allPlayers);

            assertThat(result.uncalledTotal()).isEqualTo(10);
            assertThat(result.uncalledByPlayer()).isEqualTo(Map.of("p10", 10));
            assertThat(result.allocations()).extracting(PotCalculator.PotAllocation::amount)
                    .containsExactly(100, 170, 130, 90, 50);
            assertThat(result.allocations().get(0).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p1", "p3", "p5", "p7", "p9", "p10");
            assertThat(result.allocations().get(1).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p3", "p5", "p7", "p9", "p10");
            assertThat(result.allocations().get(2).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p5", "p7", "p9", "p10");
            assertThat(result.allocations().get(3).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p7", "p9", "p10");
            assertThat(result.allocations().get(4).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p9", "p10");
        }

        @Test
        void givenTenPlayersTopFolded_whenAllocating_thenNoRefund() {
            List<Player> allPlayers = new ArrayList<>();
            List<Player> contenders = new ArrayList<>();
            Map<String, Integer> contributions = new LinkedHashMap<>();
            int totalPot = 0;

            for (int i = 1; i <= 10; i++) {
                String id = "p" + i;
                int amount = i * 10;
                boolean fold = (i % 2 == 0);
                Player p = fold ? foldedPlayer(id, 0) : allInPlayer(id, 0);
                allPlayers.add(p);
                if (!fold) {
                    contenders.add(p);
                }
                contributions.put(id, amount);
                totalPot += amount;
            }
            assertThat(totalPot).isEqualTo(550);

            PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                    totalPot, 0, contributions, contenders, allPlayers);

            assertThat(result.uncalledTotal()).isZero();
            assertThat(result.uncalledByPlayer()).isEmpty();
            assertThat(result.allocations()).extracting(PotCalculator.PotAllocation::amount)
                    .containsExactly(100, 170, 130, 90, 60);
            assertThat(result.allocations().get(0).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p1", "p3", "p5", "p7", "p9");
            assertThat(result.allocations().get(1).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p3", "p5", "p7", "p9");
            assertThat(result.allocations().get(2).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p5", "p7", "p9");
            assertThat(result.allocations().get(3).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p7", "p9");
            assertThat(result.allocations().get(4).eligiblePlayers())
                    .extracting(Player::name).containsExactly("p9");
        }

        @Test
        void givenHugeCarryOver_whenAllocating_thenNoOverflow() {
            int carryOver = 10_000_000;
            Player p1 = allInPlayer("p1", 0);
            Player p2 = player("p2", 500);
            Player p3 = player("p3", 500);
            List<Player> allPlayers = List.of(p1, p2, p3);

            PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                    carryOver + 700, carryOver, Map.of("p1", 100, "p2", 300, "p3", 300), allPlayers, allPlayers);

            assertThat(result.allocations()).extracting(PotCalculator.PotAllocation::amount)
                    .containsExactly(10_000_300, 400);
        }

        @Test
        void givenLargeContributionsNearIntMax_whenAllocating_thenNoOverflow() {
            Player p1 = allInPlayer("p1", 0);
            Player p2 = player("p2", 500);
            List<Player> hugePlayers = List.of(p1, p2);

            PotCalculator.PotAllocations hugeResult = PotCalculator.allocatePots(
                    1_500_000_000, 0, Map.of("p1", 500_000_000, "p2", 1_000_000_000), hugePlayers, hugePlayers);

            assertThat(hugeResult.allocations()).hasSize(1);
            assertThat(hugeResult.allocations().getFirst().amount()).isEqualTo(1_000_000_000);
            assertThat(hugeResult.uncalledTotal()).isEqualTo(500_000_000);
            assertThat(hugeResult.uncalledByPlayer()).containsEntry("p2", 500_000_000);
        }

        @Test
        void givenOneChipAllIn_whenAllocating_thenExcessRefunded() {
            Player micro = allInPlayer("m1", 0);
            Player deep = player("d1", 999);
            List<Player> pair = List.of(micro, deep);

            PotCalculator.PotAllocations oneChip = PotCalculator.allocatePots(
                    501, 0, Map.of("m1", 1, "d1", 500), pair, pair);

            assertThat(oneChip.allocations()).extracting(PotCalculator.PotAllocation::amount).containsExactly(2);
            assertThat(oneChip.uncalledTotal()).isEqualTo(499);
        }

        @Test
        void givenTiedAllInTiers_whenAllocating_thenEachTierMergedCleanly() {
            List<Player> players = new ArrayList<>();
            Map<String, Integer> contributions = new LinkedHashMap<>();
            int pot = 0;
            for (int i = 1; i <= 3; i++) {
                players.add(allInPlayer("p" + i, 0));
                contributions.put("p" + i, 50);
                pot += 50;
            }
            for (int i = 4; i <= 6; i++) {
                players.add(allInPlayer("p" + i, 0));
                contributions.put("p" + i, 150);
                pot += 150;
            }
            for (int i = 7; i <= 8; i++) {
                players.add(allInPlayer("p" + i, 0));
                contributions.put("p" + i, 300);
                pot += 300;
            }

            PotCalculator.PotAllocations tiers = PotCalculator.allocatePots(
                    pot, 0, contributions, players, players);

            assertThat(tiers.uncalledTotal()).isZero();
            assertThat(tiers.allocations()).extracting(PotCalculator.PotAllocation::amount)
                    .containsExactly(400, 500, 300);
        }

        @Test
        void givenRandomHands_whenAllocatingAndBreakingDown_thenChipsConservedAndPotsNested() {
            Random rng = new Random(42_1337);

            for (int iteration = 0; iteration < 300; iteration++) {
                int playerCount = 2 + rng.nextInt(9);
                List<Player> allPlayers = new ArrayList<>();
                List<Player> activePlayers = new ArrayList<>();
                Map<String, Integer> contributions = new LinkedHashMap<>();
                int totalPot = 0;
                int carryOver = rng.nextDouble() < 0.2 ? rng.nextInt(100) : 0;
                totalPot += carryOver;
                int highestBet = 0;

                for (int p = 0; p < playerCount; p++) {
                    String id = "fuzz_p" + p;
                    int contribution = 1 + rng.nextInt(500);
                    boolean folded = p > 0 && rng.nextDouble() < 0.3;
                    boolean allIn = !folded && rng.nextDouble() < 0.4;
                    boolean out = p > 0 && rng.nextDouble() < 0.1;
                    boolean departed = p > 0 && rng.nextDouble() < 0.1;
                    int currentBet = rng.nextBoolean() ? contribution : 0;

                    contributions.put(id, contribution);
                    totalPot += contribution;

                    if (!departed) {
                        if (!folded && !out) {
                            highestBet = Math.max(highestBet, currentBet);
                        }
                        Player pl = new Player(id, allIn ? 0 : 500, currentBet, folded, allIn, out,
                                List.of(), List.of(), HandRank.NO_HAND);
                        allPlayers.add(pl);
                        if (!folded && !out) {
                            activePlayers.add(pl);
                        }
                    }
                }

                PotCalculator.PotAllocations result = PotCalculator.allocatePots(
                        totalPot, carryOver, contributions, activePlayers, allPlayers);

                int allocatedSum = result.allocations().stream().mapToInt(PotCalculator.PotAllocation::amount).sum();
                assertThat(allocatedSum + result.uncalledTotal())
                        .as("Iteration %d pot conservation", iteration).isEqualTo(totalPot);

                int uncalledMapSum = result.uncalledByPlayer().values().stream().mapToInt(Integer::intValue).sum();
                assertThat(uncalledMapSum).isEqualTo(result.uncalledTotal());

                for (String refundedId : result.uncalledByPlayer().keySet()) {
                    assertThat(allPlayers).anyMatch(pl -> pl.name().equals(refundedId) && !pl.folded() && !pl.out());
                }

                Set<String> previousTierIds = null;
                for (PotCalculator.PotAllocation alloc : result.allocations()) {
                    assertThat(alloc.amount()).isPositive();
                    assertThat(alloc.eligiblePlayers()).allMatch(eligible -> !eligible.folded() && !eligible.out());
                    Set<String> currentTierIds = alloc.eligiblePlayers().stream()
                            .map(Player::name)
                            .collect(Collectors.toSet());
                    if (previousTierIds != null) {
                        assertThat(previousTierIds).containsAll(currentTierIds);
                    }
                    previousTierIds = currentTierIds;
                }

                PotCalculator.PotInputs inputs = new PotCalculator.PotInputs(
                        totalPot, carryOver, contributions, activePlayers, allPlayers, false, highestBet);
                List<Integer> breakdown = PotCalculator.getPotBreakdown(inputs);
                int uncalledQuery = PotCalculator.getUncalledAmount(inputs);
                int breakdownSum = breakdown.stream().mapToInt(Integer::intValue).sum();
                assertThat(breakdownSum + uncalledQuery).isEqualTo(totalPot);
            }
        }
    }

    private static Player outPlayer(String id, int chips) {
        return new Player(id, chips, 0, false, false, true, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Player player(String id, int chips) {
        return new Player(id, chips, 0, false, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Player playerWithBet(String id, int chips, int bet) {
        return new Player(id, chips, bet, false, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Player allInPlayer(String id, int chips) {
        return new Player(id, chips, 0, false, true, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Player allInPlayerWithBet(String id, int bet) {
        return new Player(id, 0, bet, false, true, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Player foldedPlayer(String id, int chips) {
        return new Player(id, chips, 0, true, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Player foldedPlayerWithBet(String id, int chips, int bet) {
        return new Player(id, chips, bet, true, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }
}
