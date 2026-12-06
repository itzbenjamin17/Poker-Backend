package com.pokergame.exception;

/**
 * Exception thrown when a bad request is made.
 */

public sealed class BadRequestException extends ActionFeedbackException
        permits InvalidRoomPasswordException {
    /**
     * Creates a client-input exception.
     *
     * @param message client-safe description of the invalid request
     */
    public BadRequestException(String message) {
        super(message);
    }

    /** Creates a client-input failure with stable action feedback. */
    public BadRequestException(String message, String actionErrorCode, String actionErrorMessage) {
        super(message, actionErrorCode, actionErrorMessage);
    }
}
