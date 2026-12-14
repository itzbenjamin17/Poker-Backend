package com.pokergame.web;

import static com.pokergame.room.PlayerAction.ALL_IN;
import static com.pokergame.room.PlayerAction.BET;
import static com.pokergame.room.PlayerAction.CALL;
import static com.pokergame.room.PlayerAction.CHECK;
import static com.pokergame.room.PlayerAction.FOLD;
import static com.pokergame.room.PlayerAction.RAISE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

import com.pokergame.room.PlayerAction;
import com.pokergame.room.RejectionCode;
import com.pokergame.runtime.Result;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * One case per line of the refusal mapping table in {@code docs/behaviours.md} that a {@code RejectionCode} answers:
 * section 2 (REST), 4a ({@code /action}) and 4b ({@code /ready} and {@code /unready}). Each case gives the refusal the
 * runtime returns, with its reason, and the answer the table lists. A line that covers several refusals checks each.
 */
@Tag("unit")
class RefusalResponsesTest {

    private static final String ROOM_NOT_FOUND = "Room not found";
    private static final String ROOM_EXPIRED = "Room has expired due to inactivity.";
    private static final String MEMBERSHIP_ENDED = "Token membership is stale or invalid.";
    private static final String GAME_NOT_FOUND = "Game not found";

    @ParameterizedTest
    @MethodSource("restLines")
    void givenRefusalOnARestRoute_whenAnswering_thenStatusAndDetailMatchTheTable(Route route,
            List<Result.Refused<?>> refusals, HttpStatus status, String detail) {
        for (Result.Refused<?> refusal : refusals) {
            ProblemDetail problem = route == Route.JOIN
                    ? RefusalResponses.toJoinProblemDetail(refusal.code(), refusal.reason())
                    : RefusalResponses.toProblemDetail(refusal.code(), refusal.reason());

            assertThat(problem.getStatus()).as(refusal.code().name()).isEqualTo(status.value());
            assertThat(problem.getTitle()).as(refusal.code().name()).isEqualTo(status.getReasonPhrase());
            assertThat(problem.getDetail()).as(refusal.code().name()).isEqualTo(detail);
        }
    }

    @ParameterizedTest
    @MethodSource("actionLines")
    void givenRefusedAction_whenAnswering_thenFeedbackMatchesTheTable(List<ActionCase> cases) {
        for (ActionCase actionCase : cases) {
            PlayerFeedbackResponse feedback = RefusalResponses.toActionFeedback(actionCase.code(),
                    actionCase.reason(), actionCase.action());

            assertThat(feedback).as(actionCase.code() + " on " + actionCase.action()).isEqualTo(
                    PlayerFeedbackResponse.actionError(actionCase.feedbackCode(),
                            RejectedAction.from(actionCase.action()), actionCase.message()));
        }
    }

    @ParameterizedTest
    @MethodSource("readinessLines")
    void givenRefusedReadyOrUnready_whenAnswering_thenFeedbackMatchesTheTable(List<Result.Refused<?>> refusals,
            List<RejectedAction> actions, String message) {
        for (Result.Refused<?> refusal : refusals) {
            for (RejectedAction action : actions) {
                PlayerFeedbackResponse feedback = RefusalResponses.toReadinessFeedback(refusal.code(),
                        refusal.reason(), action);

                assertThat(feedback).as(refusal.code() + " on " + action).isEqualTo(
                        PlayerFeedbackResponse.actionError("ACTION_REJECTED", action, message));
            }
        }
    }

    static Stream<Arguments> restLines() {
        List<Result.Refused<?>> roomGoneOrExpired = List.of(
                new Result.Refused<>(RejectionCode.ROOM_NOT_FOUND, ROOM_NOT_FOUND),
                new Result.Refused<>(RejectionCode.ROOM_EXPIRED, ROOM_EXPIRED));
        List<Result.Refused<?>> roomGone = List.of(new Result.Refused<>(RejectionCode.ROOM_NOT_FOUND, ROOM_NOT_FOUND));
        List<Result.Refused<?>> staleMembership =
                List.of(new Result.Refused<>(RejectionCode.MEMBERSHIP_ENDED, MEMBERSHIP_ENDED));
        List<Result.Refused<?>> noGame = List.of(new Result.Refused<>(RejectionCode.GAME_NOT_FOUND, GAME_NOT_FOUND));
        String blindsTooLow = "Big blind must be at least twice the small blind.";
        String buyInTooLow = "Buy-in must be at least the big blind amount.";
        String nameTaken = "Room name 'Friday' is already taken. Please choose a different name.";
        String joinStarted = "Cannot join room. The game has already started.";
        String notHost = "Only the room host can start the game. Please ask the host to start.";
        String startStarted = "Game has already started for this room.";
        String tooFewPlayers = "Need at least 2 players to start game. Please wait for more players to join.";
        String notInGame = "You are no longer part of this game.";
        String notInResult = "You are not part of this game's game result.";
        String gameExpired = "Game has expired due to inactivity.";
        String gameAbandoned = "Game was abandoned due to inactivity.";
        String cannotClaim = "Cannot claim win right now.";
        return Stream.of(
                rest("create: big blind below twice the small blind", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.INVALID_ROOM_SETTINGS, blindsTooLow)),
                        HttpStatus.BAD_REQUEST, blindsTooLow),
                rest("create: buy-in below the big blind", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.INVALID_ROOM_SETTINGS, buyInTooLow)),
                        HttpStatus.BAD_REQUEST, buyInTooLow),
                rest("create: room name taken", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.ROOM_NAME_TAKEN, nameTaken)),
                        HttpStatus.BAD_REQUEST, nameTaken),
                rest("join: no open room has the name", Route.JOIN, roomGone, HttpStatus.NOT_FOUND, ROOM_NOT_FOUND),
                rest("join: lobby inactivity deadline passed", Route.JOIN,
                        List.of(new Result.Refused<>(RejectionCode.ROOM_EXPIRED, ROOM_EXPIRED)),
                        HttpStatus.BAD_REQUEST, ROOM_EXPIRED),
                rest("join: game already started", Route.JOIN,
                        List.of(new Result.Refused<>(RejectionCode.GAME_ALREADY_STARTED, joinStarted)),
                        HttpStatus.BAD_REQUEST, joinStarted),
                rest("join: wrong password", Route.JOIN,
                        List.of(new Result.Refused<>(RejectionCode.WRONG_PASSWORD, "Invalid password")),
                        HttpStatus.BAD_REQUEST, "Invalid password"),
                rest("join: room full", Route.JOIN,
                        List.of(new Result.Refused<>(RejectionCode.ROOM_FULL, "Room is full")),
                        HttpStatus.BAD_REQUEST, "Room is full"),
                rest("join: player name taken", Route.JOIN,
                        List.of(new Result.Refused<>(RejectionCode.NAME_TAKEN, "Player name already taken")),
                        HttpStatus.BAD_REQUEST, "Player name already taken"),
                rest("GET room: room missing or lobby expired", Route.OTHER, roomGoneOrExpired, HttpStatus.NOT_FOUND,
                        ROOM_NOT_FOUND),
                rest("GET room: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("leave: room missing or lobby expired", Route.OTHER, roomGoneOrExpired, HttpStatus.NOT_FOUND,
                        ROOM_NOT_FOUND),
                rest("leave: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("start: room missing or lobby expired", Route.OTHER, roomGoneOrExpired, HttpStatus.NOT_FOUND,
                        ROOM_NOT_FOUND),
                rest("start: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("start: caller is not the host", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.NOT_HOST, notHost)), HttpStatus.FORBIDDEN, notHost),
                rest("start: game already started", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.GAME_ALREADY_STARTED, startStarted)),
                        HttpStatus.BAD_REQUEST, startStarted),
                rest("start: fewer than 2 players", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.NOT_ENOUGH_PLAYERS, tooFewPlayers)),
                        HttpStatus.FORBIDDEN, tooFewPlayers),
                rest("state: room missing", Route.OTHER, roomGone, HttpStatus.NOT_FOUND, ROOM_NOT_FOUND),
                rest("state: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("state: no live game", Route.OTHER, noGame, HttpStatus.NOT_FOUND, GAME_NOT_FOUND),
                rest("state: caller not in the game", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.NOT_IN_GAME, notInGame)), HttpStatus.FORBIDDEN,
                        notInGame),
                rest("private-state: room missing", Route.OTHER, roomGone, HttpStatus.NOT_FOUND, ROOM_NOT_FOUND),
                rest("private-state: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("private-state: no live game", Route.OTHER, noGame, HttpStatus.NOT_FOUND, GAME_NOT_FOUND),
                rest("private-state: caller not in the game", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.NOT_IN_GAME, notInGame)), HttpStatus.FORBIDDEN,
                        notInGame),
                rest("review: room missing", Route.OTHER, roomGone, HttpStatus.NOT_FOUND, ROOM_NOT_FOUND),
                rest("review: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("review: no game or cleanup deadline passed", Route.OTHER, noGame, HttpStatus.NOT_FOUND,
                        GAME_NOT_FOUND),
                rest("review: game not finished", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.GAME_STILL_RUNNING, "Game has not finished")),
                        HttpStatus.CONFLICT, "Game has not finished"),
                rest("review: caller not in the finished game", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.NOT_IN_GAME, notInResult)), HttpStatus.FORBIDDEN,
                        notInResult),
                rest("claim-win: room missing", Route.OTHER, roomGone, HttpStatus.NOT_FOUND, ROOM_NOT_FOUND),
                rest("claim-win: stale membership", Route.OTHER, staleMembership, HttpStatus.UNAUTHORIZED,
                        MEMBERSHIP_ENDED),
                rest("claim-win: no game or cleanup deadline passed", Route.OTHER, noGame, HttpStatus.NOT_FOUND,
                        GAME_NOT_FOUND),
                rest("claim-win: game inactivity deadline passed", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.GAME_EXPIRED, gameExpired)), HttpStatus.BAD_REQUEST,
                        gameExpired),
                rest("claim-win: game already abandoned", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.GAME_ABANDONED, gameAbandoned)),
                        HttpStatus.BAD_REQUEST, gameAbandoned),
                rest("claim-win: cannot claim now", Route.OTHER,
                        List.of(new Result.Refused<>(RejectionCode.CLAIM_WIN_NOT_AVAILABLE, cannotClaim)),
                        HttpStatus.FORBIDDEN, cannotClaim));
    }

    static Stream<Arguments> actionLines() {
        String gameGone = "This game is no longer available.";
        String everyoneAllIn = "Everyone else is all in. Call or fold.";
        String notReopened = "Betting hasn't reopened for you. Call or fold.";
        String tooFewChips = "You only have 100 chips (you entered 150).";
        return Stream.of(
                action("room gone or game not started",
                        new ActionCase(RejectionCode.ROOM_NOT_FOUND, ROOM_NOT_FOUND, CALL, "GAME_NOT_FOUND", gameGone),
                        new ActionCase(RejectionCode.GAME_NOT_FOUND, gameGone, CALL, "GAME_NOT_FOUND", gameGone)),
                action("game inactivity deadline passed", sameText(RejectionCode.GAME_EXPIRED,
                        "Game has expired due to inactivity", CHECK)),
                action("game already finished", sameText(RejectionCode.GAME_FINISHED,
                        "This game has already ended.", FOLD)),
                action("hand in showdown", sameText(RejectionCode.HAND_COMPLETE,
                        "This hand is over. Wait for the next one.", CALL)),
                action("hand running out", sameText(RejectionCode.HAND_ADVANCING,
                        "The next cards are being dealt. Wait for your turn.", CHECK)),
                action("turn deadline passed", sameText(RejectionCode.TURN_EXPIRED,
                        "Your time ran out for this turn.", FOLD)),
                action("not the caller's turn", sameText(RejectionCode.NOT_YOUR_TURN, "It's not your turn yet.",
                        CALL)),
                action("current player disconnected", new ActionCase(RejectionCode.PLAYER_DISCONNECTED,
                        "You're disconnected. Reconnect to take your turn.", CHECK, "DISCONNECTED",
                        "You're disconnected. Reconnect to take your turn.")),
                action("player cannot act in this hand", new ActionCase(RejectionCode.ILLEGAL_ACTION,
                        "Amount must be positive.", FOLD, "ACTION_NOT_AVAILABLE", "You can't act in this hand.")),
                action("check while facing a bet", sameText(RejectionCode.CHECK_NOT_AVAILABLE,
                        "You can't check: there's 20 to call. Call, raise or fold.", CHECK)),
                action("call with nothing owed", sameText(RejectionCode.CALL_NOT_AVAILABLE,
                        "There's nothing to call. Check instead.", CALL)),
                action("bet with a bet already made", sameText(RejectionCode.BET_NOT_AVAILABLE,
                        "There's already a bet of 20. Call or raise instead.", BET)),
                action("aggressive action with everyone else all in",
                        sameText(RejectionCode.BET_NOT_AVAILABLE, everyoneAllIn, BET),
                        sameText(RejectionCode.RAISE_NOT_AVAILABLE, everyoneAllIn, RAISE),
                        sameText(RejectionCode.RAISE_NOT_AVAILABLE, everyoneAllIn, ALL_IN)),
                action("bet of 0 reaching the room", new ActionCase(RejectionCode.ILLEGAL_ACTION,
                        "Enter a bet greater than 0.", BET, "BET_AMOUNT_REQUIRED", "Enter a bet greater than 0.")),
                action("bet or raise above the stack",
                        sameText(RejectionCode.INSUFFICIENT_CHIPS, tooFewChips, BET),
                        sameText(RejectionCode.INSUFFICIENT_CHIPS, tooFewChips, RAISE)),
                action("bet below the big blind", sameText(RejectionCode.MIN_BET,
                        "The minimum bet is 20 chips (you entered 5).", BET)),
                action("raise with no bet to raise", sameText(RejectionCode.RAISE_NOT_AVAILABLE,
                        "There's no bet to raise. Bet instead.", RAISE)),
                action("raise when betting has not reopened",
                        sameText(RejectionCode.RAISE_NOT_REOPENED, notReopened, RAISE),
                        sameText(RejectionCode.RAISE_NOT_REOPENED, notReopened, ALL_IN)),
                action("raise of 0 reaching the room", new ActionCase(RejectionCode.ILLEGAL_ACTION,
                        "Enter a raise greater than 0.", RAISE, "RAISE_AMOUNT_REQUIRED",
                        "Enter a raise greater than 0.")),
                action("raise below the minimum", sameText(RejectionCode.MIN_RAISE,
                        "The minimum raise is 40 chips (you entered 25).", RAISE)));
    }

    static Stream<Arguments> readinessLines() {
        List<RejectedAction> both = List.of(RejectedAction.READY, RejectedAction.UNREADY);
        return Stream.of(
                readiness("room no longer exists", RejectionCode.ROOM_NOT_FOUND, ROOM_NOT_FOUND, both),
                readiness("game not started", RejectionCode.GAME_NOT_FOUND, GAME_NOT_FOUND, both),
                readiness("game inactivity deadline passed", RejectionCode.GAME_EXPIRED,
                        "Game has expired due to inactivity.", both),
                readiness("ready check not counting down", RejectionCode.READY_GATE_CLOSED,
                        "The ready check has already closed.", both),
                readiness("caller not in the game", RejectionCode.NOT_IN_GAME,
                        "You are no longer part of this game.", both),
                readiness("caller is out", RejectionCode.PLAYER_OUT, "You are out of this game.", both),
                readiness("ineligible player unreadies", RejectionCode.ILLEGAL_ACTION,
                        "You can't change your ready status right now.", List.of(RejectedAction.UNREADY)),
                readiness("disconnected player readies", RejectionCode.PLAYER_DISCONNECTED,
                        "Reconnect before marking ready.", List.of(RejectedAction.READY)),
                readiness("player with no chips readies", RejectionCode.NO_CHIPS,
                        "You have no chips left, so you can't ready up.", List.of(RejectedAction.READY)));
    }

    private static Arguments rest(String line, Route route, List<Result.Refused<?>> refusals, HttpStatus status,
            String detail) {
        return argumentSet(line, route, refusals, status, detail);
    }

    private static Arguments action(String line, ActionCase... cases) {
        return argumentSet(line, List.of(cases));
    }

    private static Arguments readiness(String line, RejectionCode code, String reason,
            List<RejectedAction> actions) {
        return argumentSet(line, List.of(new Result.Refused<>(code, reason)), actions, reason);
    }

    private static ActionCase sameText(RejectionCode code, String reason, PlayerAction action) {
        return new ActionCase(code, reason, action, code.name(), reason);
    }

    enum Route { JOIN, OTHER }

    record ActionCase(RejectionCode code, String reason, PlayerAction action, String feedbackCode, String message) {
    }
}
