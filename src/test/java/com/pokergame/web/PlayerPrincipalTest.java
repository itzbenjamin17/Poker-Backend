package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.runtime.Caller;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link PlayerPrincipal}. */
@Tag("unit")
@DisplayName("PlayerPrincipal")
class PlayerPrincipalTest {

    private static final String ROOM_ID = "room-123";
    private static final String WRONG_ROOM = "Token is not valid for this room.";

    @Test
    @DisplayName("getName() joins player, room and membership with colons")
    void givenPlayerPrincipal_whenConstructed_thenNameFormatAndMembershipIdMatch() {
        PlayerPrincipal principal = new PlayerPrincipal("Alice", "room-1", "mem-1");

        assertThat(principal.membershipId()).isEqualTo("mem-1");
        assertThat(principal.getName()).isEqualTo("Alice:room-1:mem-1");
    }

    @Test
    @DisplayName("assertBoundTo - matching room does not throw")
    void givenMatchingRoomId_whenAssertingBoundTo_thenDoesNotThrow() {
        PlayerPrincipal principal = new PlayerPrincipal("Player1", ROOM_ID, "mem-1");

        assertThatCode(() -> principal.assertBoundTo(ROOM_ID, WRONG_ROOM)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("assertBoundTo - mismatched room throws")
    void givenMismatchedRoomId_whenAssertingBoundTo_thenThrowsUnauthorisedActionException() {
        PlayerPrincipal principal = new PlayerPrincipal("Player1", "other-room", "mem-1");

        assertThatThrownBy(() -> principal.assertBoundTo(ROOM_ID, WRONG_ROOM))
                .isInstanceOf(UnauthorisedActionException.class)
                .hasMessage(WRONG_ROOM);
    }

    @Test
    void givenPrincipal_whenTurnedIntoACaller_thenItCarriesTheSameNameRoomAndMembership() {
        PlayerPrincipal principal = new PlayerPrincipal("Alice", ROOM_ID, "mem-1");

        assertThat(principal.toCaller()).isEqualTo(new Caller.Player("Alice", ROOM_ID, "mem-1"));
    }

    @Test
    void givenPrincipal_whenPrinted_thenTheMembershipIdIsHidden() {
        assertThat(new PlayerPrincipal("Alice", ROOM_ID, "mem-secret").toString()).doesNotContain("mem-secret");
    }
}
