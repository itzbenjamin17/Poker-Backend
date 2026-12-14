package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RoomConfigTest {

    @Test
    void givenSettingsBreakingAGameRule_whenBuildingConfig_thenThrows() {
        RoomSettings broken = new RoomSettings("Name", 1, 5, 10, 200, Optional.empty());

        assertThatThrownBy(() -> new RoomConfig(broken, RoomTestData.NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void givenBlankRoomName_whenBuildingConfig_thenThrows() {
        RoomSettings blank = new RoomSettings(" ", 6, 5, 10, 200, Optional.empty());

        assertThatThrownBy(() -> new RoomConfig(blank, RoomTestData.NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Room name is required");
    }

    @Test
    void givenLargeSmallBlindNearIntegerMax_whenCheckingBigBlind_thenOverflowDoesNotAcceptSmallBigBlind() {
        RoomSettings overflow = new RoomSettings("Name", 6, Integer.MAX_VALUE / 2 + 10, 100, 1000, Optional.empty());

        assertThatThrownBy(() -> new RoomConfig(overflow, RoomTestData.NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("twice the small blind");
    }
}
