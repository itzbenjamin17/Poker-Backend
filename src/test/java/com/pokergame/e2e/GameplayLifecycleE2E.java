package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * End-to-end black-box REST and WebSocket STOMP tests covering game start, state privacy,
 * leaving active games, multi-street progression, disconnect claim-win, cleanup, and ready countdowns.
 */
@Tag("e2e")
@DisplayName("Gameplay lifecycle E2E")
class GameplayLifecycleE2E extends AbstractE2ESupport {

    private static final String HOST_NAME = "ActionHost";
    private static final String OTHER_NAME = "ActionOther";
    private static final String WRONG_GAME_DETAIL = "Token is not valid for this game.";
    private static final int TOTAL_CHIPS = 2000;
    private static final int BLINDS_POT = 30;

    @Nested
    @DisplayName("starting games")
    class StartGame {

        @Test
        @DisplayName("should reject start game requests when only one player is present")
        void givenSinglePlayerRoom_whenStartGame_thenReturnForbiddenAndKeepRoomInLobby() {
            PlayerClient host = createPlayer(uniqueRoomName("SinglePlayerStartRoom"), "SoloHost", 6);

            PokerTestClient.HttpResult rejection = client.startGameRaw(host.roomId(), host.token());

            rejection.assertProblem(
                    HttpStatus.FORBIDDEN,
                    "Need at least 2 players to start game. Please wait for more players to join.");
            assertThat(client.getRoom(host.roomId(), host.token()).path("gameStarted").asBoolean()).isFalse();
        }
    }

    @Nested
    @DisplayName("state privacy")
    class StatePrivacy {

        @Test
        @DisplayName("should hide hole cards publicly, give each player their own two cards, and refuse outsiders")
        void givenStartedGame_whenPlayersAndOutsiderReadState_thenOnlyOwnHoleCardsAreVisible() {
            String roomName = uniqueRoomName("PrivacyRoom");
            PlayerClient host = createPlayer(roomName, "PrivacyHost", 6);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "PrivacyGuest");
            client.startGame(gameId, host.token());

            JsonNode publicState = client.getGameState(gameId, host.token());
            assertThat(publicState.path("phase").asString()).isEqualTo("PRE_FLOP");
            assertThat(publicState.path("players")).hasSize(2);
            assertThat(isAbsent(publicState.path("deck"))).isTrue();
            for (String viewerToken : List.of(host.token(), guest.token())) {
                JsonNode viewedState = client.getGameState(gameId, viewerToken);
                assertThat(isAbsent(viewedState.path("deck"))).isTrue();
                for (JsonNode player : viewedState.path("players")) {
                    assertThat(isAbsent(player.path("holeCards")))
                            .as("public state must not reveal hole cards of %s", player.path("name").asString())
                            .isTrue();
                }
            }

            JsonNode hostPrivate = client.getPrivateState(gameId, host.token());
            JsonNode guestPrivate = client.getPrivateState(gameId, guest.token());
            assertThat(hostPrivate.path("playerId").asString())
                    .isEqualTo(findPlayer(publicState, "PrivacyHost").path("id").asString());
            assertThat(guestPrivate.path("playerId").asString())
                    .isEqualTo(findPlayer(publicState, "PrivacyGuest").path("id").asString());
            assertThat(hostPrivate.path("holeCards")).hasSize(2);
            assertThat(guestPrivate.path("holeCards")).hasSize(2);
            Set<String> dealtCards = new HashSet<>();
            hostPrivate.path("holeCards").forEach(card -> dealtCards.add(card.asString()));
            guestPrivate.path("holeCards").forEach(card -> dealtCards.add(card.asString()));
            assertThat(dealtCards).as("all four dealt hole cards are distinct").hasSize(4);

            PlayerClient outsider = createPlayer(uniqueRoomName("PrivacyOutsiderRoom"), "PrivacyOutsider", 6);
            client.getGameStateRaw(gameId, outsider.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_GAME_DETAIL);
            client.getPrivateStateRaw(gameId, outsider.token()).assertProblem(HttpStatus.FORBIDDEN, WRONG_GAME_DETAIL);
        }
    }

    @Nested
    @DisplayName("leaving games")
    class LeaveGame {

        @Test
        @DisplayName("should remove a non-current player who leaves a three-player game and let the rest keep playing")
        void givenThreePlayerGame_whenNonCurrentPlayerLeaves_thenRemainingPlayersCanStillAct() {
            String roomName = uniqueRoomName("LeaveThreePlayerRoom");
            PlayerClient host = createPlayer(roomName, "HostLeaveThree", 6);
            String gameId = host.roomId();
            PlayerClient second = joinPlayer(roomName, "SecondLeaveThree");
            PlayerClient third = joinPlayer(roomName, "ThirdLeaveThree");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame();
            String initialCurrent = host.publicState().path("currentPlayerName").asString();
            boolean secondIsCurrent = second.name().equals(initialCurrent);
            PlayerClient leaving = secondIsCurrent ? third : second;
            PlayerClient remainingGuest = secondIsCurrent ? second : third;

            int leaveStatus = client.leaveRoom(gameId, leaving.token());

            assertThat(leaveStatus).isEqualTo(204);
            JsonNode afterLeave = host.awaitPublicState(state -> state.path("players").size() == 2);
            assertThat(afterLeave.path("players"))
                    .extracting(player -> player.path("name").asString())
                    .containsExactlyInAnyOrder(host.name(), remainingGuest.name())
                    .doesNotContain(leaving.name());

            remainingGuest.connect();
            awaitActive(host, host.name(), remainingGuest.name());

            JsonNode beforeFirstAction = host.publicState();
            String firstCurrentPlayer = beforeFirstAction.path("currentPlayerName").asString();
            String firstPhase = beforeFirstAction.path("phase").asString();
            performActionByCurrentPlayer(
                    host,
                    "CALL",
                    0,
                    host,
                    remainingGuest,
                    state -> !firstCurrentPlayer.equals(state.path("currentPlayerName").asString())
                            || !firstPhase.equals(state.path("phase").asString()));

            String folder = host.publicState().path("currentPlayerName").asString();
            String winner = host.name().equals(folder) ? remainingGuest.name() : host.name();
            performActionByCurrentPlayer(
                    host,
                    "FOLD",
                    0,
                    host,
                    remainingGuest,
                    state -> "SHOWDOWN".equals(state.path("phase").asString()));

            JsonNode afterFold = host.publicState();
            assertThat(playerHasFolded(afterFold, folder)).isTrue();
            assertThat(afterFold.path("winners")).extracting(JsonNode::asString).containsExactly(winner);
        }
    }

    @Nested
    @DisplayName("game progression")
    class GameProgression {

        @Test
        @DisplayName("should advance through multiple streets when players act through the public action API")
        void givenTwoPlayerGame_whenPlayersActAcrossRounds_thenGameAdvancesToTheTurn() {
            String roomName = uniqueRoomName("FullRoundRoom");
            PlayerClient host = createPlayer(roomName, "RoundHost", 6);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "RoundGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame();
            guest.connect();
            awaitActive(host, "RoundHost", "RoundGuest");

            String firstToAct = host.publicState().path("currentPlayerName").asString();
            String secondToAct = "RoundHost".equals(firstToAct) ? "RoundGuest" : "RoundHost";

            performActionByCurrentPlayer(
                    host,
                    "CALL",
                    0,
                    host,
                    guest,
                    state -> "PRE_FLOP".equals(state.path("phase").asString())
                            && secondToAct.equals(state.path("currentPlayerName").asString()));

            performActionByCurrentPlayer(
                    host,
                    "CHECK",
                    0,
                    host,
                    guest,
                    state -> "FLOP".equals(state.path("phase").asString())
                            && state.path("communityCards").size() == 3
                            && secondToAct.equals(state.path("currentPlayerName").asString()));

            performActionByCurrentPlayer(
                    host,
                    "CHECK",
                    0,
                    host,
                    guest,
                    state -> "FLOP".equals(state.path("phase").asString())
                            && firstToAct.equals(state.path("currentPlayerName").asString()));

            performActionByCurrentPlayer(
                    host,
                    "CHECK",
                    0,
                    host,
                    guest,
                    state -> "TURN".equals(state.path("phase").asString())
                            && state.path("communityCards").size() == 4);

            JsonNode turnState = host.publicState();
            assertThat(turnState.path("pot").asInt()).isEqualTo(40);
            assertThat(totalChipsAndPot(turnState)).isEqualTo(TOTAL_CHIPS);
        }

        @Test
        @DisplayName("should play a full hand from PRE_FLOP through SHOWDOWN, enforce privacy, and block premature review")
        void givenTwoPlayerGame_whenCheckedDownToShowdown_thenPhasesPrivacyAndInvariantsHold() {
            String roomName = uniqueRoomName("FullShowdownRoom");
            PlayerClient host = createPlayer(roomName, "ShowdownHost", 6);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "ShowdownGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame().subscribePrivate();
            guest.connect().subscribeGame().subscribePrivate();
            awaitActive(host, "ShowdownHost", "ShowdownGuest");

            client.getGameReviewRaw(gameId, host.token())
                    .assertProblem(HttpStatus.CONFLICT, "Game has not finished");

            JsonNode hostPrivate = host.privateState();
            JsonNode guestPrivate = guest.privateState();
            assertThat(hostPrivate.path("holeCards")).hasSize(2);
            assertThat(guestPrivate.path("holeCards")).hasSize(2);
            Set<String> allHoleCards = new HashSet<>();
            hostPrivate.path("holeCards").forEach(card -> allHoleCards.add(card.asString()));
            guestPrivate.path("holeCards").forEach(card -> allHoleCards.add(card.asString()));
            assertThat(allHoleCards).hasSize(4);

            List<StreetStep> streetSteps = List.of(
                    new StreetStep("PRE_FLOP", 0, "CALL", false),
                    new StreetStep("FLOP", 3, "CHECK", false),
                    new StreetStep("FLOP", 3, "CHECK", false),
                    new StreetStep("TURN", 4, "CHECK", false),
                    new StreetStep("TURN", 4, "CHECK", false),
                    new StreetStep("RIVER", 5, "CHECK", false),
                    new StreetStep("RIVER", 5, "CHECK", false),
                    new StreetStep("SHOWDOWN", 5, "CHECK", true));
            long previousRevision = host.publicState().path("stateRevision").asLong();
            assertFrontendPublicStateContract(host.publicState());
            assertTurnBelongsToActionablePlayer(host.publicState());

            for (StreetStep step : streetSteps) {
                performActionByCurrentPlayer(
                        host,
                        step.action(),
                        0,
                        host,
                        guest,
                        state -> step.phase().equals(state.path("phase").asString())
                                && state.path("communityCards").size() == step.communityCards()
                                && (!step.showdown() || state.path("isReadyCountdownActive").asBoolean()));

                JsonNode current = host.publicState();
                assertFrontendPublicStateContract(current);
                assertThat(current.path("handNumber").asLong()).isEqualTo(1L);
                assertThat(current.path("stateRevision").asLong()).isGreaterThan(previousRevision);
                previousRevision = current.path("stateRevision").asLong();
                assertThat(totalChipsAndPot(current)).isEqualTo(TOTAL_CHIPS);
                if (!step.showdown()) {
                    assertTurnBelongsToActionablePlayer(current);
                    for (JsonNode player : current.path("players")) {
                        assertThat(isAbsent(player.path("holeCards"))).isTrue();
                    }
                }
            }

            JsonNode showdown = host.awaitPublicState(state ->
                    "SHOWDOWN".equals(state.path("phase").asString()) && !state.path("winners").isEmpty());
            assertThat(showdown.path("communityCards")).hasSize(5);
            assertThat(showdown.path("winners")).isNotEmpty();
            for (JsonNode player : showdown.path("players")) {
                assertThat(player.path("holeCards")).hasSize(2);
            }
            assertThat(totalChipsAndPot(showdown)).isEqualTo(TOTAL_CHIPS);
            assertThat(host.feedback()).isEmpty();
            assertThat(guest.feedback()).isEmpty();
        }

        @Test
        @DisplayName("should auto-advance an all-in runout to five community cards and showdown")
        void givenTwoPlayerGame_whenBothPlayersGoAllIn_thenRunoutCompletesToShowdown() {
            String roomName = uniqueRoomName("AllInRunoutRoom");
            PlayerClient host = createPlayer(roomName, "AllInHost", 2);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "AllInGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame();
            guest.connect().subscribeGame();
            awaitActive(host, "AllInHost", "AllInGuest");

            JsonNode initial = host.publicState();
            assertThat(initial.path("legalActions"))
                    .extracting(JsonNode::asString)
                    .contains("ALL_IN");
            String firstActor = initial.path("currentPlayerName").asString();
            long initialRevision = initial.path("stateRevision").asLong();

            performActionByCurrentPlayer(
                    host,
                    "ALL_IN",
                    0,
                    host,
                    guest,
                    state -> !firstActor.equals(state.path("currentPlayerName").asString())
                            && state.path("stateRevision").asLong() > initialRevision);

            JsonNode afterFirstAllIn = host.publicState();
            assertThat(afterFirstAllIn.path("legalActions"))
                    .extracting(JsonNode::asString)
                    .contains("ALL_IN");
            long revisionBeforeCall = afterFirstAllIn.path("stateRevision").asLong();

            PlayerClient secondActor = host.name().equals(afterFirstAllIn.path("currentPlayerName").asString())
                    ? host
                    : guest;
            secondActor.sendAction("ALL_IN", 0);

            JsonNode showdown = host.awaitPublicState(state ->
                    "SHOWDOWN".equals(state.path("phase").asString())
                            && state.path("communityCards").size() == 5
                            && !state.path("winners").isEmpty());
            assertFrontendPublicStateContract(showdown);
            assertThat(showdown.path("stateRevision").asLong()).isGreaterThan(revisionBeforeCall);
            assertThat(totalChipsAndPot(showdown)).isEqualTo(TOTAL_CHIPS);
            for (JsonNode player : showdown.path("players")) {
                assertThat(player.path("holeCards")).hasSize(2);
            }

            boolean someoneBusted = findPlayer(showdown, "AllInHost").path("chips").asInt() == 0
                    || findPlayer(showdown, "AllInGuest").path("chips").asInt() == 0;
            if (someoneBusted) {
                JsonNode ended = host.awaitPublicState(state -> !isAbsent(state.path("gameEnd")));
                assertThat(client.getGameReview(gameId, host.token()).path("gameEnd"))
                        .isEqualTo(ended.path("gameEnd"));
            } else {
                assertThat(showdown.path("winners")).hasSize(2);
                JsonNode readyGate = host.awaitPublicState(GameplayLifecycleE2E::isReadyGate);
                assertThat(readyGate.path("isReadyCountdownActive").asBoolean()).isTrue();
            }
        }
    }

    @Nested
    @DisplayName("cleanup and claim win")
    class CleanupAndClaimWin {

        @Test
        @DisplayName("should eventually destroy the room when one player remains after a game leave")
        void givenOnePlayerRemaining_whenGameEnds_thenRoomIsDestroyed() {
            String roomName = uniqueRoomName("EndGameCleanupRoom");
            PlayerClient host = createPlayer(roomName, "EndHost", 6);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "EndGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame();
            guest.connect();
            awaitActive(host, "EndHost", "EndGuest");

            int leaveStatus = client.leaveRoom(gameId, guest.token());

            assertThat(leaveStatus).isEqualTo(204);
            host.awaitPublicState(state -> !isAbsent(state.path("gameEnd")));
            awaitRoomDestruction(gameId, host.token());
        }

        @Test
        @DisplayName("should allow claim win when every other non-out player is disconnected")
        void givenDisconnectedOpponents_whenClaimWin_thenReturnFinalResultAndCleanupRoom() {
            String roomName = uniqueRoomName("ClaimWinRoom");
            PlayerClient host = createPlayer(roomName, "ClaimHost", 6);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "ClaimGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame();
            guest.connect();
            awaitActive(host, "ClaimHost", "ClaimGuest");
            guest.disconnect();
            host.awaitPlayerStatus("ClaimGuest", "DISCONNECTED");

            JsonNode claim = client.claimWin(gameId, host.token());

            assertThat(claim.path("gameEnd").path("winner").asString()).isEqualTo("ClaimHost");
            assertThat(claim.path("gameEnd").path("isForfeit").asBoolean()).isTrue();
            JsonNode review = client.getGameReview(gameId, host.token());
            assertThat(review.path("gameEnd")).isEqualTo(claim.path("gameEnd"));
            awaitRoomDestruction(gameId, host.token());
        }

        @Test
        @DisplayName("should reject stale claim win requests once an opponent has reconnected")
        void givenReconnectedOpponent_whenClaimWin_thenReturnForbiddenAndKeepGameRunning() {
            String roomName = uniqueRoomName("ClaimRejectRoom");
            PlayerClient host = createPlayer(roomName, "ClaimRejectHost", 6);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "ClaimRejectGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame();
            guest.connect();
            awaitActive(host, "ClaimRejectHost", "ClaimRejectGuest");
            guest.disconnect();
            host.awaitPlayerStatus("ClaimRejectGuest", "DISCONNECTED");

            guest.connect();
            host.awaitPlayerStatus("ClaimRejectGuest", "ACTIVE");

            client.claimWinRaw(gameId, host.token()).assertProblem(HttpStatus.FORBIDDEN, "Cannot claim win right now.");
            JsonNode state = host.publicState();
            assertThat(state.path("phase").asString()).isEqualTo("PRE_FLOP");
            assertThat(isAbsent(state.path("gameEnd"))).isTrue();
        }
    }

    @Nested
    @DisplayName("WebSocket gameplay and ready gates")
    class WebSocketGameplay {

        @Test
        @DisplayName("should broadcast a public game update when a valid action is sent")
        void givenValidAction_whenSendOverWebSocket_thenBroadcastUpdatedGameState() {
            String roomName = uniqueRoomName("WsActionRoom");
            PlayerClient host = createPlayer(roomName, HOST_NAME, 6);
            String roomId = host.roomId();
            PlayerClient other = joinPlayer(roomName, OTHER_NAME);

            host.connect().subscribeGameBeforeStart();
            other.connect();

            client.startGame(roomId, host.token());

            JsonNode initialState = host.awaitPublicState(GameplayLifecycleE2E::isFreshHand);
            awaitActive(host, HOST_NAME, OTHER_NAME);
            long revisionBeforeFold = host.publicState().path("stateRevision").asLong();
            String folder = host.publicState().path("currentPlayerName").asString();
            String winner = HOST_NAME.equals(folder) ? OTHER_NAME : HOST_NAME;
            PlayerClient actingPlayer = HOST_NAME.equals(folder) ? host : other;

            actingPlayer.sendAction("FOLD", 0);

            JsonNode afterFold = host.awaitPublicState(state ->
                    state.path("stateRevision").asLong() > revisionBeforeFold
                            && playerHasFolded(state, folder));
            assertThat(afterFold.path("handNumber").asLong()).isEqualTo(initialState.path("handNumber").asLong());
            assertThat(afterFold.path("phase").asString()).isEqualTo("SHOWDOWN");
            assertThat(afterFold.path("communityCards")).isEmpty();
            assertThat(afterFold.path("winners")).extracting(JsonNode::asString).containsExactly(winner);
            for (JsonNode player : afterFold.path("players")) {
                assertThat(isAbsent(player.path("holeCards"))).isTrue();
            }
        }

        @Test
        @DisplayName("should advance immediately when all eligible players mark READY")
        void givenReadyGate_whenAllEligiblePlayersReady_thenAdvanceWithoutWaitingForTimeout() {
            ReadyGateSetup setup = enterReadyGate("WsAllReady");
            JsonNode readyGateState = setup.readyGateState();
            assertThat(readyGateState.path("readyCountdownDeadlineEpochMs").asLong()).isPositive();

            setup.host().sendReady();
            setup.other().sendReady();

            long firstHandNumber = setup.initialState().path("handNumber").asLong();
            JsonNode nextHand = setup.host().awaitPublicState(state ->
                    state.path("handNumber").asLong() > firstHandNumber && isFreshHand(state));
            assertThat(nextHand.path("handNumber").asLong()).isEqualTo(firstHandNumber + 1);
            assertThat(nextHand.path("stateRevision").asLong())
                    .isPositive()
                    .isLessThan(readyGateState.path("stateRevision").asLong());
            assertThat(nextHand.path("phase").asString()).isEqualTo("PRE_FLOP");
            assertThat(nextHand.path("pot").asInt()).isEqualTo(BLINDS_POT);
            assertThat(nextHand.path("serverTimeEpochMs").asLong())
                    .as("the next hand must start before the ready countdown would have expired")
                    .isLessThan(readyGateState.path("readyCountdownDeadlineEpochMs").asLong());
        }

        @Test
        @DisplayName("should auto-advance on ready timeout when some players stay unready")
        void givenReadyGate_whenOnePlayerStaysUnready_thenTimeoutForcesAdvance() {
            ReadyGateSetup setup = enterReadyGate("WsReadyTimeout");
            JsonNode readyGateState = setup.readyGateState();

            setup.host().sendReady();

            setup.host().awaitPublicState(state -> isReadyGate(state)
                    && isReadyForNextHand(state, HOST_NAME)
                    && !isReadyForNextHand(state, OTHER_NAME));

            long firstHandNumber = setup.initialState().path("handNumber").asLong();
            JsonNode nextHand = setup.host().awaitPublicState(state ->
                    state.path("handNumber").asLong() > firstHandNumber && isFreshHand(state));
            assertThat(nextHand.path("handNumber").asLong()).isEqualTo(firstHandNumber + 1);
            assertThat(nextHand.path("stateRevision").asLong())
                    .isPositive()
                    .isLessThan(readyGateState.path("stateRevision").asLong());
            assertThat(nextHand.path("pot").asInt()).isEqualTo(BLINDS_POT);
            assertThat(nextHand.path("serverTimeEpochMs").asLong())
                    .as("with one player unready the next hand must wait for the countdown deadline")
                    .isGreaterThanOrEqualTo(readyGateState.path("readyCountdownDeadlineEpochMs").asLong() - 250);
        }

        @Test
        @DisplayName("should allow unreadying during the ready gate before advancing when all are ready again")
        void givenReadyGate_whenPlayerReadiesAndUnreadies_thenCountdownWaitsUntilBothReadyAgain() {
            ReadyGateSetup setup = enterReadyGate("WsUnready");
            long firstHandNumber = setup.initialState().path("handNumber").asLong();

            setup.host().sendReady();
            setup.host().awaitPublicState(state -> isReadyGate(state)
                    && isReadyForNextHand(state, HOST_NAME)
                    && !isReadyForNextHand(state, OTHER_NAME));

            setup.host().sendUnready();
            setup.host().awaitPublicState(state -> isReadyGate(state)
                    && !isReadyForNextHand(state, HOST_NAME)
                    && !isReadyForNextHand(state, OTHER_NAME));

            setup.other().sendReady();
            JsonNode oneReady = setup.host().awaitPublicState(state -> isReadyGate(state)
                    && !isReadyForNextHand(state, HOST_NAME)
                    && isReadyForNextHand(state, OTHER_NAME));
            assertThat(oneReady.path("handNumber").asLong()).isEqualTo(firstHandNumber);

            setup.host().sendReady();
            JsonNode nextHand = setup.host().awaitPublicState(state ->
                    state.path("handNumber").asLong() > firstHandNumber && isFreshHand(state));
            assertThat(nextHand.path("handNumber").asLong()).isEqualTo(firstHandNumber + 1);
            assertThat(nextHand.path("stateRevision").asLong())
                    .isPositive()
                    .isLessThan(oneReady.path("stateRevision").asLong());
        }

        private static Stream<Arguments> invalidActionFrames() {
            return Stream.of(
                    Arguments.of(
                            "{\"action\":\"CALL\",\"amount\":-5}",
                            "UNEXPECTED_AMOUNT",
                            "CALL",
                            "No amount needed; yours: -5"),
                    Arguments.of(
                            "{\"action\":\"BET\",\"amount\":0}",
                            "AMOUNT_REQUIRED",
                            "BET",
                            "Amount must be positive; yours: 0"),
                    Arguments.of(
                            "{\"action\":\"RAISE\",\"amount\":0}",
                            "AMOUNT_REQUIRED",
                            "RAISE",
                            "Amount must be positive; yours: 0"),
                    Arguments.of(
                            "{\"action\":\"BET\",\"amount\":-10}",
                            "NEGATIVE_AMOUNT",
                            "BET",
                            "Amount must be positive; yours: -10"));
        }

        @ParameterizedTest
        @MethodSource("invalidActionFrames")
        @DisplayName("should reject invalid raw action frames with structured private feedback without changing state")
        void givenInvalidActionFrame_whenSendOverStomp_thenPublishActionErrorAndPreserveState(
                String rawJson, String expectedCode, String expectedAction, String expectedMessage) {
            StartedHeadToHead game = startConnectedHeadToHead("RawInvalidAction");
            long revisionBefore = game.host().publicState().path("stateRevision").asLong();

            game.acting().sendRawAction(rawJson);

            JsonNode feedback = game.acting().awaitFeedback(fb -> "ACTION_ERROR".equals(fb.path("type").asString()));
            assertThat(feedback.path("code").asString()).isEqualTo(expectedCode);
            assertThat(feedback.path("action").asString()).isEqualTo(expectedAction);
            assertThat(feedback.path("message").asString()).isEqualTo(expectedMessage);
            assertThat(game.host().publicState().path("stateRevision").asLong()).isEqualTo(revisionBefore);
        }

        @Test
        @DisplayName("should return structured feedback for malformed JSON, wrong-typed amount, oversized amount, and illegal moves")
        void givenActionAndReadyRefusals_whenSendOverStomp_thenPublishExpectedPrivateFeedback() {
            StartedHeadToHead game = startConnectedHeadToHead("ActionRefusals");
            long revisionBefore = game.host().publicState().path("stateRevision").asLong();

            game.acting().sendRawAction("{\"action\":\"RAISE\",\"amount\":\"not-a-number\"}");
            JsonNode wrongType = game.acting().awaitFeedback(fb ->
                    "INVALID_ACTION_FORMAT".equals(fb.path("code").asString()));
            assertThat(wrongType.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(wrongType.path("action").asString()).isEqualTo("RAISE");
            assertThat(wrongType.path("message").asString()).isEqualTo("Enter a valid action amount");

            game.acting().sendRawAction("{bad");
            JsonNode malformed = game.acting().awaitFeedback(fb ->
                    "PLAYER_NOTIFICATION".equals(fb.path("type").asString()));
            assertThat(isAbsent(malformed.path("code"))).isTrue();
            assertThat(isAbsent(malformed.path("action"))).isTrue();
            assertThat(malformed.path("message").asString())
                    .isEqualTo("Invalid action request format. Please try again with a valid amount.");

            game.acting().sendAction("RAISE", 10_000_001);
            JsonNode oversized = game.acting().awaitFeedback(fb ->
                    "Amount cannot exceed 10,000,000".equals(fb.path("message").asString()));
            assertThat(oversized.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(oversized.path("code").asString()).isEqualTo("INVALID_ACTION_FORMAT");
            assertThat(oversized.path("action").asString()).isEqualTo("RAISE");

            game.acting().sendAction("RAISE", 2000);
            JsonNode insufficient = game.acting().awaitFeedback(fb ->
                    "INSUFFICIENT_CHIPS".equals(fb.path("code").asString()));
            assertThat(insufficient.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(insufficient.path("action").asString()).isEqualTo("RAISE");
            int chips = findPlayer(game.host().publicState(), game.acting().name()).path("chips").asInt();
            assertThat(insufficient.path("message").asString())
                    .isEqualTo("You only have " + chips + " chips (you entered 2000).");

            game.acting().sendAction("CHECK", 0);
            JsonNode illegalCheck = game.acting().awaitFeedback(fb ->
                    "CHECK_NOT_AVAILABLE".equals(fb.path("code").asString()));
            assertThat(illegalCheck.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(illegalCheck.path("action").asString()).isEqualTo("CHECK");
            assertThat(illegalCheck.path("message").asString()).isNotBlank();

            game.acting().sendReady();
            JsonNode readyClosed = game.acting().awaitFeedback(fb ->
                    "ACTION_REJECTED".equals(fb.path("code").asString()));
            assertThat(readyClosed.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(readyClosed.path("action").asString()).isEqualTo("READY");
            assertThat(readyClosed.path("message").asString()).isEqualTo("The ready check has already closed.");

            game.waiting().sendAction("CHECK", 0);
            JsonNode notYourTurn = game.waiting().awaitFeedback(fb ->
                    "NOT_YOUR_TURN".equals(fb.path("code").asString()));
            assertThat(notYourTurn.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(notYourTurn.path("action").asString()).isEqualTo("CHECK");
            assertThat(notYourTurn.path("message").asString()).isEqualTo("It's not your turn yet.");

            assertThat(game.host().publicState().path("stateRevision").asLong()).isEqualTo(revisionBefore);
        }

        @Test
        @DisplayName("should return GAME_NOT_FOUND feedback and keep the session open when SEND targets a deleted room")
        void givenClosedRoom_whenSendActionOnOpenStompSession_thenPublishGameNotFoundAndKeepSessionOpen() {
            PlayerClient host = createPlayer(uniqueRoomName("DeletedRoomSend"), HOST_NAME, 2);
            host.connect().subscribeRoom().subscribePrivateWithoutSnapshot();

            client.leaveRoom(host.roomId(), host.token());
            host.awaitRoomState(room -> "HOST_LEFT".equals(room.path("closedReason").asString()));

            host.sendAction("CHECK", 0);

            JsonNode feedback = host.awaitFeedback(fb -> "GAME_NOT_FOUND".equals(fb.path("code").asString()));
            assertThat(feedback.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(feedback.path("action").asString()).isEqualTo("CHECK");
            assertThat(feedback.path("message").asString()).isEqualTo("This game is no longer available.");
            assertThat(host.stompErrors()).isEmpty();
            assertThat(host.isStompClosed()).isFalse();
        }

        @Test
        @DisplayName("should reject a stray action after showdown and conserve total chips")
        void givenShowdown_whenStrayActionSubmitted_thenRejectAndConserveChips() {
            String roomName = uniqueRoomName("GhostActionRoom");
            PlayerClient host = createPlayer(roomName, "GhostHost", 2);
            String gameId = host.roomId();
            PlayerClient guest = joinPlayer(roomName, "GhostGuest");
            client.startGame(gameId, host.token());

            host.connect().subscribeGame().subscribePrivate();
            guest.connect();
            awaitActive(host, "GhostHost", "GhostGuest");

            checkDownToShowdown(host, guest);
            assertThat(host.feedback()).as("legal check-down actions must not be rejected").isEmpty();
            long revisionBeforeStray = host.publicState().path("stateRevision").asLong();

            host.sendAction("CHECK", 0);

            JsonNode error = host.awaitFeedback(fb -> "ACTION_ERROR".equals(fb.path("type").asString()));
            assertThat(error.path("type").asString()).isEqualTo("ACTION_ERROR");
            assertThat(error.path("code").asString()).isEqualTo("HAND_COMPLETE");
            assertThat(error.path("action").asString()).isEqualTo("CHECK");
            assertThat(error.path("message").asString()).isEqualTo("This hand is over. Wait for the next one.");

            JsonNode showdownState = host.publicState();
            assertThat(showdownState.path("phase").asString()).isEqualTo("SHOWDOWN");
            assertThat(showdownState.path("stateRevision").asLong()).isEqualTo(revisionBeforeStray);
            assertThat(totalChipsAndPot(showdownState)).isEqualTo(TOTAL_CHIPS);
            assertThat(host.feedback()).containsExactly(error);
        }
    }

    private ReadyGateSetup enterReadyGate(String roomPrefix) {
        String roomName = uniqueRoomName(roomPrefix);
        PlayerClient host = createPlayer(roomName, HOST_NAME, 6);
        String roomId = host.roomId();
        PlayerClient other = joinPlayer(roomName, OTHER_NAME);

        host.connect().subscribeGameBeforeStart();
        other.connect();

        client.startGame(roomId, host.token());

        JsonNode initialState = host.awaitPublicState(GameplayLifecycleE2E::isFreshHand);
        awaitActive(host, HOST_NAME, OTHER_NAME);
        PlayerClient actingPlayer = HOST_NAME.equals(host.publicState().path("currentPlayerName").asString())
                ? host
                : other;
        actingPlayer.sendAction("FOLD", 0);

        JsonNode readyGateState = host.awaitPublicState(GameplayLifecycleE2E::isReadyGate);
        assertThat(readyGateState.path("phase").asString()).isEqualTo("SHOWDOWN");
        return new ReadyGateSetup(host, other, initialState, readyGateState);
    }

    private StartedHeadToHead startConnectedHeadToHead(String roomPrefix) {
        String roomName = uniqueRoomName(roomPrefix);
        PlayerClient host = createPlayer(roomName, HOST_NAME, 2);
        String gameId = host.roomId();
        PlayerClient guest = joinPlayer(roomName, OTHER_NAME);
        client.startGame(gameId, host.token());

        host.connect().subscribeGame().subscribePrivate();
        guest.connect().subscribeGame().subscribePrivate();
        awaitActive(host, HOST_NAME, OTHER_NAME);

        String currentPlayer = host.publicState().path("currentPlayerName").asString();
        boolean hostActs = HOST_NAME.equals(currentPlayer);
        return new StartedHeadToHead(
                host,
                guest,
                hostActs ? host : guest,
                hostActs ? guest : host);
    }

    private void awaitActive(PlayerClient observer, String... playerNames) {
        for (String playerName : playerNames) {
            observer.awaitPlayerStatus(playerName, "ACTIVE");
        }
    }

    // Heads-up check-down: the CALL settles pre-flop, then every street takes two CHECKs; each step must
    // move the state forward to the phase listed, and the last one waits for the ready countdown to open.
    private void checkDownToShowdown(PlayerClient host, PlayerClient guest) {
        String[] phaseAfterStep = {"PRE_FLOP", "FLOP", "FLOP", "TURN", "TURN", "RIVER", "RIVER", "SHOWDOWN"};
        for (int step = 0; step < phaseAfterStep.length; step++) {
            String expectedPhase = phaseAfterStep[step];
            boolean showdownStep = step == phaseAfterStep.length - 1;
            String action = step == 0 ? "CALL" : "CHECK";
            performActionByCurrentPlayer(
                    host,
                    action,
                    0,
                    host,
                    guest,
                    state -> expectedPhase.equals(state.path("phase").asString())
                            && (!showdownStep || state.path("isReadyCountdownActive").asBoolean()));
        }
    }

    private static boolean isFreshHand(JsonNode state) {
        return "PRE_FLOP".equals(state.path("phase").asString()) && !state.path("isReadyCountdownActive").asBoolean();
    }

    private static boolean isReadyGate(JsonNode state) {
        return "SHOWDOWN".equals(state.path("phase").asString()) && state.path("isReadyCountdownActive").asBoolean();
    }

    private static boolean isReadyForNextHand(JsonNode state, String playerName) {
        return findPlayer(state, playerName).path("isReadyForNextHand").asBoolean();
    }

    private record ReadyGateSetup(
            PlayerClient host,
            PlayerClient other,
            JsonNode initialState,
            JsonNode readyGateState) {
    }

    private record StartedHeadToHead(
            PlayerClient host,
            PlayerClient guest,
            PlayerClient acting,
            PlayerClient waiting) {
    }

    private record StreetStep(
            String phase,
            int communityCards,
            String action,
            boolean showdown) {
    }
}
