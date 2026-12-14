package com.pokergame.views;

import static com.pokergame.views.ViewsTestData.buildStartedGame;
import static com.pokergame.views.ViewsTestData.deck;
import static com.pokergame.views.ViewsTestData.fieldNames;
import static com.pokergame.views.ViewsTestData.game;
import static com.pokergame.views.ViewsTestData.holeCodes;
import static com.pokergame.views.ViewsTestData.toJson;
import static com.pokergame.views.ViewsTestData.undealtCodes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.PlayerAction;
import com.pokergame.room.Room;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("unit")
class ViewsPrivateTest {

    @Test
    void givenLiveHand_whenBuildingPrivateView_thenItHasOnlyThatPlayersCards() {
        Room room = buildStartedGame(deck("AS KD 10H 2C"), "bob", "carol");

        PrivatePlayerState alice = Views.privateView(room, "alice");

        assertThat(alice.playerId()).isEqualTo("alice");
        assertThat(alice.handNumber()).isEqualTo(1);
        assertThat(alice.holeCards()).containsExactly("AS", "KD");
        assertThat(Views.privateView(room, "bob").holeCards()).containsExactly("10H", "2C");
    }

    @Test
    void givenLiveHand_whenSerializingAPrivateView_thenNoOtherPlayersCardAndNoDeckCardAppears() {
        Room room = buildStartedGame(deck(""), "bob", "carol");

        JsonNode json = toJson(Views.privateView(room, "alice"));

        assertThat(fieldNames(json)).containsExactly("playerId", "handNumber", "holeCards");
        String text = json.toString();
        for (String code : concat(holeCodes(room, "bob"), holeCodes(room, "carol"), undealtCodes(room))) {
            assertThat(text).doesNotContain("\"" + code + "\"");
        }
    }

    @Test
    void givenTenPlayers_whenBuildingEveryPrivateView_thenEveryRankAndSuitHasItsCompactCode() {
        String dealt = "AS KH QD JC 10S 9H 8D 7C 6S 5H 4D 3C 2S 2H 3D 4C 5S 6H 7D 8C";
        List<String> joiners = List.of("bob", "carol", "dave", "erin", "frank", "gina", "hank", "ivy", "jill");
        Room room = buildStartedGame(deck(dealt), joiners.toArray(String[]::new));

        List<String> codes = new ArrayList<>();
        for (String name : concat(List.of("alice"), joiners)) {
            codes.addAll(Views.privateView(room, name).holeCards());
        }

        assertThat(codes).containsExactlyInAnyOrder(dealt.split(" "));
    }

    @Test
    void givenSecondHand_whenBuildingPrivateView_thenItCarriesTheHandNumberAndTheNewCards() {
        Room room = ViewsTestData.buildUnevenStacksAllIn();

        assertThat(Views.privateView(room, "alice").handNumber()).isEqualTo(2);
        assertThat(Views.privateView(room, "alice").holeCards()).containsExactly("2S", "3H");
        assertThat(Views.privateView(room, "carol").holeCards()).containsExactly("AS", "AH");
    }

    @Test
    void givenPlayerWhoFolded_whenBuildingPrivateView_thenTheyStillSeeTheirOwnCards() {
        Room room = buildStartedGame(deck("2C 3D AS KD"), "bob", "carol");
        String folder = game(room).currentPlayer().orElseThrow().name();
        room = ViewsTestData.act(room, folder, PlayerAction.FOLD);

        assertThat(ViewsTestData.player(room, folder).folded()).isTrue();
        assertThat(Views.privateView(room, folder).holeCards()).containsExactly("AS", "KD");
    }

    @Test
    void givenEliminatedPlayer_whenBuildingPrivateView_thenTheirCardsAreEmpty() {
        Room room = ViewsTestData.buildSecondHandWithBobOut();

        PrivatePlayerState bob = Views.privateView(room, "bob");

        assertThat(bob.holeCards()).isEmpty();
        assertThat(bob.handNumber()).isEqualTo(2);
    }

    @Test
    void givenPrivateView_whenChangingItsCards_thenTheListRefusesChanges() {
        Room room = buildStartedGame(deck(""), "bob");

        List<String> cards = Views.privateView(room, "alice").holeCards();

        assertThatThrownBy(cards::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void givenNoGameOrNoSuchPlayer_whenBuildingPrivateView_thenItIsRefused() {
        Room lobby = ViewsTestData.buildLobbyOf("bob");
        Room started = buildStartedGame(deck(""), "bob");

        assertThatThrownBy(() -> Views.privateView(lobby, "alice")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Views.privateView(started, "mallory")).isInstanceOf(IllegalArgumentException.class);
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists) {
        List<String> all = new ArrayList<>();
        for (List<String> list : lists) {
            all.addAll(list);
        }
        return all;
    }
}
