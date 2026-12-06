package com.pokergame.persistence.transaction;

import java.util.function.Supplier;

/**
 * Test-only helper that binds a {@link PostSaveActions} queue for a lexical scope so tests in
 * other packages can observe what a service defers until saving finishes.
 *
 * <p>{@code PostSaveActions.runScoped} and {@code runDiscarded} are package-private because only
 * {@code DurableMutationAspect} drives the queue in production; this class exposes the same
 * lexical lifecycle to tests.</p>
 */
public final class PostSaveQueueTestSupport {

    private PostSaveQueueTestSupport() {
    }

    /**
     * Runs {@code body} inside a post-save queue for {@code roomId} and executes all queued
     * actions in order once {@code body} completes normally.
     *
     * @param roomId the room whose actions are queued
     * @param body   work to execute while actions are deferred
     */
    public static void runCommitted(String roomId, Runnable body) {
        PostSaveActions.runScoped(roomId, () -> {
            body.run();
            return null;
        });
    }

    /**
     * Runs {@code body} inside a post-save queue for {@code roomId}, executes all queued actions
     * in order once {@code body} completes normally, and returns {@code body}'s result.
     *
     * @param roomId the room whose actions are queued
     * @param body   work to execute while actions are deferred
     * @param <T>    return type of {@code body}
     * @return the value returned by {@code body}
     */
    public static <T> T runCommitted(String roomId, Supplier<T> body) {
        return PostSaveActions.runScoped(roomId, body::get);
    }

    /**
     * Runs {@code body} inside a post-save queue for {@code roomId} and discards all queued
     * actions when {@code body} exits, matching a failed mutation.
     *
     * @param roomId the room whose actions are queued
     * @param body   work to execute while actions are deferred
     */
    public static void runDiscarded(String roomId, Runnable body) {
        PostSaveActions.runDiscarded(roomId, body);
    }
}
