package com.pokergame.web;

/** A request refused by a rate limit; REST answers 429 with a {@code Retry-After} header. */
public class TooManyRequestsException extends RuntimeException {
    private final long retryAfterSeconds;

    /**
     * Creates the exception.
     *
     * @param message           the client message
     * @param retryAfterSeconds seconds until a retry can succeed, at least 1; sent as {@code Retry-After}
     */
    public TooManyRequestsException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
