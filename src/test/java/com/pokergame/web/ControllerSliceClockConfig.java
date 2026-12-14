package com.pokergame.web;

import com.pokergame.testutil.MutableClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Gives the controller ITs a {@link MutableClock} that wins over the system clock, so a lobby's inactivity deadline
 * or a rate-limit window can be crossed by moving the clock instead of waiting. It starts at the real time, because
 * the room timers run on the real scheduler and would fire at once for a time in the past.
 */
@TestConfiguration(proxyBeanMethods = false)
class ControllerSliceClockConfig {

    @Bean
    @Primary
    MutableClock controllerSliceClock() {
        return new MutableClock(System.currentTimeMillis());
    }
}
