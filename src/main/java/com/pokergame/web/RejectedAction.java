package com.pokergame.web;

import com.pokergame.room.PlayerAction;

/** The action named in refused-action feedback: a poker action, or ready and unready. */
public enum RejectedAction {
    FOLD, CHECK, CALL, BET, RAISE, ALL_IN, READY, UNREADY;

    /** Returns the feedback name of a poker action, or null for null. */
    public static RejectedAction from(PlayerAction action) {
        return action == null ? null : valueOf(action.name());
    }
}
