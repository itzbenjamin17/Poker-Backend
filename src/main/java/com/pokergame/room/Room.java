package com.pokergame.room;

import static java.util.Objects.requireNonNull;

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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * An immutable poker room: every {@code withX} method returns a new room that
 * shares all unchanged parts.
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

    /** Returns the actions the player may take now; none unless it is their turn. */
    public List<PlayerAction> legalActions(String playerName) {
        return game.map(g -> BettingRules.getLegalActions(g, config.settings().bigBlind(), playerName))
                .orElse(List.of());
    }

    /** Returns the chips the player must put in for the smallest full raise. */
    public int minRaise(String playerName) {
        return game.map(g -> BettingRules.getMinRaise(g, config.settings().bigBlind(), playerName)).orElse(0);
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
        return EndingRules.closeRoom(this, Optional.of(ClosedReason.INACTIVITY));
    }

    /**
     * Tells whether the player may claim the win now: the game is still being played, and they are the one
     * connected player of two or more who can still win it.
     */
    public boolean claimWinEligible(String playerName) {
        requireNonNull(playerName, "playerName must not be null");
        if (game.isEmpty()) {
            return false;
        }
        Game current = game.get();
        if (current.matchConcluded()) {
            return false;
        }
        List<String> contenders = current.contenders();
        List<String> connected = contenders.stream().filter(this::isConnected).toList();
        return contenders.size() >= 2 && connected.equals(List.of(playerName));
    }

    /** Returns the member with this exact name. */
    Optional<Member> member(String playerName) {
        return members.stream().filter(member -> member.name().equals(playerName)).findFirst();
    }

    /** Tells whether the named member has a WebSocket open; false for anyone who is not a member. */
    boolean isConnected(String playerName) {
        return member(playerName).filter(Member::connected).isPresent();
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

    /** Returns a copy that wants an event of this type at {@code at}, with a new timer version. */
    Room withEventScheduled(ScheduledEventType type, Instant at) {
        return withEventScheduled(ScheduledEventKey.of(type), at);
    }

    /** Returns a copy in which the player's disconnect grace runs out at {@code at}, with a new timer version. */
    Room withGraceStarted(String playerName, Instant at) {
        return withEventScheduled(ScheduledEventKey.disconnectGrace(playerName), at);
    }

    /** Returns when the player's disconnect grace runs out, if it is running. */
    Optional<Instant> graceDeadline(String playerName) {
        return Optional.ofNullable(scheduledEvents.get(ScheduledEventKey.disconnectGrace(playerName)))
                .map(ScheduledEvent::at);
    }

    /** Returns a copy that wants no game timer any more; only the disconnect graces keep running. */
    Room withGameTimersStopped() {
        Map<ScheduledEventKey, ScheduledEvent> graces = new HashMap<>();
        scheduledEvents.forEach((key, event) -> {
            if (event.type() == ScheduledEventType.DISCONNECT_GRACE) {
                graces.put(key, event);
            }
        });
        return withScheduledEvents(graces);
    }

    /** Returns a copy in which the named member is connected or not. */
    Room withMemberConnected(String playerName, boolean connected) {
        return withMembers(members.stream()
                .map(member -> member.name().equals(playerName) ? member.withConnected(connected) : member)
                .toList());
    }

    /** Returns a copy that no longer wants the event of this type, which has no player. */
    Room withoutEvent(ScheduledEventType type) {
        return withoutEvent(ScheduledEventKey.of(type));
    }

    /** Returns a copy that no longer wants the event under this key. */
    Room withoutEvent(ScheduledEventKey key) {
        if (!scheduledEvents.containsKey(key)) {
            return this;
        }
        Map<ScheduledEventKey, ScheduledEvent> events = new HashMap<>(scheduledEvents);
        events.remove(key);
        return withScheduledEvents(events);
    }

    /** Returns a copy with other members. */
    Room withMembers(List<Member> newMembers) {
        return new Room(roomId, config, newMembers, host, phase, game, scheduledEvents, timerVersionCounter);
    }

    /** Returns a copy with another host. */
    Room withHost(String newHost) {
        return new Room(roomId, config, members, newHost, phase, game, scheduledEvents, timerVersionCounter);
    }

    /** Returns a copy in another phase, with the game that phase needs. */
    Room withPhase(LobbyPhase newPhase, Optional<Game> newGame) {
        return new Room(roomId, config, members, host, newPhase, newGame, scheduledEvents, timerVersionCounter);
    }

    /** Returns a copy with another game. */
    Room withGame(Game newGame) {
        return new Room(roomId, config, members, host, phase, Optional.of(newGame), scheduledEvents,
                timerVersionCounter);
    }

    /** Returns a copy with other scheduled events. */
    Room withScheduledEvents(Map<ScheduledEventKey, ScheduledEvent> newScheduledEvents) {
        return new Room(roomId, config, members, host, phase, game, newScheduledEvents, timerVersionCounter);
    }

    /**
     * Returns a copy with a higher timer version counter.
     *
     * @throws IllegalArgumentException if the counter would go down
     */
    Room withTimerVersionCounter(long newCounter) {
        if (newCounter < timerVersionCounter) {
            throw new IllegalArgumentException("timerVersionCounter only goes up.");
        }
        return new Room(roomId, config, members, host, phase, game, scheduledEvents, newCounter);
    }

    private Room withEventScheduled(ScheduledEventKey key, Instant at) {
        long version = timerVersionCounter + 1;
        ScheduledEvent event = new ScheduledEvent(key.type(), at, version, key.playerName());
        Map<ScheduledEventKey, ScheduledEvent> events = new HashMap<>(scheduledEvents);
        events.put(key, event);
        return withTimerVersionCounter(version).withScheduledEvents(events);
    }

    private Outcome route(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
        return switch (command) {
            case JoinRoom join -> LobbyRules.join(this, join, now, timings);
            case LeaveRoom leave -> LobbyRules.leave(this, leave, now, freshDeck, timings);
            case StartGame start -> DealingRules.startGame(this, start, now, freshDeck, timings);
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
        return new Applied(applied.next().withGame(after.withStateRevision(before.stateRevision() + 1)),
                applied.events());
    }

    private Outcome handleTimer(TimerFired fired, Instant now, Deck freshDeck, RoomTimings timings) {
        return switch (fired.type()) {
            case AUTO_ADVANCE -> BettingRules.onTimer(this, fired, now, timings);
            case READY_OPEN, READY_TIMEOUT -> ReadyRules.onTimer(this, fired, now, freshDeck, timings);
            // Nothing starts this timer, so a firing can only be stale.
            case NEW_HAND -> new Applied(this, List.of());
            case TURN_TIMEOUT, DISCONNECT_GRACE -> DepartureRules.onTimer(this, fired, now, freshDeck, timings);
            case GAME_END, CLEANUP, GAME_INACTIVITY, LOBBY_INACTIVITY -> EndingRules.onTimer(this, fired, now, timings);
        };
    }
}
