package com.pokergame.persistence;

import static com.pokergame.persistence.PersistenceTestData.buildLobby;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pokergame.persistence.PersistenceTestData.WalFile;
import com.pokergame.room.Game;
import com.pokergame.room.GameEnd;
import com.pokergame.room.ReadyGateState;
import com.pokergame.room.Room;
import com.pokergame.room.Stage;
import java.io.IOException;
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
        assertEveryRecordAndOptionalIsFilled(saved);
        EncryptedWalStore writer = openStore(directory);
        saved.forEach(writer::save);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(saved, loaded);
    }

    @Test
    void givenHealthySave_whenChecked_thenNoRoomIsUnsaved() {
        EncryptedWalStore store = openStore(directory);

        store.save("room-healthy", buildLobby("room-healthy"));

        assertTrue(store.unsavedRoomIds().isEmpty());
    }

    @Test
    void givenRoomSavedTwice_whenLoaded_thenTheLatestStateIsLoaded() {
        EncryptedWalStore writer = openStore(directory);
        Room second = buildLobby("room-twice", "bob");

        writer.save("room-twice", buildLobby("room-twice"));
        writer.save("room-twice", second);

        assertEquals(Map.of("room-twice", second), openStore(directory).loadAll());
    }

    @Test
    void givenSavedRoom_whenTheFileIsRead_thenNoPasswordHashOrCardAppearsInPlaintext() throws Exception {
        openStore(directory).save("room-secret", PersistenceTestData.buildHandInProgress("room-secret"));

        String walBytes = Files.readString(directory.resolve("room-secret.wal"), StandardCharsets.ISO_8859_1);

        assertFalse(walBytes.contains(PersistenceTestData.PASSWORD_HASH));
        assertFalse(walBytes.contains("holeCards"));
    }

    @Test
    void givenDeletedRoom_whenSavedAgain_thenItLoadsWithItsNewState() {
        EncryptedWalStore store = openStore(directory);
        store.save("room-again", buildLobby("room-again"));
        store.delete("room-again");
        Room revived = buildLobby("room-again", "bob");

        store.save("room-again", revived);

        assertEquals(Map.of("room-again", revived), openStore(directory).loadAll());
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
                expected.put(roomId, buildLobby(roomId, "bob", "carol"));
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    store.save(roomId, buildLobby(roomId));
                    store.save(roomId, buildLobby(roomId, "bob"));
                    store.save(roomId, expected.get(roomId));
                    return null;
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }

        EncryptedWalStore restarted = openStore(directory);
        assertEquals(expected, restarted.loadAll());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"../evil", "bad room", ""})
    void givenInvalidRoomId_whenSaved_thenPersistenceExceptionIsThrown(String roomId) {
        EncryptedWalStore store = openStore(directory);
        Room room = buildLobby("room-path");

        assertThrows(PersistenceException.class, () -> store.save(roomId, room));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"../evil", "bad room", ""})
    void givenInvalidRoomId_whenDeleted_thenPersistenceExceptionIsThrown(String roomId) {
        EncryptedWalStore store = openStore(directory);

        assertThrows(PersistenceException.class, () -> store.delete(roomId));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"../../evil-path", "bad room spaces", ""})
    void givenInvalidRoomId_whenQuarantined_thenPersistenceExceptionIsThrown(String roomId) {
        EncryptedWalStore store = openStore(directory);

        assertThrows(PersistenceException.class, () -> store.quarantine(roomId, "traversal"));
    }

    @Test
    void givenNullRoom_whenSaved_thenNullPointerExceptionIsThrown() {
        EncryptedWalStore store = openStore(directory);

        assertThrows(NullPointerException.class, () -> store.save("room-null", null));
    }

    // ---- the file format ----

    @Test
    void givenSavedRoom_whenTheFileIsInspected_thenItHoldsAPrepareAndACommitWithTheRoomEncrypted() throws Exception {
        openStore(directory).save("room-format", buildLobby("room-format"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-format.wal"));

        assertEquals(List.of(1L, 2L), records.stream().map(WalFile.Record::sequence).toList());
        assertEquals(List.of(WalFile.PREPARE, WalFile.COMMIT), records.stream().map(WalFile.Record::type).toList());
        assertEquals(records.get(0).transactionId(), records.get(1).transactionId());
        assertEquals(0, records.get(0).payload().length);
        assertTrue(new String(records.get(1).payload(), StandardCharsets.UTF_8).contains("\"room-format\""));
    }

    @Test
    void givenRoomSavedTwice_whenTheFileIsInspected_thenTheSequencesContinue() throws Exception {
        EncryptedWalStore store = openStore(directory);
        store.save("room-format", buildLobby("room-format"));
        store.save("room-format", buildLobby("room-format", "bob"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-format.wal"));

        assertEquals(List.of(1L, 2L, 3L, 4L), records.stream().map(WalFile.Record::sequence).toList());
    }

    @Test
    void givenRoomRewrittenAfterAFailure_whenSavedAgain_thenTheSequencesResumeAtThree() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-resume", buildLobby("room-resume"));
        failure.set(null);
        store.save("room-resume", buildLobby("room-resume", "bob"));

        store.save("room-resume", buildLobby("room-resume", "bob", "carol"));

        List<WalFile.Record> records = walFile.read(directory.resolve("room-resume.wal"));
        assertEquals(List.of(1L, 2L, 3L, 4L), records.stream().map(WalFile.Record::sequence).toList());
    }

    // ---- damage to a room's file ----

    @Test
    void givenPrepareWithoutCommitAfterASave_whenLoaded_thenTheLastSavedStateLoads() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room saved = buildLobby("room-prepared");
        store.save("room-prepared", saved);
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-prepared", buildLobby("room-prepared", "bob"));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(Map.of("room-prepared", saved), loaded);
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

        assertTrue(cold.unsavedRoomIds().isEmpty());
        assertEquals(Map.of("room-cold", next), openStore(directory).loadAll());
        assertEquals(2, WalFile.findFrameStarts(Files.readAllBytes(wal)).size());
    }

    @Test
    void givenTornTailRepairedOnLoad_whenSavedAgain_thenItCheckpointsAndLoadsTheNewState() throws Exception {
        String roomId = "room-torn";
        writeRoomWithTornSecondCommit(roomId, buildLobby(roomId), 12);
        EncryptedWalStore restarted = openStore(directory);
        restarted.loadAll();
        Room next = buildLobby(roomId, "bob", "carol");

        restarted.save(roomId, next);

        assertTrue(restarted.unsavedRoomIds().isEmpty());
        assertEquals(Map.of(roomId, next), openStore(directory).loadAll());
        assertEquals(2, WalFile.findFrameStarts(Files.readAllBytes(directory.resolve(roomId + ".wal"))).size());
    }

    @Test
    void givenPrepareOnlyFile_whenLoaded_thenNoRoomLoadsAndTheFileIsRemoved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        openStore(directory, failAt(failure)).save("room-prepare-only", buildLobby("room-prepare-only"));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertTrue(loaded.isEmpty());
        assertFalse(Files.exists(directory.resolve("room-prepare-only.wal")));
    }

    @Test
    void givenPrepareOnlyFileWithATornTail_whenLoaded_thenNoRoomLoadsAndTheFileIsRemoved() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        openStore(directory, failAt(failure)).save("room-torn-prepare", buildLobby("room-torn-prepare"));
        Files.write(directory.resolve("room-torn-prepare.wal"), new byte[]{1, 2, 3}, StandardOpenOption.APPEND);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertTrue(loaded.isEmpty());
        assertFalse(Files.exists(directory.resolve("room-torn-prepare.wal")));
    }

    @Test
    void givenUncommittedFileCannotBeRemoved_whenLoaded_thenOtherRoomsLoadAndTheFileIsNotQuarantined() {
        AtomicReference<WalFaultPoint> writeFailure = new AtomicReference<>();
        EncryptedWalStore writer = openStore(directory, failAt(writeFailure, "room-uncommitted"));
        Room valid = buildLobby("room-valid");
        writer.save("room-valid", valid);
        writeFailure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        writer.save("room-uncommitted", buildLobby("room-uncommitted"));
        AtomicReference<WalFaultPoint> loadFailure = new AtomicReference<>(WalFaultPoint.BEFORE_DELETE);
        EncryptedWalStore recovering = openStore(directory, failAt(loadFailure, "room-uncommitted"));

        Map<String, Room> loaded = assertDoesNotThrow(recovering::loadAll);

        assertEquals(Map.of("room-valid", valid), loaded);
        assertTrue(recovering.unsavedRoomIds().isEmpty());
        assertTrue(Files.exists(directory.resolve("room-uncommitted.wal")));
        assertFalse(Files.exists(directory.resolve("room-uncommitted.wal.corrupted")));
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
    void givenFlippedByteInTheMiddleOfTheFile_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-middle-tamper", 2);
        wal[wal.length / 2] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-middle-tamper", wal);
    }

    @Test
    void givenFlippedSequenceByte_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-aad-tamper", 1);
        int commitFrameStart = WalFile.findFrameStarts(wal).get(1);
        wal[commitFrameStart + WalFile.FRAME_HEADER_BYTES + Long.BYTES - 1] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-aad-tamper", wal);
    }

    @Test
    void givenFlippedFrameMagic_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = saveRoomAndReadFile("room-magic-tamper", 1);
        wal[0] ^= 1;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-magic-tamper", wal);
    }

    @Test
    void givenBadFrameHeader_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        byte[] wal = new byte[32];
        wal[0] = (byte) 0xDE;
        wal[1] = (byte) 0xAD;

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-bad-header", wal);
    }

    @Test
    void givenMissingTransactionFrames_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        List<byte[]> frames = WalFile.splitIntoFrames(saveRoomAndReadFile("room-gapped", 3));

        byte[] gapped = WalFile.concatenate(frames.get(0), frames.get(1), frames.get(4), frames.get(5));

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-gapped", gapped);
    }

    @Test
    void givenReorderedTransactions_whenLoaded_thenTheFileIsQuarantined() throws Exception {
        List<byte[]> frames = WalFile.splitIntoFrames(saveRoomAndReadFile("room-reordered", 3));

        byte[] reordered = WalFile.concatenate(frames.get(2), frames.get(3), frames.get(0), frames.get(1));

        assertDamagedFileIsQuarantinedAndHealthyRoomsLoad("room-reordered", reordered);
    }

    @Test
    void givenCommitWithNoMatchingPrepareAndATornTail_whenLoaded_thenTheFileIsQuarantinedUntouched()
            throws Exception {
        Path wal = directory.resolve("room-unpaired.wal");
        walFile.write(wal, "room-unpaired", List.of(
                new WalFile.Record(1, UUID.randomUUID(), WalFile.PREPARE, new byte[0]),
                new WalFile.Record(2, UUID.randomUUID(), WalFile.COMMIT, new byte[]{1})));
        Files.write(wal, new byte[]{9, 9, 9}, StandardOpenOption.APPEND);
        byte[] before = Files.readAllBytes(wal);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertTrue(loaded.isEmpty());
        assertFalse(Files.exists(wal));
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("room-unpaired.wal.corrupted")));
    }

    @Test
    void givenWalCopiedToAnotherRoom_whenLoaded_thenOnlyTheCopyIsQuarantined() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Room original = buildLobby("room-a");
        store.save("room-a", original);
        Files.copy(directory.resolve("room-a.wal"), directory.resolve("room-b.wal"),
                StandardCopyOption.REPLACE_EXISTING);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(Map.of("room-a", original), loaded);
        assertTrue(Files.exists(directory.resolve("room-b.wal.corrupted")));
        assertFalse(Files.exists(directory.resolve("room-b.wal")));
    }

    // ---- keys ----

    @Test
    void givenKeyMissingForASavedRoom_whenLoaded_thenMissingKeyIsReportedAndTheFileIsUntouched() throws Exception {
        openStore(directory, buildKeyring("old", (byte) 2)).save("room-old-key", buildLobby("room-old-key"));
        Path wal = directory.resolve("room-old-key.wal");
        byte[] original = Files.readAllBytes(wal);
        EncryptedWalStore missingKey = openStore(directory, buildKeyring("current", (byte) 3));

        MissingPersistenceKeyException failure =
                assertThrows(MissingPersistenceKeyException.class, missingKey::loadAll);

        assertEquals("Required persistence key is unavailable: old", failure.getMessage());
        assertArrayEquals(original, Files.readAllBytes(wal));
        assertFalse(Files.exists(directory.resolve("room-old-key.wal.corrupted")));
    }

    @Test
    void givenMissingKeyIsRestored_whenLoaded_thenTheRoomLoads() {
        EncryptionKeyring old = buildKeyring("old", (byte) 2);
        Room room = buildLobby("room-old-key");
        openStore(directory, old).save("room-old-key", room);
        assertThrows(MissingPersistenceKeyException.class,
                openStore(directory, buildKeyring("current", (byte) 3))::loadAll);

        Map<String, Room> loaded = openStore(directory, old).loadAll();

        assertEquals(Map.of("room-old-key", room), loaded);
    }

    @Test
    void givenRotatedKeyring_whenSavedPastTheCompactionThreshold_thenTheFileOpensWithOnlyTheCurrentKey() {
        Room room = buildLobby("room-rotate");
        openStore(directory, buildKeyring("old", (byte) 4)).save("room-rotate", room);
        EncryptionKeyring rotated = new EncryptionKeyring("current", Map.of(
                "old", new SecretKeySpec(buildKeyBytes((byte) 4), "AES"),
                "current", new SecretKeySpec(buildKeyBytes((byte) 5), "AES")));
        EncryptedWalStore rotating = new EncryptedWalStore(buildProperties(directory, 2, 16_777_216L), rotated,
                WalFaultInjector.NONE);
        assertEquals(Map.of("room-rotate", room), rotating.loadAll());

        rotating.save("room-rotate", room);

        assertEquals(Map.of("room-rotate", room), openStore(directory, buildKeyring("current", (byte) 5)).loadAll());
    }

    // ---- write failures ----

    @ParameterizedTest
    @EnumSource(value = WalFaultPoint.class,
            names = {"BEFORE_PREPARE_WRITE", "BEFORE_COMMIT_WRITE", "BEFORE_FLUSH"})
    void givenWriteFailsAtAStep_whenSaved_thenNothingIsThrownAndTheRoomIsUnsaved(WalFaultPoint point) {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-fail", buildLobby("room-fail"));
        failure.set(point);

        assertDoesNotThrow(() -> store.save("room-fail", buildLobby("room-fail", "bob")));

        assertEquals(Set.of("room-fail"), store.unsavedRoomIds());
    }

    @ParameterizedTest
    @EnumSource(value = WalFaultPoint.class,
            names = {"BEFORE_PREPARE_WRITE", "BEFORE_COMMIT_WRITE", "BEFORE_FLUSH"})
    void givenWriteFailureThatHeals_whenSavedAgain_thenTheLatestStateLoadsAndTheRoomIsNoLongerUnsaved(
            WalFaultPoint point) {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        Room latest = buildLobby("room-heal", "bob");
        store.save("room-heal", buildLobby("room-heal"));
        failure.set(point);
        store.save("room-heal", latest);
        assertEquals(Set.of("room-heal"), store.unsavedRoomIds());
        failure.set(null);

        store.save("room-heal", latest);

        assertTrue(store.unsavedRoomIds().isEmpty());
        assertEquals(Map.of("room-heal", latest), openStore(directory).loadAll());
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
        assertEquals(List.of(1L, 2L), records.stream().map(WalFile.Record::sequence).toList());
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

        assertEquals(Set.of("room-bad"), store.unsavedRoomIds());
        assertEquals(good, openStore(directory).loadAll().get("room-good"));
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

        assertEquals(Set.of("room-bad"), store.unsavedRoomIds());
        assertFalse(Files.exists(directory.resolve("room-gone.wal")));
    }

    @Test
    void givenTwoUnsavedRooms_whenOneSavesAgain_thenOnlyTheOtherStaysUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-a", buildLobby("room-a"));
        store.save("room-b", buildLobby("room-b"));
        assertEquals(Set.of("room-a", "room-b"), store.unsavedRoomIds());
        failure.set(null);

        store.save("room-a", buildLobby("room-a", "bob"));

        assertEquals(Set.of("room-b"), store.unsavedRoomIds());
    }

    // ---- compaction ----

    @Test
    void givenManySaves_whenRecordThresholdIsReached_thenTheWalIsCompactedAndTheLatestStateLoads()
            throws Exception {
        EncryptionKeyring keys = buildKeyring("current", KEY_VALUE);
        EncryptedWalStore store = new EncryptedWalStore(buildProperties(directory, 6, 16_777_216L), keys,
                WalFaultInjector.NONE);
        Room room = buildLobby("room-compact");
        Path wal = directory.resolve("room-compact.wal");

        store.save("room-compact", room);
        store.save("room-compact", room);
        long beforeCompaction = Files.size(wal);
        store.save("room-compact", room);

        assertTrue(Files.size(wal) < beforeCompaction);
        assertEquals(2, WalFile.findFrameStarts(Files.readAllBytes(wal)).size());
        assertEquals(Map.of("room-compact", room), openStore(directory).loadAll());
    }

    @Test
    void givenWalPastTheByteThreshold_whenSaved_thenItIsCompactedAfterEverySave() throws Exception {
        EncryptedWalStore store = new EncryptedWalStore(buildProperties(directory, 1000, 1L),
                buildKeyring("current", KEY_VALUE), WalFaultInjector.NONE);
        Room room = buildLobby("room-bytes");

        store.save("room-bytes", room);
        store.save("room-bytes", room);
        store.save("room-bytes", room);

        assertEquals(2, WalFile.findFrameStarts(Files.readAllBytes(directory.resolve("room-bytes.wal"))).size());
    }

    @Test
    void givenCompactionFails_whenSaved_thenTheRoomIsUnsavedButItsCommittedStateStillLoads() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMPACTION_REPLACE);
        EncryptedWalStore store = new EncryptedWalStore(buildProperties(directory, 2, 16_777_216L),
                buildKeyring("current", KEY_VALUE), failAt(failure));
        Room room = buildLobby("room-compact-fail", "bob");

        store.save("room-compact-fail", room);

        assertEquals(Set.of("room-compact-fail"), store.unsavedRoomIds());
        assertEquals(Map.of("room-compact-fail", room), openStore(directory).loadAll());
    }

    @Test
    void givenOrphanedCompactingFiles_whenTheStoreOpens_thenTheyAreDeleted() throws Exception {
        Path orphan = directory.resolve("room-orphan.wal.compacting");
        Path other = directory.resolve("other.wal.compacting");
        Files.write(orphan, new byte[]{1, 2, 3, 4, 5});
        Files.write(other, new byte[]{6, 7, 8, 9, 10});

        openStore(directory);

        assertFalse(Files.exists(orphan));
        assertFalse(Files.exists(other));
    }

    @Test
    void givenOrphanedCompactingFile_whenLoaded_thenItIsDeletedAndTheRoomStillLoads() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Room room = buildLobby("room-orphan");
        store.save("room-orphan", room);
        Path orphan = directory.resolve("room-orphan.wal.compacting");
        Files.write(orphan, new byte[]{1, 2, 3});

        Map<String, Room> loaded = store.loadAll();

        assertEquals(Map.of("room-orphan", room), loaded);
        assertFalse(Files.exists(orphan));
    }

    // ---- delete and tombstones ----

    @Test
    void givenSavedRoom_whenDeleted_thenItsFileIsGoneAndItDoesNotLoad() {
        EncryptedWalStore store = openStore(directory);
        store.save("room-delete", buildLobby("room-delete"));

        store.delete("room-delete");

        assertFalse(Files.exists(directory.resolve("room-delete.wal")));
        assertTrue(store.unsavedRoomIds().isEmpty());
        assertTrue(openStore(directory).loadAll().isEmpty());
    }

    @Test
    void givenRoomNeverSaved_whenDeleted_thenNothingIsLeftBehind() throws Exception {
        EncryptedWalStore store = openStore(directory);

        assertDoesNotThrow(() -> store.delete("room-never-saved"));

        assertEquals(List.of(), listWalFileNames());
        assertTrue(store.unsavedRoomIds().isEmpty());
    }

    @Test
    void givenUnsavedRoom_whenDeleted_thenItIsNoLongerUnsavedAndItsFileIsGone() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-failed", buildLobby("room-failed"));
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-failed", buildLobby("room-failed", "bob"));
        assertEquals(Set.of("room-failed"), store.unsavedRoomIds());
        failure.set(null);

        store.delete("room-failed");

        assertTrue(store.unsavedRoomIds().isEmpty());
        assertFalse(Files.exists(directory.resolve("room-failed.wal")));
    }

    @Test
    void givenFileCannotBeRemoved_whenDeleteIsRetried_thenNoSecondTombstoneIsWritten() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-stuck", buildLobby("room-stuck"));
        Path wal = directory.resolve("room-stuck.wal");
        failure.set(WalFaultPoint.BEFORE_DELETE);
        store.delete("room-stuck");
        long afterTombstone = Files.size(wal);

        store.delete("room-stuck");

        assertEquals(Set.of("room-stuck"), store.unsavedRoomIds());
        assertEquals(afterTombstone, Files.size(wal));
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

        assertFalse(Files.exists(directory.resolve("room-stuck.wal")));
        assertTrue(store.unsavedRoomIds().isEmpty());
    }

    @Test
    void givenTombstoneWriteFails_whenDeleted_thenTheRoomIsUnsavedAndItsFileStays() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-tomb-fail", buildLobby("room-tomb-fail"));
        failure.set(WalFaultPoint.BEFORE_PREPARE_WRITE);

        store.delete("room-tomb-fail");

        assertEquals(Set.of("room-tomb-fail"), store.unsavedRoomIds());
        assertTrue(Files.exists(directory.resolve("room-tomb-fail.wal")));
    }

    @Test
    void givenTombstoneWriteFailed_whenDeleteIsRetriedAfterItHeals_thenTheFileIsRemoved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-tomb-fail", buildLobby("room-tomb-fail"));
        failure.set(WalFaultPoint.BEFORE_PREPARE_WRITE);
        store.delete("room-tomb-fail");
        failure.set(null);

        store.delete("room-tomb-fail");

        assertTrue(store.unsavedRoomIds().isEmpty());
        assertFalse(Files.exists(directory.resolve("room-tomb-fail.wal")));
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
        assertTrue(Files.exists(directory.resolve("room-tombstoned.wal")));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(Map.of("room-kept", kept), loaded);
        assertFalse(Files.exists(directory.resolve("room-tombstoned.wal")));
        assertFalse(Files.exists(directory.resolve("room-tombstoned.wal.corrupted")));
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

        assertEquals(Map.of("room-kept", kept), loaded);
        assertTrue(recovering.unsavedRoomIds().isEmpty());
        assertTrue(Files.exists(directory.resolve("room-stuck.wal")));
        assertFalse(Files.exists(directory.resolve("room-stuck.wal.corrupted")));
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

        assertEquals(Map.of("room-revived", room), openStore(directory).loadAll());
        assertTrue(store.unsavedRoomIds().isEmpty());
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

        assertTrue(openStore(directory).loadAll().isEmpty());
    }

    // ---- bad contents ----

    @Test
    void givenSavedRoomWithAnUnknownProperty_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-extra", buildLobby("room-extra"));
        rewriteSavedJson("room-extra", root -> ((ObjectNode) root.get("room")).put("surprise", 1));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(directory.resolve("room-extra.wal.corrupted")));
        assertFalse(Files.exists(directory.resolve("room-extra.wal")));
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

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(directory.resolve("room-missing.wal.corrupted")));
    }

    @Test
    void givenSavedRoomBreakingARecordRule_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-invalid", PersistenceTestData.buildHandInProgress("room-invalid"));
        rewriteSavedJson("room-invalid",
                root -> ((ObjectNode) root.get("room").get("game").get("players").get(0)).put("chips", -5));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(directory.resolve("room-invalid.wal.corrupted")));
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

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(directory.resolve("room-garbage.wal.corrupted")));
    }

    @Test
    void givenRoomSavedUnderAnotherRoomsId_whenLoaded_thenTheFileIsQuarantinedAndOthersLoad() {
        EncryptedWalStore store = openStore(directory);
        Room right = buildLobby("room-right");
        store.save("room-right", right);
        store.save("room-wrong", buildLobby("room-other"));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(Map.of("room-right", right), loaded);
        assertTrue(Files.exists(directory.resolve("room-wrong.wal.corrupted")));
    }

    @Test
    void givenFileNameThatIsNotARoomId_whenLoaded_thenItIsLeftAloneAndOthersLoad() throws Exception {
        Map<String, Room> healthy = saveHealthyLobbyAndGame(openStore(directory));
        Path stray = directory.resolve("room-healthy-lobby - Copy.wal");
        Files.write(stray, new byte[]{1, 2, 3});

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(stray));
    }

    @Test
    void givenEveryFileCorrupt_whenLoaded_thenAllAreQuarantinedAndNoRoomLoads() throws Exception {
        walFile.writeCheckpoint(directory.resolve("room-one.wal"), "room-one", "{".getBytes(StandardCharsets.UTF_8));
        walFile.writeCheckpoint(directory.resolve("room-two.wal"), "room-two", "[]".getBytes(StandardCharsets.UTF_8));

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertTrue(loaded.isEmpty());
        assertEquals(List.of(), listWalFileNames());
        assertTrue(Files.exists(directory.resolve("room-one.wal.corrupted")));
        assertTrue(Files.exists(directory.resolve("room-two.wal.corrupted")));
    }

    @Test
    void givenSaveDirectoryRemoved_whenLoaded_thenPersistenceExceptionIsThrown() throws Exception {
        Path saveDirectory = directory.resolve("gone");
        EncryptedWalStore store = openStore(saveDirectory);
        Files.delete(saveDirectory);

        assertThrows(PersistenceException.class, store::loadAll);
    }

    // ---- quarantine ----

    @Test
    void givenUnsavedRoom_whenQuarantined_thenItsFileIsSetAsideAndItIsNoLongerUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>();
        EncryptedWalStore store = openStore(directory, failAt(failure, "room-bad"));
        Room other = buildLobby("room-other");
        store.save("room-bad", buildLobby("room-bad"));
        store.save("room-other", other);
        failure.set(WalFaultPoint.BEFORE_COMMIT_WRITE);
        store.save("room-bad", buildLobby("room-bad", "bob"));
        assertEquals(Set.of("room-bad"), store.unsavedRoomIds());

        store.quarantine("room-bad", "needs a look");

        assertTrue(Files.exists(directory.resolve("room-bad.wal.corrupted")));
        assertFalse(Files.exists(directory.resolve("room-bad.wal")));
        assertTrue(store.unsavedRoomIds().isEmpty());
    }

    @Test
    void givenAQuarantinedRoom_whenLoaded_thenItIsNotLoadedAndOtherRoomsAre() {
        EncryptedWalStore store = openStore(directory);
        Room other = buildLobby("room-other");
        store.save("room-bad", buildLobby("room-bad"));
        store.save("room-other", other);
        store.quarantine("room-bad", "needs a look");

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(Map.of("room-other", other), loaded);
        assertTrue(Files.exists(directory.resolve("room-bad.wal.corrupted")));
    }

    @Test
    void givenAnotherRoomQuarantined_whenAHealthyRoomIsSaved_thenItLoadsTheNewState() {
        EncryptedWalStore store = openStore(directory);
        store.save("room-bad", buildLobby("room-bad"));
        store.save("room-other", buildLobby("room-other"));
        store.quarantine("room-bad", "needs a look");
        Room next = buildLobby("room-other", "bob");

        store.save("room-other", next);

        assertEquals(Map.of("room-other", next), openStore(directory).loadAll());
    }

    @Test
    void givenUnsavedRoomWithNoFile_whenQuarantined_thenNoFileIsCreatedAndItIsNoLongerUnsaved() throws Exception {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_PREPARE_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-missing", buildLobby("room-missing"));
        assertEquals(Set.of("room-missing"), store.unsavedRoomIds());
        assertEquals(List.of(), listWalFileNames());

        store.quarantine("room-missing", "nothing to set aside");

        assertTrue(store.unsavedRoomIds().isEmpty());
        assertFalse(Files.exists(directory.resolve("room-missing.wal.corrupted")));
    }

    @Test
    void givenTwoUnsavedRooms_whenOneIsQuarantined_thenTheOtherStaysUnsaved() {
        AtomicReference<WalFaultPoint> failure = new AtomicReference<>(WalFaultPoint.BEFORE_COMMIT_WRITE);
        EncryptedWalStore store = openStore(directory, failAt(failure));
        store.save("room-still-failed", buildLobby("room-still-failed"));
        store.save("room-quarantined", buildLobby("room-quarantined"));

        store.quarantine("room-quarantined", "quarantined");

        assertEquals(Set.of("room-still-failed"), store.unsavedRoomIds());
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

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(directory.resolve(roomId + ".wal.corrupted")));
        assertFalse(Files.exists(directory.resolve(roomId + ".wal")));
    }

    private void assertEditedRoomIsQuarantined(Consumer<JsonNode> edit) throws Exception {
        EncryptedWalStore store = openStore(directory);
        Map<String, Room> healthy = saveHealthyLobbyAndGame(store);
        store.save("room-null", PersistenceTestData.buildHandInProgress("room-null"));
        rewriteSavedJson("room-null", edit);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(healthy, loaded);
        assertTrue(Files.exists(directory.resolve("room-null.wal.corrupted")));
    }

    // Cuts the second commit of a two-save file after keptBytes and checks that loadAll truncates it back.
    private void assertTornCommitIsRepairedOnLoad(int keptBytes) throws Exception {
        String roomId = "room-cut";
        Room accepted = buildLobby(roomId);
        int secondCommitStart = writeRoomWithTornSecondCommit(roomId, accepted, keptBytes);

        Map<String, Room> loaded = openStore(directory).loadAll();

        assertEquals(Map.of(roomId, accepted), loaded);
        assertEquals(secondCommitStart, Files.size(directory.resolve(roomId + ".wal")));
    }

    private int writeRoomWithTornSecondCommit(String roomId, Room accepted, int keptBytes) throws IOException {
        EncryptedWalStore writer = openStore(directory);
        writer.save(roomId, accepted);
        writer.save(roomId, buildLobby(roomId, "bob"));
        Path wal = directory.resolve(roomId + ".wal");
        byte[] bytes = Files.readAllBytes(wal);
        int secondCommitStart = WalFile.findFrameStarts(bytes).get(3);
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
        assertTrue(lobby.config().settings().passwordHash().isPresent());
        assertTrue(rooms.get("room-public").config().settings().passwordHash().isEmpty());
        assertTrue(lobby.game().isEmpty());
        assertTrue(lobby.scheduledEvents().keySet().stream().anyMatch(key -> key.playerName().isPresent()));
        assertTrue(lobby.scheduledEvents().keySet().stream().anyMatch(key -> key.playerName().isEmpty()));
        Game preflop = rooms.get("room-preflop").game().orElseThrow();
        assertTrue(preflop.deck().next() > 0);
        assertFalse(preflop.players().getFirst().holeCards().isEmpty());
        assertFalse(preflop.betting().actedPlayers().isEmpty());
        assertTrue(preflop.currentPlayer().isPresent());
        assertEquals(ReadyGateState.CLOSED, preflop.readyGate());
        assertEquals(3, rooms.get("room-flop").game().orElseThrow().communityCards().size());
        assertEquals(4, rooms.get("room-turn").game().orElseThrow().communityCards().size());
        assertEquals(5, rooms.get("room-river").game().orElseThrow().communityCards().size());
        assertTrue(rooms.get("room-runout").game().orElseThrow().stage() instanceof Stage.RunningOut);
        Game showdown = rooms.get("room-showdown").game().orElseThrow();
        assertTrue(showdown.lastHandPayout().orElseThrow().wentToShowdown());
        assertFalse(showdown.lastHandPayout().orElseThrow().potWinnings().isEmpty());
        Game foldWin = rooms.get("room-fold-win").game().orElseThrow();
        assertFalse(foldWin.lastHandPayout().orElseThrow().wentToShowdown());
        assertEquals(ReadyGateState.COUNTING_DOWN, foldWin.readyGate());
        assertTrue(foldWin.isReadyForNextHand("alice"));
        assertEquals(ReadyGateState.WAITING_FOR_PLAYERS,
                rooms.get("room-waiting").game().orElseThrow().readyGate());
        GameEnd forfeit = rooms.get("room-forfeit").game().orElseThrow().gameEnd().orElseThrow();
        assertTrue(forfeit.forfeit());
        assertFalse(forfeit.forfeitedPlayers().isEmpty());
        assertTrue(forfeit.winner().isPresent());
        GameEnd abandoned = rooms.get("room-abandoned").game().orElseThrow().gameEnd().orElseThrow();
        assertTrue(abandoned.abandoned());
        assertTrue(abandoned.winner().isEmpty());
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
