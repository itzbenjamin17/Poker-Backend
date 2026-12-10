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
        Optional<String> violation = RoomConfig.violation(command.settings());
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
        return game.map(g -> BettingRules.legalActions(g, config.settings().bigBlind(), playerName))
                .orElse(List.of());
    }

    /** Returns the chips the player must put in for the smallest full raise. */
    public int minRaise(String playerName) {
        return game.map(g -> BettingRules.minRaise(g, config.settings().bigBlind(), playerName)).orElse(0);
    }

    /** Tells whether the cards are being dealt out on their own because nobody is left to act. */
    public boolean autoAdvancing() {
        return scheduledEvents.containsKey(ScheduledEventKey.of(ScheduledEventType.AUTO_ADVANCE));
    }

    /** Returns the member with this exact name. */
    Optional<Member> member(String playerName) {
        return members.stream().filter(member -> member.name().equals(playerName)).findFirst();
    }

    /** Tells whether a fired timer matches a scheduled event the room still wants. */
    boolean isCurrent(TimerFired fired) {
        ScheduledEvent event = scheduledEvents.get(new ScheduledEventKey(fired.type(), fired.playerName()));
        return event != null && event.timerVersion() == fired.timerVersion();
    }

    /** Returns a copy that wants an event of this type at {@code at}, with a new timer version. */
    Room withEventScheduled(ScheduledEventType type, Instant at) {
        long version = timerVersionCounter + 1;
        ScheduledEvent event = new ScheduledEvent(type, at, version, Optional.empty());
        Map<ScheduledEventKey, ScheduledEvent> events = new HashMap<>(scheduledEvents);
        events.put(event.key(), event);
        return withTimerVersionCounter(version).withScheduledEvents(events);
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

    private Outcome route(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
        return switch (command) {
            case JoinRoom join -> LobbyRules.join(this, join);
            case LeaveRoom leave -> LobbyRules.leave(this, leave, now, freshDeck, timings);
            case StartGame start -> DealingRules.firstHand(this, start, now, freshDeck, timings);
            case PlayerActed acted -> BettingRules.apply(this, acted, now, timings);
            case PlayerReady ready -> ReadyRules.markReady(this, ready, now, freshDeck, timings);
            case PlayerUnready unready -> ReadyRules.markUnready(this, unready);
            case ClaimWin claim -> DepartureRules.claimWin(this, claim, now, timings);
            case PlayerDisconnected disconnected -> DepartureRules.disconnect(this, disconnected, now, timings);
            case PlayerReconnected reconnected -> DepartureRules.reconnect(this, reconnected, now, timings);
            case ServerRestarted restarted -> DepartureRules.serverRestarted(this, restarted, now, timings);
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
            case AUTO_ADVANCE, TURN_TIMEOUT -> BettingRules.onTimer(this, fired, now, timings);
            case READY_OPEN, READY_TIMEOUT -> ReadyRules.onTimer(this, fired, now, freshDeck, timings);
            // Nothing starts this timer, so a firing can only be stale.
            case NEW_HAND -> new Applied(this, List.of());
            case DISCONNECT_GRACE -> DepartureRules.onTimer(this, fired, now, timings);
            case GAME_END, CLEANUP, GAME_INACTIVITY, LOBBY_INACTIVITY -> EndingRules.onTimer(this, fired, now, timings);
        };
    }
}
