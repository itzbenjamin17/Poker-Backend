package com.pokergame.persistence;

/** The steps of a write where a test can make the store fail. */
enum WalFaultPoint {
    BEFORE_PREPARE_WRITE,
    BEFORE_COMMIT_WRITE,
    BEFORE_FLUSH,
    BEFORE_COMPACTION_REPLACE,
    BEFORE_DELETE
}
