package com.pokergame.room;

public enum RejectionCode {
    // room creation and joining
    INVALID_ROOM_SETTINGS,
    ROOM_NAME_TAKEN,
    WRONG_PASSWORD,
    NAME_TAKEN,
    ROOM_FULL,
    ROOM_EXPIRED,
    GAME_ALREADY_STARTED,
    // starting and lobby
    NOT_HOST,
    NOT_ENOUGH_PLAYERS,
    // membership and lookup
    MEMBERSHIP_ENDED,
    ROOM_NOT_FOUND,
    GAME_NOT_FOUND,
    NOT_IN_GAME,
    // gameplay actions
    GAME_FINISHED,
    HAND_COMPLETE,
    HAND_ADVANCING,
    TURN_EXPIRED,
    GAME_EXPIRED,
    NOT_YOUR_TURN,
    PLAYER_DISCONNECTED,
    INSUFFICIENT_CHIPS,
    CHECK_NOT_AVAILABLE,
    CALL_NOT_AVAILABLE,
    BET_NOT_AVAILABLE,
    RAISE_NOT_AVAILABLE,
    RAISE_NOT_REOPENED,
    MIN_BET,
    MIN_RAISE,
    ILLEGAL_ACTION,
    // ready gate
    READY_GATE_CLOSED,
    PLAYER_OUT,
    NO_CHIPS,
    // claim-win and review
    GAME_ABANDONED,
    CLAIM_WIN_NOT_AVAILABLE,
    GAME_STILL_RUNNING
}
