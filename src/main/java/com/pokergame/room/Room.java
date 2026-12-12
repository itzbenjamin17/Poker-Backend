package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.PlayerActed;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReady;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.PlayerUnready;
import com.pokergame.room.RoomCommand.ServerRestarted;
import com.pokergame.room.RoomCommand.StartGame;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * An immutable poker room. Its package-private methods are the named consequences of room events: each returns
 * a new room that shares all unchanged parts, and never decides what happens next.
 *
 * @param roomId              the room id, which is also the game id
 * @param timerVersionCounter the last timer version handed out; it only goes up
 */
public record Room(
        String roomId,
        RoomConfig config,
        List<Member> members,
        String host,
        LobbyPhase phase,
        Optional<Game> game,
        Map<ScheduledEventKey, ScheduledEvent> scheduledEvents,
        long timerVersionCounter) {

    // The refusal table gives the action feedback this text without the full stop that REST and ready refusals have.
    static final String GAME_EXPIRED_ACTION_REASON = "Game has expired due to inactivity";
    static final String GAME_EXPIRED_REASON = "Game has expired due to inactivity.";

    /**
     * Copies the collections and checks that the parts agree with each other.
     *
     * @throws IllegalArgumentException if they contradict each other
     */
    public Room {
        if (roomId == null || roomId.isBlank()) {
            throw new IllegalArgumentException("Room ID cannot be null or empty.");
        }
        requireNonNull(config, "config must not be null");
        requireNonNull(host, "host must not be null");
        requireNonNull(phase, "phase must not be null");
        requireNonNull(game, "game must not be null");
        members = List.copyOf(members);
        scheduledEvents = Map.copyOf(scheduledEvents);
        if (members.size() > config.settings().maxPlayers()) {
            throw new IllegalArgumentException("Members exceed the player cap.");
        }
        Set<String> names = new HashSet<>();
        for (Member member : members) {
            if (!names.add(member.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate member: " + member.name());
            }
        }
        boolean inLobby = phase == LobbyPhase.LOBBY;
        if (inLobby && game.isPresent()) {
            throw new IllegalArgumentException("A lobby cannot have a game.");
        }
        if (!inLobby && game.isEmpty()) {
            throw new IllegalArgumentException("A room that has left the lobby needs a game.");
        }
        boolean gameOver = game.isPresent() && game.get().gameOver();
        if (phase == LobbyPhase.FINISHED && !gameOver) {
            throw new IllegalArgumentException("A finished room needs a game that is over.");
        }
        if (phase != LobbyPhase.FINISHED && gameOver) {
            throw new IllegalArgumentException("A game that is over needs a finished room.");
        }
        if (timerVersionCounter < 0) {
            throw new IllegalArgumentException("timerVersionCounter cannot be negative.");
        }
        scheduledEvents.forEach((key, event) -> {
            if (!key.equals(event.key())) {
                throw new IllegalArgumentException("Scheduled event stored under the wrong key: " + key);
            }
            if (event.timerVersion() > timerVersionCounter) {
                throw new IllegalArgumentException("Scheduled event has a timer version the room never handed out.");
            }
        });
    }

    /** Creates a lobby with the host as its first member. */
    public static Outcome create(CreateRoom command, Instant now, RoomTimings timings) {
        requireNonNull(command, "command must not be null");
        requireNonNull(now, "now must not be null");
        requireNonNull(timings, "timings must not be null");
        Optional<String> violation = RoomConfig.findViolation(command.settings());
        if (violation.isPresent()) {
            return new Rejected(RejectionCode.INVALID_ROOM_SETTINGS, violation.get());
        }
        RoomConfig config = new RoomConfig(command.settings(), now);
        long timerVersionCounter = 0;
        ScheduledEvent lobbyInactivity = new ScheduledEvent(ScheduledEventType.LOBBY_INACTIVITY,
                now.plus(timings.lobbyInactivity()), ++timerVersionCounter, Optional.empty());
        ScheduledEvent hostGrace = new ScheduledEvent(ScheduledEventType.DISCONNECT_GRACE,
                now.plus(timings.disconnectGracePeriod()), ++timerVersionCounter, Optional.of(command.hostName()));
        Room room = new Room(command.roomId(), config,
                List.of(new Member(command.hostName(), command.hostMembershipId(), false)),
                command.hostName(), LobbyPhase.LOBBY, Optional.empty(),
                Map.of(lobbyInactivity.key(), lobbyInactivity, hostGrace.key(), hostGrace), timerVersionCounter);
        return new Applied(room, List.of());
    }

    /**
     * Applies a command and returns the next room or a refusal; the game's {@code stateRevision} goes up when
     * the game changes.
     *
     * @param freshDeck used only if the command starts a hand
     */
    public Outcome handle(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
        requireNonNull(command, "command must not be null");
        return countRevision(route(command, now, freshDeck, timings));
    }

    private Outcome route(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
        return switch (command) {
            case JoinRoom join -> LobbyRules.join(this, join, now, timings);
            case LeaveRoom leave -> LobbyRules.leave(this, leave, now, freshDeck, timings);
            case StartGame start -> LobbyRules.startGame(this, start, now, freshDeck, timings);
            case PlayerActed acted -> BettingRules.apply(this, acted, now, timings);
            case PlayerReady ready -> ReadyRules.markReady(this, ready, now, freshDeck, timings);
            case PlayerUnready unready -> ReadyRules.markUnready(this, unready, now, timings);
            case ClaimWin claim -> DepartureRules.claimWin(this, claim, now, freshDeck, timings);
            case PlayerDisconnected disconnected ->
                    DepartureRules.disconnect(this, disconnected, now, freshDeck, timings);
            case PlayerReconnected reconnected -> DepartureRules.reconnect(this, reconnected, now, timings);
            case ServerRestarted restarted -> DepartureRules.onServerRestarted(this, restarted, now, timings);
            case TimerFired fired -> handleTimer(fired, now, freshDeck, timings);
        };
    }

    // The one place for the stateRevision rule: the rules set 1 when a hand starts, and any other change to
    // the game within the same hand adds 1.
    private Outcome countRevision(Outcome outcome) {
        if (!(outcome instanceof Applied applied) || game.isEmpty() || applied.next().game().isEmpty()) {
            return outcome;
        }
        Game before = game.get();
        Game after = applied.next().game().get();
        if (after.handNumber() != before.handNumber() || after.equals(before)) {
            return outcome;
        }
        return new Applied(applied.next().withGame(after.advanceRevisionFrom(before.stateRevision())),
                applied.events());
    }

    // A timer the room no longer wants changes nothing. A current one is no longer wanted once it has fired, so
    // what it triggers sees the room without it.
    private Outcome handleTimer(TimerFired fired, Instant now, Deck freshDeck, RoomTimings timings) {
        if (!isCurrent(fired)) {
            return new Applied(this, List.of());
        }
        Room stopped = stopTimer(new ScheduledEventKey(fired.type(), fired.playerName()));
        return switch (fired.type()) {
            case AUTO_ADVANCE -> new Applied(GameFlow.dealRunoutStreet(stopped, now, timings), List.of());
            case READY_OPEN -> new Applied(GameFlow.openReadyGate(stopped, now, timings), List.of());
            case READY_TIMEOUT ->
                    new Applied(GameFlow.expireReadyCountdown(stopped, now, freshDeck, timings), List.of());
            case TURN_TIMEOUT -> DepartureRules.onTurnTimeout(stopped, now, freshDeck, timings);
            case DISCONNECT_GRACE -> handleGraceExpired(stopped, fired.playerName().orElseThrow(), now, freshDeck,
                    timings);
            case GAME_END -> new Applied(GameFlow.endGame(stopped, now, timings), List.of());
            case GAME_INACTIVITY -> new Applied(GameFlow.abandonGame(stopped, now, timings), List.of());
            case CLEANUP -> stopped.closeRoom(Optional.empty());
            case LOBBY_INACTIVITY -> stopped.closeExpiredLobby();
        };
    }

    // A member who never connected, or left their last tab, is out of the lobby or out of the game.
    private Outcome handleGraceExpired(Room stopped, String playerName, Instant now, Deck freshDeck,
            RoomTimings timings) {
        if (stopped.phase == LobbyPhase.LOBBY) {
            return LobbyRules.onGraceExpired(stopped, playerName, now, timings);
        }
        return DepartureRules.onGraceExpired(stopped, playerName, now, freshDeck, timings);
    }

    /** Returns the actions the player may take now; none unless it is their turn. */
    public List<PlayerAction> legalActions(String playerName) {
        return game.map(g -> g.getLegalActions(config.settings().bigBlind(), playerName))
                .orElse(List.of());
    }

    /** Returns the chips the player must put in for the smallest full raise. */
    public int minRaise(String playerName) {
        return game.map(g -> g.getMinRaise(config.settings().bigBlind(), playerName)).orElse(0);
    }

    /** Tells whether the host could start the game now: this is a lobby with enough members. */
    public boolean canStartGame() {
        return phase == LobbyPhase.LOBBY && members.size() >= RoomConfig.MIN_PLAYERS;
    }

    /** Tells whether the cards are being dealt out on their own because nobody is left to act. */
    public boolean autoAdvancing() {
        return scheduledEvents.containsKey(ScheduledEventKey.of(ScheduledEventType.AUTO_ADVANCE));
    }

    /** Tells whether this is a lobby whose inactivity deadline has been reached at {@code now}. */
    public boolean lobbyExpired(Instant now) {
        requireNonNull(now, "now must not be null");
        return phase == LobbyPhase.LOBBY && isDue(ScheduledEventType.LOBBY_INACTIVITY, now);
    }

    /**
     * Closes this lobby for inactivity, with the same outcome as its lobby inactivity timer firing.
     *
     * @throws IllegalStateException if the room is not a lobby
     */
    public Applied closeExpiredLobby() {
        if (phase != LobbyPhase.LOBBY) {
            throw new IllegalStateException("Only a lobby closes for lobby inactivity.");
        }
        return closeRoom(Optional.of(ClosedReason.INACTIVITY));
    }

    /**
     * Tells whether the player may claim the win now: the game is still being played, and they are the one
     * connected player of two or more who can still win it.
     */
    public boolean claimWinEligible(String playerName) {
        requireNonNull(playerName, "playerName must not be null");
        if (game.isEmpty() || !isConnected(playerName)) {
            return false;
        }
        Game current = game.get();
        if (current.isMatchConcluded()) {
            return false;
        }
        List<String> contenders = current.getContenders();
        List<String> connected = contenders.stream().filter(this::isConnected).toList();
        return contenders.size() >= 2 && connected.equals(List.of(playerName));
    }

    /** Returns the member with this exact name. */
    Optional<Member> findMember(String playerName) {
        return members.stream().filter(member -> member.name().equals(playerName)).findFirst();
    }

    /** Tells whether the room has a member with this exact name and this membership id. */
    public boolean hasMember(String playerName, String membershipId) {
        return findMember(playerName).filter(member -> member.membershipId().equals(membershipId)).isPresent();
    }

    /**
     * Returns why nobody can join this room, whatever the password or the name: the game has already started.
     *
     * @return {@code GAME_ALREADY_STARTED}, or empty when the room is a lobby
     */
    public Optional<Rejected> findJoinRefusal() {
        if (phase != LobbyPhase.LOBBY) {
            return Optional.of(new Rejected(RejectionCode.GAME_ALREADY_STARTED,
                    "Cannot join room. The game has already started."));
        }
        return Optional.empty();
    }

    /** Tells whether the finished game's review has run out: its cleanup deadline has been reached at {@code now}. */
    public boolean isReviewOver(Instant now) {
        requireNonNull(now, "now must not be null");
        return isDue(ScheduledEventType.CLEANUP, now);
    }

    /** Tells whether the named member has a WebSocket open; false for anyone who is not a member. */
    boolean isConnected(String playerName) {
        return findMember(playerName).filter(Member::connected).isPresent();
    }

    /** Tells whether a fired timer matches a scheduled event the room still wants. */
    boolean isCurrent(TimerFired fired) {
        ScheduledEvent event = scheduledEvents.get(new ScheduledEventKey(fired.type(), fired.playerName()));
        return event != null && event.timerVersion() == fired.timerVersion();
    }

    /** Tells whether the room wants an event of this type, which has no player, and its time has come. */
    boolean isDue(ScheduledEventType type, Instant now) {
        ScheduledEvent event = scheduledEvents.get(ScheduledEventKey.of(type));
        return event != null && !now.isBefore(event.at());
    }

    /** Tells whether the game's inactivity deadline has been reached at {@code now}. */
    boolean hasGameExpired(Instant now) {
        return isDue(ScheduledEventType.GAME_INACTIVITY, now);
    }

    /** Tells whether the player could play the next hand: connected, in the game and holding chips. */
    boolean isReadyEligible(Player player) {
        return !player.out() && isConnected(player.name()) && player.chips() > 0;
    }

    /** Counts the players who can play the next hand. */
    int countReadyEligiblePlayers() {
        return (int) game.orElseThrow().players().stream().filter(this::isReadyEligible).count();
    }

    /** Tells whether at least two players can play the next hand and all of them are marked ready. */
    boolean areAllEligiblePlayersReady() {
        List<Player> eligible = game.orElseThrow().players().stream().filter(this::isReadyEligible).toList();
        return eligible.size() >= 2 && eligible.stream().allMatch(Player::readyForNextHand);
    }

    /** Returns the names of the players who can play the next hand, in seat order. */
    List<String> getReadyEligiblePlayerNames() {
        return game.orElseThrow().players().stream().filter(this::isReadyEligible).map(Player::name).toList();
    }

    /** Tells whether the named member is a player of the running game. */
    boolean isSeatedInGame(String playerName) {
        return game.flatMap(current -> current.player(playerName)).isPresent();
    }

    /** Returns the members with these exact names, in join order. */
    List<Member> getMembersNamed(List<String> names) {
        return members.stream().filter(member -> names.contains(member.name())).toList();
    }

    /** Returns when the player's disconnect grace runs out, if it is running. */
    Optional<Instant> findGraceDeadline(String playerName) {
        return Optional.ofNullable(scheduledEvents.get(ScheduledEventKey.disconnectGrace(playerName)))
                .map(ScheduledEvent::at);
    }

    /** Returns a copy that wants an event of this type at {@code at}, with a new timer version. */
    Room startTimer(ScheduledEventType type, Instant at) {
        return startTimer(ScheduledEventKey.of(type), at);
    }

    /** Returns a copy that no longer wants an event of this type, which has no player. */
    Room stopTimer(ScheduledEventType type) {
        return stopTimer(ScheduledEventKey.of(type));
    }

    /** Returns a copy that wants no game timer any more; only the disconnect graces keep running. */
    Room stopGameTimers() {
        Map<ScheduledEventKey, ScheduledEvent> graces = new HashMap<>();
        scheduledEvents.forEach((key, event) -> {
            if (event.type() == ScheduledEventType.DISCONNECT_GRACE) {
                graces.put(key, event);
            }
        });
        return withScheduledEvents(graces);
    }

    /** Gives the game a fresh inactivity deadline after a player did something. */
    Room restartGameInactivity(Instant now, RoomTimings timings) {
        return startTimer(ScheduledEventType.GAME_INACTIVITY, now.plus(timings.gameInactivityAllowance()));
    }

    /** Gives the lobby a fresh inactivity deadline after someone joined or left. */
    Room restartLobbyInactivity(Instant now, RoomTimings timings) {
        return startTimer(ScheduledEventType.LOBBY_INACTIVITY, now.plus(timings.lobbyInactivity()));
    }

    /** Returns a copy with a new member, who is not connected yet, and their disconnect grace running. */
    Room addMember(String playerName, String membershipId, Instant now, RoomTimings timings) {
        List<Member> joined = new ArrayList<>(members);
        joined.add(new Member(playerName, membershipId, false));
        return withMembers(joined)
                .startTimer(ScheduledEventKey.disconnectGrace(playerName), now.plus(timings.disconnectGracePeriod()));
    }

    /** Returns a copy in which the named member is connected and their disconnect grace has stopped. */
    Room markConnected(String playerName) {
        return withMemberConnected(playerName, true).stopTimer(ScheduledEventKey.disconnectGrace(playerName));
    }

    /**
     * Returns a copy in which the named member is not connected and their disconnect grace has started. In a game,
     * their ready mark is taken back.
     */
    Room markDisconnected(String playerName, Instant now, RoomTimings timings) {
        Room disconnected = withMemberConnected(playerName, false)
                .startTimer(ScheduledEventKey.disconnectGrace(playerName), now.plus(timings.disconnectGracePeriod()));
        if (!disconnected.isSeatedInGame(playerName)) {
            return disconnected;
        }
        return disconnected.withGame(disconnected.game.get().markUnready(playerName));
    }

    /**
     * Returns a copy in which everyone is disconnected with a fresh disconnect grace, keeping a later deadline they
     * already had. In a running game, every ready mark is taken back.
     */
    Room markEveryoneDisconnected(Instant now, RoomTimings timings) {
        Instant fresh = now.plus(timings.disconnectGracePeriod());
        Room next = this;
        for (Member member : members) {
            Instant at = next.findGraceDeadline(member.name()).filter(fresh::isBefore).orElse(fresh);
            next = next.withMemberConnected(member.name(), false)
                    .startTimer(ScheduledEventKey.disconnectGrace(member.name()), at);
        }
        if (next.phase != LobbyPhase.IN_GAME) {
            return next;
        }
        return next.withGame(next.game.orElseThrow().markEveryoneUnready());
    }

    /** Returns a copy that is a running game of every member, with the lobby's deadline replaced by the game's. */
    Room startGame(Deck deck, Instant now, RoomTimings timings) {
        List<String> names = members.stream().map(Member::name).toList();
        Game seated = Game.seatPlayers(names, config.settings().buyIn(), deck);
        return withPhase(LobbyPhase.IN_GAME, Optional.of(seated))
                .stopTimer(ScheduledEventType.LOBBY_INACTIVITY)
                .restartGameInactivity(now, timings);
    }

    /** Marks the player ready; a change counts as activity, marking the same thing twice does not. */
    Room markReady(String playerName, Instant now, RoomTimings timings) {
        Game current = game.orElseThrow();
        if (current.player(playerName).orElseThrow().readyForNextHand()) {
            return this;
        }
        return withGame(current.markReady(playerName)).restartGameInactivity(now, timings);
    }

    /** Takes back the player's ready mark; a change counts as activity, taking back nothing does not. */
    Room markUnready(String playerName, Instant now, RoomTimings timings) {
        Game current = game.orElseThrow();
        if (!current.player(playerName).orElseThrow().readyForNextHand()) {
            return this;
        }
        return withGame(current.markUnready(playerName)).restartGameInactivity(now, timings);
    }

    /** Returns a copy whose game waits for its one disconnected contender; the forfeited players are out. */
    Room pauseForDisconnectedSurvivor(List<String> forfeited, ForfeitReason reason) {
        return withGame(game.orElseThrow().pauseForDisconnectedSurvivor(forfeited, reason));
    }

    /**
     * Returns a copy whose game is over after the final showdown, with the review's cleanup deadline set. The
     * caller has stopped the game timers.
     */
    Room endGame(Instant now, RoomTimings timings) {
        return finishGame(game.orElseThrow().endWithChipLeaderWinning(), now, timings);
    }

    /**
     * Returns a copy whose game is over because the others forfeited, with the review's cleanup deadline set. The
     * caller has stopped the game timers.
     */
    Room endByForfeit(String winnerName, List<String> forfeited, Optional<ForfeitReason> reason, Instant now,
            RoomTimings timings) {
        return finishGame(game.orElseThrow().endByForfeit(winnerName, forfeited, reason), now, timings);
    }

    /**
     * Returns a copy whose game is over because nobody played in time, with the review's cleanup deadline set. The
     * caller has stopped the game timers.
     */
    Room abandonGame(Instant now, RoomTimings timings) {
        return finishGame(game.orElseThrow().abandon(), now, timings);
    }

    /** Takes a member out of the lobby, with their disconnect grace, and gives the lobby a fresh deadline. */
    Room removeFromLobby(Member leaving, Instant now, RoomTimings timings) {
        return withoutMember(leaving.name()).restartLobbyInactivity(now, timings);
    }

    /** Takes members out of the room, passing the host on if the host leaves. */
    Room removeMembers(List<String> names) {
        List<Member> remaining = members.stream().filter(member -> !names.contains(member.name())).toList();
        Room next = remaining.isEmpty() ? this : withHost(selectNextHost(remaining));
        for (Member leaving : getMembersNamed(names)) {
            next = next.withoutMember(leaving.name());
        }
        return next;
    }

    /** Closes the room: it keeps its members and host but wants no more timers. */
    Applied closeRoom(Optional<ClosedReason> reason) {
        return new Applied(withScheduledEvents(Map.of()), List.of(new RoomClosed(reason)));
    }

    /** Returns a copy with another game. */
    Room withGame(Game newGame) {
        return new Room(roomId, config, members, host, phase, Optional.of(newGame), scheduledEvents,
                timerVersionCounter);
    }

    // The host stays if they are still here; otherwise the first remaining connected contender in join order
    // takes over, then the first contender, then the first member.
    private String selectNextHost(List<Member> remaining) {
        if (remaining.stream().anyMatch(member -> member.name().equals(host))) {
            return host;
        }
        List<String> contenders = game.orElseThrow().getContenders();
        return remaining.stream()
                .filter(member -> member.connected() && contenders.contains(member.name()))
                .findFirst()
                .or(() -> remaining.stream().filter(member -> contenders.contains(member.name())).findFirst())
                .orElse(remaining.getFirst())
                .name();
    }

    // The game ends, the room finishes and its review's cleanup deadline starts.
    private Room finishGame(Game over, Instant now, RoomTimings timings) {
        return withPhase(LobbyPhase.FINISHED, Optional.of(over))
                .startTimer(ScheduledEventType.CLEANUP, now.plus(timings.gameEndDisplayDelay()));
    }

    // A member who leaves takes their disconnect grace with them.
    private Room withoutMember(String playerName) {
        return withMembers(members.stream().filter(member -> !member.name().equals(playerName)).toList())
                .stopTimer(ScheduledEventKey.disconnectGrace(playerName));
    }

    private Room startTimer(ScheduledEventKey key, Instant at) {
        long version = timerVersionCounter + 1;
        Map<ScheduledEventKey, ScheduledEvent> events = new HashMap<>(scheduledEvents);
        events.put(key, new ScheduledEvent(key.type(), at, version, key.playerName()));
        return new Room(roomId, config, members, host, phase, game, events, version);
    }

    private Room stopTimer(ScheduledEventKey key) {
        if (!scheduledEvents.containsKey(key)) {
            return this;
        }
        Map<ScheduledEventKey, ScheduledEvent> events = new HashMap<>(scheduledEvents);
        events.remove(key);
        return withScheduledEvents(events);
    }

    private Room withMemberConnected(String playerName, boolean connected) {
        return withMembers(members.stream()
                .map(member -> member.name().equals(playerName)
                        ? (connected ? member.markConnected() : member.markDisconnected())
                        : member)
                .toList());
    }

    private Room withMembers(List<Member> newMembers) {
        return new Room(roomId, config, newMembers, host, phase, game, scheduledEvents, timerVersionCounter);
    }

    private Room withHost(String newHost) {
        return new Room(roomId, config, members, newHost, phase, game, scheduledEvents, timerVersionCounter);
    }

    private Room withPhase(LobbyPhase newPhase, Optional<Game> newGame) {
        return new Room(roomId, config, members, host, newPhase, newGame, scheduledEvents, timerVersionCounter);
    }

    private Room withScheduledEvents(Map<ScheduledEventKey, ScheduledEvent> newScheduledEvents) {
        return new Room(roomId, config, members, host, phase, game, newScheduledEvents, timerVersionCounter);
    }
}
