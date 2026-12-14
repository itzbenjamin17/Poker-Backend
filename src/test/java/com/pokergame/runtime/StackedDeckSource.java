package com.pokergame.runtime;

import com.pokergame.room.Card;
import com.pokergame.room.Deck;
import com.pokergame.room.Rank;
import com.pokergame.room.Suit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A {@link DeckSource} that hands out the decks it was given, in order, then a deck in a fixed order. It can also
 * be told to fail, every time or once.
 */
final class StackedDeckSource implements DeckSource {

    private final Deque<Deck> stacked = new ArrayDeque<>();
    private boolean broken;
    private boolean oneFailureLeft;
    private BlockingShuffle nextBlocking;

    @Override
    public Deck shuffle() {
        BlockingShuffle blocking;
        Deck nextDeck;
        synchronized (this) {
            if (broken || oneFailureLeft) {
                oneFailureLeft = false;
                throw new IllegalStateException("No randomness left.");
            }
            blocking = nextBlocking;
            nextBlocking = null;
            nextDeck = stacked.isEmpty() ? buildDeck("") : stacked.removeFirst();
        }
        if (blocking != null) {
            blocking.entered().countDown();
            try {
                if (!blocking.release().await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting to release blocked shuffle");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while blocking shuffle", ex);
            }
        }
        return nextDeck;
    }

    /** Signals {@code entered} and waits for {@code release} on the next {@link #shuffle()} call. */
    synchronized void blockNextShuffle(CountDownLatch entered, CountDownLatch release) {
        nextBlocking = new BlockingShuffle(entered, release);
    }

    /** Hands out a deck that deals {@code firstCards} first on the next shuffle. */
    synchronized void stack(String firstCards) {
        stacked.addLast(buildDeck(firstCards));
    }

    /** Makes every later shuffle throw. */
    synchronized void failShuffles() {
        broken = true;
    }

    /** Makes only the next shuffle throw. */
    synchronized void failNextShuffle() {
        oneFailureLeft = true;
    }

    /**
     * A deck that deals the given cards first, then the rest of a 52-card deck in a fixed order. Cards are written
     * as rank then suit, for example {@code "AS KD 10H 2C"}.
     */
    private static Deck buildDeck(String firstCards) {
        List<Card> cards = new ArrayList<>();
        for (String token : firstCards.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                cards.add(parse(token));
            }
        }
        for (Card card : Deck.listAllCards()) {
            if (!cards.contains(card)) {
                cards.add(card);
            }
        }
        return new Deck(cards, 0);
    }

    private static Card parse(String token) {
        String rankText = token.substring(0, token.length() - 1);
        Suit suit = switch (token.charAt(token.length() - 1)) {
            case 'S' -> Suit.SPADES;
            case 'H' -> Suit.HEARTS;
            case 'D' -> Suit.DIAMONDS;
            case 'C' -> Suit.CLUBS;
            default -> throw new IllegalArgumentException("Unknown suit in " + token);
        };
        for (Rank rank : Rank.values()) {
            String code = switch (rank) {
                case JACK -> "J";
                case QUEEN -> "Q";
                case KING -> "K";
                case ACE -> "A";
                default -> String.valueOf(rank.getValue());
            };
            if (code.equals(rankText)) {
                return new Card(rank, suit);
            }
        }
        throw new IllegalArgumentException("Unknown rank in " + token);
    }

    private record BlockingShuffle(CountDownLatch entered, CountDownLatch release) {
    }
}
