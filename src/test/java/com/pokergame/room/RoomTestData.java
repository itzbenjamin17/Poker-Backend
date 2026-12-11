package com.pokergame.room;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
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

    /** Room settings with blinds 5/10 and no password. */
    static RoomSettings settings(int maxPlayers, int buyIn) {
        return new RoomSettings("Friday Night", maxPlayers, 5, 10, buyIn, Optional.empty());
    }

    /**
     * A lobby hosted by alice (blinds 5/10, buy-in 200) that the other players joined in order, through
     * {@link Room#handle}. Every member has opened a WebSocket, so their disconnect grace has stopped.
     */
    static Room lobbyOf(String... joiners) {
        return lobbyOf(settings(6, 200), joiners);
    }

    /** As {@link #lobbyOf(String...)}, with other settings. */
    static Room lobbyOf(RoomSettings settings, String... joiners) {
        Room room = applied(Room.create(new CreateRoom("room-1", "alice", ALICE_MEMBERSHIP_ID, settings), NOW,
                TIMINGS));
        for (String joiner : joiners) {
            room = handle(room, new RoomCommand.JoinRoom(joiner, "membership-" + joiner, true));
        }
        for (Member member : room.members()) {
            room = handle(room, new RoomCommand.PlayerReconnected(member.name()));
        }
        return room;
    }

    /** {@link #lobbyOf(String...)} with the game started by alice and the first hand dealt from {@code deck}. */
    static Room startedWith(Deck deck, String... joiners) {
        return handle(lobbyOf(joiners), new RoomCommand.StartGame("alice"), deck);
    }

    /** As {@link #startedWith(Deck, String...)}, with other settings. */
    static Room startedWith(RoomSettings settings, Deck deck, String... joiners) {
        return handle(lobbyOf(settings, joiners), new RoomCommand.StartGame("alice"), deck);
    }

    /** A player and the chips they start a hand with. */
    static Stack stack(String name, int chips) {
        return new Stack(name, chips);
    }

    /**
     * A hand dealt from {@code deck} in which each player starts with the given chips, before the blinds. Players
     * join in the order given, and the first must be alice, the host. The button is on the third player
     * (heads-up, on alice).
     *
     * <p>Every player buys in for the same amount, and tests reach a game only through {@link Room#handle}, so
     * one setup hand is played first. In it, the one player who ends up with more than the buy-in wins exactly
     * the chips the others must lose.
     *
     * @throws IllegalArgumentException if one setup hand cannot produce these stacks
     */
    static Room withStacks(Deck deck, Stack... stacks) {
        if (stacks.length < 2 || !stacks[0].name().equals("alice")) {
            throw new IllegalArgumentException("List at least two players, starting with alice.");
        }
        int total = Arrays.stream(stacks).mapToInt(Stack::chips).sum();
        if (total % stacks.length != 0) {
            throw new IllegalArgumentException("The stacks must add up to the same buy-in for everyone.");
        }
        int buyIn = total / stacks.length;
        List<Stack> winners = Arrays.stream(stacks).filter(stack -> stack.chips() > buyIn).toList();
        if (winners.size() != 1) {
            throw new IllegalArgumentException("Exactly one player must end up with more than the buy-in.");
        }
        Map<String, Integer> losses = new HashMap<>();
        for (Stack stack : stacks) {
            losses.put(stack.name(), Math.max(0, buyIn - stack.chips()));
        }
        String[] joiners = Arrays.stream(stacks).skip(1).map(Stack::name).toArray(String[]::new);
        Room room = playSetupHand(startedWith(settings(10, buyIn), deck(""), joiners), winners.getFirst().name(),
                losses);
        for (Stack stack : stacks) {
            if (player(room, stack.name()).chips() != stack.chips()) {
                throw new IllegalArgumentException("One setup hand cannot give " + stack.name() + " "
                        + stack.chips() + " chips.");
            }
        }
        return readyAll(room, deck);
    }

    /** Handles a command at {@link #NOW} with an unstacked deck and returns the next room. */
    static Room handle(Room room, RoomCommand command) {
        return handle(room, command, deck(""));
    }

    /** Handles a command at {@link #NOW} and returns the next room, failing if it was refused. */
    static Room handle(Room room, RoomCommand command, Deck deck) {
        return applied(room.handle(command, NOW, deck, TIMINGS));
    }

    /** Sends a player action and returns the next room, failing if it was refused. */
    static Room act(Room room, String player, PlayerAction action, int amount) {
        return handle(room, new RoomCommand.PlayerActed(player, action, amount));
    }

    /** Sends a player action with no amount. */
    static Room act(Room room, String player, PlayerAction action) {
        return act(room, player, action, 0);
    }

    /** Fires the timer the room currently wants for {@code type}, using {@code deck} if it starts a hand. */
    static Room fire(Room room, ScheduledEventType type, Deck deck) {
        ScheduledEvent event = room.scheduledEvents().get(ScheduledEventKey.of(type));
        if (event == null) {
            throw new AssertionError("No " + type + " event is scheduled.");
        }
        return handle(room, new RoomCommand.TimerFired(type, Optional.empty(), event.timerVersion()), deck);
    }

    /** Fires the timer the room currently wants for {@code type}. */
    static Room fire(Room room, ScheduledEventType type) {
        return fire(room, type, deck(""));
    }

    /** Handles a command at {@link #NOW} with an unstacked deck and returns the outcome, applied or refused. */
    static Outcome outcome(Room room, RoomCommand command) {
        return room.handle(command, NOW, deck(""), TIMINGS);
    }

    /** Handles a command at {@code at} with an unstacked deck and returns the next room, failing if it was refused. */
    static Room handle(Room room, RoomCommand command, Instant at) {
        return applied(outcome(room, command, at));
    }

    /** Handles a command at {@code at} with an unstacked deck and returns the outcome, applied or refused. */
    static Outcome outcome(Room room, RoomCommand command, Instant at) {
        return room.handle(command, at, deck(""), TIMINGS);
    }

    /** The timer firing for the event the room currently wants under {@code key}. */
    static RoomCommand.TimerFired firing(Room room, ScheduledEventKey key) {
        ScheduledEvent event = room.scheduledEvents().get(key);
        if (event == null) {
            throw new AssertionError("No event is scheduled under " + key + ".");
        }
        return new RoomCommand.TimerFired(event.type(), event.playerName(), event.timerVersion());
    }

    /** Fires the player's disconnect grace timer at {@link #NOW}. */
    static Room fireGrace(Room room, String playerName) {
        return handle(room, firing(room, ScheduledEventKey.disconnectGrace(playerName)));
    }

    /** The time the room wants the event of this type, which has no player. */
    static Instant deadline(Room room, ScheduledEventType type) {
        ScheduledEvent event = room.scheduledEvents().get(ScheduledEventKey.of(type));
        if (event == null) {
            throw new AssertionError("No " + type + " event is scheduled.");
        }
        return event.at();
    }

    /** Fires the auto-advance timer until the all-in runout has dealt every street and settled the hand. */
    static Room runOut(Room room) {
        Room next = room;
        while (next.autoAdvancing()) {
            next = fire(next, ScheduledEventType.AUTO_ADVANCE);
        }
        return next;
    }

    /** Marks every player who may ready up as ready; the last mark starts the next hand from {@code deck}. */
    static Room readyAll(Room room, Deck deck) {
        List<String> eligible = game(room).players().stream()
                .filter(player -> !player.out() && player.chips() > 0)
                .map(Player::name)
                .toList();
        Room next = room;
        for (int i = 0; i < eligible.size(); i++) {
            next = handle(next, new RoomCommand.PlayerReady(eligible.get(i)), i == eligible.size() - 1 ? deck : deck(""));
        }
        return next;
    }

    /** A 52-card deck shuffled by {@code random}. */
    static Deck shuffled(Random random) {
        List<Card> cards = cards();
        Collections.shuffle(cards, random);
        return new Deck(cards, 0);
    }

    /**
     * Makes one move chosen by {@code random}: fires the auto-advance timer during a runout, or sends one of
     * the current player's legal actions with a legal amount. Fails if the room refuses it.
     */
    static Room randomMove(Room room, Random random) {
        if (room.autoAdvancing()) {
            return fire(room, ScheduledEventType.AUTO_ADVANCE);
        }
        Player player = game(room).currentPlayer().orElseThrow();
        List<PlayerAction> legal = room.legalActions(player.name());
        PlayerAction action = legal.get(random.nextInt(legal.size()));
        int bigBlind = room.config().settings().bigBlind();
        return switch (action) {
            case BET -> act(room, player.name(), action, Math.min(player.chips(), bigBlind * (1 + random.nextInt(3))));
            case RAISE -> {
                int minimum = room.minRaise(player.name());
                yield minimum >= player.chips()
                        ? act(room, player.name(), PlayerAction.ALL_IN)
                        : act(room, player.name(), action, minimum + random.nextInt(player.chips() - minimum + 1));
            }
            default -> act(room, player.name(), action);
        };
    }

    /** Tells whether at most one player still has chips, so no further hand can start. */
    static boolean decided(Room room) {
        return game(room).players().stream().filter(p -> !p.out() && p.chips() > 0).count() <= 1;
    }

    /** Returns the next room of an applied outcome, failing on a refusal. */
    static Room applied(Outcome outcome) {
        if (outcome instanceof Applied applied) {
            return applied.next();
        }
        throw new AssertionError("Expected the command to be applied but it was " + outcome);
    }

    /** Returns the game, failing if there is none. */
    static Game game(Room room) {
        return room.game().orElseThrow();
    }

    /** Returns a player of the room's game. */
    static Player player(Room room, String name) {
        return game(room).player(name).orElseThrow();
    }

    /**
     * A deck that deals the given cards first, then the rest of a 52-card deck in a fixed order. Cards are
     * written as rank then suit, for example {@code "AS KD 10H 2c"}.
     */
    static Deck deck(String firstCards) {
        List<Card> stacked = new ArrayList<>(cards(firstCards));
        for (Card card : cards()) {
            if (!stacked.contains(card)) {
                stacked.add(card);
            }
        }
        return new Deck(stacked, 0);
    }

    /** Parses cards written as rank then suit, for example {@code "AS KD 10H 2c"}. */
    static List<Card> cards(String spec) {
        List<Card> parsed = new ArrayList<>();
        for (String token : spec.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            String upper = token.toUpperCase(Locale.ROOT);
            String rank = upper.substring(0, upper.length() - 1);
            Suit suit = switch (upper.charAt(upper.length() - 1)) {
                case 'S' -> Suit.SPADES;
                case 'H' -> Suit.HEARTS;
                case 'D' -> Suit.DIAMONDS;
                case 'C' -> Suit.CLUBS;
                default -> throw new IllegalArgumentException("Unknown suit in " + token);
            };
            Card card = new Card(rankOf(rank), suit);
            if (parsed.contains(card)) {
                throw new IllegalArgumentException("Card listed twice: " + token);
            }
            parsed.add(card);
        }
        return parsed;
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

    private static Rank rankOf(String text) {
        for (Rank rank : Rank.values()) {
            String code = rank.getValue() <= 10 ? String.valueOf(rank.getValue()) : rank.getDisplayName().substring(0, 1);
            if (code.equals(text)) {
                return rank;
            }
        }
        throw new IllegalArgumentException("Unknown rank: " + text);
    }

    private static Player player(String name) {
        return new Player(name, 100, 0, false, false, false, false, List.of(), List.of(), HandRank.NO_HAND);
    }

    // The winner raises the hand to each loser's loss in turn, one street at a time, and each loser calls until
    // the next bet would cost more than they must lose, then folds. A last bet from the winner makes the
    // biggest losers fold, so the hand never reaches a showdown.
    private static Room playSetupHand(Room room, String winner, Map<String, Integer> losses) {
        int bigBlind = room.config().settings().bigBlind();
        List<Integer> ladder = losses.values().stream().filter(loss -> loss >= bigBlind).distinct().sorted().toList();
        int top = ladder.isEmpty() ? bigBlind : ladder.getLast();
        Room next = room;
        for (int move = 0; !game(next).handSettled(); move++) {
            Game game = game(next);
            if (move > 100 || next.autoAdvancing()) {
                throw new IllegalArgumentException("The setup hand cannot move these chips.");
            }
            Player actor = game.currentPlayer().orElseThrow();
            int contributed = game.handContributions().getOrDefault(actor.name(), 0);
            int owed = game.betting().currentHighestBet() - actor.currentBet();
            int street = game.phase().ordinal();
            PlayerAction action;
            int amount = 0;
            if (actor.name().equals(winner)) {
                int target = street < ladder.size()
                        ? ladder.get(street)
                        : top + bigBlind * (street - ladder.size() + 1);
                amount = target - contributed;
                if (amount == owed) {
                    action = owed == 0 ? PlayerAction.CHECK : PlayerAction.CALL;
                    amount = 0;
                } else {
                    action = game.betting().currentHighestBet() == 0 ? PlayerAction.BET : PlayerAction.RAISE;
                }
            } else if (owed == 0) {
                action = PlayerAction.CHECK;
            } else {
                action = contributed + owed <= losses.get(actor.name()) ? PlayerAction.CALL : PlayerAction.FOLD;
            }
            Outcome outcome = outcome(next, new RoomCommand.PlayerActed(actor.name(), action, amount));
            if (!(outcome instanceof Applied applied)) {
                throw new IllegalArgumentException("The setup hand cannot move these chips: " + outcome);
            }
            next = applied.next();
        }
        return next;
    }

    /** A player and the chips they start a hand with. */
    record Stack(String name, int chips) {
    }
}
