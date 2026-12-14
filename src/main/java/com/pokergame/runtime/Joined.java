package com.pokergame.runtime;

/** The new membership of a player who just joined a room. */
public record Joined(String membershipId) {

    /** Hides the membership id. */
    @Override
    public String toString() {
        return "Joined[membershipId=<hidden>]";
    }
}
