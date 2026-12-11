package com.pokergame.persistence;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * Reports DOWN until startup recovery has finished and UP after that, with no details. A failing disk does not
 * change it, because games keep running from memory; those failures show in the logs.
 */
final class PersistenceHealthIndicator implements HealthIndicator {
    private final RecoveryStatus recovery;

    PersistenceHealthIndicator(RecoveryStatus recovery) {
        this.recovery = recovery;
    }

    @Override
    public Health health() {
        return (recovery.isRecoveryFinished() ? Health.up() : Health.down()).build();
    }
}
