package com.pokergame.room;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Sample data for the room tests */
final class RoomTestData {

    static final String PASSWORD_HASH = "$2a$10$secretPasswordHashValue";
    static final String ALICE_MEMBERSHIP_ID = "membership-alice-9f3a";
    static final String BOB_MEMBERSHIP_ID = "membership-bob-77c1";
    static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    static final RoomTimings TIMINGS = new RoomTimings(
            Duration.ofSeconds(20), Duration.ZERO, Duration.ofSeconds(30), Duration.ofSeconds(60),
            Duration.ofSeconds(4), Duration.ofSeconds(6), Duration.ofMinutes(15), Duration.ofMinutes(2),
            Duration.ofMinutes(30));

    private RoomTestData() {
    }

    /** A valid request from host alice, with a password. */
    static CreateRoom createCommand() {
        return new CreateRoom("room-1", "alice", ALICE_MEMBERSHIP_ID,
                new RoomSettings("Friday Night", 6, 5, 10, 200, Optional.of(PASSWORD_HASH)));
    }

    /** The lobby that {@link #createCommand()} creates. */
    static Room lobby() {
        return ((Applied) Room.create(createCommand(), NOW, TIMINGS)).next();
    }

    /** A fresh 52-card list in a fixed order. */
    static List<Card> cards() {
        List<Card> cards = new ArrayList<>();
        for (Suit suit : Suit.values()) {
            for (Rank rank : Rank.values()) {
                cards.add(new Card(rank, suit));
            }
        }
        return cards;
    }

    /** A game of alice and bob with nothing special filled in; pass a game end to make it over. */
    static Game game(Optional<GameEnd> gameEnd) {
        return new Game(1, 1, GamePhase.PRE_FLOP, List.of(player("alice"), player("bob")),
                new Seating(List.of("alice", "bob"), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty()),
                new Deck(cards(), 4), List.of(), 0, 0, Map.of(),
                new BettingRound(0, false, Set.of(), 0, Map.of()), ReadyGateState.CLOSED,
                Optional.empty(), false, Optional.empty(), gameEnd);
    }

    /** A game end that names alice as the winner. */
    static GameEnd gameEnd() {
        return new GameEnd(Optional.of("alice"), 395, false, false, Optional.empty(), List.of(), "alice wins",
                List.of(new GameEnd.FinalStanding("alice", 395)), List.of("alice"));
    }

    /**
     * A finished room with every part filled in, built from mutable inputs so that a record which
     * forgets to copy a collection shows up as a mutable one. Not a game in progress.
     */
    static Room everyPartFilled(List<Card> communityCards) {
        List<Card> all = cards();
        Player alice = new Player("alice", 190, 10, false, false, false, true,
                new ArrayList<>(List.of(all.get(0), all.get(1))), new ArrayList<>(List.of(all.get(0), all.get(1))),
                HandRank.ONE_PAIR);
        Player bob = new Player("bob", 195, 5, false, false, false, false,
                new ArrayList<>(List.of(all.get(2), all.get(3))), new ArrayList<>(), HandRank.NO_HAND);
        Game game = new Game(1, 1, GamePhase.PRE_FLOP, new ArrayList<>(List.of(alice, bob)),
                new Seating(new ArrayList<>(List.of("alice", "bob")), Optional.of("bob"), Optional.of("bob"),
                        Optional.of("alice"), Optional.of("bob")),
                new Deck(all, 4), new ArrayList<>(communityCards), 15, 0,
                new HashMap<>(Map.of("alice", 10, "bob", 5)),
                new BettingRound(10, false, new HashSet<>(List.of("alice")), 5, new HashMap<>(Map.of("alice", 0))),
                ReadyGateState.CLOSED,
                Optional.of(new HandPayout(new HashMap<>(Map.of("alice", 15)), new HashMap<>(Map.of("bob", 2)),
                        new HashSet<>(List.of("alice")), 1, true)),
                false,
                Optional.of(new DisconnectedPause(Optional.of(ForfeitReason.DISCONNECTED),
                        new ArrayList<>(List.of("carol")))),
                Optional.of(new GameEnd(Optional.of("alice"), 395, true, false, Optional.of(GameEndReason.DISCONNECTED),
                        new ArrayList<>(List.of("bob")), "alice wins",
                        new ArrayList<>(List.of(new GameEnd.FinalStanding("alice", 395))),
                        new ArrayList<>(List.of("alice")))));
        Member aliceMember = new Member("alice", ALICE_MEMBERSHIP_ID, true);
        Member bobMember = new Member("bob", BOB_MEMBERSHIP_ID, false);
        ScheduledEvent turn = new ScheduledEvent(ScheduledEventType.TURN_TIMEOUT, NOW.plusSeconds(60), 3,
                Optional.empty());
        ScheduledEvent grace = new ScheduledEvent(ScheduledEventType.DISCONNECT_GRACE, NOW.plusSeconds(120), 4,
                Optional.of("bob"));
        return new Room("room-1", new RoomConfig(createCommand().settings(), NOW),
                new ArrayList<>(List.of(aliceMember, bobMember)), "alice", LobbyPhase.FINISHED, Optional.of(game),
                new HashMap<>(Map.of(turn.key(), turn, grace.key(), grace)), 4);
    }

    /** One outcome that carries every kind of domain event. */
    static Applied appliedWithEvents() {
        return new Applied(everyPartFilled(List.of()), new ArrayList<>(List.of(
                new PlayerNotice("alice", "Your raise was turned into an all-in."),
                new MembershipEnded("bob", BOB_MEMBERSHIP_ID),
                new RoomClosed(Optional.of(ClosedReason.HOST_LEFT)))));
    }

    private static Player player(String name) {
        return new Player(name, 100, 0, false, false, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }
}
