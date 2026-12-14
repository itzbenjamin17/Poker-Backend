package com.pokergame.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.RejectionCode;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.RoomSettings;
import com.pokergame.room.RoomTimings;
import com.pokergame.testutil.MutableClock;
import com.pokergame.views.PublicGameStateResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** Sample data for the runtime tests, and a runtime wired to fakes. */
final class RuntimeTestData {

    static final Instant START = Instant.parse("2026-01-01T12:00:00Z");
    static final String PASSWORD_HASH = "$2a$10$secretPasswordHashValue";
    static final Duration DISCONNECT_GRACE = Duration.ofMinutes(2);
    static final Duration LOBBY_INACTIVITY = Duration.ofMinutes(30);
    static final Duration GAME_END_DISPLAY = Duration.ofSeconds(20);
    static final RoomTimings TIMINGS = new RoomTimings(
            GAME_END_DISPLAY, Duration.ZERO, Duration.ofSeconds(30), Duration.ofSeconds(60),
            Duration.ofSeconds(4), Duration.ofSeconds(6), Duration.ofMinutes(15), DISCONNECT_GRACE,
            LOBBY_INACTIVITY);

    private RuntimeTestData() {
    }

    /** Settings with blinds 5/10, a buy-in of 200, room for ten players and no password. */
    static RoomSettings buildSettings(String roomName) {
        return new RoomSettings(roomName, 10, 5, 10, 200, Optional.empty());
    }

    /** {@link #buildSettings} with the password whose hash is {@link #PASSWORD_HASH}. */
    static RoomSettings buildSettingsWithPassword(String roomName) {
        return new RoomSettings(roomName, 10, 5, 10, 200, Optional.of(PASSWORD_HASH));
    }

    /** Returns the value of an {@code Ok} result, failing on a refusal. */
    static <T> T requireOk(Result<T> result) {
        if (result instanceof Result.Ok<T> ok) {
            return ok.value();
        }
        throw new AssertionError("Expected Ok but was " + result);
    }

    /** Fails unless the result is a refusal with this code. */
    static void assertRejected(Result<?> result, RejectionCode code) {
        assertThat(result).isInstanceOfSatisfying(Result.Refused.class,
                refused -> assertThat(refused.code()).isEqualTo(code));
    }

    /** A runtime wired to fresh fakes, with the clock at {@link #START} and the {@link #TIMINGS}. */
    static TestRuntime buildRuntime() {
        return buildRuntime(TIMINGS);
    }

    /** A runtime wired to fresh fakes, with the clock at {@link #START} and these timings. */
    static TestRuntime buildRuntime(RoomTimings timings) {
        return buildRuntime(new InMemoryRoomStore(), START, timings);
    }

    private static TestRuntime buildRuntime(InMemoryRoomStore disk, Instant now, RoomTimings timings) {
        FailingRoomStore faults = new FailingRoomStore(disk);
        RecordingRoomPublisher publisher = new RecordingRoomPublisher();
        FakeRoomTimers timers = new FakeRoomTimers();
        MutableClock clock = new MutableClock(now.toEpochMilli());
        StackedDeckSource decks = new StackedDeckSource();
        RoomService service = new RoomService(new RoomLocks(), faults, timers, publisher, clock, decks, timings);
        return new TestRuntime(service, disk, faults, publisher, timers, clock, decks, timings);
    }

    /** The two players of a heads-up game. */
    record HeadsUp(Caller.Player alice, Caller.Player bob) {
    }

    /**
     * A runtime and the fakes behind it.
     *
     * @param disk   what reached the disk
     * @param faults the store the runtime writes to, in front of {@code disk}; it fails only when told to
     */
    record TestRuntime(
            RoomService service,
            InMemoryRoomStore disk,
            FailingRoomStore faults,
            RecordingRoomPublisher publisher,
            FakeRoomTimers timers,
            MutableClock clock,
            StackedDeckSource decks,
            RoomTimings timings) {

        /** Creates a room hosted by alice and returns her as a caller. */
        Caller.Player createRoom(RoomSettings settings) {
            return createRoom("alice", settings);
        }

        /** Creates a room hosted by {@code host} and returns the host as a caller. */
        Caller.Player createRoom(String host, RoomSettings settings) {
            CreatedRoom created = requireOk(service.create(settings, host));
            return new Caller.Player(host, created.roomId(), created.hostMembershipId());
        }

        /**
         * Creates a room for alice and bob and starts the game; the first hand gives alice AS AH and bob 2S 7H.
         * Neither has opened a WebSocket.
         */
        HeadsUp startHeadsUp(String roomName) {
            Caller.Player alice = createRoom(buildSettings(roomName));
            Caller.Player bob = join(alice.roomId(), "bob");
            decks.stack("AS AH 2S 7H");
            requireOk(service.submit(alice.roomId(), alice, new RoomCommand.StartGame("alice")));
            return new HeadsUp(alice, bob);
        }

        /** Joins the room without a password and returns the joiner as a caller. */
        Caller.Player join(String roomId, String playerName) {
            Joined joined = requireOk(service.join(roomId, playerName, false));
            return new Caller.Player(playerName, roomId, joined.membershipId());
        }

        /** Moves the clock forward. */
        void advance(Duration duration) {
            clock.advanceByMillis(duration.toMillis());
        }

        /**
         * A new server on the same disk after {@code downtime}, with fresh fakes and the same timings. It has not
         * started yet: call {@link RoomService#start()}.
         */
        TestRuntime restartAfter(Duration downtime) {
            return buildRuntime(disk, clock.instant().plus(downtime), timings);
        }

        /** Returns whichever of the two players is to act in the hand being played. */
        Caller.Player findPlayerToAct(HeadsUp players) {
            PublicGameStateResponse state = requireOk(service.readPublicState(players.alice().roomId(),
                    players.alice()));
            if (isCurrentPlayer(state, "alice")) {
                return players.alice();
            }
            if (isCurrentPlayer(state, "bob")) {
                return players.bob();
            }
            throw new AssertionError("Neither alice nor bob is the current player in state: " + state);
        }

        private static boolean isCurrentPlayer(PublicGameStateResponse state, String playerName) {
            return state.players().stream()
                    .anyMatch(player -> player.name().equals(playerName) && player.isCurrentPlayer());
        }
    }
}
