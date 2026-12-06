package com.pokergame.persistence.transaction;

import static java.util.Objects.requireNonNull;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds broadcasts and timer registrations in a scoped queue during a {@link DurableMutation}
 * so they only run after the room change succeeds and finishes saving to the WAL.
 * <p>
 * Nested calls for the same room share one queue. If the change throws an error, the scope unbinds
 * automatically and the queue is discarded so half-finished state is never broadcast.
 * </p>
 */
public final class PostSaveActions {
    private static final Logger logger = LoggerFactory.getLogger(PostSaveActions.class);
    private static final ScopedValue<Context> CURRENT = ScopedValue.newInstance();

    private PostSaveActions() {
    }

    /**
     * Queues {@code action} to run after the current {@link DurableMutation} finishes saving
     * (including if disk saving falls back to memory-only mode). If no save is active on this thread
     * (for example, when persistence is disabled), {@code action} runs immediately.
     * <p>
     * Any {@link RuntimeException} thrown by {@code action} is caught and logged instead of failing
     * the caller.
     * </p>
     *
     * @param action the broadcast, event, or timer registration to run after saving
     */
    public static void runAfterSave(Runnable action) {
        requireNonNull(action, "action must not be null");
        if (!CURRENT.isBound()) {
            runSafely(null, action);
        } else {
            CURRENT.get().actions().add(action);
        }
    }

    /**
     * Runs {@code body} with a fresh post-save queue bound for {@code roomId}. When {@code body}
     * completes normally, the scope unbinds first and every queued action runs in order (logging
     * individual {@link RuntimeException} failures without skipping remaining actions). If
     * {@code body} throws, the scope unbinds automatically and queued actions are discarded.
     *
     * @param roomId the room being modified
     * @param body   the mutation and persistence work to run within the post-save scope
     * @param <T>    return type of {@code body}
     * @param <X>    checked or unchecked exception type thrown by {@code body}
     * @return the value returned by {@code body}
     * @throws X if {@code body} fails
     */
    static <T, X extends Throwable> T runScoped(String roomId, ScopedValue.CallableOp<T, X> body) throws X {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(body, "body must not be null");
        Context context = new Context(roomId, new ArrayList<>());
        T result = ScopedValue.where(CURRENT, context).call(body);
        for (Runnable action : context.actions()) {
            runSafely(roomId, action);
        }
        return result;
    }

    /**
     * Runs {@code body} with a post-save queue bound for {@code roomId} and discards all queued
     * actions when {@code body} exits. Intended for tests that verify deferral and discard behavior.
     *
     * @param roomId the room whose actions are queued
     * @param body   work to run inside the discarded post-save scope
     */
    static void runDiscarded(String roomId, Runnable body) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(body, "body must not be null");
        ScopedValue.where(CURRENT, new Context(roomId, new ArrayList<>())).run(body);
    }

    /**
     * Returns the room ID of the active post-save queue on this thread, or {@code null} if none.
     *
     * @return the active room ID, or {@code null}
     */
    static String currentRoomId() {
        return CURRENT.isBound() ? CURRENT.get().roomId() : null;
    }

    private static void runSafely(String roomId, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            String roomSuffix = roomId == null ? "" : " for room " + roomId;
            logger.error("Post-save action failed{} ({})",
                    roomSuffix, failure.getClass().getSimpleName(), failure);
        }
    }

    private record Context(String roomId, List<Runnable> actions) {
    }
}
