package com.pokergame.persistence;

import static java.util.Objects.requireNonNull;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.pokergame.room.Room;
import com.pokergame.room.ScheduledEventKey;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.room.Stage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * Saves rooms to disk as JSON inside an encrypted Write-Ahead Log, with one file per room.
 * Each record is encrypted on its own and bound to its room, so a cut-off write or a copied file is detected.
 */
final class EncryptedWalStore implements RoomStore {
    private static final Logger logger = LoggerFactory.getLogger(EncryptedWalStore.class);
    private static final int MAGIC = 0x504B574C; // PKWL
    private static final int NONCE_LENGTH = 12;
    private static final int MAX_FRAME_LENGTH = 64 * 1024 * 1024;
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BYTES = 16;
    private static final int GCM_TAG_BITS = GCM_TAG_BYTES * Byte.SIZE;
    private static final int FRAME_HEADER_BYTES = 8; // magic + body length
    // Associated-data layout: sequence, transaction id (two longs), record type, then two length-prefixed strings.
    private static final int AAD_FIXED_BYTES = Long.BYTES + 2 * Long.BYTES + Byte.BYTES;
    private static final int AAD_LENGTH_PREFIX_BYTES = Short.BYTES;
    private static final long FIRST_SEQUENCE = 1L;
    // A fresh WAL written by a checkpoint holds exactly one prepare (1) and one commit (2), so appends resume at 3.
    private static final long CHECKPOINT_PREPARE_SEQUENCE = FIRST_SEQUENCE;
    private static final long CHECKPOINT_COMMIT_SEQUENCE = FIRST_SEQUENCE + 1;
    private static final long SEQUENCE_AFTER_CHECKPOINT = CHECKPOINT_COMMIT_SEQUENCE + 1;
    // A save appends a prepare record and a commit record to the room's log.
    private static final int WAL_RECORDS_PER_SAVE = 2;
    private static final String NEEDS_CHECKPOINT_MESSAGE = "WAL needs a full checkpoint before appending";
    private static final String WAL_SUFFIX = ".wal";
    private static final String COMPACTING_SUFFIX = ".wal.compacting";
    private static final String CORRUPTED_SUFFIX = ".wal.corrupted";
    private static final Pattern VALID_ROOM_ID = Pattern.compile("[A-Za-z0-9._-]+");
    private static final boolean IS_WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    private final Path directory;
    private final EncryptionKeyring keyring;
    private final WalFaultInjector faultInjector;
    private final int compactAfterRecords;
    private final long compactAfterBytes;

    private final JsonMapper mapper = createMapper();
    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, Long> nextSequences = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> recordsSinceCompaction = new ConcurrentHashMap<>();
    private final Set<String> unsavedRooms = ConcurrentHashMap.newKeySet();
    private final Set<String> checkpointRooms = ConcurrentHashMap.newKeySet();
    // Rooms whose deletion tombstone is saved but whose WAL file is still there.
    private final Set<String> tombstonedRooms = ConcurrentHashMap.newKeySet();

    /**
     * Opens the save directory, creating it if needed, and removes leftover compaction files.
     *
     * @throws PersistenceException if the folder cannot be created or written to
     */
    EncryptedWalStore(PersistenceProperties properties, EncryptionKeyring keyring, WalFaultInjector faultInjector) {
        requireNonNull(properties, "properties must not be null");
        requireNonNull(keyring, "keyring must not be null");
        requireNonNull(faultInjector, "faultInjector must not be null");
        this.directory = properties.directory().toAbsolutePath().normalize();
        this.keyring = keyring;
        this.faultInjector = faultInjector;
        this.compactAfterRecords = properties.compactAfterRecords();
        this.compactAfterBytes = properties.compactAfterBytes();
        try {
            Files.createDirectories(this.directory);
            if (!Files.isDirectory(this.directory) || !Files.isWritable(this.directory)) {
                throw new PersistenceException("Persistence directory is not writable");
            }
            cleanOrphanedCompactingFiles();
        } catch (IOException e) {
            throw new PersistenceException("Cannot initialize persistence directory", e);
        }
    }

    @Override
    public void save(String roomId, Room room) {
        requireNonNull(room, "room must not be null");
        validateRoomId(roomId);
        try {
            writeState(roomId, new StoredRoom(false, room), true);
        } catch (RuntimeException failure) {
            logStorageUnavailable(roomId, failure);
        }
    }

    @Override
    public Map<String, Room> loadAll() {
        Map<String, Room> rooms = new LinkedHashMap<>();
        recoverAll().forEach((roomId, bytes) -> {
            StoredRoom stored;
            try {
                stored = readStoredRoom(bytes);
            } catch (PersistenceException e) {
                quarantine(roomId, e.getMessage());
                return;
            }
            if (stored.deleted()) {
                removeTombstonedWal(roomId);
            } else if (!roomId.equals(stored.room().roomId())) {
                quarantine(roomId, "The room ID does not match the WAL file name");
            } else {
                rooms.put(roomId, stored.room());
            }
        });
        return Map.copyOf(rooms);
    }

    @Override
    public void delete(String roomId) {
        validateRoomId(roomId);
        try {
            if (!tombstonedRooms.contains(roomId)) {
                writeState(roomId, StoredRoom.TOMBSTONE, false);
                tombstonedRooms.add(roomId);
            }
            deleteWal(roomId);
            tombstonedRooms.remove(roomId);
        } catch (RuntimeException failure) {
            logStorageUnavailable(roomId, failure);
        }
    }

    @Override
    public void quarantine(String roomId, String reason) {
        moveToQuarantine(roomId, reason);
    }

    @Override
    public Set<String> unsavedRoomIds() {
        return Set.copyOf(unsavedRooms);
    }

    // Appends an empty PREPARE record; a prepare with no commit after it is ignored on recovery.
    private WalTransaction prepare(String roomId) {
        return runOrRecordFailure(roomId, "Cannot write WAL for room " + roomId, () -> {
            long sequence = nextSequence(roomId);
            UUID transactionId = UUID.randomUUID();
            append(roomId, sequence, transactionId, RecordType.PREPARE, new byte[0]);
            nextSequences.put(roomId, sequence + 1);
            return new WalTransaction(roomId, transactionId, sequence);
        });
    }

    // Appends the COMMIT record that matches the prepared transaction, holding the saved room.
    private void commit(WalTransaction transaction, byte[] payload) {
        String roomId = transaction.roomId();
        runOrRecordFailure(roomId, "Cannot write WAL for room " + roomId, () -> {
            long sequence = transaction.prepareSequence() + 1;
            append(roomId, sequence, transaction.transactionId(), RecordType.COMMIT, payload);
            nextSequences.put(roomId, sequence + 1);
        });
    }

    // Reads the latest committed room of a WAL, cutting off a half-written tail and marking the room for a checkpoint.
    private Optional<byte[]> recoverLatest(String roomId) {
        validateRoomId(roomId);
        deleteCompactingFileQuietly(roomId);
        Path path = walPath(roomId);
        if (!Files.exists(path)) {
            return Optional.empty();
        }
        return runOrRecordFailure(roomId, "Cannot read WAL for room " + roomId, () -> {
            WalReadResult result = readWal(path, roomId);
            repairIncompleteTail(path, roomId, result);
            nextSequences.put(roomId, result.nextSequence());
            return Optional.ofNullable(result.latestPayload());
        });
    }

    // Recovers the latest committed room of every WAL. A corrupted file is quarantined and a file with nothing
    // committed is removed, so healthy rooms still recover.
    private Map<String, byte[]> recoverAll() {
        cleanOrphanedCompactingFiles();
        Map<String, byte[]> recovered = new LinkedHashMap<>();
        try (var paths = Files.list(directory)) {
            for (Path path : paths.filter(EncryptedWalStore::isWalFile)
                    .sorted(Comparator.comparing(Path::toString)).toList()) {
                String fileName = path.getFileName().toString();
                String roomId = fileName.substring(0, fileName.length() - WAL_SUFFIX.length());
                Optional<byte[]> latest;
                try {
                    latest = recoverLatest(roomId);
                } catch (MissingPersistenceKeyException missingKey) {
                    throw missingKey;
                } catch (RuntimeException e) {
                    logger.error("Corrupted WAL file detected during recovery for room {}: {}", roomId, e.getMessage());
                    moveToQuarantine(roomId, e.getMessage());
                    continue;
                }
                if (latest.isPresent()) {
                    recovered.put(roomId, latest.get());
                } else {
                    logger.info("Cleaning up uncommitted WAL file for room {}", roomId);
                    removeWalDuringRecovery(roomId);
                }
            }
            return Map.copyOf(recovered);
        } catch (IOException e) {
            throw new PersistenceException("Cannot enumerate persistence WALs", e);
        }
    }

    // Deletes the room's WAL and forgets everything about the room, even when its writes have been failing.
    private void deleteWal(String roomId) {
        validateRoomId(roomId);
        runOrRecordFailure(roomId, "Cannot delete WAL for room " + roomId, () -> {
            faultInjector.check(WalFaultPoint.BEFORE_DELETE, roomId);
            Files.deleteIfExists(walPath(roomId));
            Files.deleteIfExists(compactingPath(roomId));
            forceDirectory();
            clearRoomTracking(roomId);
            logger.debug("WAL deleted room={}", roomId);
        });
    }

    // Sets a corrupted WAL aside as <roomId>.wal.corrupted and forgets the room, so other rooms are unaffected.
    private void moveToQuarantine(String roomId, String reason) {
        validateRoomId(roomId);
        Path wal = walPath(roomId);
        Path quarantinePath = corruptedPath(roomId);
        deleteCompactingFileQuietly(roomId);
        if (Files.exists(wal)) {
            try {
                try {
                    Files.move(wal, quarantinePath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException _) {
                    Files.move(wal, quarantinePath, StandardCopyOption.REPLACE_EXISTING);
                }
                forceDirectory();
            } catch (IOException e) {
                logger.error("Failed to move corrupted WAL for room {}: {}", roomId, e.getMessage(), e);
                throw new PersistenceException("Cannot quarantine corrupted WAL for room " + roomId, e);
            }
        }
        clearRoomTracking(roomId);
        logger.error("Quarantined corrupted WAL file for room {}: {}", roomId, reason);
    }

    private void clearRoomTracking(String roomId) {
        nextSequences.remove(roomId);
        recordsSinceCompaction.remove(roomId);
        checkpointRooms.remove(roomId);
        unsavedRooms.remove(roomId);
        tombstonedRooms.remove(roomId);
    }

    private boolean isHealthy(String roomId) {
        return !unsavedRooms.contains(roomId);
    }

    private boolean requiresCheckpoint(String roomId) {
        return checkpointRooms.contains(roomId);
    }

    // An unreadable file reports the largest size, so the size check forces a compaction that replaces it.
    private long getWalSize(String roomId) {
        try {
            Path path = walPath(roomId);
            return Files.exists(path) ? Files.size(path) : 0;
        } catch (IOException _) {
            return Long.MAX_VALUE;
        }
    }

    private void recordWriteFailure(String roomId) {
        checkpointRooms.add(roomId);
        unsavedRooms.add(roomId);
    }

    // Appends one record, or writes a fresh WAL when the room needs a checkpoint, then compacts a long WAL.
    private void writeState(String roomId, StoredRoom stored, boolean mayCompact) {
        byte[] payload = toBytes(roomId, stored);
        WalTransaction transaction = null;
        if (isHealthy(roomId) && !requiresCheckpoint(roomId)) {
            try {
                transaction = prepare(roomId);
            } catch (RuntimeException prepareFailure) {
                // The failure is recorded, so the checkpoint below repairs it.
                logStorageUnavailable(roomId, prepareFailure);
            }
        }
        if (transaction == null) {
            replaceWalWithCurrentState(roomId, payload);
            recordsSinceCompaction.remove(roomId);
            tombstonedRooms.remove(roomId);
            return;
        }
        commit(transaction, payload);
        tombstonedRooms.remove(roomId);
        if (mayCompact && shouldCompact(roomId)) {
            replaceWalWithCurrentState(roomId, payload);
            recordsSinceCompaction.remove(roomId);
        }
    }

    private boolean shouldCompact(String roomId) {
        int records = recordsSinceCompaction.computeIfAbsent(roomId, _ -> new AtomicInteger())
                .addAndGet(WAL_RECORDS_PER_SAVE);
        return records >= compactAfterRecords || getWalSize(roomId) >= compactAfterBytes;
    }

    private void removeTombstonedWal(String roomId) {
        logger.info("Removing WAL of deleted room {}", roomId);
        removeWalDuringRecovery(roomId);
    }

    // A file that cannot be removed at startup is logged and forgotten, so one stuck file never stops the other
    // rooms from loading. The next startup tries again.
    private void removeWalDuringRecovery(String roomId) {
        try {
            deleteWal(roomId);
        } catch (RuntimeException e) {
            logger.warn("Failed to delete WAL for room {} during recovery; skipping", roomId, e);
            clearRoomTracking(roomId);
        }
    }

    private void logStorageUnavailable(String roomId, RuntimeException failure) {
        logger.warn("Persistence unavailable for room {}; continuing in memory ({})",
                roomId, failure.getClass().getSimpleName());
    }

    private byte[] toBytes(String roomId, StoredRoom stored) {
        try {
            return mapper.writeValueAsBytes(stored);
        } catch (JacksonException e) {
            recordWriteFailure(roomId);
            throw new PersistenceException("Cannot encode room", e);
        }
    }

    // The message names the failure type only: Jackson's own text can quote the saved bytes, which hold hole cards.
    private StoredRoom readStoredRoom(byte[] bytes) {
        try {
            return mapper.readValue(bytes, StoredRoom.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new PersistenceException("Cannot decode saved room (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private static JsonMapper createMapper() {
        SimpleModule eventKeys = new SimpleModule()
                .addKeySerializer(ScheduledEventKey.class, new EventKeySerializer())
                .addKeyDeserializer(ScheduledEventKey.class, new EventKeyDeserializer());
        return JsonMapper.builder()
                .addModule(eventKeys)
                .addMixIn(Stage.class, StageMixin.class)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .disable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
                .build();
    }

    private void replaceWalWithCurrentState(String roomId, byte[] latestPayload) {
        long startMs = System.currentTimeMillis();
        long bytesBefore = getWalSize(roomId);
        runOrRecordFailure(roomId, "Cannot compact WAL for room " + roomId, () -> {
            try {
                Path replacement = compactingPath(roomId);
                Files.deleteIfExists(replacement);
                writeFreshWal(replacement, roomId, latestPayload);
                faultInjector.check(WalFaultPoint.BEFORE_COMPACTION_REPLACE, roomId);
                replaceAtomically(replacement, walPath(roomId));
                forceDirectory();
                nextSequences.put(roomId, SEQUENCE_AFTER_CHECKPOINT);
                checkpointRooms.remove(roomId);
                unsavedRooms.remove(roomId);
                long bytesAfter = getWalSize(roomId);
                long durationMs = System.currentTimeMillis() - startMs;
                logger.info("WAL compacted room={} bytesBefore={} bytesAfter={} ms={}", roomId, bytesBefore, bytesAfter, durationMs);
            } catch (IOException | RuntimeException e) {
                deleteCompactingFileQuietly(roomId);
                throw e;
            }
        });
    }

    private long nextSequence(String roomId) {
        Long cached = nextSequences.get(roomId);
        if (cached != null) {
            return cached;
        }
        Path path = walPath(roomId);
        long calculated = FIRST_SEQUENCE;
        if (Files.exists(path)) {
            WalReadResult recovered = readWal(path, roomId);
            if (recovered.incompleteTail()) {
                checkpointRooms.add(roomId);
                throw new PersistenceException(NEEDS_CHECKPOINT_MESSAGE);
            }
            calculated = recovered.nextSequence();
        }
        nextSequences.put(roomId, calculated);
        return calculated;
    }

    private void append(String roomId, long sequence, UUID transactionId, RecordType type, byte[] payload) {
        faultInjector.check(type == RecordType.PREPARE ? WalFaultPoint.BEFORE_PREPARE_WRITE
                : WalFaultPoint.BEFORE_COMMIT_WRITE, roomId);
        byte[] frame = encodeFrame(roomId, sequence, transactionId, type, payload);
        Path path = walPath(roomId);
        boolean createsWal = !Files.exists(path);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            writeFully(channel, frame);
            faultInjector.check(WalFaultPoint.BEFORE_FLUSH, roomId);
            channel.force(true);
            if (createsWal) {
                forceDirectory();
            }
        } catch (IOException e) {
            throw new PersistenceException("Cannot flush WAL for room " + roomId, e);
        }
    }

    private byte[] encodeFrame(String roomId, long sequence, UUID transactionId, RecordType type, byte[] payload) {
        try {
            String keyId = keyring.getCurrentKeyId();
            byte[] nonce = new byte[NONCE_LENGTH];
            secureRandom.nextBytes(nonce);
            byte[] aad = associatedData(roomId, sequence, transactionId, type, keyId);
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keyring.getCurrentKey(), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            byte[] ciphertext = cipher.doFinal(payload);

            int bodyLength = aad.length + NONCE_LENGTH + Integer.BYTES + ciphertext.length;
            return ByteBuffer.allocate(FRAME_HEADER_BYTES + bodyLength)
                    .putInt(MAGIC)
                    .putInt(bodyLength)
                    .put(aad)
                    .put(nonce)
                    .putInt(ciphertext.length)
                    .put(ciphertext)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new PersistenceException("Cannot encrypt WAL record", e);
        }
    }

    private WalReadResult readWal(Path path, String expectedRoomId) {
        try {
            byte[] file = Files.readAllBytes(path);
            ByteBuffer bytes = ByteBuffer.wrap(file);
            long previousSequence = 0;
            boolean incompleteTail = false;
            long validLength = file.length;
            byte[] latest = null;
            WalRecord pending = null;
            while (bytes.hasRemaining()) {
                if (bytes.remaining() < FRAME_HEADER_BYTES) {
                    incompleteTail = true;
                    validLength = bytes.position();
                    break;
                }
                int magic = bytes.getInt();
                int frameLength = bytes.getInt();
                if (magic != MAGIC || frameLength <= 0 || frameLength > MAX_FRAME_LENGTH) {
                    throw new PersistenceException("Corrupt WAL frame header for room " + expectedRoomId);
                }
                if (bytes.remaining() < frameLength) {
                    incompleteTail = true;
                    validLength = (long) bytes.position() - FRAME_HEADER_BYTES;
                    break; // The save file was cut off right at the end (like from a power outage), which is okay. We just ignore this last partial save.
                }
                ByteBuffer frame = bytes.slice(bytes.position(), frameLength);
                bytes.position(bytes.position() + frameLength);
                WalRecord record = decodeFrame(frame, expectedRoomId);
                if (record.sequence() != previousSequence + 1) {
                    throw new PersistenceException("WAL sequence is missing or reordered for room " + expectedRoomId);
                }
                previousSequence = record.sequence();
                if (record.type() == RecordType.PREPARE) {
                    pending = record;
                } else if (pending == null || !pending.transactionId().equals(record.transactionId())
                        || record.sequence() != pending.sequence() + 1) {
                    throw new PersistenceException("Committed WAL transaction has no matching prepare");
                } else {
                    latest = record.payload();
                    pending = null;
                }
            }
            return new WalReadResult(latest, previousSequence + 1, incompleteTail, validLength);
        } catch (IOException e) {
            throw new PersistenceException("Cannot read WAL for room " + expectedRoomId, e);
        }
    }

    private void repairIncompleteTail(Path path, String roomId, WalReadResult result) {
        if (!result.incompleteTail()) return;
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.truncate(result.validLength());
            channel.force(true);
        } catch (IOException e) {
            throw new PersistenceException("Cannot repair WAL for room " + roomId, e);
        }
        logger.warn("Truncated incomplete trailing WAL bytes for room {} to validLength {}",
                roomId, result.validLength());
        checkpointRooms.add(roomId);
    }

    private WalRecord decodeFrame(ByteBuffer frame, String expectedRoomId) {
        try {
            long sequence = frame.getLong();
            UUID transactionId = new UUID(frame.getLong(), frame.getLong());
            RecordType type = RecordType.from(frame.get());
            String roomId = readUtf8(frame);
            String keyId = readUtf8(frame);
            int aadLength = frame.position();
            if (!expectedRoomId.equals(roomId)) {
                throw new PersistenceException("WAL record belongs to a different room");
            }
            byte[] nonce = new byte[NONCE_LENGTH];
            frame.get(nonce);
            int ciphertextLength = frame.getInt();
            if (ciphertextLength < GCM_TAG_BYTES || ciphertextLength != frame.remaining()) {
                throw new PersistenceException("Invalid encrypted WAL payload length");
            }
            byte[] ciphertext = new byte[ciphertextLength];
            frame.get(ciphertext);
            SecretKey key = keyring.getKey(keyId);
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(frame.slice(0, aadLength));
            return new WalRecord(sequence, transactionId, type, cipher.doFinal(ciphertext));
        } catch (PersistenceException e) {
            throw e;
        } catch (Exception e) {
            throw new PersistenceException("WAL authentication or structure validation failed", e);
        }
    }

    private static byte[] associatedData(
            String roomId, long sequence, UUID transactionId, RecordType type, String keyId) {
        byte[] room = utf8Bytes(roomId);
        byte[] key = utf8Bytes(keyId);
        return ByteBuffer.allocate(AAD_FIXED_BYTES + AAD_LENGTH_PREFIX_BYTES + room.length
                        + AAD_LENGTH_PREFIX_BYTES + key.length)
                .putLong(sequence)
                .putLong(transactionId.getMostSignificantBits())
                .putLong(transactionId.getLeastSignificantBits())
                .put(type.code)
                .putShort((short) room.length)
                .put(room)
                .putShort((short) key.length)
                .put(key)
                .array();
    }

    private void writeFreshWal(Path path, String roomId, byte[] payload) throws IOException {
        UUID transactionId = UUID.randomUUID();
        byte[] prepare = encodeFrame(roomId, CHECKPOINT_PREPARE_SEQUENCE, transactionId, RecordType.PREPARE, new byte[0]);
        byte[] commit = encodeFrame(roomId, CHECKPOINT_COMMIT_SEQUENCE, transactionId, RecordType.COMMIT, payload);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            faultInjector.check(WalFaultPoint.BEFORE_PREPARE_WRITE, roomId);
            writeFully(channel, prepare);
            faultInjector.check(WalFaultPoint.BEFORE_COMMIT_WRITE, roomId);
            writeFully(channel, commit);
            faultInjector.check(WalFaultPoint.BEFORE_FLUSH, roomId);
            channel.force(true);
        }
    }

    private static void writeFully(FileChannel channel, byte[] frame) throws IOException {
        ByteBuffer bytes = ByteBuffer.wrap(frame);
        while (bytes.hasRemaining()) {
            channel.write(bytes);
        }
    }

    private static void replaceAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            throw new PersistenceException("Atomic WAL replacement is not supported by this filesystem", e);
        }
    }

    private void forceDirectory() throws IOException {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (AccessDeniedException e) {
            // Windows doesn't let us sync directories the same way Linux does. That's fine for local testing.
            if (!IS_WINDOWS) {
                throw e;
            }
        }
    }

    private static byte[] utf8Bytes(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > Short.MAX_VALUE) {
            throw new PersistenceException("WAL metadata value is too long");
        }
        return bytes;
    }

    private static String readUtf8(ByteBuffer input) {
        int length = Short.toUnsignedInt(input.getShort());
        if (length > input.remaining()) {
            throw new PersistenceException("Truncated WAL metadata");
        }
        byte[] bytes = new byte[length];
        input.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static boolean isWalFile(Path path) {
        return path.getFileName().toString().endsWith(WAL_SUFFIX);
    }

    private Path walPath(String roomId) {
        return directory.resolve(roomId + WAL_SUFFIX);
    }

    private Path compactingPath(String roomId) {
        return directory.resolve(roomId + COMPACTING_SUFFIX);
    }

    private Path corruptedPath(String roomId) {
        return directory.resolve(roomId + CORRUPTED_SUFFIX);
    }

    private void cleanOrphanedCompactingFiles() {
        try (var paths = Files.list(directory)) {
            for (Path path : paths.filter(p -> p.getFileName().toString().endsWith(".compacting")).toList()) {
                try {
                    Files.deleteIfExists(path);
                    logger.info("Cleaned up orphaned compaction file: {}", path.getFileName());
                } catch (IOException e) {
                    logger.warn("Could not delete orphaned compaction file: {}", path, e);
                }
            }
        } catch (IOException e) {
            logger.warn("Could not enumerate persistence directory to clean compaction files", e);
        }
    }

    private void deleteCompactingFileQuietly(String roomId) {
        try {
            if (Files.deleteIfExists(compactingPath(roomId))) {
                logger.info("Cleaned up compaction file for room {}", roomId);
            }
        } catch (IOException _) {
        }
    }

    private static void validateRoomId(String roomId) {
        if (roomId == null || !VALID_ROOM_ID.matcher(roomId).matches()) {
            throw new PersistenceException("Invalid room ID for WAL path");
        }
    }

    private void runOrRecordFailure(String roomId, String ioFailureMessage, IoRunnable action) {
        runOrRecordFailure(roomId, ioFailureMessage, () -> {
            action.run();
            return null;
        });
    }

    private <T> T runOrRecordFailure(String roomId, String ioFailureMessage, IoAction<T> action) {
        try {
            return action.run();
        } catch (IOException e) {
            PersistenceException failure = new PersistenceException(ioFailureMessage, e);
            recordWriteFailure(roomId);
            throw failure;
        } catch (RuntimeException e) {
            recordWriteFailure(roomId);
            throw e;
        }
    }

    @FunctionalInterface
    private interface IoRunnable {
        void run() throws IOException;
    }

    @FunctionalInterface
    private interface IoAction<T> {
        T run() throws IOException;
    }

    private enum RecordType {
        PREPARE((byte) 1), COMMIT((byte) 2);
        private final byte code;

        RecordType(byte code) {
            this.code = code;
        }

        private static RecordType from(byte code) {
            return switch (code) {
                case 1 -> PREPARE;
                case 2 -> COMMIT;
                default -> throw new PersistenceException("Unknown WAL record type");
            };
        }
    }

    private record WalTransaction(String roomId, UUID transactionId, long prepareSequence) {
    }

    private record WalRecord(long sequence, UUID transactionId, RecordType type, byte[] payload) {
    }

    private record WalReadResult(byte[] latestPayload, long nextSequence, boolean incompleteTail, long validLength) {
    }

    // A scheduled event's key is a JSON object key: its type, then ":" and the player's name for disconnect grace.
    private static final class EventKeySerializer extends ValueSerializer<ScheduledEventKey> {
        @Override
        public void serialize(ScheduledEventKey key, JsonGenerator generator, SerializationContext context) {
            generator.writeName(key.playerName().map(name -> key.type() + ":" + name).orElse(key.type().name()));
        }
    }

    private static final class EventKeyDeserializer extends KeyDeserializer {
        @Override
        public Object deserializeKey(String text, DeserializationContext context) {
            int separator = text.indexOf(':');
            ScheduledEventType type = ScheduledEventType.valueOf(separator < 0 ? text : text.substring(0, separator));
            return new ScheduledEventKey(type,
                    separator < 0 ? Optional.empty() : Optional.of(text.substring(separator + 1)));
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = Stage.TurnToAct.class, name = "TurnToAct"),
            @JsonSubTypes.Type(value = Stage.RunningOut.class, name = "RunningOut"),
            @JsonSubTypes.Type(value = Stage.BetweenHands.class, name = "BetweenHands"),
            @JsonSubTypes.Type(value = Stage.InReview.class, name = "InReview")
    })
    private interface StageMixin {
    }
}
