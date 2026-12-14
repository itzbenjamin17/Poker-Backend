package com.pokergame.persistence;

import static com.pokergame.persistence.PersistenceTestData.buildLobby;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.persistence.PersistenceTestData.WalFile;
import com.pokergame.room.Game;
import com.pokergame.room.GameEnd;
import com.pokergame.room.ReadyGateState;
import com.pokergame.room.Room;
import com.pokergame.room.Stage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests the encrypted WAL store through {@link RoomStore} against real files in a temporary directory. Damage is
 * done by editing the files, and a restart is a new store on the same directory.
 */
@Tag("integration")
class EncryptedWalStoreIT {

    private static final byte KEY_VALUE = 7;
    private static final int GCM_TAG_BYTES = 16;

    @TempDir
    Path directory;

    private final WalFile walFile = new WalFile("current", buildKeyBytes(KEY_VALUE));

    // ---- saving and loading ----

    @Test
    void givenRoomsThatFillEveryRecord_whenSavedAndLoadedByANewStore_thenEachRoomIsEqual() {
        Map<String, Room> saved = new LinkedHashMap<>();
        saved.put("room-lobby", buildLobby("room-lobby", "bob"));
        saved.put("room-public", PersistenceTestData.buildPublicLobby("room-public"));
        saved.put("room-preflop", PersistenceTestData.buildHandInProgress("room-preflop"));
        saved.put("room-flop", PersistenceTestData.buildAtStreet("room-flop", 1));
        saved.put("room-turn", PersistenceTestData.buildAtStreet("room-turn", 2));
        saved.put("room-river", PersistenceTestData.buildAtStreet("room-river", 3));
        saved.put("room-runout", PersistenceTestData.buildRunningOut("room-runout"));
        saved.put("room-showdown", PersistenceTestData.buildPaidOutHand("room-showdown"));
        saved.put("room-fold-win", PersistenceTestData.buildFoldWin("room-fold-win"));
        saved.put("room-waiting", PersistenceTestData.buildWaitingForPlayers("room-waiting"));
        saved.put("room-forfeit", PersistenceTestData.buildForfeitedGame("room-forfeit"));
        saved.put("room-abandoned", PersistenceTestData.buildAbandonedGame("room-abandoned"));
        saved.put("room-chip-win", PersistenceTestData.buildChipLeaderWin("room-chip-win"));
        saved.put("room-refund", PersistenceTestData.buildRefundedShowdown("room-refund"));
        assertEveryRecordAndOptionalIsFilled(saved);
        EncryptedWalStore writer = openStore(directory);
        saved.forEach(writer::save);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(saved);
        assertThat(new ArrayList<>(loaded.keySet())).isEqualTo(saved.keySet().stream().sorted().toList());
        assertThatThrownBy(() -> loaded.put("extra", buildLobby("extra"))).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void givenHealthySave_whenChecked_thenNoRoomIsUnsaved() {
        EncryptedWalStore store = openStore(directory);

        store.save("room-healthy", buildLobby("room-healthy"));

        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
    }

    @Test
    void givenRoomSavedTwice_whenLoaded_thenTheLatestStateIsLoaded() {
        EncryptedWalStore writer = openStore(directory);
        Room second = buildLobby("room-twice", "bob");

        writer.save("room-twice", buildLobby("room-twice"));
        writer.save("room-twice", second);

        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-twice", second));
    }

    @Test
    void givenSavedRoom_whenTheFileIsRead_thenNoPasswordHashOrCardAppearsInPlaintext() throws Exception {
        openStore(directory).save("room-secret", PersistenceTestData.buildHandInProgress("room-secret"));

        String walBytes = Files.readString(directory.resolve("room-secret.wal"), StandardCharsets.ISO_8859_1);

        assertThat(walBytes.contains(PersistenceTestData.PASSWORD_HASH)).isFalse();
        assertThat(walBytes.contains("holeCards")).isFalse();
    }

    @Test
    void givenDeletedRoom_whenSavedAgain_thenItLoadsWithItsNewState() {
        EncryptedWalStore store = openStore(directory);
        store.save("room-again", buildLobby("room-again"));
        store.delete("room-again");
        Room revived = buildLobby("room-again", "bob");

        store.save("room-again", revived);

        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-again", revived));
    }

    @Test
    void givenDistinctRoomsSavedConcurrently_whenLoaded_thenEachKeepsItsOwnLatestState() throws Exception {
        EncryptedWalStore store = openStore(directory);
        int roomCount = 6;
        CountDownLatch ready = new CountDownLatch(roomCount);
        CountDownLatch start = new CountDownLatch(1);
        Map<String, Room> expected = new LinkedHashMap<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(roomCount)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < roomCount; i++) {
                String roomId = "concurrent-room-" + i;
                Room finalState = buildLobby(roomId, "bob", "carol");
                expected.put(roomId, finalState);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    store.save(roomId, buildLobby(roomId));
                    store.save(roomId, buildLobby(roomId, "bob"));
                    store.save(roomId, finalState);
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }

        EncryptedWalStore restarted = openStore(directory);
        assertThat(restarted.loadAll()).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"../evil", "bad room", ""})
    void givenInvalidRoomId_whenSaved_thenPersistenceExceptionIsThrown(String roomId) {
        EncryptedWalStore store = openStore(directory);
        Room room = buildLobby("room-path");

        assertThatThrownBy(() -> store.save(roomId, room)).isInstanceOf(PersistenceException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"../evil", "bad room", ""})
    void givenInvalidRoomId_whenDeleted_thenPersistenceExceptionIsThrown(String roomId) {
        EncryptedWalStore store = openStore(directory);

        assertThatThrownBy(() -> store.delete(roomId)).isInstanceOf(PersistenceException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"../../evil-path", "bad room spaces", ""})
    void givenInvalidRoomId_whenQuarantined_thenPersistenceExceptionIsThrown(String roomId) {
        EncryptedWalStore store = openStore(directory);

        assertThatThrownBy(() -> store.quarantine(roomId, "traversal")).isInstanceOf(PersistenceException.class);
    }

    @Test
    void givenNullRoom_whenSaved_thenNullPointerExceptionIsThrown() {
        EncryptedWalStore store = openStore(directory);

        assertThatThrownBy(() -> store.save("room-null", null)).isInstanceOf(NullPointerException.class);
    }

    // ---- the file format ----

    @Test
    void givenSavedRoom_whenTheFileIsInspected_thenItHoldsOneCommitWithTheRoomEncrypted() throws Exception {
        openStore(directory).save("room-format", buildLobby("room-format"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-format.wal"));

        assertThat(records.stream().map(WalFile.Record::sequence).toList()).isEqualTo(List.of(1L));
        assertThat(records.stream().map(WalFile.Record::type).toList()).isEqualTo(List.of(WalFile.COMMIT));
        assertThat(records.get(0).roomId()).isEqualTo("room-format");
        assertThat(records.get(0).keyId()).isEqualTo("current");
        assertThat(new String(records.get(0).payload(), StandardCharsets.UTF_8).contains("\"room-format\"")).isTrue();
    }

    @Test
    void givenRoomSavedTwice_whenTheFileIsInspected_thenTheSequencesContinue() throws Exception {
        EncryptedWalStore store = openStore(directory);
        store.save("room-format", buildLobby("room-format"));
        store.save("room-format", buildLobby("room-format", "bob"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-format.wal"));

        assertThat(records.stream().map(WalFile.Record::sequence).toList()).isEqualTo(List.of(1L, 2L));
    }

    @Test
    void givenRoomRewrittenAfterAFailure_whenSavedAgain_thenTheSequencesResumeAtTwo() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-resume", buildLobby("room-resume"));
        failure.set(null);
        store.save("room-resume", buildLobby("room-resume", "bob"));

        store.save("room-resume", buildLobby("room-resume", "bob", "carol"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-resume.wal"));
        assertThat(records.stream().map(WalFile.Record::sequence).toList()).isEqualTo(List.of(1L, 2L));
    }

    // ---- damage to a room's file ----

    @Test
    void givenFailedSecondSave_whenLoaded_thenTheLastSavedStateLoads() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room saved = buildLobby("room-prepared");
        store.save("room-prepared", saved);
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-prepared", buildLobby("room-prepared", "bob"));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-prepared", saved));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7})
    void givenCommitFrameCutInsideItsHeader_whenLoaded_thenTheTornTailIsRepaired(int keptBytes)
            throws Exception {
        assertTornCommitIsRepairedOnLoad(keptBytes);
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 18, 24, 43, 88})
    void givenCommitFrameCutInsideItsBody_whenLoaded_thenTheTornTailIsRepaired(int keptBytes)
            throws Exception {
        assertTornCommitIsRepairedOnLoad(keptBytes);
    }

    @Test
    void givenTornTailAndNoLoad_whenSaved_thenItCheckpointsAndLoadsTheNewState() throws Exception {
        EncryptedWalStore writer = openStore(directory);
        writer.save("room-cold", buildLobby("room-cold"));
        Path wal = directory.resolve("room-cold.wal");
        Files.write(wal, new byte[]{9, 9, 9}, StandardOpenOption.APPEND);
        EncryptedWalStore cold = openStore(directory);
        Room next = buildLobby("room-cold", "bob");

        cold.save("room-cold", next);

        assertThat(cold.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-cold", next));
        assertThat(WalFile.findFrameStarts(Files.readAllBytes(wal)).size()).isEqualTo(1);
    }

    @Test
    void givenTornTailRepairedOnLoad_whenSavedAgain_thenItCheckpointsAndLoadsTheNewState() throws Exception {
        String roomId = "room-torn";
        writeRoomWithTornSecondCommit(roomId, buildLobby(roomId), 12);
        EncryptedWalStore restarted = openStore(directory);
        restarted.loadAll();
        Room next = buildLobby(roomId, "bob", "carol");

        restarted.save(roomId, next);

        assertThat(restarted.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of(roomId, next));
        assertThat(WalFile.findFrameStarts(Files.readAllBytes(directory.resolve(roomId + ".wal"))).size()).isEqualTo(1);
    }

    @Test
    void givenFirstFrameTorn_whenLoaded_thenNoRoomLoadsAndTheFileIsRemoved() throws Exception {
        byte[] bytes = saveRoomAndReadFile("room-torn-first", 1);
        Files.write(directory.resolve("room-torn-first.wal"), Arrays.copyOf(bytes, 12));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded.isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-torn-first.wal"))).isFalse();
    }

    @Test
    void givenEmptyWalFile_whenLoaded_thenNoRoomLoadsAndTheFileIsRemoved() throws Exception {
        Files.write(directory.resolve("room-empty.wal"), new byte[0]);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded.isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-empty.wal"))).isFalse();
    }

    @Test
    void givenUncommittedFileCannotBeRemoved_whenLoaded_thenOtherRoomsLoadAndTheFileIsNotQuarantined()
            throws Exception {
        EncryptedWalStore writer = openStore(directory);
        Room valid = buildLobby("room-valid");
        writer.save("room-valid", valid);
        Files.write(directory.resolve("room-uncommitted.wal"), new byte[]{1, 2, 3});
        AtomicReference<WalFaultPoint> loadFailure = new AtomicReference<>(WalFaultPoint.BEFORE_DELETE);
        EncryptedWalStore recovering = openStore(directory, failAt(loadFailure, "room-uncommitted"));

        Map<String, Room> loaded = recovering.loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-valid", valid));
        assertThat(recovering.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-uncommitted.wal"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-uncommitted.wal.corrupted"))).isFalse();
    }

    @Test
    void givenFlippedGcmTagByte_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-tag-tamper", 1);
        wal[wal.length - 1] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-tag-tamper", wal);
    }

    @Test
    void givenFlippedCiphertextByte_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-body-tamper", 1);
        wal[wal.length - GCM_TAG_BYTES - 1] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-body-tamper", wal);
    }

    @Test
    void givenFlippedByteInTheFirstFrame_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-middle-tamper", 2);
        int firstFrameStart = WalFile.findFrameStarts(wal).getFirst();
        wal[firstFrameStart + WalFile.FRAME_HEADER_BYTES + 24] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-middle-tamper", wal);
    }

    @Test
    void givenFlippedSequenceByte_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-aad-tamper", 1);
        int commitFrameStart = WalFile.findFrameStarts(wal).get(0);
        wal[commitFrameStart + WalFile.FRAME_HEADER_BYTES + Long.BYTES - 1] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-aad-tamper", wal);
    }

    @Test
    void givenFlippedFrameMagic_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-magic-tamper", 1);
        wal[0] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-magic-tamper", wal);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 64 * 1024 * 1024 + 1})
    void givenInvalidFrameLength_whenLoaded_thenTheFileIsQuarantined(int badLength) throws Exception {
        byte[] wal = saveRoomAndReadFile("room-bad-length", 1);
        ByteBuffer.wrap(wal).putInt(Integer.BYTES, badLength);

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-bad-length", wal);
    }

    @Test
    void givenMissingTransactionFrames_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        List<byte[]> frames = WalFile.splitIntoFrames(saveRoomAndReadFile("room-gapped", 3));

        byte[] gapped = WalFile.concatenate(frames.get(0), frames.get(2));

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-gapped", gapped);
    }

    @Test
    void givenReorderedTransactions_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        List<byte[]> frames = WalFile.splitIntoFrames(saveRoomAndReadFile("room-reordered", 3));

        byte[] reordered = WalFile.concatenate(frames.get(1), frames.get(0));

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-reordered", reordered);
    }

    @Test
    void givenUnknownRecordTypeAndATornTail_whenLoaded_thenTheFileIsQuarantinedUntouched()
            throws Exception {
        Path wal = directory.resolve("room-unpaired.wal");
        walFile.write(wal, "room-unpaired", List.of(
                new WalFile.Record(1, UUID.randomUUID(), (byte) 1, new byte[0])));
        Files.write(wal, new byte[]{9, 9, 9}, StandardOpenOption.APPEND);
        byte[] before = Files.readAllBytes(wal);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded.isEmpty()).isTrue();
        assertThat(Files.exists(wal)).isFalse();
        assertThat(Files.readAllBytes(directory.resolve("room-unpaired.wal.corrupted"))).isEqualTo(before);
    }

    @Test
    void givenWalCopiedToAnotherRoom_whenLoaded_thenOnlyTheCopyIsQuarantined() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Room original = buildLobby("room-a");
        store.save("room-a", original);
        Files.copy(directory.resolve("room-a.wal"), directory.resolve("room-b.wal"),
                StandardCopyOption.REPLACE_EXISTING);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-a", original));
        assertThat(Files.exists(directory.resolve("room-b.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-b.wal"))).isFalse();
    }

    // ---- keys ----

    @Test
    void givenKeyMissingForASavedRoom_whenLoaded_thenMissingKeyIsReportedAndTheFileIsUntouched() throws Exception {
        openStore(directory, buildKeyring("old", (byte) 2)).save("room-old-key", buildLobby("room-old-key"));
        Path wal = directory.resolve("room-old-key.wal");
        byte[] original = Files.readAllBytes(wal);
        EncryptedWalStore missingKey = openStore(directory, buildKeyring("current", (byte) 3));

        assertThatThrownBy(missingKey::loadAll).isInstanceOf(MissingPersistenceKeyException.class).hasMessage("Required persistence key is unavailable: old");
        assertThat(Files.readAllBytes(wal)).isEqualTo(original);
        assertThat(Files.exists(directory.resolve("room-old-key.wal.corrupted"))).isFalse();
    }

    @Test
    void givenMissingKeyIsRestored_whenLoaded_thenTheRoomLoads() {
        EncryptionKeyring old = buildKeyring("old", (byte) 2);
        Room room = buildLobby("room-old-key");
        openStore(directory, old).save("room-old-key", room);
        assertThatThrownBy(openStore(directory, buildKeyring("current", (byte) 3))::loadAll).isInstanceOf(MissingPersistenceKeyException.class);

        Map<String, Room> loaded = openStore(directory, old).loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-old-key", room));
    }

    @Test
    void givenRotatedKeyring_whenSavedPastTheCompactionThreshold_thenTheFileOpensWithOnlyTheCurrentKey() {
        Room room = buildLobby("room-rotate");
        openStore(directory, buildKeyring("old", (byte) 4)).save("room-rotate", room);
        EncryptionKeyring rotated = new EncryptionKeyring("current", Map.of(
                "old", new SecretKeySpec(buildKeyBytes((byte) 4), "AES"),
                "current", new SecretKeySpec(buildKeyBytes((byte) 5), "AES")));
        EncryptedWalStore rotating = new EncryptedWalStore(buildProperties(directory, 1, 16_777_216L), rotated,
                WalFaultInjector.NONE);
        assertThat(rotating.loadAll()).isEqualTo(Map.of("room-rotate", room));

        rotating.save("room-rotate", room);

        assertThat(openStore(directory, buildKeyring("current", (byte) 5)).loadAll()).isEqualTo(Map.of("room-rotate", room));
    }

    // ---- write failures ----

    @ParameterizedTest
    @EnumSource(value = WalFaultPoint.class,
            names = {"BEFORE_COMMIT_WRITE", "BEFORE_FLUSH"})
    void givenWriteFailsAtAStep_whenSaved_thenNothingIsThrownAndTheRoomIsUnsaved(WalFaultPoint point) {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-fail", buildLobby("room-fail"));
        failure.set(point);

        assertThatCode(() -> store.save("room-fail", buildLobby("room-fail", "bob"))).doesNotThrowAnyException();

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-fail"));
    }

    @ParameterizedTest
    @EnumSource(value = WalFaultPoint.class,
            names = {"BEFORE_COMMIT_WRITE", "BEFORE_FLUSH"})
    void givenWriteFailureThatHeals_whenSavedAgain_thenTheLatestStateLoadsAndTheRoomIsNoLongerUnsaved(
            WalFaultPoint point) {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room latest = buildLobby("room-heal", "bob");
        Room healed = buildLobby("room-heal", "bob", "carol");
        store.save("room-heal", buildLobby("room-heal"));
        failure.set(point);
        store.save("room-heal", latest);
        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-heal"));
        failure.set(null);

        store.save("room-heal", healed);

        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-heal", healed));
    }

    @ParameterizedTest
    @EnumSource(value = WalFaultPoint.class, names = {"BEFORE_COMMIT_WRITE", "BEFORE_FLUSH"})
    void givenUnsavedRoom_whenSavedAgain_thenTheFileIsRewrittenAsAFreshCheckpoint(WalFaultPoint point)
            throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-fresh", buildLobby("room-fresh"));
        failure.set(point);
        store.save("room-fresh", buildLobby("room-fresh", "bob"));
        failure.set(null);

        store.save("room-fresh", buildLobby("room-fresh", "bob", "carol"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-fresh.wal"));
        assertThat(records.stream().map(WalFile.Record::sequence).toList()).isEqualTo(List.of(1L));
    }

    @Test
    void givenOneRoomFailsToSave_whenAnotherRoomSaves_thenItLoadsAndOnlyTheFailedRoomIsUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure, "room-bad"));
        Room good = buildLobby("room-good");
        store.save("room-bad", buildLobby("room-bad"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-bad", buildLobby("room-bad", "bob"));

        store.save("room-good", good);

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-bad"));
        assertThat(openStore(directory).loadAll().get("room-good")).isEqualTo(good);
    }

    @Test
    void givenOneRoomFailsToSave_whenAnotherRoomIsDeleted_thenItsFileIsGoneAndTheFailedRoomStaysUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure, "room-bad"));
        store.save("room-bad", buildLobby("room-bad"));
        store.save("room-gone", buildLobby("room-gone"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-bad", buildLobby("room-bad", "bob"));

        store.delete("room-gone");

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-bad"));
        assertThat(Files.exists(directory.resolve("room-gone.wal"))).isFalse();
    }

    @Test
    void givenTwoUnsavedRooms_whenOneSavesAgain_thenOnlyTheOtherStaysUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-a", buildLobby("room-a"));
        store.save("room-b", buildLobby("room-b"));
        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-a", "room-b"));
        failure.set(null);

        store.save("room-a", buildLobby("room-a", "bob"));

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-b"));
    }

    // ---- compaction ----

    @Test
    void givenManySaves_whenRecordThresholdIsReached_thenTheWalIsCompactedAndTheLatestStateLoads()
            throws Exception {
        EncryptionKeyring keys = buildKeyring("current", KEY_VALUE);
        EncryptedWalStore store = new EncryptedWalStore(buildProperties(directory, 3, 16_777_216L), keys,
                WalFaultInjector.NONE);
        Room first = buildLobby("room-compact");
        Room second = buildLobby("room-compact", "bob");
        Room third = buildLobby("room-compact", "bob", "carol");
        Path wal = directory.resolve("room-compact.wal");

        store.save("room-compact", first);
        store.save("room-compact", second);
        long beforeCompaction = Files.size(wal);
        store.save("room-compact", third);

        assertThat(Files.size(wal) < beforeCompaction).isTrue();
        assertThat(WalFile.findFrameStarts(Files.readAllBytes(wal)).size()).isEqualTo(1);
        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-compact", third));
    }

    @Test
    void givenWalPastTheByteThreshold_whenSaved_thenItIsCompactedAfterEverySave() throws Exception {
        EncryptedWalStore store = new EncryptedWalStore(buildProperties(directory, 1000, 1L),
                buildKeyring("current", KEY_VALUE), WalFaultInjector.NONE);
        Path wal = directory.resolve("room-bytes.wal");
        List<Room> states = List.of(
                buildLobby("room-bytes"),
                buildLobby("room-bytes", "bob"),
                buildLobby("room-bytes", "bob", "carol"));

        for (Room state : states) {
            store.save("room-bytes", state);
            assertThat(WalFile.findFrameStarts(Files.readAllBytes(wal)).size()).isEqualTo(1);
            assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-bytes", state));
        }
    }

    @Test
    void givenCompactionFails_whenSaved_thenTheRoomIsUnsavedButItsCommittedStateStillLoads() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMPACTION_REPLACE);
        EncryptedWalStore store = new EncryptedWalStore(buildProperties(directory, 1, 16_777_216L),
                buildKeyring("current", KEY_VALUE), failAt(failure));
        Room room = buildLobby("room-compact-fail", "bob");

        store.save("room-compact-fail", room);

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-compact-fail"));
        assertThat(Files.exists(directory.resolve("room-compact-fail.wal.compacting"))).isFalse();
        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-compact-fail", room));
    }

    @Test
    void givenOrphanedCompactingFiles_whenTheStoreOpens_thenTheyAreDeleted() throws Exception {
        Path orphan = directory.resolve("room-orphan.wal.compacting");
        Path other = directory.resolve("other.wal.compacting");
        Files.write(orphan, new byte[]{1, 2, 3, 4, 5});
        Files.write(other, new byte[]{6, 7, 8, 9, 10});

        openStore(directory);

        assertThat(Files.exists(orphan)).isFalse();
        assertThat(Files.exists(other)).isFalse();
    }

    @Test
    void givenOrphanedCompactingFile_whenLoaded_thenItIsDeletedAndTheRoomStillLoads() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Room room = buildLobby("room-orphan");
        store.save("room-orphan", room);
        Path orphan = directory.resolve("room-orphan.wal.compacting");
        Files.write(orphan, new byte[]{1, 2, 3});

        Map<String, Room> loaded = store.loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-orphan", room));
        assertThat(Files.exists(orphan)).isFalse();
    }

    // ---- delete and tombstones ----

    @Test
    void givenSavedRoom_whenDeleted_thenItsFileIsGoneAndItDoesNotLoad() {
        EncryptedWalStore store = openStore(directory);
        store.save("room-delete", buildLobby("room-delete"));

        store.delete("room-delete");

        assertThat(Files.exists(directory.resolve("room-delete.wal"))).isFalse();
        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(openStore(directory).loadAll().isEmpty()).isTrue();
    }

    @Test
    void givenRoomNeverSaved_whenDeleted_thenNothingIsLeftBehind() throws Exception {
        EncryptedWalStore store = openStore(directory);

        assertThatCode(() -> store.delete("room-never-saved")).doesNotThrowAnyException();

        assertThat(listWalFileNames()).isEqualTo(List.of());
        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
    }

    @Test
    void givenUnsavedRoom_whenDeleted_thenItIsNoLongerUnsavedAndItsFileIsGone() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-failed", buildLobby("room-failed"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-failed", buildLobby("room-failed", "bob"));
        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-failed"));
        failure.set(null);

        store.delete("room-failed");

        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-failed.wal"))).isFalse();
    }

    @Test
    void givenFileCannotBeRemoved_whenDeleteIsRetried_thenNoSecondTombstoneIsWritten() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-stuck", buildLobby("room-stuck"));
        Path wal = directory.resolve("room-stuck.wal");
        long beforeDelete = Files.size(wal);
        failure.set(WalFaultPoint.BEFORE_DELETE);
        store.delete("room-stuck");
        long afterTombstone = Files.size(wal);

        store.delete("room-stuck");

        assertThat(afterTombstone > beforeDelete).isTrue();
        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-stuck"));
        assertThat(Files.size(wal)).isEqualTo(afterTombstone);
    }

    @Test
    void givenFileCannotBeRemoved_whenDeleteIsRetriedAfterItHeals_thenTheFileIsRemoved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-stuck", buildLobby("room-stuck"));
        failure.set(WalFaultPoint.BEFORE_DELETE);
        store.delete("room-stuck");
        failure.set(null);

        store.delete("room-stuck");

        assertThat(Files.exists(directory.resolve("room-stuck.wal"))).isFalse();
        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
    }

    @Test
    void givenTombstoneWriteFails_whenDeleted_thenTheRoomIsUnsavedAndItsFileStays() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-tomb-fail", buildLobby("room-tomb-fail"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);

        store.delete("room-tomb-fail");

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-tomb-fail"));
        assertThat(Files.exists(directory.resolve("room-tomb-fail.wal"))).isTrue();
    }

    @Test
    void givenTombstoneWriteFailed_whenDeleteIsRetriedAfterItHeals_thenTheFileIsRemoved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-tomb-fail", buildLobby("room-tomb-fail"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.delete("room-tomb-fail");
        failure.set(null);

        store.delete("room-tomb-fail");

        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-tomb-fail.wal"))).isFalse();
    }

    @Test
    void givenTombstoneStillOnDisk_whenLoaded_thenTheRoomIsSkippedAndItsFileRemoved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room kept = buildLobby("room-kept");
        store.save("room-kept", kept);
        store.save("room-tombstoned", buildLobby("room-tombstoned"));
        failure.set(WalFaultPoint.BEFORE_DELETE);
        store.delete("room-tombstoned");
        assertThat(Files.exists(directory.resolve("room-tombstoned.wal"))).isTrue();

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-kept", kept));
        assertThat(Files.exists(directory.resolve("room-tombstoned.wal"))).isFalse();
        assertThat(Files.exists(directory.resolve("room-tombstoned.wal.corrupted"))).isFalse();
    }

    @Test
    void givenTombstonedFileCannotBeRemovedOnLoad_whenLoaded_thenOtherRoomsLoadAndTheFileIsNotQuarantined() {
        AtomicReference<WalFaultPoint> writeFailure = new AtomicReference<>();
        EncryptedWalStore writer = openStore(directory, failAt(writeFailure));
        Room kept = buildLobby("room-kept");
        writer.save("room-kept", kept);
        writer.save("room-stuck", buildLobby("room-stuck"));
        writeFailure.set(WalFaultPoint.BEFORE_DELETE);
        writer.delete("room-stuck");
        AtomicReference<WalFaultPoint> loadFailure = new AtomicReference<>(WalFaultPoint.BEFORE_DELETE);
        EncryptedWalStore recovering = openStore(directory, failAt(loadFailure));

        Map<String, Room> loaded = recovering.loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-kept", kept));
        assertThat(recovering.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-stuck.wal"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-stuck.wal.corrupted"))).isFalse();
    }

    @Test
    void givenSavedAfterDeleteFailed_whenLoaded_thenTheRoomIsKept() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room room = buildLobby("room-revived");
        store.save("room-revived", room);
        failure.set(WalFaultPoint.BEFORE_DELETE);
        store.delete("room-revived");
        failure.set(null);

        store.save("room-revived", room);

        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-revived", room));
        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
    }

    @Test
    void givenDeleteFailedAndRoomSavedAgain_whenDeleteFailsAgain_thenTheRoomStillDoesNotLoad() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room room = buildLobby("room-twice-stuck");
        store.save("room-twice-stuck", room);
        failure.set(WalFaultPoint.BEFORE_DELETE);
        store.delete("room-twice-stuck");
        failure.set(null);
        store.save("room-twice-stuck", room);
        failure.set(WalFaultPoint.BEFORE_DELETE);

        store.delete("room-twice-stuck");

        assertThat(openStore(directory).loadAll().isEmpty()).isTrue();
    }

    // ---- bad contents ----

    @Test
    void givenSavedRoomWithAnUnknownProperty_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-extra", buildLobby("room-extra"));
        rewriteSavedJson("room-extra", root -> ((ObjectNode) root.get("room")).put("surprise", 1));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(directory.resolve("room-extra.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-extra.wal"))).isFalse();
    }

    @Test
    void givenSavedRoomMissingARequiredProperty_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad()
            throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-missing", buildLobby("room-missing"));
        // A lobby has no game, so a lenient mapper would read the missing property as an empty Optional.
        rewriteSavedJson("room-missing", root -> ((ObjectNode) root.get("room")).remove("game"));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(directory.resolve("room-missing.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-missing.wal"))).isFalse();
    }

    @Test
    void givenSavedRoomBreakingARecordRule_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-invalid", PersistenceTestData.buildHandInProgress("room-invalid"));
        rewriteSavedJson("room-invalid",
                root -> ((ObjectNode) root.get("room").get("game").get("players").get(0)).put("chips", -5));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(directory.resolve("room-invalid.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-invalid.wal"))).isFalse();
    }

    @Test
    void givenSavedMemberListWithANullElement_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        assertEditedRoomIsQuarantined(
                root -> ((ArrayNode) root.get("room").get("members")).set(0, NullNode.getInstance()));
    }

    @Test
    void givenSavedCardListWithANullElement_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        assertEditedRoomIsQuarantined(
                root -> ((ArrayNode) root.get("room").get("game").get("players").get(0).get("holeCards"))
                        .set(0, NullNode.getInstance()));
    }

    @Test
    void givenCommittedPayloadThatIsNotJson_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        Map<String, Room> healthy = saveHealthyLobbyAndGame(openStore(directory));
        walFile.writeCheckpoint(directory.resolve("room-garbage.wal"), "room-garbage",
                "not json at all".getBytes(StandardCharsets.UTF_8));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(directory.resolve("room-garbage.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-garbage.wal"))).isFalse();
    }

    @Test
    void givenRoomSavedUnderAnotherRoomsId_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() {
        EncryptedWalStore store = openStore(directory);
        Room right = buildLobby("room-right");
        store.save("room-right", right);
        store.save("room-wrong", buildLobby("room-other"));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-right", right));
        assertThat(Files.exists(directory.resolve("room-wrong.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-wrong.wal"))).isFalse();
    }

    @Test
    void givenFileNameThatIsNotARoomId_whenLoaded_thenItIsLeftAloneAndOthersLoad() throws Exception {
        Map<String, Room> healthy = saveHealthyLobbyAndGame(openStore(directory));
        Path stray = directory.resolve("room-healthy-lobby - Copy.wal");
        Files.write(stray, new byte[]{1, 2, 3});

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(stray)).isTrue();
    }

    @Test
    void givenEveryFileCorrupt_whenLoaded_thenAllAreQuarantinedAndNoRoomLoads() throws Exception {
        walFile.writeCheckpoint(directory.resolve("room-one.wal"), "room-one", "{".getBytes(StandardCharsets.UTF_8));
        walFile.writeCheckpoint(directory.resolve("room-two.wal"), "room-two", "[]".getBytes(StandardCharsets.UTF_8));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded.isEmpty()).isTrue();
        assertThat(listWalFileNames()).isEqualTo(List.of());
        assertThat(Files.exists(directory.resolve("room-one.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-two.wal.corrupted"))).isTrue();
    }

    @Test
    void givenSaveDirectoryRemoved_whenLoaded_thenPersistenceExceptionIsThrown() throws Exception {
        Path saveDirectory = directory.resolve("gone");
        EncryptedWalStore store = openStore(saveDirectory);
        Files.delete(saveDirectory);

        assertThatThrownBy(store::loadAll).isInstanceOf(PersistenceException.class);
    }

    // ---- quarantine ----

    @Test
    void givenUnsavedRoom_whenQuarantined_thenItsFileIsSetAsideAndItIsNoLongerUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure, "room-bad"));
        store.save("room-bad", buildLobby("room-bad"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-bad", buildLobby("room-bad", "bob"));
        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-bad"));

        store.quarantine("room-bad", "needs a look");

        assertThat(Files.exists(directory.resolve("room-bad.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-bad.wal"))).isFalse();
        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
    }

    @Test
    void givenAQuarantinedRoom_whenLoaded_thenItIsNotLoadedAndOtherRoomsAre() {
        EncryptedWalStore store = openStore(directory);
        Room other = buildLobby("room-other");
        store.save("room-bad", buildLobby("room-bad"));
        store.save("room-other", other);
        store.quarantine("room-bad", "needs a look");

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(Map.of("room-other", other));
        assertThat(Files.exists(directory.resolve("room-bad.wal.corrupted"))).isTrue();
    }

    @Test
    void givenAnotherRoomQuarantined_whenAHealthyRoomIsSaved_thenItLoadsTheNewState() {
        EncryptedWalStore store = openStore(directory);
        store.save("room-bad", buildLobby("room-bad"));
        store.save("room-other", buildLobby("room-other"));
        store.quarantine("room-bad", "needs a look");
        Room next = buildLobby("room-other", "bob");

        store.save("room-other", next);

        assertThat(openStore(directory).loadAll()).isEqualTo(Map.of("room-other", next));
    }

    @Test
    void givenUnsavedRoomWithNoFile_whenQuarantined_thenNoFileIsCreatedAndItIsNoLongerUnsaved() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-missing", buildLobby("room-missing"));
        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-missing"));
        assertThat(listWalFileNames()).isEqualTo(List.of());

        store.quarantine("room-missing", "nothing to set aside");

        assertThat(store.unsavedRoomIds().isEmpty()).isTrue();
        assertThat(Files.exists(directory.resolve("room-missing.wal.corrupted"))).isFalse();
    }

    @Test
    void givenTwoUnsavedRooms_whenOneIsQuarantined_thenTheOtherStaysUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-still-failed", buildLobby("room-still-failed"));
        store.save("room-quarantined", buildLobby("room-quarantined"));

        store.quarantine("room-quarantined", "quarantined");

        assertThat(store.unsavedRoomIds()).isEqualTo(Set.of("room-still-failed"));
    }

    // ---- helpers ----

    // Saves a lobby and a hand in progress, so every "others still load" check covers a lobby and an active game.
    private static Map<String, Room> saveHealthyLobbyAndGame(EncryptedWalStore store) {
        Map<String, Room> healthy = new LinkedHashMap<>();
        healthy.put("room-healthy-lobby", buildLobby("room-healthy-lobby", "bob"));
        healthy.put("room-healthy-game", PersistenceTestData.buildHandInProgress("room-healthy-game"));
        healthy.forEach(store::save);
        return healthy;
    }

    // Saves a room as the given number of committed transactions and returns its file's bytes.
    private byte[] saveRoomAndReadFile(String roomId, int saves) throws IOException {
        EncryptedWalStore store = openStore(directory);
        for (int i = 0; i < saves; i++) {
            store.save(roomId, i == 0 ? buildLobby(roomId) : buildLobby(roomId, "bob"));
        }
        Path wal = directory.resolve(roomId + ".wal");
        byte[] bytes = Files.readAllBytes(wal);
        Files.delete(wal);
        return bytes;
    }

    // Puts the damaged bytes where the room's file was, next to a lobby and a game that are fine, then loads.
    private void assertDamagedFileIsQuarantinedAndHealthyRoomsLoad(String roomId, byte[] damaged)
            throws IOException {
        Map<String, Room> healthy = saveHealthyLobbyAndGame(openStore(directory));
        Files.write(directory.resolve(roomId + ".wal"), damaged);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(directory.resolve(roomId + ".wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve(roomId + ".wal"))).isFalse();
    }

    private void assertEditedRoomIsQuarantined(Consumer<JsonNode> edit) throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-null", PersistenceTestData.buildHandInProgress("room-null"));
        rewriteSavedJson("room-null", edit);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(healthy);
        assertThat(Files.exists(directory.resolve("room-null.wal.corrupted"))).isTrue();
        assertThat(Files.exists(directory.resolve("room-null.wal"))).isFalse();
    }

    // Cuts the second commit of a two-save file after keptBytes and checks that loadAll truncates it back.
    private void assertTornCommitIsRepairedOnLoad(int keptBytes) throws Exception {
        String roomId = "room-cut";
        Room accepted = buildLobby(roomId);
        int secondCommitStart = writeRoomWithTornSecondCommit(roomId, accepted, keptBytes);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertThat(loaded).isEqualTo(Map.of(roomId, accepted));
        assertThat(Files.size(directory.resolve(roomId + ".wal"))).isEqualTo(secondCommitStart);
    }

    private int writeRoomWithTornSecondCommit(String roomId, Room accepted, int keptBytes) throws IOException {
        EncryptedWalStore writer = openStore(directory);
        writer.save(roomId, accepted);
        writer.save(roomId, buildLobby(roomId, "bob"));
        Path wal = directory.resolve(roomId + ".wal");
        byte[] bytes = Files.readAllBytes(wal);
        int secondCommitStart = WalFile.findFrameStarts(bytes).get(1);
        Files.write(wal, Arrays.copyOf(bytes, secondCommitStart + keptBytes));
        return secondCommitStart;
    }

    // Replaces a saved room's JSON with the result of the edit, written as a valid, authenticated file.
    private void rewriteSavedJson(String roomId, Consumer<JsonNode> edit) throws Exception {
        Path wal = directory.resolve(roomId + ".wal");
        JsonMapper plain = JsonMapper.builder().build();
        JsonNode root = plain.readTree(walFile.readLatestPayload(wal));
        edit.accept(root);
        walFile.writeCheckpoint(wal, roomId, plain.writeValueAsBytes(root));
    }

    private List<String> listWalFileNames() throws IOException {
        try (var paths = Files.list(directory)) {
            return paths.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".wal")).sorted()
                    .toList();
        }
    }

    // Checks that the sample rooms really reach every record and both states of every Optional.
    private static void assertEveryRecordAndOptionalIsFilled(Map<String, Room> rooms) {
        Room lobby = rooms.get("room-lobby");
        assertThat(lobby.config().settings().passwordHash().isPresent()).isTrue();
        assertThat(rooms.get("room-public").config().settings().passwordHash().isEmpty()).isTrue();
        assertThat(lobby.game().isEmpty()).isTrue();
        assertThat(lobby.scheduledEvents().keySet().stream().anyMatch(key -> key.playerName().isPresent())).isTrue();
        assertThat(lobby.scheduledEvents().keySet().stream().anyMatch(key -> key.playerName().isEmpty())).isTrue();
        Game preflop = rooms.get("room-preflop").game().orElseThrow();
        assertThat(preflop.deck().next() > 0).isTrue();
        assertThat(preflop.players().getFirst().holeCards().isEmpty()).isFalse();
        assertThat(preflop.betting().actedPlayers().isEmpty()).isFalse();
        assertThat(preflop.currentPlayer().isPresent()).isTrue();
        assertThat(preflop.readyGate()).isEqualTo(ReadyGateState.CLOSED);
        assertThat(rooms.get("room-flop").game().orElseThrow().communityCards().size()).isEqualTo(3);
        assertThat(rooms.get("room-turn").game().orElseThrow().communityCards().size()).isEqualTo(4);
        assertThat(rooms.get("room-river").game().orElseThrow().communityCards().size()).isEqualTo(5);
        assertThat(rooms.get("room-runout").game().orElseThrow().stage() instanceof Stage.RunningOut).isTrue();
        Game showdown = rooms.get("room-showdown").game().orElseThrow();
        assertThat(showdown.lastHandPayout().orElseThrow().wentToShowdown()).isTrue();
        assertThat(showdown.lastHandPayout().orElseThrow().potWinnings().isEmpty()).isFalse();
        Game foldWin = rooms.get("room-fold-win").game().orElseThrow();
        assertThat(foldWin.lastHandPayout().orElseThrow().wentToShowdown()).isFalse();
        assertThat(foldWin.readyGate()).isEqualTo(ReadyGateState.COUNTING_DOWN);
        assertThat(foldWin.isReadyForNextHand("alice")).isTrue();
        assertThat(rooms.get("room-waiting").game().orElseThrow().readyGate()).isEqualTo(ReadyGateState.WAITING_FOR_PLAYERS);
        GameEnd forfeit = rooms.get("room-forfeit").game().orElseThrow().gameEnd().orElseThrow();
        assertThat(forfeit.forfeit()).isTrue();
        assertThat(forfeit.forfeitedPlayers().isEmpty()).isFalse();
        assertThat(forfeit.winner().isPresent()).isTrue();
        GameEnd abandoned = rooms.get("room-abandoned").game().orElseThrow().gameEnd().orElseThrow();
        assertThat(abandoned.abandoned()).isTrue();
        assertThat(abandoned.winner().isEmpty()).isTrue();
        GameEnd chipWin = rooms.get("room-chip-win").game().orElseThrow().gameEnd().orElseThrow();
        assertThat(chipWin.reason().isEmpty()).isTrue();
        Game refunded = rooms.get("room-refund").game().orElseThrow();
        assertThat(refunded.lastHandPayout().orElseThrow().refunds().isEmpty()).isFalse();
    }

    // Fails the chosen step for every room while the reference holds a fault point.
    private static WalFaultInjector failAt(AtomicReference<WalFaultPoint> failure) {
        return (point, roomId) -> {
            if (point == failure.get()) {
                throw new PersistenceException("injected " + point);
            }
        };
    }

    // As above, but only for one room.
    private static WalFaultInjector failAt(AtomicReference<WalFaultPoint> failure, String failingRoomId) {
        return (point, roomId) -> {
            if (point == failure.get() && roomId.equals(failingRoomId)) {
                throw new PersistenceException("injected " + point);
            }
        };
    }

    private static EncryptedWalStore openStore(Path saveDirectory) {
        return openStore(saveDirectory, WalFaultInjector.NONE);
    }

    private static EncryptedWalStore openStore(Path saveDirectory, EncryptionKeyring keyring) {
        return new EncryptedWalStore(buildProperties(saveDirectory, 1000, 16_777_216L), keyring,
                WalFaultInjector.NONE);
    }

    private static EncryptedWalStore openStore(Path saveDirectory, WalFaultInjector injector) {
        return new EncryptedWalStore(buildProperties(saveDirectory, 1000, 16_777_216L),
                buildKeyring("current", KEY_VALUE), injector);
    }

    private static PersistenceProperties buildProperties(Path saveDirectory, int compactAfterRecords,
            long compactAfterBytes) {
        return new PersistenceProperties(true, saveDirectory, "current", Map.of(), compactAfterRecords,
                compactAfterBytes, 5000L);
    }

    private static EncryptionKeyring buildKeyring(String id, byte value) {
        return new EncryptionKeyring(id, Map.of(id, new SecretKeySpec(buildKeyBytes(value), "AES")));
    }

    private static byte[] buildKeyBytes(byte value) {
        byte[] key = new byte[32];
        Arrays.fill(key, value);
        return key;
    }
}
