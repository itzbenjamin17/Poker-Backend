package com.pokergame.persistence;

import com.pokergame.room.Card;
import com.pokergame.room.CreateRoom;
import com.pokergame.room.Deck;
import com.pokergame.room.Game;
import com.pokergame.room.GamePhase;
import com.pokergame.room.Outcome;
import com.pokergame.room.PlayerAction;
import com.pokergame.room.Rank;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.RoomSettings;
import com.pokergame.room.RoomTimings;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventKey;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.room.Suit;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Sample rooms for the persistence tests: each is built only through {@link Room#handle}. */
final class PersistenceTestData {

    static final String PASSWORD_HASH = "$2a$10$secretPasswordHashValue";
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final RoomTimings TIMINGS = new RoomTimings(
            Duration.ofSeconds(20), Duration.ZERO, Duration.ofSeconds(30), Duration.ofSeconds(60),
            Duration.ofSeconds(4), Duration.ofSeconds(6), Duration.ofMinutes(15), Duration.ofMinutes(2),
            Duration.ofMinutes(30));

    private PersistenceTestData() {
    }

    /** A password-protected lobby of alice (the host) and the joiners; only alice has opened a WebSocket. */
    static Room buildLobby(String roomId, String... joiners) {
        CreateRoom command = new CreateRoom(roomId, "alice", "membership-alice",
                new RoomSettings("Friday Night " + roomId, 10, 5, 10, 200, Optional.of(PASSWORD_HASH)));
        Room room = requireApplied(Room.create(command, NOW, TIMINGS));
        for (String joiner : joiners) {
            room = handle(room, new RoomCommand.JoinRoom(joiner, "membership-" + joiner, true));
        }
        return handle(room, new RoomCommand.PlayerReconnected("alice"));
    }

    /** A lobby with no password. */
    static Room buildPublicLobby(String roomId) {
        CreateRoom command = new CreateRoom(roomId, "alice", "membership-alice",
                new RoomSettings("Open Table " + roomId, 6, 5, 10, 200, Optional.empty()));
        return requireApplied(Room.create(command, NOW, TIMINGS));
    }

    /** A lobby that has become a game: the first hand is dealt, with every player connected. */
    static Room buildHandInProgress(String roomId) {
        Room room = buildLobby(roomId, "bob", "carol");
        for (String name : List.of("bob", "carol")) {
            room = handle(room, new RoomCommand.PlayerReconnected(name));
        }
        room = handle(room, new RoomCommand.StartGame("alice"), buildDeck("AS AH 2S 7H 3C 8D KC QD 9S 5H 4C"));
        return act(room, requireGame(room).currentPlayer().orElseThrow().name(), PlayerAction.CALL);
    }

    /** A hand in which the players called until {@code streetsPlayed} streets were over (1 gives the flop). */
    static Room buildAtStreet(String roomId, int streetsPlayed) {
        Room room = buildHandInProgress(roomId);
        for (int i = 0; i < streetsPlayed; i++) {
            GamePhase street = requireGame(room).phase();
            while (requireGame(room).phase() == street) {
                String actor = requireGame(room).currentPlayer().orElseThrow().name();
                PlayerAction action = room.legalActions(actor).contains(PlayerAction.CHECK)
                        ? PlayerAction.CHECK
                        : PlayerAction.CALL;
                room = act(room, actor, action);
            }
        }
        return room;
    }

    /** A hand that the two players after the blinds folded, with alice marked ready for the next hand. */
    static Room buildFoldWin(String roomId) {
        Room room = buildHandInProgress(roomId);
        while (!requireGame(room).handSettled()) {
            room = act(room, requireGame(room).currentPlayer().orElseThrow().name(), PlayerAction.FOLD);
        }
        return handle(room, new RoomCommand.PlayerReady("alice"));
    }

    /**
     * A game of short stacks that went all-in and was dealt out. Alice never opened a WebSocket and carol is out of
     * chips, so the next hand's ready gate waits for players.
     */
    static Room buildWaitingForPlayers(String roomId) {
        CreateRoom command = new CreateRoom(roomId, "alice", "membership-alice",
                new RoomSettings("Short Stacks " + roomId, 6, 5, 10, 10, Optional.empty()));
        Room room = requireApplied(Room.create(command, NOW, TIMINGS));
        for (String name : List.of("bob", "carol")) {
            room = handle(room, new RoomCommand.JoinRoom(name, "membership-" + name, true));
            room = handle(room, new RoomCommand.PlayerReconnected(name));
        }
        room = handle(room, new RoomCommand.StartGame("alice"), buildDeck("10C 2C 10D 2D 2H 3H 5H 6D 7C 8S 9H"));
        room = act(act(room, "bob", PlayerAction.CALL), "carol", PlayerAction.CALL);
        while (room.autoAdvancing()) {
            room = fire(room, ScheduledEventType.AUTO_ADVANCE);
        }
        return room;
    }

    /** A game that nobody played for too long, so it ended abandoned with no winner. */
    static Room buildAbandonedGame(String roomId) {
        return fire(buildPaidOutHand(roomId), ScheduledEventType.GAME_INACTIVITY);
    }

    /** A hand in which everyone went all-in before the flop, so the board is being dealt out. */
    static Room buildRunningOut(String roomId) {
        Room room = buildHandInProgress(roomId);
        while (!requireGame(room).handSettled() && !room.autoAdvancing()) {
            String actor = requireGame(room).currentPlayer().orElseThrow().name();
            List<PlayerAction> legal = room.legalActions(actor);
            room = act(room, actor, legal.contains(PlayerAction.ALL_IN) ? PlayerAction.ALL_IN : PlayerAction.CALL);
        }
        return room;
    }

    /** A hand in which everyone went all-in and the cards were dealt out, so its payout is recorded. */
    static Room buildPaidOutHand(String roomId) {
        Room room = buildRunningOut(roomId);
        while (room.autoAdvancing()) {
            room = fire(room, ScheduledEventType.AUTO_ADVANCE);
        }
        return room;
    }

    /** A heads-up game that ended when bob disconnected and alice claimed the win: a forfeit with a game end. */
    static Room buildForfeitedGame(String roomId) {
        Room room = buildLobby(roomId, "bob");
        room = handle(room, new RoomCommand.PlayerReconnected("bob"));
        room = handle(room, new RoomCommand.StartGame("alice"), buildDeck(""));
        room = handle(room, new RoomCommand.PlayerDisconnected("bob"));
        return handle(room, new RoomCommand.ClaimWin("alice"));
    }

    /** A heads-up game won at showdown with all chips (so {@code GameEnd.reason} is empty). */
    static Room buildChipLeaderWin(String roomId) {
        Room room = buildLobby(roomId, "bob");
        room = handle(room, new RoomCommand.PlayerReconnected("bob"));
        room = handle(room, new RoomCommand.StartGame("alice"), buildDeck("AS AD 2C 7D KH 9S 4C 3D 8H"));
        room = act(act(room, "bob", PlayerAction.ALL_IN), "alice", PlayerAction.CALL);
        while (room.autoAdvancing()) {
            room = fire(room, ScheduledEventType.AUTO_ADVANCE);
        }
        return fire(room, ScheduledEventType.GAME_END);
    }

    /** A second-hand all-in showdown with uneven stacks, producing an uncalled refund in {@code HandPayout.refunds}. */
    static Room buildRefundedShowdown(String roomId) {
        Room room = buildLobby(roomId, "bob");
        room = handle(room, new RoomCommand.PlayerReconnected("bob"));
        room = handle(room, new RoomCommand.StartGame("alice"), buildDeck(""));
        room = act(room, "bob", PlayerAction.FOLD);
        room = handle(room, new RoomCommand.PlayerReady("alice"));
        room = handle(room, new RoomCommand.PlayerReady("bob"), buildDeck("2C 7D AS AH KD QC 9S 4H 3C"));
        room = act(act(room, "alice", PlayerAction.ALL_IN), "bob", PlayerAction.CALL);
        while (room.autoAdvancing()) {
            room = fire(room, ScheduledEventType.AUTO_ADVANCE);
        }
        return room;
    }

    private static Room handle(Room room, RoomCommand command) {
        return handle(room, command, buildDeck(""));
    }

    private static Room handle(Room room, RoomCommand command, Deck deck) {
        return requireApplied(room.handle(command, NOW, deck, TIMINGS));
    }

    private static Room act(Room room, String player, PlayerAction action) {
        return handle(room, new RoomCommand.PlayerActed(player, action, 0));
    }

    private static Room fire(Room room, ScheduledEventType type) {
        ScheduledEvent event = room.scheduledEvents().get(ScheduledEventKey.of(type));
        return handle(room, new RoomCommand.TimerFired(type, Optional.empty(), event.timerVersion()));
    }

    private static Game requireGame(Room room) {
        return room.game().orElseThrow();
    }

    private static Deck buildDeck(String firstCards) {
        List<Card> stacked = new ArrayList<>();
        for (String token : firstCards.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                Card card = buildCard(token);
                if (stacked.contains(card)) {
                    throw new IllegalArgumentException("Card listed twice: " + token);
                }
                stacked.add(card);
            }
        }
        for (Card card : Deck.listAllCards()) {
            if (!stacked.contains(card)) {
                stacked.add(card);
            }
        }
        return new Deck(stacked, 0);
    }

    private static Card buildCard(String token) {
        String rankText = token.substring(0, token.length() - 1);
        Rank rank = switch (rankText) {
            case "A" -> Rank.ACE;
            case "K" -> Rank.KING;
            case "Q" -> Rank.QUEEN;
            case "J" -> Rank.JACK;
            case "10" -> Rank.TEN;
            default -> Rank.values()[Integer.parseInt(rankText) - 2];
        };
        Suit suit = switch (token.charAt(token.length() - 1)) {
            case 'S' -> Suit.SPADES;
            case 'H' -> Suit.HEARTS;
            case 'D' -> Suit.DIAMONDS;
            case 'C' -> Suit.CLUBS;
            default -> throw new IllegalArgumentException("Unknown suit in " + token);
        };
        return new Card(rank, suit);
    }

    private static Room requireApplied(Outcome outcome) {
        if (outcome instanceof Outcome.Applied applied) {
            return applied.next();
        }
        throw new AssertionError("Expected the command to be applied but it was " + outcome);
    }

    /**
     * Reads and writes WAL files byte by byte, written from the documented format and not from the store, so tests
     * can pin the format and build damaged or forged files.
     */
    static final class WalFile {

        static final byte COMMIT = 2;
        static final int FRAME_HEADER_BYTES = 8;

        private static final int MAGIC = 0x504B574C;
        private static final int NONCE_BYTES = 12;
        private static final int TAG_BITS = 128;

        private final String keyId;
        private final SecretKeySpec key;

        /** One frame of a WAL, decrypted. */
        record Record(long sequence, UUID transactionId, byte type, String roomId, String keyId, byte[] payload) {
            Record(long sequence, UUID transactionId, byte type, byte[] payload) {
                this(sequence, transactionId, type, "", "", payload);
            }
        }

        WalFile(String keyId, byte[] key) {
            this.keyId = keyId;
            this.key = new SecretKeySpec(key, "AES");
        }

        /** Decrypts every frame of the file, failing if any frame does not authenticate. */
        List<Record> read(Path wal) throws IOException, GeneralSecurityException {
            ByteBuffer file = ByteBuffer.wrap(Files.readAllBytes(wal));
            List<Record> records = new ArrayList<>();
            while (file.hasRemaining()) {
                int magic = file.getInt();
                if (magic != MAGIC) {
                    throw new IllegalStateException("Unexpected WAL magic: " + Integer.toHexString(magic));
                }
                ByteBuffer frame = file.slice(file.position() + Integer.BYTES, file.getInt(file.position()));
                file.position(file.position() + Integer.BYTES + frame.capacity());
                records.add(decrypt(frame));
            }
            return records;
        }

        /** Returns the payload of the last commit in the file. */
        byte[] readLatestPayload(Path wal) throws IOException, GeneralSecurityException {
            return read(wal).getLast().payload();
        }

        /** Writes the file as exactly these frames, replacing any file there. */
        void write(Path wal, String roomId, List<Record> records) throws IOException, GeneralSecurityException {
            List<byte[]> frames = new ArrayList<>();
            for (Record record : records) {
                frames.add(encrypt(roomId, record));
            }
            Files.write(wal, concatenate(frames.toArray(byte[][]::new)));
        }

        /** Writes the file as one commit holding {@code payload}, the shape a checkpoint leaves. */
        void writeCheckpoint(Path wal, String roomId, byte[] payload) throws IOException, GeneralSecurityException {
            write(wal, roomId, List.of(new Record(1, UUID.randomUUID(), COMMIT, payload)));
        }

        /** Returns where each frame starts in the file. */
        static List<Integer> findFrameStarts(byte[] wal) {
            List<Integer> starts = new ArrayList<>();
            ByteBuffer buffer = ByteBuffer.wrap(wal);
            while (buffer.hasRemaining()) {
                starts.add(buffer.position());
                int magic = buffer.getInt();
                if (magic != MAGIC) {
                    throw new IllegalStateException("Unexpected WAL magic: " + Integer.toHexString(magic));
                }
                int bodyLength = buffer.getInt();
                buffer.position(buffer.position() + bodyLength);
            }
            return starts;
        }

        static List<byte[]> splitIntoFrames(byte[] wal) {
            List<Integer> starts = findFrameStarts(wal);
            List<byte[]> frames = new ArrayList<>();
            for (int i = 0; i < starts.size(); i++) {
                int end = i + 1 < starts.size() ? starts.get(i + 1) : wal.length;
                frames.add(Arrays.copyOfRange(wal, starts.get(i), end));
            }
            return frames;
        }

        static byte[] concatenate(byte[]... parts) {
            int length = Arrays.stream(parts).mapToInt(part -> part.length).sum();
            ByteBuffer buffer = ByteBuffer.allocate(length);
            for (byte[] part : parts) {
                buffer.put(part);
            }
            return buffer.array();
        }

        // The associated data is: sequence, transaction id (two longs), type, then the room id and key id, each
        // prefixed by a short length.
        private byte[] encrypt(String roomId, Record record) throws GeneralSecurityException {
            byte[] room = roomId.getBytes(StandardCharsets.UTF_8);
            byte[] keyName = keyId.getBytes(StandardCharsets.UTF_8);
            byte[] aad = ByteBuffer.allocate(Long.BYTES * 3 + 1 + Short.BYTES + room.length + Short.BYTES + keyName.length)
                    .putLong(record.sequence())
                    .putLong(record.transactionId().getMostSignificantBits())
                    .putLong(record.transactionId().getLeastSignificantBits())
                    .put(record.type())
                    .putShort((short) room.length).put(room)
                    .putShort((short) keyName.length).put(keyName)
                    .array();
            byte[] nonce = new byte[NONCE_BYTES];
            new SecureRandom().nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad);
            byte[] ciphertext = cipher.doFinal(record.payload());
            int bodyLength = aad.length + NONCE_BYTES + Integer.BYTES + ciphertext.length;
            return ByteBuffer.allocate(FRAME_HEADER_BYTES + bodyLength)
                    .putInt(MAGIC).putInt(bodyLength).put(aad).put(nonce)
                    .putInt(ciphertext.length).put(ciphertext)
                    .array();
        }

        private Record decrypt(ByteBuffer frame) throws GeneralSecurityException {
            long sequence = frame.getLong();
            UUID transactionId = new UUID(frame.getLong(), frame.getLong());
            byte type = frame.get();
            String roomId = readLengthPrefixedUtf8(frame);
            String frameKeyId = readLengthPrefixedUtf8(frame);
            int aadLength = frame.position();
            byte[] nonce = new byte[NONCE_BYTES];
            frame.get(nonce);
            byte[] ciphertext = new byte[frame.getInt()];
            frame.get(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(frame.slice(0, aadLength));
            return new Record(sequence, transactionId, type, roomId, frameKeyId, cipher.doFinal(ciphertext));
        }

        private static String readLengthPrefixedUtf8(ByteBuffer frame) {
            int length = Short.toUnsignedInt(frame.getShort());
            byte[] bytes = new byte[length];
            frame.get(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
