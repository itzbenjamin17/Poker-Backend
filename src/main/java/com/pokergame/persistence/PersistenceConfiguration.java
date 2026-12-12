package com.pokergame.persistence;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration for saving rooms. With {@code poker.persistence.enabled=true} it creates the encryption
 * keyring, the encrypted WAL store and the health indicator; otherwise it creates a store that saves nothing.
 */
@Configuration
@EnableConfigurationProperties(PersistenceProperties.class)
class PersistenceConfiguration {
    private static final Logger logger = LoggerFactory.getLogger(PersistenceConfiguration.class);

    private final PersistenceProperties properties;

    PersistenceConfiguration(PersistenceProperties properties) {
        this.properties = properties;
    }

    /** Logs the persistence settings at startup (never the keys themselves). */
    @PostConstruct
    void logStartupConfig() {
        logger.info("Persistence config: enabled={}, directory={}, compactAfterRecords={}, compactAfterBytes={}, "
                        + "keyCount={}, currentKeyId={}",
                properties.enabled(),
                properties.directory(),
                properties.compactAfterRecords(),
                properties.compactAfterBytes(),
                properties.keys().size(),
                properties.currentKeyId());
    }

    /**
     * Loads and checks the encryption keys when the server starts, so a broken key is found before any game begins.
     *
     * @throws PersistenceException if any key cannot be read
     */
    @Bean
    @ConditionalOnProperty(name = "poker.persistence.enabled", havingValue = "true")
    EncryptionKeyring persistenceKeyring() {
        return EncryptionKeyring.fromBase64(properties.currentKeyId(), properties.keys());
    }

    @Bean
    @ConditionalOnProperty(name = "poker.persistence.enabled", havingValue = "true")
    RoomStore encryptedWalStore(EncryptionKeyring keyring) {
        return new EncryptedWalStore(properties, keyring, WalFaultInjector.NONE);
    }

    @Bean
    @ConditionalOnProperty(name = "poker.persistence.enabled", havingValue = "false", matchIfMissing = true)
    RoomStore noOpRoomStore() {
        return new NoOpRoomStore();
    }

    /** Reports whether startup recovery has finished; {@code RecoveryStatus} is implemented by the runtime. */
    @Bean("pokerPersistenceHealth")
    @ConditionalOnProperty(name = "poker.persistence.enabled", havingValue = "true")
    HealthIndicator pokerPersistenceHealth(RecoveryStatus recovery) {
        return new PersistenceHealthIndicator(recovery);
    }
}
