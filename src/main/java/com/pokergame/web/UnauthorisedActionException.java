package com.pokergame.web;

/** A request the caller is not allowed to make; REST answers 403 with the message. */
public class UnauthorisedActionException extends RuntimeException {

    /** Creates the exception with a message that is safe to show the client. */
    public UnauthorisedActionException(String message) {
        super(message);
    }
}
