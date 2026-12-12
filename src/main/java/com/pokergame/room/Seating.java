package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Who sits where in the current hand.
 *
 * @param handSeatOrder kept even as players bust or leave
 */
public record Seating(
        List<String> handSeatOrder,
        Optional<String> dealer,
        Optional<String> smallBlind,
        Optional<String> bigBlind,
        Optional<String> currentPlayer) {

    /** Copies the seat order. */
    public Seating {
        handSeatOrder = List.copyOf(handSeatOrder);
        requireNonNull(dealer, "dealer must not be null");
        requireNonNull(smallBlind, "smallBlind must not be null");
        requireNonNull(bigBlind, "bigBlind must not be null");
        requireNonNull(currentPlayer, "currentPlayer must not be null");
    }

    /** Returns the players in seat order, starting after {@code anchor}, who may have left. */
    List<Player> clockwiseAfter(List<Player> players, Optional<String> anchor) {
        int seatCount = handSeatOrder.size();
        int anchorIndex = anchor.map(handSeatOrder::indexOf).orElse(-1);
        List<Player> clockwise = new ArrayList<>(players.size());
        for (int offset = 1; offset <= seatCount; offset++) {
            String seat = handSeatOrder.get(Math.floorMod(anchorIndex + offset, seatCount));
            players.stream().filter(player -> player.name().equals(seat)).findFirst().ifPresent(clockwise::add);
        }
        return clockwise;
    }

    /** Returns a copy with the button on another player and no blinds yet. */
    Seating moveButtonTo(String newDealer) {
        return new Seating(handSeatOrder, Optional.of(newDealer), Optional.empty(), Optional.empty(), currentPlayer);
    }

    /** Returns a copy with these blinds. */
    Seating assignBlinds(String newSmallBlind, String newBigBlind) {
        return new Seating(handSeatOrder, dealer, Optional.of(newSmallBlind), Optional.of(newBigBlind),
                currentPlayer);
    }

    /** Returns a copy in which it is the named player's turn. */
    Seating giveTurnTo(String playerName) {
        return new Seating(handSeatOrder, dealer, smallBlind, bigBlind, Optional.of(playerName));
    }

    /** Returns a copy in which nobody has the turn: the hand is over, or the cards are being dealt out. */
    Seating clearTurn() {
        return new Seating(handSeatOrder, dealer, smallBlind, bigBlind, Optional.empty());
    }
}
