package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class GameTest {

    @Test
    void givenTwoPlayersNamedAliceInDifferentCase_whenBuildingGame_thenThrows() {
        Game game = RoomTestData.game();
        List<Player> clash = List.of(RoomTestData.player("alice"), RoomTestData.player("ALICE"));

        assertThatThrownBy(() -> new Game(game.handNumber(), game.stateRevision(), game.stage(), clash,
                game.seating(), game.deck(), game.communityCards(), game.pot(), game.carryOverPot(),
                game.handContributions(), game.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate player");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void givenInvalidHandNumber_whenBuildingGame_thenThrows(long handNumber) {
        Game g = RoomTestData.game();

        assertThatThrownBy(() -> new Game(handNumber, g.stateRevision(), g.stage(), g.players(), g.seating(),
                g.deck(), g.communityCards(), g.pot(), g.carryOverPot(), g.handContributions(), g.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("handNumber");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void givenInvalidStateRevision_whenBuildingGame_thenThrows(long stateRevision) {
        Game g = RoomTestData.game();

        assertThatThrownBy(() -> new Game(g.handNumber(), stateRevision, g.stage(), g.players(), g.seating(),
                g.deck(), g.communityCards(), g.pot(), g.carryOverPot(), g.handContributions(), g.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stateRevision");
    }

    @Test
    void givenNegativePotOrCarryOver_whenBuildingGame_thenThrows() {
        Game g = RoomTestData.game();

        assertThatThrownBy(() -> new Game(g.handNumber(), g.stateRevision(), g.stage(), g.players(), g.seating(),
                g.deck(), g.communityCards(), -1, g.carryOverPot(), g.handContributions(), g.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Pot amounts");
        assertThatThrownBy(() -> new Game(g.handNumber(), g.stateRevision(), g.stage(), g.players(), g.seating(),
                g.deck(), g.communityCards(), g.pot(), -1, g.handContributions(), g.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Pot amounts");
    }

    @Test
    void givenCurrentPlayerNotInGame_whenBuildingGame_thenThrows() {
        Game g = RoomTestData.game();
        Stage turnToOutsider = new Stage.TurnToAct(GamePhase.PRE_FLOP, "mallory");

        assertThatThrownBy(() -> new Game(g.handNumber(), g.stateRevision(), turnToOutsider, g.players(),
                g.seating(), g.deck(), g.communityCards(), g.pot(), g.carryOverPot(), g.handContributions(),
                g.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Current player is not in the game");
    }

    @Test
    void givenReadyPlayerNotInGame_whenBuildingGame_thenThrows() {
        Game g = RoomTestData.game();
        HandPayout payout = new HandPayout(Map.of("alice", 10), Map.of(), Set.of("alice"), 1, true);
        Stage betweenWithOutsider = new Stage.BetweenHands(payout, ReadyGateState.COUNTING_DOWN, Set.of("mallory"));

        assertThatThrownBy(() -> new Game(g.handNumber(), g.stateRevision(), betweenWithOutsider, g.players(),
                g.seating(), g.deck(), g.communityCards(), g.pot(), g.carryOverPot(), g.handContributions(),
                g.betting()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ready player is not in the game");
    }
}
