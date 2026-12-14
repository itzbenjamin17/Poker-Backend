package com.pokergame.room;

import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.PlayerActed;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Betting: checks a player's action against the rules and plays it. */
final class BettingRules {

    private static final String CALL_CONVERTED_TO_ALL_IN = "Not enough chips to call. You're all in.";

    private BettingRules() {
    }

    /** Plays the current player's action, or refuses it. */
    static Outcome apply(Room room, PlayerActed command, Instant now, RoomTimings timings) {
        Optional<Rejected> refused = validateTurn(room, command.playerName(), now);
        if (refused.isPresent()) {
            return refused.get();
        }
        Game game = room.game().orElseThrow();
        int bigBlind = room.config().settings().bigBlind();
        Player player = game.currentPlayer().orElseThrow();
        refused = validateAction(room, game, player, command.action(), command.amount());
        if (refused.isPresent()) {
            return refused.get();
        }
        Game played = performAction(game, bigBlind, player.name(), command.action(), command.amount());
        Room next = GameFlow.moveHandOn(room.restartGameInactivity(now, timings), played, now, timings);
        if (command.action() == PlayerAction.CALL && game.getAmountOwed(player) > player.chips()) {
            String membershipId = room.findMember(player.name()).orElseThrow().membershipId();
            return new Applied(next, List.of(new PlayerNotice(player.name(), membershipId, CALL_CONVERTED_TO_ALL_IN)));
        }
        return new Applied(next, List.of());
    }

    private static Game performAction(Game game, int bigBlind, String playerName, PlayerAction action, int amount) {
        return switch (action) {
            case FOLD -> game.fold(playerName);
            case CHECK -> game.check(playerName);
            case CALL -> game.call(playerName, bigBlind);
            case BET, RAISE -> game.bet(playerName, amount, bigBlind);
            case ALL_IN -> game.goAllIn(playerName, bigBlind);
        };
    }

    private static Optional<Rejected> validateTurn(Room room, String playerName, Instant now) {
        if (room.game().isEmpty()) {
            return Optional.of(new Rejected(RejectionCode.GAME_NOT_FOUND, "This game is no longer available."));
        }
        if (room.hasGameExpired(now)) {
            return Optional.of(new Rejected(RejectionCode.GAME_EXPIRED, Room.GAME_EXPIRED_ACTION_REASON));
        }
        Game game = room.game().get();
        switch (game.stage()) {
            case Stage.InReview _ -> {
                return Optional.of(new Rejected(RejectionCode.GAME_FINISHED, "This game has already ended."));
            }
            case Stage.BetweenHands _ -> {
                return Optional.of(new Rejected(RejectionCode.HAND_COMPLETE,
                        "This hand is over. Wait for the next one."));
            }
            case Stage.RunningOut _ -> {
                return Optional.of(new Rejected(RejectionCode.HAND_ADVANCING,
                        "The next cards are being dealt. Wait for your turn."));
            }
            case Stage.TurnToAct _ -> {
            }
        }
        if (room.isDue(ScheduledEventType.TURN_TIMEOUT, now)) {
            return Optional.of(new Rejected(RejectionCode.TURN_EXPIRED, "Your time ran out for this turn."));
        }
        if (!game.isTurnOf(playerName)) {
            return Optional.of(new Rejected(RejectionCode.NOT_YOUR_TURN, "It's not your turn yet."));
        }
        if (!room.isConnected(playerName)) {
            return Optional.of(new Rejected(RejectionCode.PLAYER_DISCONNECTED,
                    "You're disconnected. Reconnect to take your turn."));
        }
        return Optional.empty();
    }

    private static Optional<Rejected> validateAction(Room room, Game game, Player player, PlayerAction action,
            int amount) {
        if (amount < 0) {
            return refuse(RejectionCode.ILLEGAL_ACTION, "Amount must be positive.");
        }
        int bigBlind = room.config().settings().bigBlind();
        return switch (action) {
            case FOLD -> Optional.empty();
            case CHECK -> validateCheck(game, player);
            case CALL -> validateCall(game, player);
            case BET -> validateBet(game, room.getMinBet(), player, amount);
            case RAISE -> validateRaise(game, bigBlind, player, amount);
            case ALL_IN -> validateAllIn(game, bigBlind, player);
        };
    }

    private static Optional<Rejected> validateCheck(Game game, Player player) {
        int owed = game.getAmountOwed(player);
        if (owed > 0) {
            return refuse(RejectionCode.CHECK_NOT_AVAILABLE,
                    "You can't check: there's " + owed + " to call. Call, raise or fold.");
        }
        return Optional.empty();
    }

    private static Optional<Rejected> validateCall(Game game, Player player) {
        int owed = game.getAmountOwed(player);
        if (owed == 0) {
            return refuse(RejectionCode.CALL_NOT_AVAILABLE, "There's nothing to call. Check instead.");
        }
        return Optional.empty();
    }

    private static Optional<Rejected> validateBet(Game game, int minBet, Player player, int amount) {
        if (!game.hasOpponentWhoCanAct(player)) {
            return refuseForEveryoneElseAllIn(game, player, RejectionCode.BET_NOT_AVAILABLE);
        }
        int highestBet = game.betting().currentHighestBet();
        if (highestBet > 0) {
            return refuse(RejectionCode.BET_NOT_AVAILABLE,
                    "There's already a bet of " + highestBet + ". Call or raise instead.");
        }
        if (amount == 0) {
            return refuse(RejectionCode.ILLEGAL_ACTION, "Enter a bet greater than 0.");
        }
        if (amount > player.chips()) {
            return refuseForInsufficientChips(player, amount);
        }
        if (amount < minBet && amount < player.chips()) {
            return refuse(RejectionCode.MIN_BET,
                    "The minimum bet is " + minBet + " chips (you entered " + amount + ").");
        }
        return Optional.empty();
    }

    private static Optional<Rejected> validateRaise(Game game, int bigBlind, Player player, int amount) {
        int highestBet = game.betting().currentHighestBet();
        if (highestBet == 0) {
            return refuse(RejectionCode.RAISE_NOT_AVAILABLE, "There's no bet to raise. Bet instead.");
        }
        if (!game.hasOpponentWhoCanAct(player)) {
            return refuseForEveryoneElseAllIn(game, player, RejectionCode.RAISE_NOT_AVAILABLE);
        }
        if (!game.canRaise(bigBlind, player)) {
            return refuseForRaiseNotReopened();
        }
        if (amount == 0) {
            return refuse(RejectionCode.ILLEGAL_ACTION, "Enter a raise greater than 0.");
        }
        if (amount > player.chips()) {
            return refuseForInsufficientChips(player, amount);
        }
        int fullRaise = game.getFullRaiseSize(bigBlind);
        int totalBetAfterRaise = player.currentBet() + amount;
        boolean belowHighestBet = totalBetAfterRaise <= highestBet;
        boolean belowFullRaise = totalBetAfterRaise - highestBet < fullRaise && amount < player.chips();
        if (belowHighestBet || belowFullRaise) {
            int minimumRaise = game.getAmountOwed(player) + fullRaise;
            return refuse(RejectionCode.MIN_RAISE,
                    "The minimum raise is " + minimumRaise + " chips (you entered " + amount + ").");
        }
        return Optional.empty();
    }

    private static Optional<Rejected> validateAllIn(Game game, int bigBlind, Player player) {
        int totalBetAfterAllIn = player.currentBet() + player.chips();
        if (totalBetAfterAllIn > game.betting().currentHighestBet()) {
            if (!game.hasOpponentWhoCanAct(player)) {
                return refuseForEveryoneElseAllIn(game, player, RejectionCode.RAISE_NOT_AVAILABLE);
            }
            if (!game.canRaise(bigBlind, player)) {
                return refuseForRaiseNotReopened();
            }
        }
        return Optional.empty();
    }

    private static Optional<Rejected> refuseForEveryoneElseAllIn(Game game, Player player, RejectionCode code) {
        String hint = game.getAmountOwed(player) > 0
                ? "Everyone else is all in. Call or fold."
                : "Everyone else is all in. Check or fold.";
        return refuse(code, hint);
    }

    private static Optional<Rejected> refuseForRaiseNotReopened() {
        return refuse(RejectionCode.RAISE_NOT_REOPENED, "Betting hasn't reopened for you. Call or fold.");
    }

    private static Optional<Rejected> refuseForInsufficientChips(Player player, int amount) {
        return refuse(RejectionCode.INSUFFICIENT_CHIPS,
                "You only have " + player.chips() + " chips (you entered " + amount + ").");
    }

    private static Optional<Rejected> refuse(RejectionCode code, String reason) {
        return Optional.of(new Rejected(code, reason));
    }
}
