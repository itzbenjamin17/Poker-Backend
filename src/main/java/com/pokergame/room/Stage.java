package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.Optional;
import java.util.Set;

/** Where a running game is up to. */
public sealed interface Stage {

    /** A street is being bet; {@code street} is never {@link GamePhase#SHOWDOWN}. */
    record TurnToAct(GamePhase street, String currentPlayer) implements Stage {

        /**
         * Checks that the street is not {@link GamePhase#SHOWDOWN} and the current player is named.
         *
         * @throws IllegalArgumentException if {@code street} is {@link GamePhase#SHOWDOWN} or
         *                                  {@code currentPlayer} is blank
         */
        public TurnToAct {
            requireNonNull(street, "street must not be null");
            if (street == GamePhase.SHOWDOWN) {
                throw new IllegalArgumentException("TurnToAct street cannot be SHOWDOWN.");
            }
            if (currentPlayer == null || currentPlayer.isBlank()) {
                throw new IllegalArgumentException("TurnToAct currentPlayer cannot be blank.");
            }
        }
    }

    /** Nobody can bet; the board is dealt out on the {@code AUTO_ADVANCE} timer. */
    record RunningOut(GamePhase street) implements Stage {

        /**
         * Checks that the street is present and not {@link GamePhase#SHOWDOWN}.
         *
         * @throws IllegalArgumentException if {@code street} is {@link GamePhase#SHOWDOWN}
         */
        public RunningOut {
            requireNonNull(street, "street must not be null");
            if (street == GamePhase.SHOWDOWN) {
                throw new IllegalArgumentException("RunningOut street cannot be SHOWDOWN.");
            }
        }
    }

    /** The hand is paid out; the ready gate decides when the next one is dealt. */
    record BetweenHands(HandPayout payout, ReadyGateState gate, Set<String> readyPlayers) implements Stage {

        /** Copies the ready player names and checks that every part is present. */
        public BetweenHands {
            requireNonNull(payout, "payout must not be null");
            requireNonNull(gate, "gate must not be null");
            readyPlayers = Set.copyOf(readyPlayers);
        }
    }

    /** The game is over and kept for review. */
    record InReview(GameEnd end, GamePhase phase, Optional<HandPayout> lastHandPayout) implements Stage {

        /** Checks that all parts are present. */
        public InReview {
            requireNonNull(end, "end must not be null");
            requireNonNull(phase, "phase must not be null");
            requireNonNull(lastHandPayout, "lastHandPayout must not be null");
        }
    }
}
