package com.pokergame.web;

import static java.util.Objects.requireNonNull;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/** Lets a repeated log line through at most once per window for each key, so one client cannot flood the log. */
public class LogThrottler {
    // Past this many keys, the keys whose window has passed are forgotten, so a client that sends a new key each
    // time (such as a new path) cannot grow the map forever.
    static final int KEY_CAP = 10_000;

    private final long throttleMs;
    private final Clock clock;

    private final ConcurrentHashMap<String, Long> lastLoggedByKey = new ConcurrentHashMap<>();

    /**
     * Creates a throttler.
     *
     * @param throttleMs the minimum time between two log lines for the same key
     */
    public LogThrottler(long throttleMs) {
        this(throttleMs, Clock.systemUTC());
    }

    /**
     * Creates a throttler reading the current time from {@code clock}.
     *
     * @param throttleMs the minimum time between two log lines for the same key
     * @param clock      time source used to measure throttling windows
     * @throws NullPointerException if {@code clock} is null
     */
    LogThrottler(long throttleMs, Clock clock) {
        requireNonNull(clock, "clock must not be null");
        this.throttleMs = throttleMs;
        this.clock = clock;
    }

    /**
     * Tells whether a line for this key may be logged now, and if so starts a new window for it.
     *
     * @param key what the line is about, such as a client IP and path
     */
    public boolean shouldLog(String key) {
        long now = clock.millis();
        if (lastLoggedByKey.size() > KEY_CAP) {
            lastLoggedByKey.values().removeIf(loggedAt -> now - loggedAt >= throttleMs);
        }
        Long last = lastLoggedByKey.get(key);
        if (last == null || (now - last) >= throttleMs) {
            lastLoggedByKey.put(key, now);
            return true;
        }
        return false;
    }

    /** Returns how many keys are remembered. */
    int getKeyCount() {
        return lastLoggedByKey.size();
    }
}
