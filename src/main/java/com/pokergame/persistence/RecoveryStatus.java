package com.pokergame.persistence;

/** Tells whether the rooms saved before the last shutdown have been brought back. */
public interface RecoveryStatus {

    /** Returns {@code true} once startup recovery has finished. */
    boolean isRecoveryFinished();
}
