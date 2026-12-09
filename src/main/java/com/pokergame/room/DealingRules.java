package com.pokergame.room;

import com.pokergame.room.RoomCommand.StartGame;
import java.time.Instant;

final class DealingRules {

    private DealingRules() {
    }

    /**
     * Starts the game and deals the first hand.
     *
     * @throws UnsupportedOperationException until the rules are written
     */
    static Outcome firstHand(Room room, StartGame command, Instant now, Deck freshDeck, RoomTimings timings) {
        throw new UnsupportedOperationException("DealingRules.firstHand is not written yet");
    }
}
