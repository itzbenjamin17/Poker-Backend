package com.pokergame.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
}
