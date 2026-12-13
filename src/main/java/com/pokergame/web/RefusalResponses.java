package com.pokergame.web;

import com.pokergame.room.PlayerAction;
import com.pokergame.room.RejectionCode;
import com.pokergame.runtime.Result;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Turns a refusal from the runtime into today's answer, as the refusal mapping table in {@code docs/behaviours.md}
 * lists it: an HTTP status and {@link ProblemDetail} for REST, or the feedback {@code code} and message sent to the
 * player for a STOMP action, ready or unready. One {@code switch} decides every code.
 */
public final class RefusalResponses {
    /** The feedback code of every refused ready or unready, and of an action refused for a non-gameplay reason. */
    public static final String ACTION_REJECTED = "ACTION_REJECTED";
    /** The action feedback for a refusal that is not about the move itself. */
    public static final String MOVE_NOT_AVAILABLE = "That move isn't available right now.";
    private static final String ROOM_NOT_FOUND = "Room not found";
    private static final String GAME_NOT_FOUND = "Game not found";
    private static final String GAME_NOT_AVAILABLE = "This game is no longer available.";
    private static final String MEMBERSHIP_ENDED = "Token membership is stale or invalid.";
    private static final String CANNOT_ACT = "You can't act in this hand.";
    /** The readiness feedback when an update fails for a reason the player cannot fix. */
    public static final String READINESS_FAILED = "Could not update readiness. Please try again.";

    private RefusalResponses() {
        // utility class
    }

    /** Returns the REST answer on every route except join. */
    public static ProblemDetail toProblemDetail(RejectionCode code, String reason) {
        Answer answer = answer(code, reason);
        return ProblemDetail.forStatusAndDetail(answer.status(), answer.detail());
    }

    /** Returns the REST answer on {@code POST /api/room/join}: an expired lobby is a 400 there, not a 404. */
    public static ProblemDetail toJoinProblemDetail(RejectionCode code, String reason) {
        if (code == RejectionCode.ROOM_EXPIRED) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, reason);
        }
        return toProblemDetail(code, reason);
    }

    /** Returns the exception a controller throws for a refusal on every route except join. */
    public static ErrorResponseException toException(Result.Refused<?> refused) {
        return wrapProblem(toProblemDetail(refused.code(), refused.reason()));
    }

    /** Returns the exception {@code POST /api/room/join} throws for a refusal. */
    public static ErrorResponseException toJoinException(Result.Refused<?> refused) {
        return wrapProblem(toJoinProblemDetail(refused.code(), refused.reason()));
    }

    /** Returns the feedback for a refused {@code /app/{gameId}/action}. */
    public static PlayerFeedbackResponse toActionFeedback(RejectionCode code, String reason, PlayerAction action) {
        // An amount of 0 reaches the room only for a bet or raise, and is named after it.
        if (code == RejectionCode.ILLEGAL_ACTION && action == PlayerAction.BET) {
            return PlayerFeedbackResponse.actionError("BET_AMOUNT_REQUIRED", RejectedAction.BET, reason);
        }
        if (code == RejectionCode.ILLEGAL_ACTION && action == PlayerAction.RAISE) {
            return PlayerFeedbackResponse.actionError("RAISE_AMOUNT_REQUIRED", RejectedAction.RAISE, reason);
        }
        Answer answer = answer(code, reason);
        return PlayerFeedbackResponse.actionError(answer.actionCode(), RejectedAction.from(action),
                answer.actionMessage());
    }

    /**
     * Returns the feedback for a refused {@code /app/{gameId}/ready} or {@code /unready}.
     *
     * @param action {@code READY} or {@code UNREADY}
     */
    public static PlayerFeedbackResponse toReadinessFeedback(RejectionCode code, String reason,
            RejectedAction action) {
        return PlayerFeedbackResponse.actionError(ACTION_REJECTED, action, answer(code, reason).readinessMessage());
    }

    private static Answer answer(RejectionCode code, String reason) {
        return switch (code) {
            // Room creation, joining, the ready gate and an abandoned game: 400 with the room's reason.
            case INVALID_ROOM_SETTINGS, ROOM_NAME_TAKEN, WRONG_PASSWORD, NAME_TAKEN, ROOM_FULL, GAME_ALREADY_STARTED,
                    READY_GATE_CLOSED, PLAYER_OUT, NO_CHIPS, GAME_ABANDONED ->
                    outsidePlay(HttpStatus.BAD_REQUEST, reason);
            // Something the caller may not do: 403 with the room's reason.
            case NOT_HOST, NOT_ENOUGH_PLAYERS, NOT_IN_GAME, CLAIM_WIN_NOT_AVAILABLE ->
                    outsidePlay(HttpStatus.FORBIDDEN, reason);
            // A review while the game still runs: 409 with the room's reason.
            case GAME_STILL_RUNNING -> outsidePlay(HttpStatus.CONFLICT, reason);
            // A membership that ended: 401, and a generic message on STOMP.
            case MEMBERSHIP_ENDED -> new Answer(HttpStatus.UNAUTHORIZED, MEMBERSHIP_ENDED, ACTION_REJECTED,
                    MOVE_NOT_AVAILABLE, READINESS_FAILED);
            // A room that is gone or expired: 404 "Room not found".
            case ROOM_NOT_FOUND, ROOM_EXPIRED -> new Answer(HttpStatus.NOT_FOUND, ROOM_NOT_FOUND, "GAME_NOT_FOUND",
                    GAME_NOT_AVAILABLE, ROOM_NOT_FOUND);
            // No live game: 404 "Game not found".
            case GAME_NOT_FOUND -> new Answer(HttpStatus.NOT_FOUND, GAME_NOT_FOUND, "GAME_NOT_FOUND",
                    GAME_NOT_AVAILABLE, GAME_NOT_FOUND);
            // A move the room refuses: the action feedback names the code and gives the room's reason.
            case GAME_FINISHED, HAND_COMPLETE, HAND_ADVANCING, TURN_EXPIRED, GAME_EXPIRED, NOT_YOUR_TURN,
                    INSUFFICIENT_CHIPS, CHECK_NOT_AVAILABLE, CALL_NOT_AVAILABLE, BET_NOT_AVAILABLE,
                    RAISE_NOT_AVAILABLE, RAISE_NOT_REOPENED, MIN_BET, MIN_RAISE -> inPlay(code.name(), reason);
            // A disconnected player's move: as above, under the code DISCONNECTED.
            case PLAYER_DISCONNECTED -> inPlay("DISCONNECTED", reason);
            // A player who cannot act in this hand.
            case ILLEGAL_ACTION -> new Answer(HttpStatus.BAD_REQUEST, reason, "ACTION_NOT_AVAILABLE", CANNOT_ACT,
                    reason);
        };
    }

    private static ErrorResponseException wrapProblem(ProblemDetail problem) {
        return new ErrorResponseException(HttpStatus.valueOf(problem.getStatus()), problem, null);
    }

    // A refusal about the move itself: the action feedback names the code and gives the room's reason.
    private static Answer inPlay(String actionCode, String reason) {
        return new Answer(HttpStatus.BAD_REQUEST, reason, actionCode, reason, reason);
    }

    // A refusal an action cannot meet in play: the action feedback says only that the move is not available.
    private static Answer outsidePlay(HttpStatus status, String reason) {
        return new Answer(status, reason, ACTION_REJECTED, MOVE_NOT_AVAILABLE, reason);
    }

    /**
     * How one refusal is answered on each channel.
     *
     * @param detail           the REST {@code ProblemDetail} detail
     * @param actionCode       the feedback code for a refused action
     * @param actionMessage    the feedback message for a refused action
     * @param readinessMessage the feedback message for a refused ready or unready
     */
    private record Answer(HttpStatus status, String detail, String actionCode, String actionMessage,
            String readinessMessage) {
    }
}
