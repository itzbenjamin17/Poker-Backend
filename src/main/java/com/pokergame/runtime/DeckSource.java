package com.pokergame.runtime;

import com.pokergame.room.Deck;

/** Supplies the freshly shuffled deck handed to the room with every command. */
public interface DeckSource {

    /** Returns a full deck in a new random order, with nothing dealt. */
    Deck shuffle();
}
