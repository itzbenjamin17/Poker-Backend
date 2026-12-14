package com.pokergame.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.persistence.PersistenceTestData.WalFile;
import com.pokergame.room.Room;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Tests the Spring wiring of persistence: the switch, key validation, the store it picks and the health check. */
@Tag("integration")
class PersistenceConfigurationIT {

    private static final byte[] NON_ZERO_KEY_BYTES = nonZeroKey((byte) 0x3A);
    private static final String NON_ZERO_KEY = Base64.getEncoder().encodeToString(NON_ZERO_KEY_BYTES);
    private static final byte[] LEGACY_KEY_BYTES = nonZeroKey((byte) 0x17);
    private static final String LEGACY_KEY = Base64.getEncoder().encodeToString(LEGACY_KEY_BYTES);

    @TempDir
    Path directory;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PersistenceConfiguration.class);

    @Test
    void givenPersistenceOffByDefault_whenContextStarts_thenWalAndHealthBeansAreAbsent() {
        runner.withPropertyValues("poker.persistence.directory=" + directory).run(context -> {
            assertThat(context).hasSingleBean(RoomStore.class);
            assertThat(context).doesNotHaveBean(EncryptionKeyring.class);
            assertThat(context).doesNotHaveBean("pokerPersistenceHealth");
        });
    }

    @Test
    void givenPersistenceOffByDefault_whenRoomIsSaved_thenNothingIsLoadedOrWritten() {
        runner.withPropertyValues("poker.persistence.directory=" + directory).run(context -> {
            RoomStore store = context.getBean(RoomStore.class);

            store.save("room-off", PersistenceTestData.buildLobby("room-off"));

            assertThat(store.loadAll()).isEmpty();
            assertThat(store.unsavedRoomIds()).isEmpty();
            assertThat(directory).isEmptyDirectory();
        });
    }

    @Test
    void givenRecoveryIsRunning_whenHealthIsChecked_thenHealthIsDownWithNoDetails() {
        enabled().withBean(RecoveryStatus.class, () -> () -> false).run(context -> {
            Health health = context.getBean("pokerPersistenceHealth", HealthIndicator.class).health();

            assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            assertThat(health.getDetails()).isEmpty();
        });
    }

    @Test
    void givenRecoveryIsFinished_whenHealthIsChecked_thenHealthIsUpWithNoDetails() {
        enabled().withBean(RecoveryStatus.class, () -> () -> true).run(context -> {
            Health health = context.getBean("pokerPersistenceHealth", HealthIndicator.class).health();

            assertThat(health.getStatus()).isEqualTo(Status.UP);
            assertThat(health.getDetails()).isEmpty();
        });
    }

    @Test
    void givenPersistenceOnWithNonZeroBase64Key_whenRoomSaved_thenExactAes256KeyMaterialDecryptsWalAndReloads() {
        Room room = PersistenceTestData.buildHandInProgress("room-restart");
        enabled().withBean(RecoveryStatus.class, () -> () -> true).run(context -> {
            context.getBean(RoomStore.class).save("room-restart", room);
            List<WalFile.Record> records = new WalFile("current", NON_ZERO_KEY_BYTES)
                    .read(directory.resolve("room-restart.wal"));
            assertThat(records).hasSize(1);
            assertThat(records.getFirst().keyId()).isEqualTo("current");
        });

        enabled().withBean(RecoveryStatus.class, () -> () -> true).run(context ->
                assertThat(context.getBean(RoomStore.class).loadAll()).isEqualTo(Map.of("room-restart", room)));
    }

    @Test
    void givenRotatedKeyring_whenContextStarts_thenRoomsWrittenWithPreviousKeyStillLoad() {
        Room legacyRoom = PersistenceTestData.buildLobby("room-legacy", "bob");
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=v1",
                        "poker.persistence.keys.v1=" + LEGACY_KEY)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> context.getBean(RoomStore.class).save("room-legacy", legacyRoom));

        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=v2",
                        "poker.persistence.keys.v1=" + LEGACY_KEY,
                        "poker.persistence.keys.v2=" + NON_ZERO_KEY)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertThat(context.getBean(RoomStore.class).loadAll())
                        .isEqualTo(Map.of("room-legacy", legacyRoom)));
    }

    @Test
    void givenPersistenceOnWithABrokenKey_whenContextStarts_thenStartupFailsWithPersistenceException() {
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=current",
                        "poker.persistence.keys.current=not base64!")
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertStartupFailure(context, PersistenceException.class,
                        "Persistence key current is not valid Base64"));
    }

    @Test
    void givenPersistenceOnWithoutTheCurrentKey_whenContextStarts_thenStartupFailsWithMissingKey() {
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=current",
                        "poker.persistence.keys.other=" + NON_ZERO_KEY)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertStartupFailure(context, MissingPersistenceKeyException.class,
                        "Required persistence key is unavailable: current"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void givenPersistenceOnWithBlankCurrentKeyId_whenContextStarts_thenStartupFails(String keyId) {
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=" + keyId,
                        "poker.persistence.keys.current=" + NON_ZERO_KEY)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertStartupFailure(context, PersistenceException.class,
                        "A current persistence key ID is required"));
    }

    @Test
    void givenPersistenceOnWithShortCurrentKey_whenContextStarts_thenStartupFails() {
        String aes128 = Base64.getEncoder().encodeToString(new byte[16]);
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=current",
                        "poker.persistence.keys.current=" + aes128)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertStartupFailure(context, PersistenceException.class,
                        "Persistence key current is not 256-bit"));
    }

    @Test
    void givenPersistenceOnWithShortLegacyKey_whenContextStarts_thenStartupFails() {
        String aes128 = Base64.getEncoder().encodeToString(new byte[16]);
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=current",
                        "poker.persistence.keys.current=" + NON_ZERO_KEY,
                        "poker.persistence.keys.legacy=" + aes128)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertStartupFailure(context, PersistenceException.class,
                        "Persistence key legacy is not 256-bit"));
    }

    private static void assertStartupFailure(AssertableApplicationContext context,
            Class<? extends Throwable> expectedType, String expectedMessage) {
        assertThat(context).hasFailed();
        Throwable current = context.getStartupFailure();
        while (current != null && !expectedType.isInstance(current)) {
            current = current.getCause();
        }
        assertThat(current).isInstanceOf(expectedType).hasMessage(expectedMessage);
    }

    private ApplicationContextRunner enabled() {
        return runner.withPropertyValues("poker.persistence.enabled=true",
                "poker.persistence.directory=" + directory,
                "poker.persistence.current-key-id=current",
                "poker.persistence.keys.current=" + NON_ZERO_KEY);
    }

    private static byte[] nonZeroKey(byte seed) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (seed + i);
        }
        return bytes;
    }
}
