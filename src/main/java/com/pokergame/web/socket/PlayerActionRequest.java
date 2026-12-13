package com.pokergame.web.socket;

import com.pokergame.room.PlayerAction;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;

/**
 * The body of {@code /app/{gameId}/action}. The player comes from the token.
 *
 * @param amount required and positive for a bet or raise, 0 for every other action
 */
public record PlayerActionRequest(
        @NotNull(message = "Action is required")
        PlayerAction action,

        @Max(value = 10000000, message = "Amount cannot exceed 10,000,000")
        Integer amount) {

    /**
     * Checks the amount against the action.
     *
     * @throws InvalidActionRequestException if a bet or raise has no positive amount, or another action has one
     */
    public PlayerActionRequest {
        if (action == PlayerAction.BET || action == PlayerAction.RAISE) {
            if (amount == null || amount <= 0) {
                throw new InvalidActionRequestException("Please enter a positive amount for BET or RAISE actions",
                        amount != null && amount < 0 ? "NEGATIVE_AMOUNT" : "AMOUNT_REQUIRED",
                        amount == null ? "Enter a positive amount" : "Amount must be positive; yours: " + amount);
            }
        }
        if (action == PlayerAction.FOLD || action == PlayerAction.CHECK
                || action == PlayerAction.CALL || action == PlayerAction.ALL_IN) {
            if (amount == null || amount != 0) {
                throw new InvalidActionRequestException("No amount is needed for " + action + " actions",
                        "UNEXPECTED_AMOUNT", "No amount needed; yours: " + amount);
            }
        }
    }
}
