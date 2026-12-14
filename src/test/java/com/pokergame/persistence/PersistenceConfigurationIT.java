package com.pokergame.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.Room;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Tests the Spring wiring of persistence: the switch, the store it picks and the health check. */
@Tag("integration")
class PersistenceConfigurationIT {

    private static final String ZERO_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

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
    void givenPersistenceOn_whenRoomSavedAndContextRestarted_thenTheRoomLoadsAgain() {
        Room room = PersistenceTestData.buildHandInProgress("room-restart");
        enabled().withBean(RecoveryStatus.class, () -> () -> true).run(context ->
                context.getBean(RoomStore.class).save("room-restart", room));

        enabled().withBean(RecoveryStatus.class, () -> () -> true).run(context ->
                assertThat(context.getBean(RoomStore.class).loadAll()).isEqualTo(Map.of("room-restart", room)));
    }

    @Test
    void givenPersistenceOnWithABrokenKey_whenContextStarts_thenStartupFails() {
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=current",
                        "poker.persistence.keys.current=not base64!")
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void givenPersistenceOnWithoutTheCurrentKey_whenContextStarts_thenStartupFails() {
        runner.withPropertyValues("poker.persistence.enabled=true",
                        "poker.persistence.directory=" + directory,
                        "poker.persistence.current-key-id=current",
                        "poker.persistence.keys.other=" + ZERO_KEY)
                .withBean(RecoveryStatus.class, () -> () -> true)
                .run(context -> assertThat(context).hasFailed());
    }

    private ApplicationContextRunner enabled() {
        return runner.withPropertyValues("poker.persistence.enabled=true",
                "poker.persistence.directory=" + directory,
                "poker.persistence.current-key-id=current",
                "poker.persistence.keys.current=" + ZERO_KEY);
    }
}
