package com.pokergame.room;

import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.PotCalculator.PotAllocations;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.TimerFired;
import com.pokergame.room.ShowdownResolver.Distribution;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Betting: player actions, whose turn it is, dealing the next street and paying out the showdown. */
final class BettingRules {

    private static final int FLOP_CARDS = 3;
    private static final String CALL_CONVERTED_TO_ALL_IN = "Not enough chips to call. You're all in.";

    private BettingRules() {
    }

    /** Plays the current player's action, or refuses it. */
    static Outcome apply(Room room, PlayerActed command, Instant now, RoomTimings timings) {
        Optional<Rejected> refused = validateTurn(room, command.playerName());
        if (refused.isPresent()) {
            return refused.get();
        }
        Game game = room.game().orElseThrow();
        int bigBlind = room.config().settings().bigBlind();
        Player player = game.currentPlayer().orElseThrow();
        return switch (validateAction(game, bigBlind, player, command.action(), command.amount())) {
            case Refused(Rejected rejected) -> rejected;
            case Accepted accepted -> applyCommand(room, game, bigBlind, player, accepted, now, timings);
        };
    }

    /** Deals the next street of an all-in runout, or pays out the showdown after the river. */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, RoomTimings timings) {
        if (!room.isCurrent(fired)) {
            return new Applied(room, List.of());
        }
        if (fired.type() == ScheduledEventType.TURN_TIMEOUT) {
            throw new UnsupportedOperationException("TURN_TIMEOUT");
        }
        Game dealt = dealNextStreet(room.game().orElseThrow());
        Room withCards = room.withoutEvent(ScheduledEventType.AUTO_ADVANCE).withGame(dealt);
        Room next = dealt.phase() == GamePhase.SHOWDOWN
                ? ReadyRules.afterShowdown(withCards, now, timings)
                : withCards.withEventScheduled(ScheduledEventType.AUTO_ADVANCE,
                        now.plus(timings.autoAdvanceStepDelay()));
        return new Applied(next, List.of());
    }

    /** Sets the timers for what comes next: the next player's turn, dealing the next cards, or the end of the hand. */
    static Room applyProgression(Room room, Progression progression, Instant now, RoomTimings timings) {
        return switch (progression) {
            case NEXT_PLAYER, PHASE_ADVANCED ->
                    room.withEventScheduled(ScheduledEventType.TURN_TIMEOUT, now.plus(timings.turnAllowance()));
            case AUTO_ADVANCING -> {
                Room stopped = room.withoutEvent(ScheduledEventType.TURN_TIMEOUT);
                yield stopped.autoAdvancing()
                        ? stopped
                        : stopped.withEventScheduled(ScheduledEventType.AUTO_ADVANCE,
                                now.plus(timings.autoAdvanceStepDelay()));
            }
            case SHOWDOWN -> ReadyRules.afterShowdown(room.withoutEvent(ScheduledEventType.AUTO_ADVANCE)
                    .withoutEvent(ScheduledEventType.TURN_TIMEOUT), now, timings);
        };
    }

    /** Returns the actions the player may take now; none unless it is their turn. */
    static List<PlayerAction> legalActions(Game game, int bigBlind, String playerName) {
        Optional<Player> found = game.player(playerName);
        if (found.isEmpty() || !found.get().canAct() || game.phase() == GamePhase.SHOWDOWN
                || !isTurnOf(game, playerName)) {
            return List.of();
        }
        Player player = found.get();
        List<PlayerAction> actions = new ArrayList<>(List.of(PlayerAction.FOLD));
        int owed = amountOwed(game, player);
        if (owed == 0) {
            actions.add(PlayerAction.CHECK);
        } else if (player.chips() > owed) {
            actions.add(PlayerAction.CALL);
        }
        if (hasOpponentWhoCanAct(game, player) && canRaise(game, bigBlind, player) && player.chips() > owed) {
            actions.add(game.betting().currentHighestBet() == 0 ? PlayerAction.BET : PlayerAction.RAISE);
            actions.add(PlayerAction.ALL_IN);
        } else if (player.chips() > 0 && player.chips() <= owed) {
            actions.add(PlayerAction.ALL_IN);
        }
        return List.copyOf(actions);
    }

    /** Returns the chips the player must put in for the smallest full raise. */
    static int minRaise(Game game, int bigBlind, String playerName) {
        return game.player(playerName)
                .map(player -> amountOwed(game, player) + fullRaiseSize(game, bigBlind))
                .orElse(0);
    }

    /** Takes a departed player out of the hand, passing the turn on if it was theirs. */
    static Game withoutPlayer(Game game, String name) {
        Game left = game.withoutPlayer(name);
        if (!game.seating().currentPlayer().orElseThrow().equals(name)) {
            return left;
        }
        List<Player> clockwise = left.seating().clockwiseAfter(left.activePlayers(), Optional.of(name));
        Player next = clockwise.stream().filter(Player::canAct).findFirst().orElse(clockwise.getFirst());
        return left.withSeating(left.seating().withCurrentPlayer(Optional.of(next.name())));
    }

    /** Moves the hand on after a departure; if at most one player can still bet, nobody owes more than that. */
    static Moved afterRemoval(Game game) {
        List<Player> active = game.activePlayers();
        long actionable = active.stream().filter(p -> p.canAct() && p.chips() > 0).count();
        Game capped = game;
        if (actionable <= 1) {
            int highest = active.stream().filter(Player::inHand).mapToInt(Player::currentBet).max().orElse(0);
            capped = game.withBetting(game.betting().withHighestBet(highest));
        }
        return moveOn(capped);
    }

    /** Deals the next street, or settles the showdown after the river. */
    static Moved moveOn(Game game) {
        List<Player> active = game.activePlayers();
        Game marked = game;
        if (!isRoundComplete(game, active) && allPlayersWhoCanActHaveActed(game, active)) {
            marked = game.withBetting(game.betting().withInitialTurnsDone());
        }
        Progression progression = nextProgression(marked, active);
        Game next = switch (progression) {
            case SHOWDOWN -> conductShowdown(marked);
            case PHASE_ADVANCED -> dealNextStreet(marked);
            case NEXT_PLAYER, AUTO_ADVANCING -> marked;
        };
        return new Moved(next, progression);
    }

    private static Outcome applyCommand(Room room, Game game, int bigBlind, Player player, Accepted accepted,
            Instant now, RoomTimings timings) {
        Moved moved = afterAction(applyDecision(game, bigBlind, player.name(), accepted.action(), accepted.amount()));
        Room next = applyProgression(room.withGame(moved.game()), moved.progression(), now, timings);
        List<DomainEvent> events = accepted.notice()
                .<List<DomainEvent>>map(notice -> List.of(new PlayerNotice(player.name(), notice)))
                .orElse(List.of());
        return new Applied(next, events);
    }

    private static Game applyDecision(Game game, int bigBlind, String name, PlayerAction action, int amount) {
        Player before = game.player(name).orElseThrow();
        int highestBetBeforeDecision = game.betting().currentHighestBet();
        Game acted = switch (action) {
            case FOLD -> game.withPlayer(name, Player::fold);
            case CHECK -> game;
            case CALL, BET, RAISE -> game.withChipsCommitted(name, amount);
            case ALL_IN -> game.withChipsCommitted(name, before.chips());
        };
        int betAfter = acted.player(name).orElseThrow().currentBet();
        BettingRound betting = acted.betting().withHighestBet(Math.max(highestBetBeforeDecision, betAfter));
        int increase = betAfter - highestBetBeforeDecision;
        if (increase > 0 && increase >= fullRaiseSize(game, bigBlind)) {
            betting = betting.withLastFullRaise(increase);
        }
        return acted.withBetting(betting.withTurnTaken(name, betAfter));
    }

    private static Moved afterAction(Game game) {
        Moved moved = moveOn(game);
        if (moved.progression() == Progression.NEXT_PLAYER) {
            return new Moved(nextPlayer(moved.game()), Progression.NEXT_PLAYER);
        }
        return moved;
    }

    private static Progression nextProgression(Game game, List<Player> active) {
        boolean roundComplete = isRoundComplete(game, active);
        boolean handOver = active.stream().filter(Player::inHand).count() <= 1;
        if (handOver || (roundComplete && game.phase() == GamePhase.RIVER)) {
            return Progression.SHOWDOWN;
        }
        long canActCount = active.stream().filter(Player::canAct).count();
        if (canActCount <= 1 && !PotCalculator.anyPlayerNeedsToCall(active, game.betting().currentHighestBet())) {
            return Progression.AUTO_ADVANCING;
        }
        return roundComplete ? Progression.PHASE_ADVANCED : Progression.NEXT_PLAYER;
    }

    private static boolean isRoundComplete(Game game, List<Player> active) {
        boolean owed = PotCalculator.anyPlayerNeedsToCall(active, game.betting().currentHighestBet());
        long canActCount = active.stream().filter(Player::canAct).count();
        return (canActCount <= 1 || game.betting().allPlayersHadInitialTurn()) && !owed;
    }

    private static boolean allPlayersWhoCanActHaveActed(Game game, List<Player> active) {
        List<Player> canAct = active.stream().filter(Player::canAct).toList();
        Set<String> acted = game.betting().actedPlayers();
        return !canAct.isEmpty() && canAct.stream().allMatch(p -> acted.contains(p.name()));
    }

    private static Game dealNextStreet(Game game) {
        return switch (game.phase()) {
            case PRE_FLOP -> startBettingRound(dealToBoard(game, FLOP_CARDS), GamePhase.FLOP);
            case FLOP -> startBettingRound(dealToBoard(game, 1), GamePhase.TURN);
            case TURN -> startBettingRound(dealToBoard(game, 1), GamePhase.RIVER);
            case RIVER -> conductShowdown(game);
            case SHOWDOWN -> throw new IllegalStateException("No street follows the showdown.");
        };
    }

    private static Game dealToBoard(Game game, int count) {
        Deck.DealtCards dealt = game.deck().deal(count);
        List<Card> board = new ArrayList<>(game.communityCards());
        board.addAll(dealt.cards());
        return game.withDeck(dealt.rest()).withCommunityCards(board);
    }

    // The first turn of a street goes to the first player after the button who can still bet.
    private static Game startBettingRound(Game game, GamePhase street) {
        Game reset = game.withPhase(street)
                .withEachPlayer(player -> player.out() ? player : player.withoutCurrentBet())
                .withBetting(BettingRound.start());
        List<Player> active = reset.activePlayers();
        Player first = reset.seating().clockwiseAfter(active, reset.seating().dealer()).stream()
                .filter(Player::canAct)
                .findFirst()
                .orElse(active.getFirst());
        return reset.withSeating(reset.seating().withCurrentPlayer(Optional.of(first.name())));
    }

    private static Game conductShowdown(Game game) {
        Game settling = game.withPhase(GamePhase.SHOWDOWN).withBetting(game.betting().withLastFullRaise(0));
        List<Player> showdownPlayers = inHand(settling);
        if (showdownPlayers.isEmpty()) {
            // Everyone still in the hand left, so the pot waits for the next hand.
            settling = settling.withLastHandPayout(
                    Optional.of(new HandPayout(Map.of(), Map.of(), Set.of(), settling.pot(), false)));
        } else {
            boolean wentToShowdown = showdownPlayers.size() > 1;
            if (wentToShowdown) {
                for (Player evaluated : ShowdownResolver.evaluateHands(settling.communityCards(), showdownPlayers)) {
                    settling = settling.withPlayer(evaluated.name(), _ -> evaluated);
                }
                showdownPlayers = inHand(settling);
            }
            PotAllocations allocations = PotCalculator.allocatePots(settling.pot(), settling.carryOverPot(),
                    settling.handContributions(), settling.activePlayers(), settling.players());
            Distribution distribution = ShowdownResolver.distribute(
                    allocations, settling.players(), settling.seating(), wentToShowdown);
            settling = settling.withPlayers(distribution.players())
                    .withPot(distribution.payout().remainder(), settling.carryOverPot(), settling.handContributions())
                    .withLastHandPayout(Optional.of(distribution.payout()));
        }
        return settling.withPot(settling.pot(), settling.carryOverPot(), Map.of())
                .withBetting(settling.betting().withoutTurns());
    }

    private static List<Player> inHand(Game game) {
        return game.activePlayers().stream().filter(Player::inHand).toList();
    }

    private static Game nextPlayer(Game game) {
        List<Player> active = game.activePlayers();
        String current = game.seating().currentPlayer().orElseThrow();
        int currentIndex = active.stream().map(Player::name).toList().indexOf(current);
        int index = currentIndex;
        do {
            index = (index + 1) % active.size();
        } while (!active.get(index).canAct() && index != currentIndex);
        return game.withSeating(game.seating().withCurrentPlayer(Optional.of(active.get(index).name())));
    }

    private static int amountOwed(Game game, Player player) {
        return Math.max(0, game.betting().currentHighestBet() - player.currentBet());
    }

    // The smallest full raise: the last full raise in this round, or the big blind if there was none.
    private static int fullRaiseSize(Game game, int bigBlind) {
        int lastFullRaise = game.betting().lastFullRaise();
        return lastFullRaise > 0 ? lastFullRaise : bigBlind;
    }

    // A player who already acted may raise again only if the bet has risen by a full raise since their turn.
    private static boolean canRaise(Game game, int bigBlind, Player player) {
        Integer betAtLastTurn = game.betting().previousBets().get(player.name());
        if (betAtLastTurn == null) {
            return true;
        }
        return game.betting().currentHighestBet() - betAtLastTurn >= fullRaiseSize(game, bigBlind);
    }

    private static boolean hasOpponentWhoCanAct(Game game, Player player) {
        return game.activePlayers().stream()
                .anyMatch(other -> !other.name().equals(player.name()) && other.canAct() && other.chips() > 0);
    }

    private static boolean isTurnOf(Game game, String playerName) {
        return game.currentPlayer().filter(player -> player.name().equals(playerName)).isPresent();
    }

    private static Optional<Rejected> validateTurn(Room room, String playerName) {
        if (room.game().isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.GAME_NOT_FOUND, "This game is no longer available."));
        }
        Game game = room.game().get();
        if (game.phase() == GamePhase.SHOWDOWN) {
            return Optional.of(new Rejected(RejectionCode.HAND_COMPLETE, "This hand is over. Wait for the next one."));
        }
        if (room.autoAdvancing()) {
            return Optional.of(new Rejected(RejectionCode.HAND_ADVANCING,
                    "The next cards are being dealt. Wait for your turn."));
        }
        if (!isTurnOf(game, playerName)) {
            return Optional.of(new Rejected(RejectionCode.NOT_YOUR_TURN, "It's not your turn yet."));
        }
        if (room.member(playerName).filter(Member::connected).isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.PLAYER_DISCONNECTED,
                    "You're disconnected. Reconnect to take your turn."));
        }
        return Optional.empty();
    }

    private static Decision validateAction(Game game, int bigBlind, Player player, PlayerAction action, int amount) {
        if (amount < 0) {
            return refused(RejectionCode.ILLEGAL_ACTION, "Amount must be positive.");
        }
        return switch (action) {
            case FOLD -> new Accepted(PlayerAction.FOLD, 0, Optional.empty());
            case CHECK -> validateCheck(game, player);
            case CALL -> validateCall(game, player);
            case BET -> validateBet(game, bigBlind, player, amount);
            case RAISE -> validateRaise(game, bigBlind, player, amount);
            case ALL_IN -> validateAllIn(game, bigBlind, player);
        };
    }

    private static Decision validateCheck(Game game, Player player) {
        int owed = amountOwed(game, player);
        if (owed > 0) {
            return refused(RejectionCode.CHECK_NOT_AVAILABLE,
                    "You can't check: there's " + owed + " to call. Call, raise or fold.");
        }
        return new Accepted(PlayerAction.CHECK, 0, Optional.empty());
    }

    private static Decision validateCall(Game game, Player player) {
        int owed = amountOwed(game, player);
        if (owed == 0) {
            return refused(RejectionCode.CALL_NOT_AVAILABLE, "There's nothing to call. Check instead.");
        }
        if (owed > player.chips()) {
            return new Accepted(PlayerAction.ALL_IN, 0, Optional.of(CALL_CONVERTED_TO_ALL_IN));
        }
        return new Accepted(PlayerAction.CALL, owed, Optional.empty());
    }

    private static Decision validateBet(Game game, int bigBlind, Player player, int amount) {
        if (!hasOpponentWhoCanAct(game, player)) {
            return everyoneElseAllIn(game, player, RejectionCode.BET_NOT_AVAILABLE);
        }
        int highestBet = game.betting().currentHighestBet();
        if (highestBet > 0) {
            return refused(RejectionCode.BET_NOT_AVAILABLE,
                    "There's already a bet of " + highestBet + ". Call or raise instead.");
        }
        if (amount == 0) {
            return refused(RejectionCode.ILLEGAL_ACTION, "Enter a bet greater than 0.");
        }
        if (amount > player.chips()) {
            return insufficientChips(player, amount);
        }
        if (amount < bigBlind && amount < player.chips()) {
            return refused(RejectionCode.MIN_BET,
                    "The minimum bet is " + bigBlind + " chips (you entered " + amount + ").");
        }
        return new Accepted(PlayerAction.BET, amount, Optional.empty());
    }

    private static Decision validateRaise(Game game, int bigBlind, Player player, int amount) {
        int highestBet = game.betting().currentHighestBet();
        if (highestBet == 0) {
            return refused(RejectionCode.RAISE_NOT_AVAILABLE, "There's no bet to raise. Bet instead.");
        }
        if (!hasOpponentWhoCanAct(game, player)) {
            return everyoneElseAllIn(game, player, RejectionCode.RAISE_NOT_AVAILABLE);
        }
        if (!canRaise(game, bigBlind, player)) {
            return raiseNotReopened();
        }
        if (amount == 0) {
            return refused(RejectionCode.ILLEGAL_ACTION, "Enter a raise greater than 0.");
        }
        if (amount > player.chips()) {
            return insufficientChips(player, amount);
        }
        int fullRaise = fullRaiseSize(game, bigBlind);
        int totalBetAfterRaise = player.currentBet() + amount;
        boolean belowHighestBet = totalBetAfterRaise <= highestBet;
        boolean belowFullRaise = totalBetAfterRaise - highestBet < fullRaise && amount < player.chips();
        if (belowHighestBet || belowFullRaise) {
            int minimumRaise = amountOwed(game, player) + fullRaise;
            return refused(RejectionCode.MIN_RAISE,
                    "The minimum raise is " + minimumRaise + " chips (you entered " + amount + ").");
        }
        return new Accepted(PlayerAction.RAISE, amount, Optional.empty());
    }

    private static Decision validateAllIn(Game game, int bigBlind, Player player) {
        int totalBetAfterAllIn = player.currentBet() + player.chips();
        if (totalBetAfterAllIn > game.betting().currentHighestBet()) {
            if (!hasOpponentWhoCanAct(game, player)) {
                return everyoneElseAllIn(game, player, RejectionCode.RAISE_NOT_AVAILABLE);
            }
            if (!canRaise(game, bigBlind, player)) {
                return raiseNotReopened();
            }
        }
        return new Accepted(PlayerAction.ALL_IN, 0, Optional.empty());
    }

    private static Decision everyoneElseAllIn(Game game, Player player, RejectionCode code) {
        String hint = amountOwed(game, player) > 0
                ? "Everyone else is all in. Call or fold."
                : "Everyone else is all in. Check or fold.";
        return refused(code, hint);
    }

    private static Decision raiseNotReopened() {
        return refused(RejectionCode.RAISE_NOT_REOPENED, "Betting hasn't reopened for you. Call or fold.");
    }

    private static Decision insufficientChips(Player player, int amount) {
        return refused(RejectionCode.INSUFFICIENT_CHIPS,
                "You only have " + player.chips() + " chips (you entered " + amount + ").");
    }

    private static Decision refused(RejectionCode code, String reason) {
        return new Refused(new Rejected(code, reason));
    }

    /** What a change to the hand leads to next. */
    enum Progression {
        NEXT_PLAYER,
        PHASE_ADVANCED,
        AUTO_ADVANCING,
        SHOWDOWN
    }

    /** A game after the hand moved on, and how it moved. */
    record Moved(Game game, Progression progression) {
    }

    private sealed interface Decision {
    }

    private record Refused(Rejected rejected) implements Decision {
    }

    private record Accepted(PlayerAction action, int amount, Optional<String> notice) implements Decision {
    }
}
