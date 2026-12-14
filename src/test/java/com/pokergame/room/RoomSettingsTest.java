package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RoomSettingsTest {

    @Test
    void givenSettingsBreakingAGameRule_whenBuildingSettings_thenBuilt() {
        RoomSettings broken = new RoomSettings("Name", 1, 0, 1, 0, Optional.empty());

        assertThat(broken.maxPlayers()).isEqualTo(1);
    }

    @Test
    void givenBlankRoomName_whenBuildingSettings_thenBuilt() {
        RoomSettings blank = new RoomSettings(" ", 6, 5, 10, 200, Optional.empty());

        assertThat(blank.roomName()).isBlank();
    }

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
