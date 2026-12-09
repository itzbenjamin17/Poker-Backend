package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class GameTest {

    @Test
    void givenTwoPlayersNamedAliceInDifferentCase_whenBuildingGame_thenThrows() {
        Game game = RoomTestData.game(Optional.empty());
        List<Player> clash = List.of(player("alice"), player("ALICE"));

        assertThatThrownBy(() -> withPlayers(game, clash))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate player");
    }

    private static Player player(String name) {
        return new Player(name, 100, 0, false, false, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    private static Game withPlayers(Game g, List<Player> players) {
        return new Game(g.handNumber(), g.stateRevision(), g.phase(), players, g.seating(), g.deck(),
                g.communityCards(), g.pot(), g.carryOverPot(), g.handContributions(), g.betting(), g.readyGate(),
                g.lastHandPayout(), g.finalPotSettled(), g.disconnectedPause(), g.gameEnd());
    }
}
