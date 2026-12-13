package com.pokergame.web.socket;

import com.pokergame.room.PlayerAction;
import com.pokergame.runtime.ServerShuttingDownException;
import com.pokergame.web.PlayerFeedbackResponse;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.RefusalResponses;
import com.pokergame.web.RejectedAction;
import com.pokergame.web.UnauthorisedActionException;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ValidationException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.validation.BindException;
import org.springframework.validation.method.MethodValidationException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns a failure while handling a STOMP command into feedback on the sender's {@code /user/queue/private}, so the
 * session stays open and nobody else at the table sees it. A request made once shutdown has begun gets no reply.
 */
@ControllerAdvice
public class WebSocketExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(WebSocketExceptionHandler.class);
    private static final String REQUEST_FALLBACK_MESSAGE = "Request failed. Please try again.";
    private static final String INVALID_FORMAT_FALLBACK_MESSAGE =
            "Invalid action request format. Please try again with a valid amount.";
    private static final String INVALID_AMOUNT_MESSAGE = "Enter a valid action amount";
    private static final int MAX_NOTIFICATION_LENGTH = 80;

    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;

    public WebSocketExceptionHandler(SimpMessagingTemplate messagingTemplate, ObjectMapper objectMapper) {
        this.messagingTemplate = messagingTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Sends the sender feedback for a failed command: {@code ACTION_ERROR} for an action, ready or unready whose
     * action is known, otherwise a plain notice.
     */
    @MessageExceptionHandler
    public void handleMessageException(Exception exception, PlayerPrincipal playerPrincipal, Message<?> message) {
        List<Throwable> causes = listCauses(exception);
        if (findCause(causes, ServerShuttingDownException.class) != null) {
            logger.info("Dropped a STOMP command: the server is shutting down");
            return;
        }
        String destination = SimpMessageHeaderAccessor.wrap(message).getDestination();
        logger.warn("WebSocket command failed: {}", exception.getMessage());

        if (destination != null && (destination.endsWith("/ready") || destination.endsWith("/unready"))) {
            RejectedAction readiness = destination.endsWith("/ready") ? RejectedAction.READY : RejectedAction.UNREADY;
            send(playerPrincipal, PlayerFeedbackResponse.actionError(RefusalResponses.ACTION_REJECTED, readiness,
                    describe(causes, RefusalResponses.READINESS_FAILED, false)));
            return;
        }
        if (destination == null || !destination.endsWith("/action")) {
            send(playerPrincipal, PlayerFeedbackResponse.notice(describe(causes, REQUEST_FALLBACK_MESSAGE, true)));
            return;
        }
        PlayerAction action = findRequestedAction(message);
        if (action == null) {
            logger.warn("Cannot send ACTION_ERROR without a known action");
            send(playerPrincipal, PlayerFeedbackResponse.notice(describe(causes, REQUEST_FALLBACK_MESSAGE, true)));
            return;
        }
        RejectedAction rejected = RejectedAction.from(action);
        InvalidActionRequestException invalid = findCause(causes, InvalidActionRequestException.class);
        if (invalid != null) {
            send(playerPrincipal, PlayerFeedbackResponse.actionError(invalid.getFeedbackCode(), rejected,
                    invalid.getFeedbackMessage()));
            return;
        }
        if (hasValidationOrConversionFailure(causes)) {
            String validationMessage = findValidationMessage(causes);
            send(playerPrincipal, PlayerFeedbackResponse.actionError("INVALID_ACTION_FORMAT", rejected,
                    validationMessage != null ? validationMessage : INVALID_AMOUNT_MESSAGE));
            return;
        }
        send(playerPrincipal, PlayerFeedbackResponse.actionError(RefusalResponses.ACTION_REJECTED, rejected,
                RefusalResponses.MOVE_NOT_AVAILABLE));
    }

    private void send(PlayerPrincipal playerPrincipal, PlayerFeedbackResponse feedback) {
        messagingTemplate.convertAndSendToUser(playerPrincipal.getName(), GameMessageController.PRIVATE_QUEUE,
                feedback);
    }

    // Reads the requested action from the frame itself, never from an exception's text.
    private PlayerAction findRequestedAction(Message<?> message) {
        Object payload = message.getPayload();
        if (payload instanceof PlayerActionRequest request) {
            return request.action();
        }
        try {
            String json = payload instanceof byte[] bytes
                    ? new String(bytes, StandardCharsets.UTF_8)
                    : String.valueOf(payload);
            Map<?, ?> fields = objectMapper.readValue(json, Map.class);
            return fields.get("action") instanceof String action ? PlayerAction.valueOf(action) : null;
        } catch (RuntimeException _) {
            return null;
        }
    }

    // The message for a plain notice or a readiness error: our own exception's message, a validation message when
    // the request was malformed, or the fallback.
    private static String describe(List<Throwable> causes, String fallbackMessage, boolean allowFormatFallback) {
        InvalidActionRequestException invalid = findCause(causes, InvalidActionRequestException.class);
        if (invalid != null) {
            return truncate(invalid.getFeedbackMessage());
        }
        UnauthorisedActionException unauthorised = findCause(causes, UnauthorisedActionException.class);
        if (unauthorised != null) {
            return truncate(unauthorised.getMessage());
        }
        if (allowFormatFallback && hasFormatFailure(causes)) {
            String validationMessage = findValidationMessage(causes);
            return truncate(validationMessage != null ? validationMessage : INVALID_FORMAT_FALLBACK_MESSAGE);
        }
        return fallbackMessage;
    }

    private static boolean hasFormatFailure(List<Throwable> causes) {
        if (hasValidationOrConversionFailure(causes)) {
            return true;
        }
        for (Throwable cause : causes) {
            if (cause.getMessage() != null && cause.getMessage().contains("Cannot deserialize")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasValidationOrConversionFailure(List<Throwable> causes) {
        for (Throwable cause : causes) {
            if (isValidationOrConversionFailure(cause)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidationOrConversionFailure(Throwable throwable) {
        return switch (throwable) {
            case MessageConversionException _,
                 MethodArgumentNotValidException _,
                 org.springframework.web.bind.MethodArgumentNotValidException _,
                 BindException _,
                 ValidationException _,
                 MethodValidationException _,
                 JacksonException _ -> true;
            case null, default -> false;
        };
    }

    private static String findValidationMessage(List<Throwable> causes) {
        for (Throwable cause : causes) {
            if (isValidationOrConversionFailure(cause)) {
                String message = readValidationMessage(cause);
                if (message != null && !message.isBlank()) {
                    return message;
                }
            }
        }
        return null;
    }

    private static String readValidationMessage(Throwable throwable) {
        return switch (throwable) {
            case MethodArgumentNotValidException e
                    when e.getBindingResult() != null && e.getBindingResult().getFieldError() != null ->
                    e.getBindingResult().getFieldError().getDefaultMessage();
            case org.springframework.web.bind.MethodArgumentNotValidException e
                    when e.getBindingResult().getFieldError() != null ->
                    e.getBindingResult().getFieldError().getDefaultMessage();
            case BindException e when e.getFieldError() != null -> e.getFieldError().getDefaultMessage();
            case ConstraintViolationException e
                    when e.getConstraintViolations() != null && !e.getConstraintViolations().isEmpty() ->
                    e.getConstraintViolations().iterator().next().getMessage();
            case MethodValidationException e when !e.getAllErrors().isEmpty() ->
                    e.getAllErrors().getFirst().getDefaultMessage();
            case null, default -> null;
        };
    }

    private static List<Throwable> listCauses(Throwable root) {
        List<Throwable> causes = new ArrayList<>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = root; cause != null && visited.add(cause); cause = cause.getCause()) {
            causes.add(cause);
        }
        return causes;
    }

    private static <T extends Throwable> T findCause(List<Throwable> causes, Class<T> type) {
        for (Throwable cause : causes) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }

    private static String truncate(String message) {
        return message.length() > MAX_NOTIFICATION_LENGTH
                ? message.substring(0, MAX_NOTIFICATION_LENGTH - 3) + "..."
                : message;
    }
}
