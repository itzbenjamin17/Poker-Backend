package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.testutil.MutableClock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class LogThrottlerTest {

    private final MutableClock clock = new MutableClock(1_700_000_000_000L);

    @Test
    void givenAKeyLoggedNow_whenAskedAgainInsideItsWindow_thenNotLogged() {
        LogThrottler throttler = new LogThrottler(60_000L, clock);

        assertThat(throttler.shouldLog("10.0.0.1:/a")).isTrue();
        clock.advanceByMillis(59_999L);
        assertThat(throttler.shouldLog("10.0.0.1:/a")).isFalse();
    }

    @Test
    void givenAKeyLoggedNow_whenItsWindowPasses_thenLoggedAgain() {
        LogThrottler throttler = new LogThrottler(60_000L, clock);
        assertThat(throttler.shouldLog("10.0.0.1:/a")).isTrue();

        clock.advanceByMillis(60_000L);

        assertThat(throttler.shouldLog("10.0.0.1:/a")).isTrue();
    }

    @Test
    void givenMoreKeysThanTheCapWithTheirWindowsPassed_whenANewKeyIsLogged_thenTheOldKeysAreForgotten() {
        LogThrottler throttler = new LogThrottler(5_000L, clock);
        for (int i = 0; i <= LogThrottler.KEY_CAP; i++) {
            throttler.shouldLog("10.0.0.1:/probe-" + i);
        }
        clock.advanceByMillis(5_000L);

        assertThat(throttler.shouldLog("10.0.0.1:/new")).isTrue();

        assertThat(throttler.getKeyCount()).isEqualTo(1);
    }

    @Test
    void givenMoreKeysThanTheCapStillInsideTheirWindows_whenANewKeyIsLogged_thenTheyAreKept() {
        LogThrottler throttler = new LogThrottler(60_000L, clock);
        for (int i = 0; i <= LogThrottler.KEY_CAP; i++) {
            throttler.shouldLog("10.0.0.1:/probe-" + i);
        }

        throttler.shouldLog("10.0.0.1:/new");

        assertThat(throttler.getKeyCount()).isEqualTo(LogThrottler.KEY_CAP + 2);
    }
}
