package com.pokergame.views;

import com.pokergame.room.Card;
import com.pokergame.room.CreateRoom;
import com.pokergame.room.Deck;
import com.pokergame.room.Game;
import com.pokergame.room.GamePhase;
import com.pokergame.room.Outcome;
import com.pokergame.room.Player;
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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sample data for the views tests: rooms are built only through {@link Room#handle}. */
final class ViewsTestData {

    static final String PASSWORD_HASH = "$2a$10$secretPasswordHashValue";
    static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    static final RoomTimings TIMINGS = new RoomTimings(
            Duration.ofSeconds(20), Duration.ZERO, Duration.ofSeconds(30), Duration.ofSeconds(60),
            Duration.ofSeconds(4), Duration.ofSeconds(6), Duration.ofMinutes(15), Duration.ofMinutes(2),
            Duration.ofMinutes(30));

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ViewsTestData() {
    }

    /**
     * Alice, bob and carol after a first hand that bob and carol folded: alice has 205 chips, bob 200 and carol
     * 195. The second hand is dealt from {@code handTwoDeck}, hole cards in the order alice, bob, carol.
     */
    static Room buildThreeHandedSecondHand(Deck handTwoDeck) {
        Room room = buildStartedGame(deck(""), "bob", "carol");
        room = act(room, game(room).currentPlayer().orElseThrow().name(), PlayerAction.FOLD);
        room = act(room, game(room).currentPlayer().orElseThrow().name(), PlayerAction.FOLD);
        return readyAll(room, handTwoDeck);
    }

    /**
     * The second hand of {@link #buildThreeHandedSecondHand} with everyone all-in, so the cards are being dealt
     * out. Carol (195 chips) has the best hand, bob (200) the second best and alice (205) the worst, so carol wins
     * the main pot and bob a side pot; alice gets her extra chips back. The board is 10C 8D 9H JC 4D.
     */
    static Room buildUnevenStacksAllIn() {
        Room room = buildThreeHandedSecondHand(deck("2S 3H KS KH AS AH 10C 8D 9H JC 4D"));
        return goAllIn(room);
    }

    /** {@link #buildUnevenStacksAllIn()} with every street dealt and the hand paid out. */
    static Room buildUnevenStacksShowdown() {
        return runOut(buildUnevenStacksAllIn());
    }

    /**
     * A second hand in which bob is out: in the first hand bob, who acts first, went all-in, carol folded and
     * alice called with a better hand.
     */
    static Room buildSecondHandWithBobOut() {
        Room room = buildStartedGame(deck("AS AH 2S 7H 3C 8D KC QD 9S 5H 4C"), "bob", "carol");
        while (!game(room).handSettled() && !room.autoAdvancing()) {
            String actor = game(room).currentPlayer().orElseThrow().name();
            List<PlayerAction> legal = room.legalActions(actor);
            PlayerAction action = actor.equals("carol")
                    ? PlayerAction.FOLD
                    : legal.contains(PlayerAction.ALL_IN) ? PlayerAction.ALL_IN : PlayerAction.CALL;
            room = act(room, actor, action);
        }
        return readyAll(runOut(room), deck(""));
    }

    /** A heads-up hand in which bob disconnected and alice claimed the win, so the game is over by forfeit. */
    static Room buildForfeitedGame() {
        Room room = buildStartedGame(deck(""), "bob");
        room = handle(room, new RoomCommand.PlayerDisconnected("bob"));
        return handle(room, new RoomCommand.ClaimWin("alice"));
    }

    /** A heads-up game in which alice won every chip at a showdown and the game-end timer has fired. */
    static Room buildChipLeaderWin() {
        Room room = buildStartedGame(deck("AS AH 2S 7H 3C 8D 9H JC 4D"), "bob");
        room = runOut(goAllIn(room));
        return fire(room, ScheduledEventType.GAME_END);
    }

    /** {@link #buildUnevenStacksShowdown()} after nobody played for too long. */
    static Room buildAbandonedGame() {
        return fire(buildUnevenStacksShowdown(), ScheduledEventType.GAME_INACTIVITY);
    }

    /** Serializes a view with a plain mapper, as the web layer would. */
    static JsonNode toJson(Object view) {
        return MAPPER.valueToTree(view);
    }

    /** The field names of a JSON object, in order. */
    static List<String> fieldNames(JsonNode node) {
        return List.copyOf(node.propertyNames());
    }

    /** The room that a request from alice, with blinds 5/10, a buy-in of 200 and a password, creates. */
    static Room buildLobby() {
        CreateRoom command = new CreateRoom("room-1", "alice", "membership-alice",
                new RoomSettings("Friday Night", 10, 5, 10, 200, Optional.of(PASSWORD_HASH)));
        return applied(Room.create(command, NOW, TIMINGS));
    }

    /** A lobby that the joiners joined in order. Every member has opened a WebSocket. */
    static Room buildLobbyOf(String... joiners) {
        Room room = buildLobby();
        for (String joiner : joiners) {
            room = handle(room, new RoomCommand.JoinRoom(joiner, "membership-" + joiner, true));
        }
        for (String member : room.members().stream().map(m -> m.name()).toList()) {
            room = handle(room, new RoomCommand.PlayerReconnected(member));
        }
        return room;
    }

    /** A lobby of alice and the joiners with the game started and the first hand dealt from {@code deck}. */
    static Room buildStartedGame(Deck deck, String... joiners) {
        return handle(buildLobbyOf(joiners), new RoomCommand.StartGame("alice"), deck);
    }

    /** Handles a command at {@link #NOW} with an unstacked deck and returns the next room. */
    static Room handle(Room room, RoomCommand command) {
        return handle(room, command, deck(""));
    }

    /** Handles a command at {@link #NOW} and returns the next room, failing if it was refused. */
    static Room handle(Room room, RoomCommand command, Deck deck) {
        return applied(room.handle(command, NOW, deck, TIMINGS));
    }

    /** Sends a player action with no amount. */
    static Room act(Room room, String player, PlayerAction action) {
        return handle(room, new RoomCommand.PlayerActed(player, action, 0));
    }

    /** Fires the timer the room currently wants for {@code type}. */
    static Room fire(Room room, ScheduledEventType type) {
        ScheduledEvent event = room.scheduledEvents().get(ScheduledEventKey.of(type));
        if (event == null) {
            throw new AssertionError("No " + type + " event is scheduled.");
        }
        return handle(room, new RoomCommand.TimerFired(type, Optional.empty(), event.timerVersion()));
    }

    /** Has the player whose turn it is call (or check) until the street changes or the hand ends. */
    static Room playOutStreet(Room room) {
        GamePhase street = game(room).phase();
        Room next = room;
        while (game(next).phase() == street && !game(next).handSettled() && !next.autoAdvancing()) {
            next = callOrCheck(next);
        }
        return next;
    }

    /** Has the player whose turn it is check, or call if there is a bet. */
    static Room callOrCheck(Room room) {
        String actor = game(room).currentPlayer().orElseThrow().name();
        PlayerAction action = room.legalActions(actor).contains(PlayerAction.CHECK)
                ? PlayerAction.CHECK
                : PlayerAction.CALL;
        return act(room, actor, action);
    }

    /** Puts every player who can act all-in, or calls, until the hand is paid out or the cards run out. */
    static Room goAllIn(Room room) {
        Room next = room;
        while (!game(next).handSettled() && !next.autoAdvancing()) {
            String actor = game(next).currentPlayer().orElseThrow().name();
            List<PlayerAction> legal = next.legalActions(actor);
            next = act(next, actor, legal.contains(PlayerAction.ALL_IN) ? PlayerAction.ALL_IN : PlayerAction.CALL);
        }
        return next;
    }

    /** Fires the auto-advance timer until every street is dealt and the hand is paid out. */
    static Room runOut(Room room) {
        Room next = room;
        while (next.autoAdvancing()) {
            next = fire(next, ScheduledEventType.AUTO_ADVANCE);
        }
        return next;
    }

    /** Marks every player with chips ready; the last mark starts the next hand from {@code deck}. */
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

    /**
     * A deck that deals the given cards first, then the rest of a 52-card deck in a fixed order. Cards are
     * written as rank then suit, for example {@code "AS KD 10H 2C"}.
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

    /** Parses cards written as rank then suit, for example {@code "AS KD 10H 2C"}. */
    static List<Card> cards(String spec) {
        List<Card> parsed = new ArrayList<>();
        for (String token : spec.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            String upper = token.toUpperCase(Locale.ROOT);
            Suit suit = switch (upper.charAt(upper.length() - 1)) {
                case 'S' -> Suit.SPADES;
                case 'H' -> Suit.HEARTS;
                case 'D' -> Suit.DIAMONDS;
                case 'C' -> Suit.CLUBS;
                default -> throw new IllegalArgumentException("Unknown suit in " + token);
            };
            Card card = new Card(rankOf(upper.substring(0, upper.length() - 1)), suit);
            if (parsed.contains(card)) {
                throw new IllegalArgumentException("Card listed twice: " + token);
            }
            parsed.add(card);
        }
        return parsed;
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

    /** The code the frontend reads for a card, worked out here so the tests do not reuse the code under test. */
    static String codeOf(Card card) {
        String rank = switch (card.rank()) {
            case TWO -> "2";
            case THREE -> "3";
            case FOUR -> "4";
            case FIVE -> "5";
            case SIX -> "6";
            case SEVEN -> "7";
            case EIGHT -> "8";
            case NINE -> "9";
            case TEN -> "10";
            case JACK -> "J";
            case QUEEN -> "Q";
            case KING -> "K";
            case ACE -> "A";
        };
        String suit = switch (card.suit()) {
            case SPADES -> "S";
            case HEARTS -> "H";
            case DIAMONDS -> "D";
            case CLUBS -> "C";
        };
        return rank + suit;
    }

    /** The codes of the cards the room's deck has not dealt yet. */
    static List<String> undealtCodes(Room room) {
        Deck deck = game(room).deck();
        return deck.cards().subList(deck.next(), deck.cards().size()).stream().map(ViewsTestData::codeOf).toList();
    }

    /** The codes of one player's hole cards, read from the room. */
    static List<String> holeCodes(Room room, String name) {
        return player(room, name).holeCards().stream().map(ViewsTestData::codeOf).toList();
    }

    /** Returns the next room of an applied outcome, failing on a refusal. */
    static Room applied(Outcome outcome) {
        if (outcome instanceof Outcome.Applied applied) {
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

    private static Rank rankOf(String text) {
        for (Rank rank : Rank.values()) {
            String code = rank.getValue() <= 10 ? String.valueOf(rank.getValue()) : rank.getDisplayName().substring(0, 1);
            if (code.equals(text)) {
                return rank;
            }
        }
        throw new IllegalArgumentException("Unknown rank: " + text);
    }
}
