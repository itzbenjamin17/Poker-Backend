package com.pokergame.runtime;

import static java.util.Objects.requireNonNull;

import com.pokergame.persistence.RecoveryStatus;
import com.pokergame.persistence.RoomStore;
import com.pokergame.room.CreateRoom;
import com.pokergame.room.DomainEvent;
import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Game;
import com.pokergame.room.GameEnd;
import com.pokergame.room.HandPayout;
import com.pokergame.room.LobbyPhase;
import com.pokergame.room.Outcome;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Player;
import com.pokergame.room.PlayerAction;
import com.pokergame.room.RejectionCode;
import com.pokergame.room.Room;
import com.pokergame.room.RoomCommand;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerCommand;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.ServerRestarted;
import com.pokergame.room.RoomCommand.TimerFired;
import com.pokergame.room.RoomSettings;
import com.pokergame.room.RoomTimings;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventType;
import com.pokergame.room.Stage;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * The one way into a room: every create, join, command, read, socket change and
 * timer takes the room lock once (ADR-0007), and a refused or failed command
 * leaves the old state live. It brings the saved rooms back at startup and
 * writes the unsaved ones at shutdown.
 */
@Service
public class RoomService implements RecoveryStatus, SmartLifecycle {
    private static final Logger logger = LoggerFactory.getLogger(RoomService.class);

    // Built once: a game that does not exist, or whose review is over, is refused
    // the same way everywhere.
    private static final Outcome.Rejected NO_SUCH_GAME = new Outcome.Rejected(RejectionCode.GAME_NOT_FOUND,
            "Game not found");
    // Starts after the web server (DEFAULT_PHASE - 2048), so the traffic gate answers 503 during recovery. Stops
    // after the web server's graceful wait (DEFAULT_PHASE - 1024), so no REST request is still running when the
    // shutdown flag is set, and before the web server (DEFAULT_PHASE - 2048) and Spring's WebSocket handler
    // (phase 0) close the sessions, so their disconnects are ignored.
    private static final int LIFECYCLE_PHASE = SmartLifecycle.DEFAULT_PHASE - 1536;
    private static final long SLOW_WAL_SAVE_THRESHOLD_MS = 100L;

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
    private final Connections connections = new Connections();
    private volatile boolean recoveryFinished;
    private volatile boolean shuttingDown;
    private volatile boolean running;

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
     * @throws ServerShuttingDownException once shutdown has begun
     */
    public Result<CreatedRoom> create(RoomSettings settings, String hostName) {
        requireNonNull(settings, "settings must not be null");
        requireNonNull(hostName, "hostName must not be null");
        String roomId = generateId();
        String membershipId = generateId();
        String key = toNameKey(settings.roomName());
        try (RoomLease _ = roomLocks.acquire(roomId);
                MdcScope _ = MdcUtils.setContext(roomId, hostName, null)) {
            if (shuttingDown) {
                throw new ServerShuttingDownException();
            }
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
                logger.info("Room created (name={}, maxPlayers={}, blinds={}/{}, buyIn={}, hasPassword={})",
                        settings.roomName(), settings.maxPlayers(), settings.smallBlind(), settings.bigBlind(),
                        settings.buyIn(), settings.passwordHash().isPresent());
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
     * Returns the password hash of a lobby that can still be joined, empty when it
     * has no password, so the caller can check a password without the room lock.
     *
     * @return the hash, or the refusal a join would get before its password counts
     * @throws ServerShuttingDownException once shutdown has begun
     */
    public Result<Optional<String>> findPasswordHash(String roomId) {
        requireNonNull(roomId, "roomId must not be null");
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            if (shuttingDown) {
                throw new ServerShuttingDownException();
            }
            Optional<Outcome.Rejected> refusal = findJoinRefusal(roomId, clock.instant());
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            return new Result.Ok<>(rooms.get(roomId).config().settings().passwordHash());
        }
    }

    /**
     * Joins a player to a lobby.
     *
     * @param passwordMatched whether the password the player gave matches the
     *                        room's hash; ignored when the room has no password
     * @return the player's new membership id, or the refusal
     * @throws ServerShuttingDownException once shutdown has begun
     */
    public Result<Joined> join(String roomId, String playerName, boolean passwordMatched) {
        requireNonNull(roomId, "roomId must not be null");
        requireNonNull(playerName, "playerName must not be null");
        String membershipId = generateId();
        try (RoomLease _ = roomLocks.acquire(roomId);
                MdcScope _ = MdcUtils.setContext(roomId, playerName, null)) {
            if (shuttingDown) {
                throw new ServerShuttingDownException();
            }
            Instant now = clock.instant();
            Optional<Outcome.Rejected> refusal = findJoinRefusal(roomId, now);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            Room room = rooms.get(roomId);
            return switch (runCommand(roomId, room, new JoinRoom(playerName, membershipId, passwordMatched), now)) {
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
     * @throws ServerShuttingDownException once shutdown has begun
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
            if (shuttingDown) {
                throw new ServerShuttingDownException();
            }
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
            Optional<Outcome.Rejected> refusal = findRoomOrMembershipRefusal(roomId, caller);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            return new Result.Ok<>(null);
        }
    }

    /**
     * Counts a WebSocket session the caller opened; only the membership's first
     * open session runs {@code PlayerReconnected}, which also stops the grace
     * started at join. Ignored once shutdown has begun.
     *
     * @return {@code Ok} with no value, {@code MEMBERSHIP_ENDED}, or
     *         {@code ROOM_NOT_FOUND}; after a refusal or a throw the session is
     *         not counted
     */
    public Result<Void> onSocketConnected(Caller.Player caller, String sessionId) {
        requireNonNull(caller, "caller must not be null");
        requireNonNull(sessionId, "sessionId must not be null");
        String roomId = caller.roomId();
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            if (shuttingDown) {
                return new Result.Ok<>(null);
            }
            Optional<Outcome.Rejected> refusal = findRoomOrMembershipRefusal(roomId, caller);
            if (refusal.isPresent()) {
                return Result.refuse(refusal.get());
            }
            if (!connections.hasAnySession(caller)) {
                Result<Broadcasts> reconnected = runCommand(roomId, rooms.get(roomId),
                        new PlayerReconnected(caller.name()), clock.instant());
                if (reconnected instanceof Result.Refused<Broadcasts> refused) {
                    return refused.retyped();
                }
            }
            // Counted only once the room accepted the reconnect, so a failure leaves the grace running.
            connections.addSession(caller, sessionId);
            return new Result.Ok<>(null);
        }
    }

    /**
     * Stops counting a WebSocket session the caller closed; only the membership's
     * last counted session closing runs {@code PlayerDisconnected}, which starts
     * the grace. Ignored for a session not counted, a membership that ended, a
     * room that closed, or once shutdown has begun.
     */
    public void onSocketDisconnected(Caller.Player caller, String sessionId) {
        requireNonNull(caller, "caller must not be null");
        requireNonNull(sessionId, "sessionId must not be null");
        String roomId = caller.roomId();
        try (RoomLease _ = roomLocks.acquire(roomId)) {
            if (shuttingDown) {
                return;
            }
            if (findRoomOrMembershipRefusal(roomId, caller).isPresent()) {
                return;
            }
            if (!connections.hasSession(caller, sessionId)) {
                return;
            }
            // The tab is gone whatever the room says, so it stops counting first.
            connections.removeSession(caller, sessionId);
            if (connections.hasAnySession(caller)) {
                return;
            }
            runCommand(roomId, rooms.get(roomId), new PlayerDisconnected(caller.name()), clock.instant());
        }
    }

    /**
     * Brings back every saved room (startup steps 2 and 3), quarantining any that
     * throws or is refused on {@code ServerRestarted}, then reports recovery
     * finished. It runs only once.
     *
     * @throws com.pokergame.persistence.PersistenceException if the saved rooms
     *                                                        cannot be loaded,
     *                                                        which stops startup
     * @throws IllegalStateException if the runtime has started before
     */
    @Override
    public void start() {
        if (recoveryFinished) {
            throw new IllegalStateException("The runtime cannot start again after it stops.");
        }
        long startedNanos = System.nanoTime();
        Map<String, Room> loaded = store.loadAll();
        int quarantined = 0;
        for (Room room : loaded.values()) {
            if (!restartRoom(room)) {
                quarantined++;
            }
        }
        // Named after the restarts, so a name goes to the first loaded room still open, even if a room before it
        // was quarantined, closed or abandoned on restart. Under the lock, because an overdue timer started by a
        // restart may close the room at any time.
        for (String roomId : loaded.keySet()) {
            try (RoomLease _ = roomLocks.acquire(roomId);
                    MdcScope _ = MdcUtils.setContext(roomId, null, null)) {
                reserveRestartedName(roomId);
            }
        }
        recoveryFinished = true;
        running = true;
        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
        logger.info("Recovery finished: loaded={}, quarantined={}, ms={}", loaded.size(), quarantined, elapsedMs);
    }

    /**
     * Sets the shutdown flag, after which creates, joins and commands throw and
     * socket changes and timer firings are ignored, then stops every timer and
     * writes each unsaved room one last time under its room lock.
     */
    @Override
    public void stop() {
        shuttingDown = true;
        // A change already running checked the flag before it was set: wait for it, so it cannot start a timer or
        // fail a save after the steps below.
        for (String roomId : rooms.keySet()) {
            try (RoomLease _ = roomLocks.acquire(roomId)) {
                logger.trace("Waited for any change already running");
            }
        }
        roomTimers.cancelAll();
        int written = catchUpStore();
        running = false;
        logger.info("Runtime stopped; {} unsaved rooms written again", written);
    }

    /**
     * Saves or deletes again each room whose last save or delete failed, once
     * recovery has finished. Spring runs it every
     * {@code poker.persistence.retry-interval-ms}.
     */
    @Scheduled(fixedDelayString = "${poker.persistence.retry-interval-ms:5000}",
            initialDelayString = "${poker.persistence.retry-interval-ms:5000}")
    public void retryUnsavedRooms() {
        if (!recoveryFinished) {
            return;
        }
        catchUpStore();
    }

    // Refuses a missing room or a membership that ended, and changes nothing.
    // Call under the room lock.
    private Optional<Outcome.Rejected> findRoomOrMembershipRefusal(String roomId, Caller.Player caller) {
        Room room = rooms.get(roomId);
        if (room == null) {
            return Optional.of(new Outcome.Rejected(RejectionCode.ROOM_NOT_FOUND, "Room not found"));
        }
        return caller.findMembershipRefusal(room);
    }

    // Makes one loaded room live and runs ServerRestarted for it with no caller
    // check. Returns false when the room could not restart and was quarantined.
    private boolean restartRoom(Room room) {
        String roomId = room.roomId();
        try (RoomLease _ = roomLocks.acquire(roomId);
                MdcScope _ = MdcUtils.setContext(roomId, null, null)) {
            rooms.put(roomId, room);
            try {
                Result<Broadcasts> restarted = runCommand(roomId, room, new ServerRestarted(), clock.instant());
                if (restarted instanceof Result.Refused<Broadcasts> refused) {
                    logger.error("The room refused to restart ({}); quarantining it", refused.code());
                    quarantineRoom(room, "Refused to restart: " + refused.code());
                    return false;
                }
                Room recovered = rooms.get(roomId);
                if (recovered != null) {
                    if (recovered.game().isPresent()) {
                        Game game = recovered.game().get();
                        logger.info("Recovered room (name={}, phase={}, members={}, hand={}, street={}, rev={})",
                                recovered.config().settings().roomName(), recovered.phase(), recovered.members().size(),
                                game.handNumber(), game.phase(), game.stateRevision());
                    } else {
                        logger.info("Recovered room (name={}, phase={}, members={})",
                                recovered.config().settings().roomName(), recovered.phase(), recovered.members().size());
                    }
                }
                return true;
            } catch (RuntimeException e) {
                logger.error("The room failed to restart; quarantining it", e);
                quarantineRoom(room, "Failed to restart: " + e);
                return false;
            }
        }
    }

    // Gives the restarted room its name unless it is gone, finished, or another
    // room loaded before it has the name. Call under the room lock.
    private void reserveRestartedName(String roomId) {
        Room room = rooms.get(roomId);
        if (room == null || room.phase() == LobbyPhase.FINISHED) {
            return;
        }
        String holder = roomNames.putIfAbsent(toNameKey(room), roomId);
        if (holder != null) {
            logger.warn("Room {} has the same name as room {}, loaded before it, which keeps the name", roomId,
                    holder);
        }
    }

    // A restart that threw after its timers were synced must not leave them running.
    private void quarantineRoom(Room room, String reason) {
        rooms.remove(room.roomId());
        releaseName(room);
        try {
            roomTimers.sync(room.roomId(), List.of(), _ -> {
            });
            store.quarantine(room.roomId(), reason);
        } catch (RuntimeException e) {
            logger.error("Quarantining the room failed; it is no longer live", e);
        }
    }

    // Saves or deletes each unsaved room under its lock. Returns how many it wrote.
    private int catchUpStore() {
        Set<String> unsaved = store.unsavedRoomIds();
        for (String roomId : unsaved) {
            try (RoomLease _ = roomLocks.acquire(roomId);
                    MdcScope _ = MdcUtils.setContext(roomId, null, null)) {
                writeLatestState(roomId);
            }
        }
        return unsaved.size();
    }

    // Saves the room's live state, or deletes it when it is no longer live. Call
    // under the room lock.
    private void writeLatestState(String roomId) {
        Room room = rooms.get(roomId);
        if (room == null) {
            store.delete(roomId);
        } else {
            saveRoom(roomId, room);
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
            // During shutdown the lobby stays saved as it is; ServerRestarted closes it at the next startup.
            if (!shuttingDown) {
                commitChange(roomId, room, room.closeExpiredLobby(), now);
            }
            return Optional.of(new Outcome.Rejected(RejectionCode.ROOM_EXPIRED, "Room has expired due to inactivity."));
        }
        return Optional.empty();
    }

    // The refusals a join gets before its password counts: a missing, expired or
    // already started room. Call under the room lock.
    private Optional<Outcome.Rejected> findJoinRefusal(String roomId, Instant now) {
        Optional<Outcome.Rejected> refusal = checkHasAccess(roomId, new Caller.Anonymous(), now);
        if (refusal.isPresent()) {
            return refusal;
        }
        return rooms.get(roomId).findJoinRefusal();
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
                logAppliedTransition(before, applied.next(), command, applied.findRoomClosed().isPresent());
                return new Result.Ok<>(broadcasts);
            }
        }
    }

    private void runTimer(String roomId, ScheduledEvent fired) {
        try (RoomLease _ = roomLocks.acquire(roomId);
                MdcScope _ = MdcUtils.setContext(roomId, null, null)) {
            try {
                if (shuttingDown) {
                    return;
                }
                Room room = rooms.get(roomId);
                if (room == null) {
                    return; // the room closed while this timer waited for the lock
                }
                String timerPlayer = resolveTimerPlayer(room, fired);
                Instant now = clock.instant();
                try (MdcScope _ = MdcUtils.setContext(roomId, timerPlayer, null)) {
                    runCommand(roomId, room, new TimerFired(fired.type(), fired.playerName(), fired.timerVersion()),
                            now);
                }
            } catch (RuntimeException e) {
                logger.error("Timer {} failed", fired.type(), e);
            }
        }
    }

    // Every change goes through here: commands, create (before = null) and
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
            connections.forgetRoom(roomId);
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
            forgetEndedMemberships(roomId, applied.events());
            saveRoom(roomId, next);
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

    private void forgetEndedMemberships(String roomId, List<DomainEvent> events) {
        for (DomainEvent event : events) {
            if (event instanceof MembershipEnded ended) {
                connections.forgetMembership(roomId, ended.playerName(), ended.membershipId());
            }
        }
    }

    private void saveRoom(String roomId, Room room) {
        long startedNanos = System.nanoTime();
        store.save(roomId, room);
        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
        if (elapsedMs > SLOW_WAL_SAVE_THRESHOLD_MS) {
            logger.warn("Slow WAL save (ms={})", elapsedMs);
        }
    }

    private void logAppliedTransition(Room before, Room next, RoomCommand command, boolean roomClosed) {
        if (next.equals(before)) {
            return;
        }
        switch (command) {
            case JoinRoom _ -> logger.info("Player joined (members={})", next.members().size());
            case LeaveRoom _ -> {
                if (!roomClosed) {
                    logger.info("Player left (members={})", next.members().size());
                    if (!before.host().equals(next.host())) {
                        logger.info("Host transferred (newHost={})", next.host());
                    }
                }
            }
            case PlayerDisconnected _ -> logger.info("Player disconnected (grace started)");
            case PlayerReconnected _ -> logger.info("Player reconnected");
            case ClaimWin _ -> logger.info("Win claimed");
            case PlayerActed acted -> {
                if (next.game().isPresent()) {
                    Game game = next.game().get();
                    if (acted.action() == PlayerAction.BET || acted.action() == PlayerAction.RAISE) {
                        logger.info("Action {} {} (hand={}, phase={}, pot={}, rev={})", acted.action(),
                                acted.amount(), game.handNumber(), game.phase(), game.pot(), game.stateRevision());
                    } else {
                        logger.info("Action {} (hand={}, phase={}, pot={}, rev={})", acted.action(),
                                game.handNumber(), game.phase(), game.pot(), game.stateRevision());
                    }
                }
            }
            case TimerFired fired -> {
                if (fired.type() == ScheduledEventType.AUTO_ADVANCE
                        || fired.type() == ScheduledEventType.READY_OPEN) {
                    logger.debug("Timer fired (type={})", fired.type());
                } else if (fired.type() != ScheduledEventType.CLEANUP) {
                    logger.info("Timer fired (type={})", fired.type());
                }
            }
            default -> {
                // StartGame and ServerRestarted are logged by game/recovery lifecycle messages below.
            }
        }
        logGameTransition(before, next);
    }

    private void logGameTransition(Room before, Room next) {
        if (next.game().isEmpty()) {
            return;
        }
        Game nextGame = next.game().get();
        Game beforeGame = before.game().orElse(null);
        if (beforeGame == null) {
            RoomSettings settings = next.config().settings();
            logger.info("Game started (players={}, blinds={}/{}, buyIn={})", nextGame.players().size(),
                    settings.smallBlind(), settings.bigBlind(), settings.buyIn());
        } else if (nextGame.handNumber() > beforeGame.handNumber()) {
            String dealer = nextGame.seating().dealer().orElse("none");
            logger.info("Hand started (hand={}, players={}, dealer={})", nextGame.handNumber(),
                    nextGame.activePlayers().size(), dealer);
        }
        boolean newlySettled = nextGame.lastHandPayout().isPresent()
                && (beforeGame == null || beforeGame.lastHandPayout().isEmpty()
                        || nextGame.handNumber() != beforeGame.handNumber());
        if (newlySettled) {
            HandPayout payout = nextGame.lastHandPayout().get();
            logger.info("Hand settled (hand={}, showdown={}, winners={}, potWinnings={})", nextGame.handNumber(),
                    payout.wentToShowdown(), payout.winners(), payout.potWinnings());
        }
        if (beforeGame != null) {
            for (Player nextPlayer : nextGame.players()) {
                if (!nextPlayer.out()) {
                    continue;
                }
                Optional<Player> beforePlayer = beforeGame.player(nextPlayer.name());
                if (beforePlayer.isPresent() && !beforePlayer.get().out()) {
                    logger.info("Player eliminated (player={}, hand={})", nextPlayer.name(), nextGame.handNumber());
                }
            }
        }
        if (next.phase() == LobbyPhase.FINISHED && before.phase() != LobbyPhase.FINISHED
                && nextGame.gameEnd().isPresent()) {
            GameEnd end = nextGame.gameEnd().get();
            String reason = end.reason().isPresent() ? end.reason().get().name() : "NONE";
            String winner = end.winner().orElse("none");
            logger.info("Game ended (reason={}, winner={}, forfeit={}, abandoned={}, hand={})", reason, winner,
                    end.forfeit(), end.abandoned(), nextGame.handNumber());
        }
    }

    private static String resolveTimerPlayer(Room room, ScheduledEvent fired) {
        if (fired.playerName().isPresent()) {
            return fired.playerName().get();
        }
        if (fired.type() == ScheduledEventType.TURN_TIMEOUT && room.game().isPresent()
                && room.game().get().stage() instanceof Stage.TurnToAct(_, String turn)) {
            return turn;
        }
        return null;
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
                .map(member -> new Broadcasts.PrivateState(
                        new Caller.Player(member.name(), room.roomId(), member.membershipId()),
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
        roomNames.remove(toNameKey(room), room.roomId());
    }

    private static String toNameKey(Room room) {
        return toNameKey(room.config().settings().roomName());
    }

    private static String toNameKey(String roomName) {
        return roomName.toLowerCase(Locale.ROOT);
    }

    private static String generateId() {
        return UUID.randomUUID().toString();
    }

    @Override
    public boolean isRecoveryFinished() {
        return recoveryFinished;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return LIFECYCLE_PHASE;
    }

    /**
     * Returns false, so a paused test context leaves the runtime running. The web server is not paused either, so
     * its sockets stay open, and the runtime must keep counting them.
     */
    @Override
    public boolean isPauseable() {
        return false;
    }
}
