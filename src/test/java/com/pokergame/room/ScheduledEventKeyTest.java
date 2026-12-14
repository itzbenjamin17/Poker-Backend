package com.pokergame.room;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class ScheduledEventKeyTest {

    @Test
    void givenDisconnectGraceWithoutPlayer_whenBuildingKey_thenThrows() {
        assertThatThrownBy(() -> new ScheduledEventKey(ScheduledEventType.DISCONNECT_GRACE, Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(value = ScheduledEventType.class, names = "DISCONNECT_GRACE", mode = EnumSource.Mode.EXCLUDE)
    void givenAnyOtherTypeWithPlayer_whenBuildingKey_thenThrows(ScheduledEventType type) {
        assertThatThrownBy(() -> new ScheduledEventKey(type, Optional.of("alice")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void givenNonPositiveTimerVersion_whenBuildingScheduledEvent_thenThrows(long timerVersion) {
        assertThatThrownBy(() -> new ScheduledEvent(
                ScheduledEventType.TURN_TIMEOUT, RoomTestData.NOW, timerVersion, Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timerVersion");
    }
}
