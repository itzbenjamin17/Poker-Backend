package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The poker match inside a room, sharing the room's id.
 *
 * @param stateRevision 1 when a hand starts, plus 1 for every change to this record
 * @param gameEnd present once the game is over
 */
public record Game(
        long handNumber,
        long stateRevision,
        GamePhase phase,
        List<Player> players,
        Seating seating,
        Deck deck,
        List<Card> communityCards,
        int pot,
        int carryOverPot,
        Map<String, Integer> handContributions,
        BettingRound betting,
        ReadyGateState readyGate,
        Optional<HandPayout> lastHandPayout,
        boolean finalPotSettled,
        Optional<DisconnectedPause> disconnectedPause,
        Optional<GameEnd> gameEnd) {

    /**
     * Copies the collections and checks that player names are unique ignoring case.
     *
     * @throws IllegalArgumentException if a number is out of range or two players share a name
     */
    public Game {
        if (handNumber < 1) {
            throw new IllegalArgumentException("handNumber must be at least 1.");
        }
        if (stateRevision < 1) {
            throw new IllegalArgumentException("stateRevision must be at least 1.");
        }
        requireNonNull(phase, "phase must not be null");
        requireNonNull(seating, "seating must not be null");
        requireNonNull(deck, "deck must not be null");
        requireNonNull(betting, "betting must not be null");
        requireNonNull(readyGate, "readyGate must not be null");
        requireNonNull(lastHandPayout, "lastHandPayout must not be null");
        requireNonNull(disconnectedPause, "disconnectedPause must not be null");
        requireNonNull(gameEnd, "gameEnd must not be null");
        if (pot < 0 || carryOverPot < 0) {
            throw new IllegalArgumentException("Pot amounts cannot be negative.");
        }
        players = List.copyOf(players);
        communityCards = List.copyOf(communityCards);
        handContributions = Map.copyOf(handContributions);
        Set<String> names = new HashSet<>();
        for (Player player : players) {
            if (!names.add(player.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate player in game: " + player.name());
            }
        }
    }

    /** Tells whether the game has ended. */
    public boolean gameOver() {
        return gameEnd.isPresent();
    }

    /** Returns the player with this exact name. */
    public Optional<Player> player(String name) {
        return players.stream().filter(player -> player.name().equals(name)).findFirst();
    }

    /** Returns the players still in the game (not out), in seat order. */
    public List<Player> activePlayers() {
        return players.stream().filter(player -> !player.out()).toList();
    }

    /** Returns the player whose turn it is. */
    public Optional<Player> currentPlayer() {
        return seating.currentPlayer().flatMap(this::player);
    }

    /** Tells whether the current hand has been paid out. */
    public boolean handSettled() {
        return lastHandPayout.isPresent();
    }

    /** Tells whether the settled hand was decided by comparing two or more hands. */
    public boolean wentToShowdown() {
        return lastHandPayout.map(HandPayout::wentToShowdown).orElse(false);
    }

    /** Returns the pot as players see it, main pot first; chips that will go back to a bettor are left out. */
    public List<Integer> potBreakdown() {
        return PotCalculator.getPotBreakdown(potInputs());
    }

    /** Returns the chips that will go back to a bettor because nobody can call them. */
    public int uncalledAmount() {
        return PotCalculator.getUncalledAmount(potInputs());
    }


    /** Tells whether a hand is being played: not yet at the showdown, or not yet paid out. */
    boolean handInProgress() {
        return phase != GamePhase.SHOWDOWN || !handSettled();
    }

    /** Tells whether at most one player still has chips. */
    boolean gameDecided() {
        return players.stream().filter(player -> !player.out() && player.chips() > 0).count() <= 1;
    }

    /** Tells whether the player can still win the game: not out, and in a live hand or holding chips. */
    boolean isContender(Player player) {
        return !player.out() && (handInProgress() || player.chips() > 0);
    }

    /** Counts the players who can still win the game. */
    int countContenders() {
        return contenders().size();
    }

    /** Returns the names of the players who can still win the game, in seat order. */
    List<String> contenders() {
        return players.stream().filter(this::isContender).map(Player::name).toList();
    }

    /** Tells whether the game waits for its one disconnected contender. */
    boolean paused() {
        return disconnectedPause.isPresent();
    }

    /** Tells whether nothing is left to play: the game is over, or a paid-out hand left one player with chips. */
    boolean matchConcluded() {
        return !paused() && (gameOver() || (handSettled() && gameDecided()));
    }


    /** Returns a copy with other players. */
    Game withPlayers(List<Player> newPlayers) {
        return new Game(handNumber, stateRevision, phase, newPlayers, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with {@code change} applied to every player. */
    Game withEachPlayer(UnaryOperator<Player> change) {
        return withPlayers(players.stream().map(change).toList());
    }

    /** Returns a copy with {@code change} applied to the named player. */
    Game withPlayer(String name, UnaryOperator<Player> change) {
        return withEachPlayer(player -> player.name().equals(name) ? change.apply(player) : player);
    }

    /** Returns a copy without the named player. */
    Game withoutPlayer(String name) {
        return withPlayers(players.stream().filter(player -> !player.name().equals(name)).toList());
    }

    /**
     * Returns a copy in which the player has put {@code amount} more chips into the pot.
     *
     * @throws IllegalArgumentException if the amount is negative or more than the player's stack
     */
    Game withChipsCommitted(String name, int amount) {
        Game paid = withPlayer(name, player -> player.pay(amount));
        return new Game(handNumber, stateRevision, phase, paid.players, seating, deck, communityCards,
                pot + amount, carryOverPot, PotCalculator.trackContribution(handContributions, name, amount),
                betting, readyGate, lastHandPayout, finalPotSettled, disconnectedPause, gameEnd);
    }

    /** Returns a copy for hand {@code newHandNumber}, whose {@code stateRevision} starts at 1. */
    Game withHandNumber(long newHandNumber) {
        return new Game(newHandNumber, 1, phase, players, seating, deck, communityCards, pot, carryOverPot,
                handContributions, betting, readyGate, lastHandPayout, finalPotSettled, disconnectedPause,
                gameEnd);
    }

    /** Returns a copy with another state revision. */
    Game withStateRevision(long newStateRevision) {
        return new Game(handNumber, newStateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy in another phase. */
    Game withPhase(GamePhase newPhase) {
        return new Game(handNumber, stateRevision, newPhase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with other seating. */
    Game withSeating(Seating newSeating) {
        return new Game(handNumber, stateRevision, phase, players, newSeating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy in which nobody has the turn: the hand is over, or the cards are being dealt out. */
    Game withoutTurn() {
        return withSeating(seating.withCurrentPlayer(Optional.empty()));
    }

    /** Returns a copy with another deck. */
    Game withDeck(Deck newDeck) {
        return new Game(handNumber, stateRevision, phase, players, seating, newDeck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with other community cards. */
    Game withCommunityCards(List<Card> newCommunityCards) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, newCommunityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with other pot amounts and hand contributions. */
    Game withPot(int newPot, int newCarryOverPot, Map<String, Integer> newHandContributions) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, newPot,
                newCarryOverPot, newHandContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with another betting round. */
    Game withBetting(BettingRound newBetting) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, newBetting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with another ready gate state. */
    Game withReadyGate(ReadyGateState newReadyGate) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, newReadyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy with another payout for the last hand, empty while a hand is played. */
    Game withLastHandPayout(Optional<HandPayout> newLastHandPayout) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, newLastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    /** Returns a copy that waits for its disconnected contender, or no longer does. */
    Game withDisconnectedPause(Optional<DisconnectedPause> newDisconnectedPause) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                newDisconnectedPause, gameEnd);
    }

    /** Returns a copy that is over, ended as {@code newGameEnd} says. */
    Game withGameEnd(GameEnd newGameEnd) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, Optional.of(newGameEnd));
    }

    /** Returns a copy whose pot went to the winner: nothing is left in it. */
    Game withFinalPotSettled() {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, 0, 0,
                handContributions, betting, readyGate, lastHandPayout, true, disconnectedPause, gameEnd);
    }

    private PotCalculator.PotInputs potInputs() {
        return new PotCalculator.PotInputs(pot, carryOverPot, handContributions, activePlayers(), players,
                handSettled(), betting.currentHighestBet());
    }
}
