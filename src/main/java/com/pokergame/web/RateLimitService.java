package com.pokergame.web;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.EstimationProbe;
import io.github.bucket4j.TimeMeter;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Holds the rate-limit buckets: REST requests per client IP and path, wrong join passwords per client IP and room,
 * and STOMP {@code SEND} frames per player and room. REST limits are keyed by IP, never by player name, because a
 * typed name is free to change before a token exists.
 */
@Service
public class RateLimitService {
    /** REST requests allowed per IP and endpoint per {@link #REST_WINDOW}; generous enough for a shared network. */
    public static final int REST_CAPACITY = 20;
    /** Window over which {@link #REST_CAPACITY} refills, one request at a time. */
    public static final Duration REST_WINDOW = Duration.ofMinutes(1);
    /** Wrong join passwords allowed per IP and room per {@link #JOIN_PASSWORD_WINDOW}. */
    public static final int JOIN_PASSWORD_FAILURES = 10;
    /** Window over which {@link #JOIN_PASSWORD_FAILURES} refills, one attempt at a time. */
    public static final Duration JOIN_PASSWORD_WINDOW = Duration.ofMinutes(5);
    // Idle REST buckets have fully refilled by now, so evicting them never resets an active limit.
    private static final long REST_IDLE_EVICTION_MS = Duration.ofMinutes(10).toMillis();
    private static final long WS_IDLE_EVICTION_MS = Duration.ofMinutes(1).toMillis();
    // Refilled one token at a time, so a rejected client waits seconds rather than the whole window.
    private static final Bandwidth REST_LIMIT = Bandwidth.builder()
            .capacity(REST_CAPACITY)
            .refillGreedy(REST_CAPACITY, REST_WINDOW)
            .build();
    private static final Bandwidth JOIN_PASSWORD_LIMIT = Bandwidth.builder()
            .capacity(JOIN_PASSWORD_FAILURES)
            .refillGreedy(JOIN_PASSWORD_FAILURES, JOIN_PASSWORD_WINDOW)
            .build();
    private static final Bandwidth WS_LIMIT = Bandwidth.builder()
            .capacity(5)
            .refillGreedy(5, Duration.ofSeconds(1))
            .build();

    private final boolean enabled;
    private final Clock clock;

    private final TimeMeter timeMeter;
    private final ConcurrentMap<String, TrackedBucket> restBuckets = new ConcurrentHashMap<>();
    private final ConcurrentMap<WsKey, TrackedBucket> wsBuckets = new ConcurrentHashMap<>();

    /**
     * Creates the service.
     *
     * @param enabled whether any limit applies
     * @param clock   drives token refill and idle-bucket eviction
     */
    public RateLimitService(@Value("${poker.rate-limiting.enabled:true}") boolean enabled, Clock clock) {
        this.enabled = enabled;
        this.clock = clock;
        this.timeMeter = new ClockTimeMeter(clock);
    }

    /**
     * Spends one REST request for this key.
     *
     * @param key the client IP and path
     * @return whether the request may go on and, if not, how long until it could
     */
    public Decision consumeRest(String key) {
        if (!enabled) {
            return Decision.ALLOWED;
        }
        ConsumptionProbe probe = touch(restBuckets, key, REST_LIMIT).tryConsumeAndReturnRemaining(1);
        return probe.isConsumed() ? Decision.ALLOWED : Decision.rejected(toSeconds(probe.getNanosToWaitForRefill()));
    }

    /**
     * Checks, without spending anything, whether a client may still try to join a room. Only wrong passwords spend
     * this allowance (see {@link #recordFailedJoinPassword}).
     */
    public Decision checkJoinPasswordAttempt(String clientIp, String roomId) {
        if (!enabled) {
            return Decision.ALLOWED;
        }
        TrackedBucket tracked = restBuckets.get(joinPasswordKey(clientIp, roomId));
        if (tracked == null) {
            return Decision.ALLOWED;
        }
        EstimationProbe estimate = tracked.bucket.estimateAbilityToConsume(1);
        return estimate.canBeConsumed()
                ? Decision.ALLOWED
                : Decision.rejected(toSeconds(estimate.getNanosToWaitForRefill()));
    }

    /** Spends one attempt from this client's wrong-password allowance for the room. */
    public void recordFailedJoinPassword(String clientIp, String roomId) {
        if (!enabled) {
            return;
        }
        touch(restBuckets, joinPasswordKey(clientIp, roomId), JOIN_PASSWORD_LIMIT).tryConsume(1);
    }

    /**
     * Returns the 429 message, giving the real wait in seconds, or in minutes rounded up when it is over a minute.
     */
    public static String tooManyRequestsMessage(long retryAfterSeconds) {
        long seconds = Math.max(1, retryAfterSeconds);
        if (seconds <= 60) {
            return "Too many requests. Please try again in " + seconds + (seconds == 1 ? " second." : " seconds.");
        }
        long minutes = (seconds + 59) / 60;
        return "Too many requests. Please try again in " + minutes + " minutes.";
    }

    /**
     * Spends one STOMP {@code SEND} frame for this player in this room.
     *
     * @return true when the frame may go on
     */
    public boolean tryConsumeWs(String playerName, String roomId) {
        if (!enabled) {
            return true;
        }
        return touch(wsBuckets, buildWsKey(playerName, roomId), WS_LIMIT).tryConsume(1);
    }

    /** Forgets one player's STOMP bucket in a room, when their membership ends. */
    public void clearWsBucket(String playerName, String roomId) {
        wsBuckets.remove(buildWsKey(playerName, roomId));
    }

    /** Forgets the STOMP bucket of every player of a room, when the room closes. */
    public void clearWsBucketsOfRoom(String roomId) {
        wsBuckets.keySet().removeIf(key -> key.roomId().equals(roomId));
    }

    /** Every minute, forgets STOMP buckets idle for a minute, so closed tabs do not pile up. */
    @Scheduled(fixedRate = 60000)
    public void periodicWsCleanup() {
        evictIdle(wsBuckets, WS_IDLE_EVICTION_MS);
    }

    /** Every minute, forgets REST buckets idle for ten minutes, which have refilled by then. */
    @Scheduled(fixedRate = 60000)
    public void periodicRestCleanup() {
        evictIdle(restBuckets, REST_IDLE_EVICTION_MS);
    }

    /** Clears every bucket, restoring full allowances. */
    public void reset() {
        restBuckets.clear();
        wsBuckets.clear();
    }

    private <K> Bucket touch(ConcurrentMap<K, TrackedBucket> buckets, K key, Bandwidth limit) {
        long now = clock.millis();
        return buckets.compute(key, (_, existing) -> {
            if (existing == null) {
                Bucket bucket = Bucket.builder()
                        .addLimit(limit)
                        .withCustomTimePrecision(timeMeter)
                        .build();
                return new TrackedBucket(bucket, now);
            }
            existing.lastAccessEpochMs = now;
            return existing;
        }).bucket;
    }

    private void evictIdle(ConcurrentMap<?, TrackedBucket> buckets, long idleWindowMs) {
        long cutoff = clock.millis() - idleWindowMs;
        buckets.entrySet().removeIf(entry -> entry.getValue().lastAccessEpochMs < cutoff);
    }

    private static String joinPasswordKey(String clientIp, String roomId) {
        return "join-password:" + clientIp + ":" + roomId;
    }

    private static WsKey buildWsKey(String playerName, String roomId) {
        return new WsKey(playerName, roomId);
    }

    private static long toSeconds(long nanos) {
        long nanosPerSecond = TimeUnit.SECONDS.toNanos(1);
        return Math.max(1, (nanos + nanosPerSecond - 1) / nanosPerSecond);
    }

    public int getWsBucketCount() {
        return wsBuckets.size();
    }

    public boolean hasWsBucket(String playerName, String roomId) {
        return wsBuckets.containsKey(buildWsKey(playerName, roomId));
    }

    public int getRestBucketCount() {
        return restBuckets.size();
    }

    /**
     * The answer of a rate-limit check.
     *
     * @param retryAfterSeconds seconds to wait when refused; 0 when allowed
     */
    public record Decision(boolean allowed, long retryAfterSeconds) {
        /** An allowed request. */
        public static final Decision ALLOWED = new Decision(true, 0);

        /** Returns a refusal that asks the client to wait at least one second. */
        public static Decision rejected(long retryAfterSeconds) {
            return new Decision(false, Math.max(1, retryAfterSeconds));
        }
    }

    // Bucket4j reads time through this, so tests can move the clock.
    private record ClockTimeMeter(Clock clock) implements TimeMeter {

        @Override
        public long currentTimeNanos() {
            return clock.millis() * 1_000_000L;
        }

        @Override
        public boolean isWallClockBased() {
            return true;
        }
    }

    // A STOMP bucket's key: one player in one room, whatever their membership.
    private record WsKey(String playerName, String roomId) {
    }

    private static final class TrackedBucket {
        final Bucket bucket;
        volatile long lastAccessEpochMs;

        TrackedBucket(Bucket bucket, long now) {
            this.bucket = bucket;
            this.lastAccessEpochMs = now;
        }
    }
}
