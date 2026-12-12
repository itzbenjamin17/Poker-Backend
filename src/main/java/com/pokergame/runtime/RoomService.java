package com.pokergame.runtime;

import static java.util.Objects.requireNonNull;

import com.pokergame.persistence.RoomStore;
import com.pokergame.room.CreateRoom;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Game;
import com.pokergame.room.LobbyPhase;
import com.pokergame.room.Outcome;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.PlayerCommand;
import com.pokergame.room.RoomCommand.TimerFired;
import com.pokergame.room.RoomSettings;
import com.pokergame.room.RoomTimings;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.runtime.MdcUtils.MdcScope;
import com.pokergame.runtime.RoomLocks.RoomLease;
import com.pokergame.views.PrivatePlayerState;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.views.RoomDataResponse;
import com.pokergame.views.Views;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The one way into a room: every create, join, command and read takes the room
 * lock once (ADR-0007). A refused or
 * failed command leaves the old state live.
 */
@Service
public class RoomService {
    private static final Logger logger = LoggerFactory.getLogger(RoomService.class);

    // Built once: a game that does not exist, or whose review is over, is refused
    // the same way everywhere.
    private static final Outcome.Rejected NO_SUCH_GAME = new Outcome.Rejected(RejectionCode.GAME_NOT_FOUND,
            "Game not found");

    private final RoomLocks roomLocks;
    private final RoomStore store;
    private final RoomTimers roomTimers;
    private final RoomPublisher publisher;
    private final Clock clock;
    private final DeckSource decks;
    private final RoomTimings timings;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    // Lower-cased room name to room id. Never held while waiting for a room lock
    // (ADR-0007 rule 6).
    private final Map<String, String> roomNames = new ConcurrentHashMap<>();

    RoomService(RoomLocks roomLocks, RoomStore store, RoomTimers roomTimers, RoomPublisher publisher,
            Clock clock, DeckSource decks, RoomTimings timings) {
        this.roomLocks = roomLocks;
        this.store = store;
        this.roomTimers = roomTimers;
        this.publisher = publisher;
        this.clock = clock;
        this.decks = decks;
        this.timings = timings;
    }

    /**
     * Creates a lobby hosted by {@code hostName} and reserves its name; the host's
     * first-connection grace starts
     * now.
     *
     * @param settings what the creator chose, with the password already hashed
     * @return the new room id and the host's membership id, or
     *         {@code ROOM_NAME_TAKEN} or
     *         {@code INVALID_ROOM_SETTINGS}
     */
    public Result<CreatedRoom> create(RoomSettings settings, String hostName) {
        requireNonNull(settings, "settings must not be null");
        requireNonNull(hostName, "hostName must not be null");
        String roomId = generateId();
        String membershipId = generateId();
        String key = toNameKey(settings.roomName());
        try (RoomLease _ = roomLocks.acquire(roomId);
                MdcScope _ = MdcUtils.setContext(roomId, hostName, null)) {
            if (roomNames.putIfAbsent(key, roomId) != null) {
                logger.info("Room creation refused: the name is taken");
                return new Result.Refused<>(RejectionCode.ROOM_NAME_TAKEN, "Room name '" + settings.roomName()
                        + "' is already taken. Please choose a different name.");
            }
            try {
                Instant now = clock.instant();
                switch (Room.create(new CreateRoom(roomId, hostName, membershipId, settings), now, timings)) {
                    case Outcome.Rejected rejected -> {
                        logger.info("Room creation refused: {}", rejected.code());
                        return Result.refuse(rejected);
                    }
                    case Applied applied -> commitChange(roomId, null, applied, now);
                }
                logger.info("Room created");
                return new Result.Ok<>(new CreatedRoom(roomId, membershipId));
            } finally {
                if (!rooms.containsKey(roomId)) {
                    roomNames.remove(key, roomId);
                }
            }
        }
    }

    /**
     * Returns the id of the open room with this name, ignoring case. Takes no room
     * lock.
     */
    public Optional<String> findRoomId(String roomName) {
        requireNonNull(roomName, "roomName must not be null");
        return Optional.ofNullable(roomNames.get(toNameKey(roomName)));
    }

    /**
     * Joins a player to a lobby.
     *
     * @param passwordMatches tells whether the password the player gave matches the
     *                        room's hash; it may not be
     *                        called at all
     * @return the player's new membership id, or the refusal
     */
    public Result<Joined> join(String roomId, String playerName, Predicate<String> passwordMatches) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(playerName, "playerName must not be null");
        requireNonNull(passwordMatches, "passwordMatches must not be null");
        String membershipId = generateId();
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, new Caller.Anonymous(), now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            refusal = room.findJoinRefusal();
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            boolean matched = room.config().settings().passwordHash().map(passwordMatches::test).orElse(true);
            return switch (runCommand(roomId, room, new JoinRoom(playerName, membershipId, matched), now)) {
                case Result.Refused<Broadcasts> refused -> refused.retyped();
                case Result.Ok<Broadcasts> _ -> new Result.Ok<>(new Joined(membershipId));
            };
        }
    }

    /**
     * Runs a player's command: leave, start, an action, ready, unready or
     * claim-win.
     *
     * @return the public game state after the command, empty when the room has no
     *         game or closed, or the refusal
     * @throws IllegalArgumentException if the command names another player
     */
    public Result<Optional<PublicGameStateResponse>> submit(String roomId, Caller.Player caller,
            PlayerCommand command) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(caller, "caller must not be null");
        requireNonNull(command, "command must not be null");
        if (!command.playerName().equals(caller.name())) {
            throw new IllegalArgumentException("A player can only send commands for themselves.");
        }
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, caller, now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            return switch (runCommand(roomId, room, command, now)) {
                case Result.Refused<Broadcasts> refused -> refused.retyped();
                case Result.Ok<Broadcasts> ok -> new Result.Ok<>(findPublicState(roomId, ok.value(), now));
            };
        }
    }

    /** Returns the room's lobby data. */
    public Result<RoomDataResponse> readRoom(String roomId, Caller.Player caller) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(caller, "caller must not be null");
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, caller, now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            return new Result.Ok<>(Views.roomView(room, now));
        }
    }

    /**
     * Returns the public state of the game being played.
     *
     * @return the state, or {@code GAME_NOT_FOUND} before the game starts and once
     *         it is over
     */
    public Result<PublicGameStateResponse> readPublicState(String roomId, Caller.Player caller) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(caller, "caller must not be null");
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, caller, now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            refusal = checkGameIsLive(room);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            return new Result.Ok<>(Views.publicView(room, now));
        }
    }

    /**
     * Returns the caller's own hole cards in the game being played.
     *
     * @return the state, or {@code GAME_NOT_FOUND} before the game starts and once
     *         it is over
     */
    public Result<PrivatePlayerState> readPrivateState(String roomId, Caller.Player caller) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(caller, "caller must not be null");
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, caller, now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            refusal = checkGameIsLive(room);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            return new Result.Ok<>(Views.privateView(room, caller.name()));
        }
    }

    /**
     * Returns the final result of a finished game.
     *
     * @return the result, {@code GAME_STILL_RUNNING} while play goes on, or
     *         {@code GAME_NOT_FOUND} without a game
     *         or after its cleanup deadline
     */
    public Result<PublicGameStateResponse> readGameEndReview(String roomId, Caller.Player caller) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(caller, "caller must not be null");
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, caller, now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            if (room.game().isEmpty() || room.isReviewOver(now)) {
                return Result.refuse(NO_SUCH_GAME);
            }
            if (room.phase() != LobbyPhase.FINISHED) {
                return new Result.Refused<>(RejectionCode.GAME_STILL_RUNNING, "Game has not finished");
            }
            return new Result.Ok<>(Views.publicView(room, now));
        }
    }

    /**
     * Checks that the caller is still a member of the room.
     *
     * @return {@code Ok} with no value, {@code MEMBERSHIP_ENDED}, or
     *         {@code ROOM_NOT_FOUND}
     */
    public Result<Void> checkMembership(String roomId, Caller.Player caller) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(caller, "caller must not be null");
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            Room room = rooms.get(roomId);
            if (room == null) {
                return new Result.Refused<>(RejectionCode.ROOM_NOT_FOUND, "Room not found");
            }
            Optional<Outcome.Rejected> refusal = caller.findMembershipRefusal(room);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            return new Result.Ok<>(null);
        }
    }

    // The checks every room call makes, in this order: the room exists, the caller
    // is still a member, and the
    // lobby has not expired. An expired lobby closes here.
    // Call under the room lock.
    private Optional<Outcome.Rejected> checkHasAccess(String roomId, Caller caller, Instant now) {
        Room room = rooms.get(roomId);
        if (room == null) {
            return Optional.of(new Outcome.Rejected(RejectionCode.ROOM_NOT_FOUND, "Room not found"));
        }
        Optional<Outcome.Rejected> notMember = caller.findMembershipRefusal(room);
        if (notMember.isPresent()) {
            logger.info("Refused a caller whose membership ended");
            return notMember;
        }
        if (room.lobbyExpired(now)) {
            commitChange(roomId, room, room.closeExpiredLobby(), now);
            return Optional.of(new Outcome.Rejected(RejectionCode.ROOM_EXPIRED, "Room has expired due to inactivity."));
        }
        return Optional.empty();
    }

    // Asks the room to handle the command and commits its answer if it accepted,
    // returning the views it sent.
    // Call under the room lock.
    private Result<Broadcasts> runCommand(String roomId, Room before, RoomCommand command, Instant now) {
        switch (before.handle(command, now, decks.shuffle(), timings)) {
            case Outcome.Rejected rejected -> {
                logger.info("Command refused: {}", rejected.code());
                return Result.refuse(rejected);
            }
            case Applied applied -> {
                Broadcasts broadcasts = commitChange(roomId, before, applied, now);
                logger.debug("Command applied");
                return new Result.Ok<>(broadcasts);
            }
        }
    }

    private void runTimer(String roomId, ScheduledEvent fired) {
        try (RoomLease _ = roomLocks.acquire(roomId);
                MdcScope _ = MdcUtils.setContext(roomId, null, null)) {
            try {
                Room room = rooms.get(roomId);
                if (room == null) {
                    return; // the room closed while this timer waited for the lock
                }
                Instant now = clock.instant();
                runCommand(roomId, room, new TimerFired(fired.type(), fired.playerName(), fired.timerVersion()), now);
            } catch (RuntimeException e) {
                logger.error("Timer {} failed", fired.type(), e);
            }
        }
    }

    // Every change goes through here: commands, create (before = null) and, later,
    // startup. The views are built
    // first, so a failure there keeps `before` live. Returns the views that were
    // sent.
    private Broadcasts commitChange(String roomId, Room before, Applied applied, Instant now) {
        Room next = applied.next();
        Optional<RoomClosed> closed = applied.findRoomClosed();
        Broadcasts broadcasts;
        if (closed.isPresent()) {
            broadcasts = buildClosingView(next, closed.get(), now);
            rooms.remove(roomId);
            releaseName(next);
            store.delete(roomId);
            logger.info("Room closed ({})", closed.get().reason().map(Enum::name).orElse("review over"));
        } else {
            broadcasts = buildChangedViews(before, next, now);
            rooms.put(roomId, next);
            boolean justFinished = next.phase() == LobbyPhase.FINISHED
                    && (before == null || before.phase() != LobbyPhase.FINISHED);
            if (justFinished) {
                releaseName(next);
            }
            store.save(roomId, next);
        }
        // A closed room wants no timers, so this stops them all.
        roomTimers.sync(roomId, List.copyOf(next.scheduledEvents().values()), fired -> runTimer(roomId, fired));
        try {
            publisher.send(broadcasts, applied.events());
        } catch (RuntimeException e) {
            logger.error("Sending the room's messages failed; the new state stays", e);
        }
        return broadcasts;
    }

    // The public state after a command. It reuses the view built for the broadcast;
    // when nothing changed for the
    // public view, none was built, so it is built now. A room the command closed is
    // no longer in `rooms`.
    private Optional<PublicGameStateResponse> findPublicState(String roomId, Broadcasts broadcasts, Instant now) {
        Room room = rooms.get(roomId);
        if (room == null || room.game().isEmpty()) {
            return Optional.empty();
        }
        return broadcasts.publicState().or(() -> Optional.of(Views.publicView(room, now)));
    }

    // Room view: members, host, phase or config changed. Public view: the game or
    // the members changed. Private
    // views: the game changed. A new room (no `before`) sends every view it has.
    // Nothing else is sent.
    private Broadcasts buildChangedViews(Room before, Room next, Instant now) {
        boolean membersChanged = before == null || !before.members().equals(next.members());
        boolean roomChanged = before == null
                || membersChanged
                || !before.host().equals(next.host())
                || before.phase() != next.phase()
                || !before.config().equals(next.config());
        boolean gameChanged = next.game().isPresent() && (before == null || !before.game().equals(next.game()));
        boolean publicChanged = next.game().isPresent() && (gameChanged || membersChanged);
        return new Broadcasts(next.roomId(),
                roomChanged ? Optional.of(Views.roomView(next, now)) : Optional.empty(),
                publicChanged ? Optional.of(Views.publicView(next, now)) : Optional.empty(),
                gameChanged ? buildPrivateViews(next) : List.of());
    }

    // A closed room sends only its closing room view, and only when it closed for a
    // reason.
    private static Broadcasts buildClosingView(Room next, RoomClosed closed, Instant now) {
        return new Broadcasts(next.roomId(),
                closed.reason().map(reason -> Views.roomView(next, now, reason)),
                Optional.empty(),
                List.of());
    }

    // One private view for each member who is in the game, routed by their
    // membership.
    private static List<Broadcasts.PrivateState> buildPrivateViews(Room room) {
        Game game = room.game().orElseThrow();
        return room.members().stream()
                .filter(member -> game.player(member.name()).isPresent())
                .map(member -> new Broadcasts.PrivateState(member.name(), room.roomId(), member.membershipId(),
                        Views.privateView(room, member.name())))
                .toList();
    }

    private static Optional<Outcome.Rejected> checkGameIsLive(Room room) {
        if (room.game().isEmpty() || room.phase() == LobbyPhase.FINISHED) {
            return Optional.of(NO_SUCH_GAME);
        }
        return Optional.empty();
    }

    // Removes the name only if it still points at this room, so a new room that
    // reused it keeps it.
    private void releaseName(Room room) {
        roomNames.remove(toNameKey(room.config().settings().roomName()), room.roomId());
    }

    private static String toNameKey(String roomName) {
        return roomName.toLowerCase(Locale.ROOT);
    }

    private static String generateId() {
        return UUID.randomUUID().toString();
    }
}
