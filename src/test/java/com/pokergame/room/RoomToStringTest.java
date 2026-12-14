package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RoomToStringTest {

    @Test
    void givenRoomInGame_whenPrinting_thenNoSecretsAppear() {
        Room room = RoomTestData.everyPartFilled(List.of());

        String text = room.toString();

        assertThat(text).contains("room-1", "Friday Night", "alice", "bob");
        assertThat(text).doesNotContain(RoomTestData.PASSWORD_HASH)
                .doesNotContain(RoomTestData.ALICE_MEMBERSHIP_ID)
                .doesNotContain(RoomTestData.BOB_MEMBERSHIP_ID);
        // The sample board is empty, so any card in the text came from a hand or the deck.
        assertThat(text).doesNotContain("Card[");
    }

    @Test
    void givenRecordsHoldingSecrets_whenPrinting_thenEachHidesIt() {
        Room room = RoomTestData.everyPartFilled(List.of());
        Player alice = room.game().orElseThrow().players().getFirst();
        Member bob = room.members().get(1);

        assertThat(RoomTestData.createCommand().toString()).doesNotContain(RoomTestData.PASSWORD_HASH)
                .doesNotContain(RoomTestData.ALICE_MEMBERSHIP_ID);
        assertThat(room.config().toString()).doesNotContain(RoomTestData.PASSWORD_HASH).contains("<set>");
        assertThat(bob.toString()).contains("bob").doesNotContain(RoomTestData.BOB_MEMBERSHIP_ID);
        assertThat(alice.toString())
                .doesNotContain(alice.holeCards().getFirst().toString())
                .doesNotContain(alice.bestHand().getFirst().toString());
        assertThat(room.game().orElseThrow().deck().toString()).doesNotContain("Card[");
        assertThat(new RoomCommand.JoinRoom("carol", "membership-carol", true).toString())
                .doesNotContain("membership-carol");
        assertThat(new DomainEvent.MembershipEnded("bob", RoomTestData.BOB_MEMBERSHIP_ID).toString())
                .doesNotContain(RoomTestData.BOB_MEMBERSHIP_ID);
        assertThat(new DomainEvent.PlayerNotice("bob", RoomTestData.BOB_MEMBERSHIP_ID, "You're all in.").toString())
                .doesNotContain(RoomTestData.BOB_MEMBERSHIP_ID);
    }

    @Test
    void givenBoardCard_whenPrintingRoom_thenCardAppears() {
        Card ace = new Card(Rank.ACE, Suit.SPADES);

        String text = RoomTestData.everyPartFilled(List.of(ace)).toString();

        assertThat(text).contains(ace.toString());
    }

    @Test
    void givenNoPassword_whenPrintingRequest_thenSaysNone() {
        CreateRoom open = new CreateRoom("r", "alice", "m",
                new RoomSettings("Open", 6, 5, 10, 200, Optional.empty()));

        assertThat(open.toString()).contains("<none>");
    }
}
