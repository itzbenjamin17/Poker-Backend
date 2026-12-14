package com.pokergame.runtime;

import com.pokergame.room.Card;
import com.pokergame.room.Deck;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;

/** Shuffles a 52-card deck with {@link SecureRandom}. */
@Component
class SecureDeckSource implements DeckSource {
    private final SecureRandom random = new SecureRandom();

    @Override
    public Deck shuffle() {
        List<Card> cards = Deck.listAllCards();
        Collections.shuffle(cards, random);
        return new Deck(cards, 0);
    }
}
