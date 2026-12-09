package com.pokergame.room;

/** The thirteen card ranks, with their numeric value (ace high). */
public enum Rank {
    TWO(2, "2"),
    THREE(3, "3"),
    FOUR(4, "4"),
    FIVE(5, "5"),
    SIX(6, "6"),
    SEVEN(7, "7"),
    EIGHT(8, "8"),
    NINE(9, "9"),
    TEN(10, "10"),
    JACK(11, "Jack"),
    QUEEN(12, "Queen"),
    KING(13, "King"),
    ACE(14, "Ace");

    private final int value;
    private final String displayName;

    Rank(int value, String displayName) {
        this.value = value;
        this.displayName = displayName;
    }

    /** Returns the numeric value used to compare ranks; an ace is 14. */
    public int getValue() {
        return value;
    }

    /** Returns the plain-English rank name. */
    public String getDisplayName() {
        return displayName;
    }
}
