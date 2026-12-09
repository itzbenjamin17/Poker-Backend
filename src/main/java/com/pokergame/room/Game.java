package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
}
