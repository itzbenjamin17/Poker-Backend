package com.pokergame.web.socket;

/** An action request whose amount does not fit its action; the player gets this code and message as feedback. */
public class InvalidActionRequestException extends RuntimeException {
    private final String feedbackCode;
    private final String feedbackMessage;

    /**
     * Creates the exception.
     *
     * @param message         for the log
     * @param feedbackCode    the feedback {@code code}, such as {@code AMOUNT_REQUIRED}
     * @param feedbackMessage the feedback message shown to the player
     */
    public InvalidActionRequestException(String message, String feedbackCode, String feedbackMessage) {
        super(message);
        this.feedbackCode = feedbackCode;
        this.feedbackMessage = feedbackMessage;
    }

    public String getFeedbackCode() {
        return feedbackCode;
    }

    public String getFeedbackMessage() {
        return feedbackMessage;
    }
}
