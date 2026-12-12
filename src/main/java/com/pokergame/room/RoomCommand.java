package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.Optional;

/** What happened, told to {@link Room#handle}. */
public sealed interface RoomCommand {

    /**
     * A player joins.
     *
     * @param passwordMatched true when the room has no password
     */
    record JoinRoom(String playerName, String membershipId, boolean passwordMatched) implements RoomCommand {

        /** Checks that the names are present. */
        public JoinRoom {
            requireNonNull(playerName, "playerName must not be null");
            requireNonNull(membershipId, "membershipId must not be null");
        }

        /** Hides the membership id. */
        @Override
        public String toString() {
            return "JoinRoom[playerName=" + playerName + ", membershipId=<hidden>, passwordMatched="
                    + passwordMatched + "]";
        }
    }

    /** A command a player sends for themselves, as opposed to one the server sends. */
    sealed interface PlayerCommand extends RoomCommand {

        /** Returns the player the command is for. */
        String playerName();
    }

    /** A player leaves. */
    record LeaveRoom(String playerName) implements PlayerCommand {

        /** Checks that the name is present. */
        public LeaveRoom {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /** The host asks to start the game. */
    record StartGame(String playerName) implements PlayerCommand {

        /** Checks that the name is present. */
        public StartGame {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /**
     * A player acts on their turn.
     *
     * @param amount for a bet or raise, otherwise 0
     */
    record PlayerActed(String playerName, PlayerAction action, int amount) implements PlayerCommand {

        /** Checks that the name and action are present. */
        public PlayerActed {
            requireNonNull(playerName, "playerName must not be null");
            requireNonNull(action, "action must not be null");
        }
    }

    /** A player marks ready for the next hand. */
    record PlayerReady(String playerName) implements PlayerCommand {

        /** Checks that the name is present. */
        public PlayerReady {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /** A player takes back their ready mark. */
    record PlayerUnready(String playerName) implements PlayerCommand {

        /** Checks that the name is present. */
        public PlayerUnready {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /** A player claims the win because everyone else has gone. */
    record ClaimWin(String playerName) implements PlayerCommand {

        /** Checks that the name is present. */
        public ClaimWin {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /** A player's last WebSocket closed. */
    record PlayerDisconnected(String playerName) implements RoomCommand {

        /** Checks that the name is present. */
        public PlayerDisconnected {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /** A player opened a WebSocket after having none. */
    record PlayerReconnected(String playerName) implements RoomCommand {

        /** Checks that the name is present. */
        public PlayerReconnected {
            requireNonNull(playerName, "playerName must not be null");
        }
    }

    /**
     * A timer went off. The room ignores it unless a scheduled event with the same
     * type, player and version still exists.
     */
    record TimerFired(ScheduledEventType type, Optional<String> playerName, long timerVersion)
            implements RoomCommand {

        /**
         * Checks the same key rule as a scheduled event.
         *
         * @throws IllegalArgumentException if the player name does not match the type
         */
        public TimerFired {
            ScheduledEventKey.requireValid(type, playerName);
        }
    }

    /** The server started again with this room loaded. */
    record ServerRestarted() implements RoomCommand {
    }
}
