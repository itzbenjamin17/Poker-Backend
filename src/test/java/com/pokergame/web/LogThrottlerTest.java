package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class LogThrottlerTest {

    @Test
    void givenAKeyLoggedNow_whenAskedAgainInsideItsWindow_thenNotLogged() {
        LogThrottler throttler = new LogThrottler(60_000L);

        assertThat(throttler.shouldLog("10.0.0.1:/a")).isTrue();
        assertThat(throttler.shouldLog("10.0.0.1:/a")).isFalse();
    }

    @Test
    void givenMoreKeysThanTheCapWithTheirWindowsPassed_whenANewKeyIsLogged_thenTheOldKeysAreForgotten()
            throws InterruptedException {
        LogThrottler throttler = new LogThrottler(1L);
        for (int i = 0; i <= LogThrottler.KEY_CAP; i++) {
            throttler.shouldLog("10.0.0.1:/probe-" + i);
        }
        Thread.sleep(5);

        assertThat(throttler.shouldLog("10.0.0.1:/new")).isTrue();

        assertThat(throttler.getKeyCount()).isEqualTo(1);
    }

    @Test
    void givenMoreKeysThanTheCapStillInsideTheirWindows_whenANewKeyIsLogged_thenTheyAreKept() {
        LogThrottler throttler = new LogThrottler(60_000L);
        for (int i = 0; i <= LogThrottler.KEY_CAP; i++) {
            throttler.shouldLog("10.0.0.1:/probe-" + i);
        }

        throttler.shouldLog("10.0.0.1:/new");

        assertThat(throttler.getKeyCount()).isEqualTo(LogThrottler.KEY_CAP + 2);
    }
}
