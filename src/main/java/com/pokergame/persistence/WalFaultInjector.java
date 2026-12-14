package com.pokergame.persistence;

/** Lets a test make the store fail at a chosen step of a write. */
@FunctionalInterface
interface WalFaultInjector {

    /** Does nothing; the production setting. */
    WalFaultInjector NONE = (_, _) -> { };

    /** Throws if the test wants this step to fail for this room. */
    void check(WalFaultPoint point, String roomId);
}
