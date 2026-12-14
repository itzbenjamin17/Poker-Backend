package com.pokergame.runtime;

import com.pokergame.room.RoomTimings;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration for the runtime: the timing settings, the {@link RoomTimings} built from them, the clock and
 * the room lock.
 */
@Configuration
@EnableConfigurationProperties({ GameTimingProperties.class, RoomTimingProperties.class })
class RuntimeConfiguration {

    /** The UTC clock every deadline is measured with. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** The one lock per room every room change and read goes through (ADR-0007). */
    @Bean
    RoomLocks roomLocks() {
        return new RoomLocks();
    }

    /** The durations passed to the room with every command. */
    @Bean
    RoomTimings roomTimings(GameTimingProperties game, RoomTimingProperties room) {
        return new RoomTimings(
                Duration.ofMillis(game.gameEndDisplayDelayMs()),
                Duration.ofMillis(game.roundEndDisplayDelayMs()),
                Duration.ofMillis(game.readyCountdownMs()),
                Duration.ofMillis(game.turnAllowanceMs()),
                Duration.ofMillis(game.autoAdvanceStepDelayMs()),
                Duration.ofMillis(game.finalShowdownDisplayDelayMs()),
                Duration.ofMillis(game.gameInactivityAllowanceMs()),
                Duration.ofMillis(room.disconnectGracePeriodMs()),
                Duration.ofMillis(room.lobbyInactivityMs()));
    }
}
