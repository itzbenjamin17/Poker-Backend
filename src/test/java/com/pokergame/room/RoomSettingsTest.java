package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RoomSettingsTest {

    @Test
    void givenNullRoomName_whenBuildingSettings_thenThrows() {
        assertThatThrownBy(() -> new RoomSettings(null, 6, 5, 10, 200, Optional.empty()))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void givenNullPasswordHolder_whenBuildingSettings_thenThrows() {
        assertThatThrownBy(() -> new RoomSettings("Name", 6, 5, 10, 200, null))
                .isInstanceOf(NullPointerException.class);
    }
}
