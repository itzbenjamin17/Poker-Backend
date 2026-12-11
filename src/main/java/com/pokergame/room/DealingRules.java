package com.pokergame.room;

import com.pokergame.room.BettingRules.Moved;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.StartGame;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Starting the game, and the button, blinds, hole cards and first turn of every hand. */
final class DealingRules {

    private static final int HOLE_CARDS = 2;

    private DealingRules() {
    }

    /** Lets the host start the game for everyone in the lobby and deals the first hand. */
    static Outcome startGame(Room room, StartGame command, Instant now, Deck freshDeck, RoomTimings timings) {
        if (!room.host().equals(command.playerName())) {
            return new Rejected(RejectionCode.NOT_HOST,
                    "Only the room host can start the game. Please ask the host to start.");
        }
        if (room.phase() != LobbyPhase.LOBBY) {
            return new Rejected(RejectionCode.GAME_ALREADY_STARTED, "Game has already started for this room.");
        }
        if (room.members().size() < RoomConfig.MIN_PLAYERS) {
            return new Rejected(RejectionCode.NOT_ENOUGH_PLAYERS,
                    "Need at least 2 players to start game. Please wait for more players to join.");
        }
        Room started = EndingRules.resetGameInactivity(
                room.withPhase(LobbyPhase.IN_GAME, Optional.of(seatMembers(room, freshDeck)))
                        .withoutEvent(ScheduledEventType.LOBBY_INACTIVITY), now, timings);
        return new Applied(dealHand(started, 1, freshDeck, now, timings), List.of());
    }

    /** Deals the next hand. */
    static Room startNewHand(Room room, Instant now, Deck freshDeck, RoomTimings timings) {
        return dealHand(room, room.game().orElseThrow().handNumber() + 1, freshDeck, now, timings);
    }

    // Every member, in join order, with the buy-in and no cards.
    private static Game seatMembers(Room room, Deck deck) {
        List<Player> players = room.members().stream()
                .map(member -> Player.seated(member.name(), room.config().settings().buyIn()))
                .toList();
        List<String> seatOrder = players.stream().map(Player::name).toList();
        Seating seating = new Seating(seatOrder, Optional.of(seatOrder.getFirst()), Optional.empty(),
                Optional.empty(), Optional.empty());
        return new Game(1, 1, GamePhase.PRE_FLOP, players, seating, deck, List.of(), 0, 0, Map.of(),
                BettingRound.start(), ReadyGateState.CLOSED, Optional.empty(), false, Optional.empty(),
                Optional.empty());
    }

    private static Room dealHand(Room room, long handNumber, Deck freshDeck, Instant now, RoomTimings timings) {
        Game knockedOut = room.game().orElseThrow()
                .withEachPlayer(player -> player.chips() == 0 && !player.out() ? player.markedOut() : player);
        Game dealt = postBlinds(dealHoleCards(moveButton(clearTable(knockedOut, freshDeck))), room.config().settings())
                .withHandNumber(handNumber);
        Moved moved = BettingRules.moveOn(dealt);
        return BettingRules.applyHandProgressionEvent(room.withGame(moved.game()), moved.event(), now, timings);
    }

    // A fresh deck, an empty board and no bets; the pot left from the last hand becomes the carry-over.
    private static Game clearTable(Game game, Deck freshDeck) {
        return game.withEachPlayer(Player::clearedForNewHand)
                .withDeck(freshDeck)
                .withCommunityCards(List.of())
                .withPhase(GamePhase.PRE_FLOP)
                .withPot(game.pot(), game.pot(), Map.of())
                .withBetting(BettingRound.start())
                .withReadyGate(ReadyGateState.CLOSED)
                .withLastHandPayout(Optional.empty());
    }
    // The button moves to the next active player clockwise. The first pre-flop turn is the button's
    // heads-up, otherwise the third seat after it.
    private static Game moveButton(Game game) {
        List<Player> active = game.activePlayers();
        Player dealer = game.seating().clockwiseAfter(active, game.seating().dealer()).getFirst();
        int dealerIndex = active.indexOf(dealer);
        int firstTurn = active.size() == 2 ? dealerIndex : (dealerIndex + 3) % active.size();
        return game.withSeating(game.seating().withDealer(dealer.name())
                .withCurrentPlayer(Optional.of(active.get(firstTurn).name())));
    }

    private static Game dealHoleCards(Game game) {
        Deck deck = game.deck();
        Game dealt = game;
        for (Player player : game.activePlayers()) {
            Deck.DealtCards cards = deck.deal(HOLE_CARDS);
            dealt = dealt.withPlayer(player.name(), p -> p.withHoleCards(cards.cards()));
            deck = cards.rest();
        }
        return dealt.withDeck(deck);
    }
    // The two seats after the button post the blinds (heads-up, the button is the small blind); a stack no
    // bigger than its blind goes all-in.
    private static Game postBlinds(Game game, RoomSettings settings) {
        List<Player> active = game.activePlayers();
        String smallBlind = getSmallBlindSeat(game, active).name();
        String bigBlind = getBigBlindSeat(game, active).name();
        int smallBlindAmount = Math.min(game.player(smallBlind).orElseThrow().chips(), settings.smallBlind());
        Game posted = game.withChipsCommitted(smallBlind, smallBlindAmount);
        int bigBlindAmount = Math.min(posted.player(bigBlind).orElseThrow().chips(), settings.bigBlind());
        posted = posted.withChipsCommitted(bigBlind, bigBlindAmount);
        int highestBet = Math.max(posted.player(smallBlind).orElseThrow().currentBet(),
                posted.player(bigBlind).orElseThrow().currentBet());
        return posted.withSeating(posted.seating().withBlinds(smallBlind, bigBlind))
                .withBetting(posted.betting().withHighestBet(highestBet));
    }

    private static Player getSmallBlindSeat(Game game, List<Player> active) {
        return active.get(getSmallBlindIndex(game, active));
    }

    private static Player getBigBlindSeat(Game game, List<Player> active) {
        return active.get((getSmallBlindIndex(game, active) + 1) % active.size());
    }

    private static int getSmallBlindIndex(Game game, List<Player> active) {
        String dealer = game.seating().dealer().orElseThrow();
        int dealerIndex = active.stream().map(Player::name).toList().indexOf(dealer);
        return active.size() == 2 ? dealerIndex : (dealerIndex + 1) % active.size();
    }

}
