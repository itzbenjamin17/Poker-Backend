package com.pokergame.views;

import static com.pokergame.views.ViewsTestData.NOW;
import static com.pokergame.views.ViewsTestData.TIMINGS;
import static com.pokergame.views.ViewsTestData.buildStartedGame;
import static com.pokergame.views.ViewsTestData.deck;
import static com.pokergame.views.ViewsTestData.fieldNames;
import static com.pokergame.views.ViewsTestData.game;
import static com.pokergame.views.ViewsTestData.holeCodes;
import static com.pokergame.views.ViewsTestData.toJson;
import static com.pokergame.views.ViewsTestData.undealtCodes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.GamePhase;
import com.pokergame.room.HandRank;
import com.pokergame.room.PlayerAction;
import com.pokergame.room.ReadyGateState;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.views.PublicGameStateResponse.PlayerState;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("unit")
class ViewsPublicTest {

    private static final Instant LATER = NOW.plusSeconds(5);

    @Test
    void givenLiveHand_whenBuildingPublicView_thenItShowsTheTableAndWhoseTurnItIs() {
        Room room = buildStartedGame(deck(""), "bob", "carol");

        PublicGameStateResponse view = Views.publicView(room, LATER);

        String actor = game(room).currentPlayer().orElseThrow().name();
        assertThat(view.maxPlayers()).isEqualTo(10);
        assertThat(view.pot()).isEqualTo(15);
        assertThat(view.pots()).containsExactly(15);
        assertThat(view.phase()).isEqualTo(GamePhase.PRE_FLOP);
        assertThat(view.currentBet()).isEqualTo(10);
        assertThat(view.communityCards()).isEmpty();
        assertThat(view.handNumber()).isEqualTo(1);
        assertThat(view.stateRevision()).isEqualTo(game(room).stateRevision());
        assertThat(view.readyGateState()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(view.serverTimeEpochMs()).isEqualTo(LATER.toEpochMilli());
        assertThat(view.currentPlayerName()).isEqualTo(actor);
        assertThat(view.currentPlayerId()).isEqualTo(actor);
        assertThat(view.players()).extracting(PlayerState::name).containsExactly("alice", "bob", "carol");
        assertThat(view.players()).filteredOn(PlayerState::isCurrentPlayer).extracting(PlayerState::name)
                .containsExactly(actor);
        assertThat(view.players()).extracting(PlayerState::status).containsOnly("ACTIVE");
        assertThat(view.players()).extracting(PlayerState::disconnectDeadlineEpochMs).containsOnlyNulls();
        assertThat(view.winners()).isNull();
        assertThat(view.handSettled()).isFalse();
        assertThat(view.isAutoAdvancing()).isFalse();
        assertThat(view.autoAdvanceMessage()).isNull();
        assertThat(view.isReadyCountdownActive()).isFalse();
        assertThat(view.claimWinAvailable()).isFalse();
        assertThat(view.gameEnd()).isNull();
    }

    @Test
    void givenLiveHand_whenBuildingPublicView_thenDealerAndBlindsComeFromTheSeating() {
        Room room = buildStartedGame(deck(""), "bob", "carol");

        PublicGameStateResponse view = Views.publicView(room, LATER);

        var seating = game(room).seating();
        assertThat(view.players()).filteredOn(PlayerState::isDealer).extracting(PlayerState::name)
                .containsExactly(seating.dealer().orElseThrow());
        PlayerState smallBlind = view.players().stream().filter(PlayerState::isSmallBlind).findFirst().orElseThrow();
        PlayerState bigBlind = view.players().stream().filter(PlayerState::isBigBlind).findFirst().orElseThrow();
        assertThat(smallBlind.name()).isEqualTo(seating.smallBlind().orElseThrow());
        assertThat(smallBlind.chips()).isEqualTo(195);
        assertThat(smallBlind.currentBet()).isEqualTo(5);
        assertThat(bigBlind.name()).isEqualTo(seating.bigBlind().orElseThrow());
        assertThat(bigBlind.chips()).isEqualTo(190);
        assertThat(bigBlind.currentBet()).isEqualTo(10);
        assertThat(view.players()).filteredOn(PlayerState::isSmallBlind).hasSize(1);
        assertThat(view.players()).filteredOn(PlayerState::isBigBlind).hasSize(1);
    }

    @Test
    void givenLiveHand_whenBuildingPublicView_thenActionsAndDeadlinesComeFromTheRoom() {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        String actor = game(room).currentPlayer().orElseThrow().name();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.legalActions()).isEqualTo(room.legalActions(actor)).contains(PlayerAction.FOLD);
        assertThat(view.minimumBetAmount()).isEqualTo(10);
        assertThat(view.minimumRaiseAmount()).isEqualTo(room.minRaise(actor));
        assertThat(view.turnDeadlineEpochMs()).isEqualTo(NOW.plus(TIMINGS.turnAllowance()).toEpochMilli());
        assertThat(view.inactivityDeadlineEpochMs())
                .isEqualTo(NOW.plus(TIMINGS.gameInactivityAllowance()).toEpochMilli());
    }

    @Test
    void givenSettledHand_whenBuildingPublicView_thenNobodyHasTheTurn() {
        Room room = ViewsTestData.buildUnevenStacksShowdown();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.phase()).isEqualTo(GamePhase.SHOWDOWN);
        assertThat(view.currentPlayerName()).isNull();
        assertThat(view.currentPlayerId()).isNull();
        assertThat(view.players()).filteredOn(PlayerState::isCurrentPlayer).isEmpty();
        assertThat(view.legalActions()).isEmpty();
        assertThat(view.minimumBetAmount()).isNull();
        assertThat(view.minimumRaiseAmount()).isNull();
        assertThat(view.turnDeadlineEpochMs()).isNull();
    }

    @Test
    void givenSettledHandAtTheReadyGate_whenBuildingPublicView_thenTheCountdownDeadlineIsShown() {
        Room room = ViewsTestData.buildUnevenStacksShowdown();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.readyGateState()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(view.isReadyCountdownActive()).isTrue();
        assertThat(view.readyCountdownDeadlineEpochMs()).isEqualTo(NOW.plus(TIMINGS.readyCountdown()).toEpochMilli());
        assertThat(view.handSettled()).isTrue();
    }

    @Test
    void givenAllInRunout_whenBuildingPublicView_thenItCarriesTheBannerAndNoActor() {
        Room room = ViewsTestData.buildUnevenStacksAllIn();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.isAutoAdvancing()).isTrue();
        assertThat(view.autoAdvanceMessage()).isEqualTo("All in: dealing the remaining cards...");
        assertThat(view.currentPlayerName()).isNull();
        assertThat(view.legalActions()).isEmpty();
        assertThat(view.players()).extracting(PlayerState::status).containsOnly("ALL_IN");
        assertThat(view.players()).extracting(PlayerState::holeCards).containsOnlyNulls();
        assertThat(view.handSettled()).isFalse();
        assertThat(view.pot()).isEqualTo(600);
        assertThat(view.pots()).containsExactly(585, 10);
        assertThat(view.uncalledAmount()).isEqualTo(5);
    }

    @Test
    void givenContestedShowdownWithUnequalPots_whenBuildingPublicView_thenEachWinnerHasTheirOwnAward() {
        Room room = ViewsTestData.buildUnevenStacksShowdown();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.communityCards()).containsExactly("10C", "8D", "9H", "JC", "4D");
        assertThat(view.winners()).containsExactly("bob", "carol");
        assertThat(view.winningsPerPlayer()).isNull();
        assertThat(playerState(view, "carol").chipsWon()).isEqualTo(585);
        assertThat(playerState(view, "bob").chipsWon()).isEqualTo(10);
        assertThat(playerState(view, "alice").chipsWon()).isZero();
        assertThat(view.players()).extracting(PlayerState::isWinner).containsExactly(false, true, true);
        assertThat(playerState(view, "carol").handRank()).isEqualTo(HandRank.ONE_PAIR);
        assertThat(playerState(view, "alice").handRank()).isEqualTo(HandRank.HIGH_CARD);
        assertThat(playerState(view, "carol").bestHand()).hasSize(5);
        assertThat(view.carryOverAmount()).isZero();
    }

    @Test
    void givenThreeWayContestedShowdown_whenBuildingPublicView_thenEveryContenderShowsTheirCards() {
        Room room = ViewsTestData.buildUnevenStacksShowdown();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        for (String name : List.of("alice", "bob", "carol")) {
            assertThat(playerState(view, name).holeCards()).isEqualTo(holeCodes(room, name));
        }
        assertThat(toJson(view).toString()).doesNotContain(quoted(undealtCodes(room)));
    }

    @Test
    void givenContestedShowdownWithAFoldedPlayer_whenBuildingPublicView_thenTheFoldedPlayersCardsStayHidden() {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        String folder = game(room).currentPlayer().orElseThrow().name();
        room = ViewsTestData.act(room, folder, PlayerAction.FOLD);
        while (!game(room).handSettled()) {
            room = ViewsTestData.callOrCheck(room);
        }

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, folder).status()).isEqualTo("FOLDED");
        assertThat(playerState(view, folder).holeCards()).isNull();
        assertThat(playerState(view, folder).handRank()).isNull();
        assertThat(view.players()).filteredOn(p -> !p.name().equals(folder)).extracting(PlayerState::holeCards)
                .doesNotContainNull();
        assertThat(toJson(view).toString()).doesNotContain(quoted(holeCodes(room, folder)));
    }

    @Test
    void givenHandWonByFolds_whenBuildingPublicView_thenNobodysHoleCardsAreShown() {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        room = ViewsTestData.act(room, game(room).currentPlayer().orElseThrow().name(), PlayerAction.FOLD);
        room = ViewsTestData.act(room, game(room).currentPlayer().orElseThrow().name(), PlayerAction.FOLD);

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.handSettled()).isTrue();
        assertThat(view.winners()).hasSize(1);
        assertThat(view.players()).extracting(PlayerState::holeCards).containsOnlyNulls();
        String json = toJson(view).toString();
        for (String name : List.of("alice", "bob", "carol")) {
            assertThat(json).doesNotContain(quoted(holeCodes(room, name)));
        }
        assertThat(json).doesNotContain(quoted(undealtCodes(room)));
    }

    @Test
    void givenLiveHand_whenSerializingThePublicView_thenNoDeckCardAndNoHoleCardAppears() {
        Room room = buildStartedGame(deck(""), "bob", "carol");

        String json = toJson(Views.publicView(room, LATER)).toString();

        assertThat(json).doesNotContain("deck");
        assertThat(json).doesNotContain(quoted(undealtCodes(room)));
        for (String name : List.of("alice", "bob", "carol")) {
            assertThat(json).doesNotContain(quoted(holeCodes(room, name)));
        }
    }

    @Test
    void givenDisconnectedPlayer_whenBuildingPublicView_thenItShowsDisconnectedAndTheGraceDeadline() {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        room = ViewsTestData.handle(room, new RoomCommand.PlayerDisconnected("bob"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, "bob").status()).isEqualTo("DISCONNECTED");
        assertThat(playerState(view, "bob").disconnectDeadlineEpochMs())
                .isEqualTo(NOW.plus(TIMINGS.disconnectGracePeriod()).toEpochMilli());
        assertThat(playerState(view, "alice").status()).isEqualTo("ACTIVE");
    }

    @Test
    void givenFoldedPlayerWhoDisconnects_whenBuildingPublicView_thenFoldedWins() {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        String folder = game(room).currentPlayer().orElseThrow().name();
        room = ViewsTestData.act(room, folder, PlayerAction.FOLD);
        room = ViewsTestData.handle(room, new RoomCommand.PlayerDisconnected(folder));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, folder).status()).isEqualTo("FOLDED");
    }

    @Test
    void givenAllInPlayerWhoDisconnects_whenBuildingPublicView_thenDisconnectedWinsOverAllIn() {
        Room room = ViewsTestData.buildUnevenStacksAllIn();
        room = ViewsTestData.handle(room, new RoomCommand.PlayerDisconnected("bob"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, "bob").status()).isEqualTo("DISCONNECTED");
        assertThat(playerState(view, "alice").status()).isEqualTo("ALL_IN");
    }

    @Test
    void givenOutPlayerWhoDisconnects_whenBuildingPublicView_thenOutWins() {
        Room room = ViewsTestData.buildSecondHandWithBobOut();
        room = ViewsTestData.handle(room, new RoomCommand.PlayerDisconnected("bob"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, "bob").status()).isEqualTo("OUT");
        assertThat(playerState(view, "bob").holeCards()).isNull();
        assertThat(view.handNumber()).isEqualTo(2);
    }

    @Test
    void givenOnlyOneConnectedContender_whenBuildingPublicView_thenClaimWinIsAvailableToThem() {
        Room room = buildStartedGame(deck(""), "bob");
        room = ViewsTestData.handle(room, new RoomCommand.PlayerDisconnected("bob"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.claimWinAvailable()).isTrue();
        assertThat(view.claimWinPlayerName()).isEqualTo("alice");
    }

    @Test
    void givenLiveHandAndFoldedPlayer_whenBuildingPublicView_thenBestHandIsOmitted() {
        Room live = buildStartedGame(deck(""), "bob", "carol");
        PublicGameStateResponse liveView = Views.publicView(live, LATER);
        assertThat(liveView.players()).extracting(PlayerState::bestHand).containsOnlyNulls();
        assertThat(toJson(liveView).path("players").get(0).path("bestHand").isNull()).isTrue();

        String folder = game(live).currentPlayer().orElseThrow().name();
        Room settled = ViewsTestData.act(live, folder, PlayerAction.FOLD);
        while (!game(settled).handSettled()) {
            settled = ViewsTestData.callOrCheck(settled);
        }
        PublicGameStateResponse settledView = Views.publicView(settled, LATER);
        assertThat(playerState(settledView, folder).bestHand()).isNull();
    }

    @Test
    void givenHeadsUpHand_whenBuildingPublicView_thenTheSmallBlindIsTheOnlyDealer() {
        Room room = buildStartedGame(deck(""), "bob");

        PublicGameStateResponse view = Views.publicView(room, LATER);

        PlayerState smallBlind = view.players().stream().filter(PlayerState::isSmallBlind).findFirst().orElseThrow();
        assertThat(view.players()).filteredOn(PlayerState::isDealer).containsExactly(smallBlind);
        assertThat(view.players()).filteredOn(PlayerState::isBigBlind).hasSize(1);
    }

    @Test
    void givenFlopDealt_whenBuildingPublicView_thenTheBoardShowsThreeCardsAndTheBlindFlagsStay() {
        Room room = buildStartedGame(deck("2S 3S 4S 5S 6S 7S AH KH QH"), "bob", "carol");
        room = ViewsTestData.playOutStreet(room);

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.phase()).isEqualTo(GamePhase.FLOP);
        assertThat(view.communityCards()).containsExactly("AH", "KH", "QH");
        assertThat(view.players()).filteredOn(PlayerState::isSmallBlind).hasSize(1);
        assertThat(view.players()).filteredOn(PlayerState::isBigBlind).hasSize(1);
        assertThat(view.stateRevision()).isEqualTo(game(room).stateRevision());
    }

    @Test
    void givenPlayerWhoLeftMidHand_whenBuildingPublicView_thenTheViewStillBuildsWithoutThem() {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        room = ViewsTestData.handle(room, new RoomCommand.LeaveRoom("alice"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.players()).extracting(PlayerState::name).containsExactly("bob", "carol");
        assertThat(view.currentPlayerName()).isEqualTo("bob");
        assertThat(view.players()).filteredOn(PlayerState::isDealer).extracting(PlayerState::name).containsExactly("bob");
        assertThat(view.players()).filteredOn(PlayerState::isSmallBlind).extracting(PlayerState::name)
                .containsExactly("carol");
        assertThat(view.players()).filteredOn(PlayerState::isBigBlind).isEmpty();
    }

    @Test
    void givenTiedShowdown_whenBuildingPublicView_thenEveryWinnerHasTheSameAward() {
        Room room = buildStartedGame(deck("AS KD AH KC 2C 7D 9H JS 4D"), "bob");
        room = ViewsTestData.runOut(ViewsTestData.goAllIn(room));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.winners()).containsExactly("alice", "bob");
        assertThat(view.winningsPerPlayer()).isEqualTo(200);
        assertThat(playerState(view, "alice").chipsWon()).isEqualTo(200);
        assertThat(playerState(view, "bob").chipsWon()).isEqualTo(200);
    }

    @Test
    void givenPotThatDoesNotSplitEvenly_whenBuildingPublicView_thenAwardsDifferAndNothingIsCarriedOver() {
        Room room = buildStartedGame(deck("AS KD AH KC 2C 3D 7C 8D 10H JS 4S"), "bob", "carol");
        room = ViewsTestData.act(room, "bob", PlayerAction.CALL);
        room = ViewsTestData.act(room, "carol", PlayerAction.FOLD);
        while (!game(room).handSettled()) {
            room = ViewsTestData.callOrCheck(room);
        }

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.winners()).containsExactly("alice", "bob");
        assertThat(view.winningsPerPlayer()).isNull();
        assertThat(playerState(view, "alice").chipsWon()).isEqualTo(13);
        assertThat(playerState(view, "bob").chipsWon()).isEqualTo(12);
        assertThat(view.carryOverAmount()).isZero();
        assertThat(playerState(view, "carol").holeCards()).isNull();
    }

    @Test
    void givenAllInShowdown_whenBuildingPublicView_thenAllInPlayersKeepTheirStatusAndThePotIsPaidOut() {
        PublicGameStateResponse view = Views.publicView(ViewsTestData.buildUnevenStacksShowdown(), LATER);

        assertThat(view.players()).extracting(PlayerState::status).containsOnly("ALL_IN");
        assertThat(view.pot()).isZero();
        assertThat(view.players()).extracting(PlayerState::chips).containsExactly(5, 10, 585);
    }

    @Test
    void givenOutPlayer_whenAContestedShowdownSettles_thenTheirCardsStayHidden() {
        Room room = ViewsTestData.buildSecondHandWithBobOut();
        while (!game(room).handSettled()) {
            room = ViewsTestData.callOrCheck(room);
        }

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, "bob").status()).isEqualTo("OUT");
        assertThat(playerState(view, "bob").holeCards()).isNull();
        assertThat(playerState(view, "alice").holeCards()).isEqualTo(holeCodes(room, "alice"));
    }

    @Test
    void givenSettledHand_whenPlayersReadyUp_thenOnlyTheReadyFlagsChange() {
        Room settled = ViewsTestData.buildUnevenStacksShowdown();
        Room ready = ViewsTestData.handle(settled, new RoomCommand.PlayerReady("alice"));

        PublicGameStateResponse before = Views.publicView(settled, LATER);
        PublicGameStateResponse after = Views.publicView(ready, LATER);

        assertThat(playerState(after, "alice").isReadyForNextHand()).isTrue();
        assertThat(playerState(before, "alice").isReadyForNextHand()).isFalse();
        assertThat(after.winners()).isEqualTo(before.winners());
        assertThat(after.players()).extracting(PlayerState::chipsWon)
                .isEqualTo(before.players().stream().map(PlayerState::chipsWon).toList());
        assertThat(after.players()).extracting(PlayerState::handRank)
                .isEqualTo(before.players().stream().map(PlayerState::handRank).toList());
        assertThat(after.players()).extracting(PlayerState::holeCards)
                .isEqualTo(before.players().stream().map(PlayerState::holeCards).toList());
    }

    @Test
    void givenForfeitDuringTheCountdownAfterAContestedShowdown_whenBuildingPublicView_thenOnlyTheWinnersCardsShow() {
        Room room = buildStartedGame(deck("AS AH 2S 7H 3C 8D 9H JC 4D"), "bob");
        while (!game(room).handSettled()) {
            room = ViewsTestData.callOrCheck(room);
        }
        room = ViewsTestData.handle(room, new RoomCommand.PlayerDisconnected("bob"));
        PublicGameStateResponse beforeClaim = Views.publicView(room, LATER);
        room = ViewsTestData.handle(room, new RoomCommand.ClaimWin("alice"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(beforeClaim.claimWinAvailable()).isTrue();
        assertThat(beforeClaim.claimWinPlayerName()).isEqualTo("alice");
        assertThat(beforeClaim.isReadyCountdownActive()).isTrue();
        assertThat(beforeClaim.readyCountdownDeadlineEpochMs()).isNotNull();
        assertThat(view.gameEnd().isForfeit()).isTrue();
        assertThat(playerState(view, "alice").holeCards()).containsExactly("AS", "AH");
        assertThat(playerState(view, "bob").holeCards()).isNull();
        assertThat(toJson(view).toString()).doesNotContain(quoted(holeCodes(room, "bob")));
    }

    @Test
    void givenTwoRooms_whenBuildingTheirPublicViews_thenEachShowsOnlyItsOwnHand() {
        Room live = buildStartedGame(deck(""), "bob");
        Room showdown = ViewsTestData.buildUnevenStacksShowdown();

        PublicGameStateResponse showdownView = Views.publicView(showdown, LATER);
        PublicGameStateResponse liveView = Views.publicView(live, LATER);

        assertThat(showdownView.winners()).containsExactly("bob", "carol");
        assertThat(showdownView.players()).extracting(PlayerState::holeCards).doesNotContainNull();
        assertThat(liveView.winners()).isNull();
        assertThat(liveView.players()).extracting(PlayerState::holeCards).containsOnlyNulls();
        assertThat(liveView.players()).extracting(PlayerState::name).containsExactly("alice", "bob");
    }

    @Test
    void givenGameWonByForfeit_whenBuildingPublicView_thenItShowsTheFinalResultAndNoCards() {
        Room room = ViewsTestData.buildForfeitedGame();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        PublicGameStateResponse.GameEnd end = view.gameEnd();
        assertThat(view.maxPlayers()).isEqualTo(10);
        assertThat(view.serverTimeEpochMs()).isEqualTo(LATER.toEpochMilli());
        assertThat(end.winner()).isEqualTo("alice");
        assertThat(end.winnerChips()).isEqualTo(ViewsTestData.player(room, "alice").chips());
        assertThat(end.isForfeit()).isTrue();
        assertThat(end.abandoned()).isFalse();
        assertThat(end.reason()).isEqualTo("DISCONNECTED");
        assertThat(end.forfeitedPlayers()).containsExactly("bob");
        assertThat(end.message()).isEqualTo("alice wins the game with " + end.winnerChips() + " chips!");
        assertThat(view.winners()).containsExactly("alice");
        assertThat(playerState(view, "alice").isWinner()).isTrue();
        assertThat(playerState(view, "bob").isWinner()).isFalse();
        assertThat(view.readyGateState()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(view.currentPlayerName()).isNull();
        assertThat(view.legalActions()).isEmpty();
        assertThat(view.claimWinAvailable()).isFalse();
        assertThat(view.players()).extracting(PlayerState::bestHand).containsExactly(List.of(), List.of());
        assertThat(view.players()).extracting(PlayerState::holeCards).containsOnlyNulls();
        String json = toJson(view).toString();
        assertThat(json).doesNotContain(quoted(holeCodes(room, "alice"))).doesNotContain(quoted(holeCodes(room, "bob")));
    }

    @Test
    void givenGameWonAtAShowdown_whenBuildingPublicView_thenTheContestedCardsAreRevealed() {
        Room room = ViewsTestData.buildChipLeaderWin();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(view.gameEnd().winner()).isEqualTo("alice");
        assertThat(view.gameEnd().winnerChips()).isEqualTo(400);
        assertThat(view.gameEnd().isForfeit()).isFalse();
        assertThat(view.gameEnd().message()).isEqualTo("alice wins the game with 400 chips!");
        assertThat(playerState(view, "alice").holeCards()).isEqualTo(holeCodes(room, "alice"))
                .containsExactly("AS", "AH");
        assertThat(playerState(view, "bob").holeCards()).isEqualTo(holeCodes(room, "bob"))
                .containsExactly("2S", "7H");
        assertThat(playerState(view, "alice").bestHand()).hasSize(5);
        assertThat(playerState(view, "alice").isWinner()).isTrue();
        assertThat(playerState(view, "alice").chipsWon()).isNull();
        assertThat(view.readyGateState()).isEqualTo(ReadyGateState.CLOSED);
    }

    @Test
    void givenAbandonedGame_whenBuildingPublicView_thenItHasNoWinnerAndHidesEveryCard() {
        Room room = ViewsTestData.buildAbandonedGame();

        PublicGameStateResponse view = Views.publicView(room, LATER);

        PublicGameStateResponse.GameEnd end = view.gameEnd();
        assertThat(end.abandoned()).isTrue();
        assertThat(end.winner()).isNull();
        assertThat(end.winnerChips()).isNull();
        assertThat(end.reason()).isEqualTo("INACTIVITY");
        assertThat(end.message()).isEqualTo("Game abandoned due to inactivity.");
        assertThat(view.winners()).isEmpty();
        assertThat(view.players()).extracting(PlayerState::isWinner).containsOnly(false);
        assertThat(view.players()).extracting(PlayerState::chipsWon).containsOnlyNulls();
        assertThat(view.players()).extracting(PlayerState::handRank).containsOnlyNulls();
        assertThat(view.players()).extracting(PlayerState::bestHand).containsExactly(List.of(), List.of(), List.of());
        assertThat(view.players()).extracting(PlayerState::holeCards).containsOnlyNulls();
        assertThat(view.readyGateState()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(view.isReadyCountdownActive()).isFalse();
        assertThat(view.readyCountdownDeadlineEpochMs()).isNull();
        // The earlier showdown's cards must not leak into the abandoned view.
        String json = toJson(view).toString();
        for (String name : List.of("alice", "bob", "carol")) {
            assertThat(json).doesNotContain(quoted(holeCodes(room, name)));
        }
    }

    @Test
    void givenFinishedGame_whenWinnerLeavesDuringReview_thenStatusStaysActive() {
        Room room = ViewsTestData.handle(ViewsTestData.buildForfeitedGame(), new RoomCommand.LeaveRoom("alice"));

        PublicGameStateResponse view = Views.publicView(room, LATER);

        assertThat(playerState(view, "alice").status()).isEqualTo("ACTIVE");
    }

    @Test
    void givenViews_whenChangingTheirLists_thenEveryListRefusesChanges() {
        PublicGameStateResponse settled = Views.publicView(ViewsTestData.buildUnevenStacksShowdown(), LATER);
        PublicGameStateResponse live = Views.publicView(buildStartedGame(deck(""), "bob"), LATER);
        PublicGameStateResponse forfeited = Views.publicView(ViewsTestData.buildForfeitedGame(), LATER);

        assertUnmodifiable(settled.pots());
        assertUnmodifiable(settled.communityCards());
        assertUnmodifiable(settled.players());
        assertUnmodifiable(settled.winners());
        assertUnmodifiable(settled.players().getFirst().bestHand());
        assertUnmodifiable(settled.players().getFirst().holeCards());
        assertUnmodifiable(live.legalActions());
        assertUnmodifiable(forfeited.gameEnd().forfeitedPlayers());
    }

    @Test
    void givenLobby_whenBuildingPublicView_thenItIsRefused() {
        Room lobby = ViewsTestData.buildLobbyOf("bob");

        assertThatThrownBy(() -> Views.publicView(lobby, LATER)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void givenLiveHand_whenSerializingThePublicView_thenTheKeysAreTheOnesTheFrontendReads() {
        JsonNode live = toJson(Views.publicView(buildStartedGame(deck(""), "bob"), LATER));

        assertThat(fieldNames(live)).containsExactly("maxPlayers", "pot", "pots", "uncalledAmount", "phase",
                "currentBet", "communityCards", "players", "currentPlayerName", "currentPlayerId", "winners",
                "winningsPerPlayer", "isAutoAdvancing", "autoAdvanceMessage", "isReadyCountdownActive",
                "readyCountdownDeadlineEpochMs", "claimWinAvailable", "claimWinPlayerName", "handSettled",
                "carryOverAmount", "legalActions", "minimumBetAmount", "minimumRaiseAmount", "handNumber",
                "readyGateState", "serverTimeEpochMs", "stateRevision", "turnDeadlineEpochMs",
                "inactivityDeadlineEpochMs");
        assertThat(fieldNames(live.path("players").get(0))).containsExactly("id", "name", "chips", "currentBet",
                "status", "isAllIn", "isCurrentPlayer", "hasFolded", "isSmallBlind", "isBigBlind", "isDealer",
                "handRank", "bestHand", "isWinner", "chipsWon", "holeCards", "disconnectDeadlineEpochMs",
                "isReadyForNextHand");
        assertThat(live.path("phase").asString()).isEqualTo("PRE_FLOP");
        assertThat(live.path("readyGateState").asString()).isEqualTo("CLOSED");
        assertThat(live.path("legalActions").get(0).asString()).isEqualTo("FOLD");
    }

    @Test
    void givenFinishedGames_whenSerializingThePublicView_thenTheGameEndKeysFollowTheFrontendContract() {
        JsonNode forfeit = toJson(Views.publicView(ViewsTestData.buildForfeitedGame(), LATER));
        JsonNode abandoned = toJson(Views.publicView(ViewsTestData.buildAbandonedGame(), LATER));
        JsonNode chipLeader = toJson(Views.publicView(ViewsTestData.buildChipLeaderWin(), LATER));

        assertThat(fieldNames(forfeit.path("gameEnd"))).containsExactly("winner", "winnerChips", "isForfeit",
                "reason", "forfeitedPlayers", "message");
        assertThat(fieldNames(abandoned.path("gameEnd"))).containsExactly("winner", "isForfeit", "abandoned",
                "reason", "message");
        assertThat(fieldNames(chipLeader.path("gameEnd"))).containsExactly("winner", "winnerChips", "isForfeit",
                "message");
        assertThat(chipLeader.path("gameEnd").has("reason")).isFalse();
        assertThat(abandoned.path("gameEnd").path("winner").isNull()).isTrue();
        assertThat(abandoned.has("inactivityDeadlineEpochMs")).isFalse();
        assertThat(forfeit.has("inactivityDeadlineEpochMs")).isFalse();
        assertThat(chipLeader.has("inactivityDeadlineEpochMs")).isFalse();
    }

    private static PlayerState playerState(PublicGameStateResponse view, String name) {
        return view.players().stream().filter(player -> player.name().equals(name)).findFirst().orElseThrow();
    }

    // "AS" with its quotes, so a code is only found as a whole JSON string; assertj needs the values one by one.
    private static String[] quoted(List<String> codes) {
        return codes.stream().map(code -> "\"" + code + "\"").toArray(String[]::new);
    }

    private static void assertUnmodifiable(List<?> list) {
        assertThatThrownBy(list::clear).isInstanceOf(UnsupportedOperationException.class);
    }
}
