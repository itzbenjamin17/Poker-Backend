package com.pokergame.advice;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.pokergame.dto.request.PlayerActionRequest;
import com.pokergame.dto.response.PlayerFeedbackResponse;
import com.pokergame.enums.PlayerAction;
import com.pokergame.enums.RejectedAction;
import com.pokergame.exception.BadRequestException;
import com.pokergame.exception.ResourceNotFoundException;
import com.pokergame.exception.UnauthorisedActionException;
import com.pokergame.model.Room;
import com.pokergame.persistence.PersistenceException;
import com.pokergame.security.PlayerPrincipal;
import com.pokergame.service.GameStateServiceTestSupport;
import com.pokergame.service.RoomService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ValidationException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.MethodValidationException;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterValidationResult;
import tools.jackson.databind.ObjectMapper;

/** Client-observable private action error contract at the WebSocket exception boundary. */
@Tag("unit")
@DisplayName("WebSocket action errors")
class WebSocketExceptionHandlerTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    private static final String FALLBACK = "Enter a valid action amount";

    private final String gameId = "game-123";
    private final String playerName = "Player1";
    private final PlayerPrincipal principal = new PlayerPrincipal(playerName, gameId, "original-membership");

    private SimpMessagingTemplate messagingTemplate;
    private WebSocketExceptionHandler handler;

    @BeforeEach
    void setUp() {
        messagingTemplate = mock(SimpMessagingTemplate.class);
        handler = new WebSocketExceptionHandler(
                GameStateServiceTestSupport.create(mock(RoomService.class), messagingTemplate, FIXED_CLOCK));
    }

    /** Delayed failures remain owned by their original membership across every feedback branch. */
    @ParameterizedTest
    @ValueSource(strings = {"action", "ready", "unready", "malformed", "other"})
    void delayedRetiredFrameCannotNotifyReplacementMembership(String kind) {
        var rooms = mock(RoomService.class);
        var room = new Room(gameId, "Room", "Host", 6, 5, 10, 100, null, FIXED_CLOCK);
        room.addPlayer(playerName);
        PlayerPrincipal original = new PlayerPrincipal(playerName, gameId, room.getMembershipId(playerName));
        room.removePlayer(playerName);
        room.addPlayer(playerName);
        PlayerPrincipal replacement = new PlayerPrincipal(playerName, gameId, room.getMembershipId(playerName));
        when(rooms.getRoom(gameId)).thenReturn(room);
        var realHandler = new WebSocketExceptionHandler(
                GameStateServiceTestSupport.create(rooms, messagingTemplate, FIXED_CLOCK));
        String suffix = kind.equals("malformed") ? "action" : kind;
        String payload = kind.equals("malformed") ? "{\"action\":\"INVALID\"}" : "{\"action\":\"CHECK\"}";
        Message<String> frame = MessageBuilder.withPayload(payload)
                .setHeader("simpDestination", "/app/" + gameId + "/" + suffix).build();
        realHandler.handleMessageException(new RuntimeException("Delayed failure"), original, frame);
        verify(messagingTemplate).convertAndSendToUser(eq(original.getName()),
                eq("/queue/private"), any(Object.class));
        verify(messagingTemplate, never()).convertAndSendToUser(
                eq(replacement.getName()), anyString(), any(Object.class));
    }

    /** Every supported rejected action is carried explicitly in private feedback. */
    @ParameterizedTest
    @EnumSource(PlayerAction.class)
    void eachRejectedActionCarriesCodeActionAndConciseMessage(PlayerAction action) {
        handler.handleMessageException(
                new UnauthorisedActionException("old detail", "NOT_YOUR_TURN", "It's not your turn yet."),
                principal, actionFrame(action));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("NOT_YOUR_TURN", RejectedAction.from(action), "It's not your turn yet."));
    }

    /** The exact corrective values survive the handler without a generic length cap. */
    @Test
    void minimumRaiseCopyIsDeliveredWithoutTruncation() {
        String longCopy = "A deliberately long rule description with relevant values 123456789 and 987654321 that exceeds eighty characters";
        handler.handleMessageException(new BadRequestException("old detail", "FUTURE_RULE", longCopy),
                principal, actionFrame(PlayerAction.BET));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("FUTURE_RULE", RejectedAction.from(PlayerAction.BET), longCopy));
    }

    /** Ordinary transient readiness errors remain structured and retryable. */
    @Test
    void readinessRejectionKeepsTheRequestedActionAndMessage() {
        Message<String> frame = MessageBuilder.withPayload("{}")
                .setHeader("simpDestination", "/app/" + gameId + "/ready").build();
        handler.handleMessageException(new UnauthorisedActionException("The ready check has already closed."),
                principal, frame);
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", RejectedAction.READY, "The ready check has already closed."));
    }

    /** Readiness errors prefer actionErrorMessage() over getMessage() when both are present. */
    @ParameterizedTest
    @ValueSource(strings = {"ready", "unready"})
    void readinessRejectionPrefersActionErrorMessageOverExceptionMessage(String suffix) {
        BadRequestException exception = new BadRequestException(
                "Internal readiness detail", "READY_CODE", "Concise readiness message");
        handler.handleMessageException(exception, principal, frame("{}", suffix));
        RejectedAction expected = suffix.equals("ready") ? RejectedAction.READY : RejectedAction.UNREADY;
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", expected, "Concise readiness message"));
    }

    /** Authentication still guards access to the private response path. */
    @Test
    void invalidPrincipalIsRejected() {
        assertThatThrownBy(() -> handler.handleMessageException(new RuntimeException("Error"),
                () -> "invalid", actionFrame(PlayerAction.CHECK)))
                .isInstanceOf(UnauthorisedActionException.class);
        verifyNoInteractions(messagingTemplate);
    }

    /** Routing uses playerPrincipal.roomId() and playerName(), not the destination header. */
    @Test
    void routingUsesPrincipalRoomIdNotDestinationHeader() {
        Message<String> spoofedFrame = MessageBuilder.withPayload("{\"action\":\"BET\",\"amount\":100}")
                .setHeader("simpDestination", "/app/spoofed-game-999/action").build();

        handler.handleMessageException(
                new UnauthorisedActionException("old detail", "NOT_YOUR_TURN", "It's not your turn yet."),
                principal, spoofedFrame);

        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("NOT_YOUR_TURN", RejectedAction.from(PlayerAction.BET), "It's not your turn yet."));
        verify(messagingTemplate, never()).convertAndSendToUser(
                contains("spoofed-game-999"),
                anyString(),
                any());
    }

    /** Non-action or unrecoverable frames with a spoofed destination still route to principal's queue. */
    @Test
    void nonActionFrameWithSpoofedDestinationRoutesToPrincipalIdentity() {
        Message<String> spoofedFrame = MessageBuilder.withPayload("{\"action\":\"INVALID\"}")
                .setHeader("simpDestination", "/app/spoofed-game-999/other").build();

        handler.handleMessageException(new RuntimeException("boom"), principal, spoofedFrame);

        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Request failed. Please try again."));
        verify(messagingTemplate, never()).convertAndSendToUser(
                contains("spoofed-game-999"),
                anyString(),
                any());
    }

    /** Cause chain traversal prefers nested ActionFeedbackException over outer MessageConversionException. */
    @Test
    void nestedActionFeedbackExceptionIsPreferredOverMessageConversion() {
        BadRequestException nested = new BadRequestException("Action amount cannot be negative",
                "NEGATIVE_AMOUNT", "Amount must be positive; yours: -10");
        MessageConversionException wrapped =
                new MessageConversionException("conversion failed", nested);

        handler.handleMessageException(wrapped, principal, actionFrame(PlayerAction.BET));

        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("NEGATIVE_AMOUNT", RejectedAction.from(PlayerAction.BET), "Amount must be positive; yours: -10"));
    }

    /** Cause chain traversal preserves AMOUNT_REQUIRED code. */
    @Test
    void nestedAmountRequiredInCauseChainIsPreserved() {
        BadRequestException nested = new BadRequestException("Bet/raise amount must be greater than 0",
                "AMOUNT_REQUIRED", "Enter a positive amount");
        RuntimeException wrapped = new RuntimeException("outer", nested);

        handler.handleMessageException(wrapped, principal, actionFrame(PlayerAction.BET));

        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("AMOUNT_REQUIRED", RejectedAction.from(PlayerAction.BET), "Enter a positive amount"));
    }

    /** Cause chain traversal preserves UNEXPECTED_AMOUNT code. */
    @Test
    void nestedUnexpectedAmountInCauseChainIsPreserved() {
        BadRequestException nested = new BadRequestException("No amount is needed for CALL actions",
                "UNEXPECTED_AMOUNT", "No amount needed; yours: 50");
        RuntimeException wrapped = new RuntimeException("outer", nested);

        handler.handleMessageException(wrapped, principal, actionFrame(PlayerAction.CALL));

        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("UNEXPECTED_AMOUNT", RejectedAction.from(PlayerAction.CALL), "No amount needed; yours: 50"));
    }

    /** Action is recovered from typed PlayerActionRequest payload when already deserialized. */
    @Test
    void typedRequestPayloadRecoversAction() {
        PlayerActionRequest request =
                new PlayerActionRequest(PlayerAction.FOLD, 0);
        Message<PlayerActionRequest> frame = MessageBuilder.withPayload(request)
                .setHeader("simpDestination", "/app/" + gameId + "/action").build();

        handler.handleMessageException(new RuntimeException("processing failed"), principal, frame);

        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", RejectedAction.from(PlayerAction.FOLD), "That move isn't available right now."));
    }

    @Test
    @DisplayName("Messaging validation failure with a field error reports that field message")
    void messagingValidationFailureWithFieldErrorReportsFieldMessage() {
        Message<?> frame = frame("{}", "action");
        verifyInvalidActionFormat(new MethodArgumentNotValidException(frame, methodParameter(),
                bindingResultWithError("Amount must be positive")), "Amount must be positive");
    }

    @Test
    @DisplayName("Messaging validation failure without binding result falls back to generic message")
    void messagingValidationFailureWithoutBindingResultFallsBack() {
        verifyInvalidActionFormat(new MethodArgumentNotValidException(frame("{}", "action"), methodParameter()),
                FALLBACK);
    }

    @Test
    @DisplayName("Messaging validation failure with empty binding result falls back to generic message")
    void messagingValidationFailureWithEmptyBindingResultFallsBack() {
        verifyInvalidActionFormat(new MethodArgumentNotValidException(frame("{}", "action"), methodParameter(),
                emptyBindingResult()), FALLBACK);
    }

    @Test
    @DisplayName("Web validation failure with a field error reports that field message")
    void webValidationFailureWithFieldErrorReportsFieldMessage() {
        verifyInvalidActionFormat(new org.springframework.web.bind.MethodArgumentNotValidException(
                methodParameter(), bindingResultWithError("Amount too large")), "Amount too large");
    }

    @Test
    @DisplayName("Web validation failure with empty binding result falls back to generic message")
    void webValidationFailureWithEmptyBindingResultFallsBack() {
        verifyInvalidActionFormat(new org.springframework.web.bind.MethodArgumentNotValidException(
                methodParameter(), emptyBindingResult()), FALLBACK);
    }

    @Test
    @DisplayName("Bind failure with a field error reports that field message")
    void bindFailureWithFieldErrorReportsFieldMessage() {
        verifyInvalidActionFormat(new BindException(bindingResultWithError("Amount is not a number")),
                "Amount is not a number");
    }

    @Test
    @DisplayName("Bind failure without field errors falls back to generic message")
    void bindFailureWithoutFieldErrorsFallsBack() {
        verifyInvalidActionFormat(new BindException(emptyBindingResult()), FALLBACK);
    }

    /** A blank field message is treated like a missing one. */
    @Test
    @DisplayName("Blank field message falls back to generic message")
    void blankFieldMessageFallsBack() {
        verifyInvalidActionFormat(new BindException(bindingResultWithError("   ")), FALLBACK);
    }

    @Test
    @DisplayName("Constraint violation reports the violation message")
    void constraintViolationReportsViolationMessage() {
        verifyInvalidActionFormat(new ConstraintViolationException(Set.of(violation("Amount must be positive"))),
                "Amount must be positive");
    }

    @Test
    @DisplayName("Constraint violation exception without violations falls back to generic message")
    void constraintViolationExceptionWithoutViolationsFallsBack() {
        verifyInvalidActionFormat(new ConstraintViolationException(Set.of()), FALLBACK);
    }

    @Test
    @DisplayName("Constraint violation exception with null violations falls back to generic message")
    void constraintViolationExceptionWithNullViolationsFallsBack() {
        verifyInvalidActionFormat(new ConstraintViolationException((Set<ConstraintViolation<?>>) null), FALLBACK);
    }

    @Test
    @DisplayName("Method validation failure reports the first error message")
    void methodValidationFailureReportsFirstErrorMessage() {
        verifyInvalidActionFormat(methodValidationException("Amount must be positive"), "Amount must be positive");
    }

    @Test
    @DisplayName("Method validation failure without errors falls back to generic message")
    void methodValidationFailureWithoutErrorsFallsBack() {
        verifyInvalidActionFormat(methodValidationException(null), FALLBACK);
    }

    /** Failure types that carry no extractable message still map to the generic invalid-format copy. */
    @ParameterizedTest
    @ValueSource(strings = {"conversion", "validation"})
    @DisplayName("Conversion-style failures without a message fall back to generic message")
    void conversionStyleFailuresWithoutMessageFallBack(String kind) {
        Exception exception = kind.equals("conversion")
                ? new MessageConversionException("cannot convert")
                : new ValidationException("invalid");
        verifyInvalidActionFormat(exception, FALLBACK);
    }

    /** The cause chain supplies a validation message when the outer conversion failure has none. */
    @Test
    @DisplayName("Validation message nested inside a conversion failure is reported")
    void nestedValidationMessageIsReported() {
        MessageConversionException wrapped = new MessageConversionException("conversion failed",
                new ConstraintViolationException(Set.of(violation("Too big"))));
        verifyInvalidActionFormat(wrapped, "Too big");
    }

    /**
     * A real {@code tools.jackson} decoding failure nested inside a plain {@link RuntimeException}
     * (without {@link MessageConversionException}) is classified as an invalid action format via
     * {@code instanceof tools.jackson.core.JacksonException}.
     */
    @Test
    @DisplayName("Real Jackson decoding failure deep in a plain RuntimeException cause chain gives invalid action format")
    void jacksonFailureDeepInCauseChainIsInvalidActionFormat() {
        RuntimeException chain = new RuntimeException("outer", realJacksonDecodingFailure());
        verifyInvalidActionFormat(chain, FALLBACK);
    }

    /** A cause chain that loops back on itself terminates and still classifies the failure. */
    @Test
    @DisplayName("Cyclic cause chain terminates and still classifies the failure")
    void cyclicCauseChainTerminates() {
        RuntimeException first = new RuntimeException("first");
        MessageConversionException second = new MessageConversionException("second");
        first.initCause(second);
        second.initCause(first);
        verifyInvalidActionFormat(first, FALLBACK);
    }

    /** A cause chain without any recognised failure keeps the generic rejection. */
    @Test
    @DisplayName("Cyclic cause chain without recognised failures keeps the generic rejection")
    void cyclicCauseChainWithoutRecognisedFailureKeepsGenericRejection() {
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second");
        first.initCause(second);
        second.initCause(first);
        handler.handleMessageException(first, principal, actionFrame(PlayerAction.CALL));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", RejectedAction.from(PlayerAction.CALL), "That move isn't available right now."));
    }

    /** Deeply nested missing games map to GAME_NOT_FOUND. */
    @Test
    @DisplayName("Deeply nested ResourceNotFoundException gives GAME_NOT_FOUND")
    void deeplyNestedResourceNotFoundGivesGameNotFound() {
        RuntimeException chain = new RuntimeException("outer", new IllegalStateException("middle",
                new ResourceNotFoundException("Game not found")));
        handler.handleMessageException(chain, principal, actionFrame(PlayerAction.FOLD));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("GAME_NOT_FOUND", RejectedAction.from(PlayerAction.FOLD), "This game is no longer available."));
    }

    /** A missing game outranks a validation failure in the same chain. */
    @Test
    @DisplayName("ResourceNotFoundException outranks a validation failure in the same chain")
    void resourceNotFoundOutranksValidationFailure() {
        MessageConversionException wrapped = new MessageConversionException("conversion failed",
                new ResourceNotFoundException("Game not found"));
        handler.handleMessageException(wrapped, principal, actionFrame(PlayerAction.CHECK));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("GAME_NOT_FOUND", RejectedAction.from(PlayerAction.CHECK), "This game is no longer available."));
    }

    /** The outermost action-feedback exception in the chain wins. */
    @Test
    @DisplayName("Outermost action feedback in the chain wins")
    void outermostActionFeedbackWins() {
        BadRequestException inner = new BadRequestException("inner", "INNER_CODE", "Inner message");
        BadRequestException outer = new BadRequestException("outer", "OUTER_CODE", "Outer message");
        outer.initCause(inner);
        handler.handleMessageException(outer, principal, actionFrame(PlayerAction.BET));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("OUTER_CODE", RejectedAction.from(PlayerAction.BET), "Outer message"));
    }

    /** Action feedback without a client message falls back to the exception message. */
    @Test
    @DisplayName("Action feedback without a client message uses the exception message")
    void actionFeedbackWithoutClientMessageUsesExceptionMessage() {
        handler.handleMessageException(new BadRequestException("Plain detail", "SOME_CODE", null),
                principal, actionFrame(PlayerAction.RAISE));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("SOME_CODE", RejectedAction.from(PlayerAction.RAISE), "Plain detail"));
    }

    /** Action feedback without a code is ignored in favour of later classification. */
    @Test
    @DisplayName("Action feedback without a code is ignored")
    void actionFeedbackWithoutCodeIsIgnored() {
        BadRequestException codeless = new BadRequestException("No code");
        codeless.initCause(new MessageConversionException("conversion failed"));
        verifyInvalidActionFormat(codeless, FALLBACK);
    }

    /** Payload shapes from which the rejected action can be recovered. */
    static Stream<Object> recoverablePayloads() {
        return Stream.<Object>of(
                "{\"action\":\"FOLD\"}",
                "{\"action\":\"FOLD\",\"amount\":5}".getBytes(StandardCharsets.UTF_8));
    }

    /** The rejected action is recovered from string and byte[] payloads. */
    @ParameterizedTest
    @MethodSource("recoverablePayloads")
    @DisplayName("Rejected action is recovered from string and byte[] payloads")
    void rejectedActionIsRecoveredFromRawPayloads(Object payload) {
        handler.handleMessageException(new RuntimeException("boom"), principal, frame(payload, "action"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", RejectedAction.from(PlayerAction.FOLD), "That move isn't available right now."));
    }

    /** Payload shapes from which no action can be recovered. */
    static Stream<Object> unrecoverablePayloads() {
        return Stream.<Object>of(
                "not json",
                "{bad".getBytes(StandardCharsets.UTF_8),
                "{\"action\":5}",
                "{\"action\":null}",
                "{\"action\":\"PUSH\"}",
                "{\"amount\":5}",
                "null",
                "[\"CHECK\"]",
                42);
    }

    /** Unrecoverable actions are reported as a plain private notification. */
    @ParameterizedTest
    @MethodSource("unrecoverablePayloads")
    @DisplayName("Unrecoverable action payload is reported as a private notification")
    void unrecoverableActionPayloadIsReportedAsNotification(Object payload) {
        handler.handleMessageException(new RuntimeException("boom"), principal, frame(payload, "action"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Request failed. Please try again."));
        verify(messagingTemplate, times(1)).convertAndSendToUser(anyString(),
                anyString(), any(Object.class));
    }

    /** Missing or blank domain exception messages are replaced with a default. */
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Blank exception message is replaced with a default")
    void blankExceptionMessageIsReplacedWithDefault(String message) {
        handler.handleMessageException(new BadRequestException(message), principal, frame("{}", "other"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Request failed. Please try again."));
    }

    /** A null domain exception message is replaced with a default. */
    @Test
    @DisplayName("Null exception message is replaced with a default")
    void nullExceptionMessageIsReplacedWithDefault() {
        handler.handleMessageException(new BadRequestException((String) null), principal, frame("{}", "other"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Request failed. Please try again."));
    }

    /** A frame without a destination is treated as a non-action frame. */
    @Test
    @DisplayName("Frame without a destination is reported as a private notification")
    void frameWithoutDestinationIsReportedAsNotification() {
        Message<String> noDestination = MessageBuilder.withPayload("{}").build();
        handler.handleMessageException(new RuntimeException("boom"), principal, noDestination);
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Request failed. Please try again."));
    }

    /** Domain messages longer than 80 characters are cut to 77 characters plus an ellipsis. */
    @Test
    @DisplayName("Message longer than 80 characters is truncated with an ellipsis")
    void messageLongerThanEightyCharactersIsTruncated() {
        String longMessage = "x".repeat(81);
        handler.handleMessageException(new BadRequestException(longMessage), principal, frame("{}", "other"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("x".repeat(77) + "..."));
    }

    /** A domain message of exactly 80 characters is delivered unchanged. */
    @Test
    @DisplayName("Message of exactly 80 characters is not truncated")
    void messageOfExactlyEightyCharactersIsNotTruncated() {
        String message = "y".repeat(80);
        handler.handleMessageException(new BadRequestException(message), principal, frame("{}", "other"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice(message));
    }

    /** Conversion failures and deserialization messages are replaced with friendly copy. */
    @ParameterizedTest
    @ValueSource(strings = {"conversion", "deserialize"})
    @DisplayName("Conversion and deserialization failures use friendly copy on non-action frames")
    void conversionFailuresUseFriendlyCopyOnNonActionFrames(String kind) {
        Exception exception = kind.equals("conversion")
                ? new MessageConversionException("raw conversion detail")
                : new RuntimeException("Cannot deserialize value of type int");
        handler.handleMessageException(exception, principal, frame("{}", "other"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Invalid action request format. Please try again with a valid amount."));
    }

    /** Readiness rejections share the same message normalisation as other frames. */
    @ParameterizedTest
    @ValueSource(strings = {"ready", "unready"})
    @DisplayName("Readiness rejection truncates long messages and keeps the requested action")
    void readinessRejectionTruncatesLongMessages(String suffix) {
        handler.handleMessageException(new UnauthorisedActionException("z".repeat(100)), principal, frame("{}", suffix));
        RejectedAction expected = suffix.equals("ready") ? RejectedAction.READY : RejectedAction.UNREADY;
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", expected, "z".repeat(77) + "..."));
    }

    /** Unexpected internal failures on /ready and /unready use friendly readiness fallback text. */
    @ParameterizedTest
    @ValueSource(strings = {"ready", "unready"})
    @DisplayName("Unexpected readiness failure uses friendly fallback without leaking internal detail")
    void unexpectedReadinessFailureUsesFriendlyFallbackMessage(String suffix) {
        handler.handleMessageException(
                new IllegalStateException("Current thread does not hold room lock for room: game-123"),
                principal, frame("{}", suffix));
        RejectedAction expected = suffix.equals("ready") ? RejectedAction.READY : RejectedAction.UNREADY;
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", expected, "Could not update readiness. Please try again."));
    }

    /** Unexpected internal failures on other STOMP paths use friendly request fallback text. */
    @Test
    @DisplayName("Unexpected non-action failure uses friendly fallback without leaking internal detail")
    void unexpectedNonActionFailureUsesFriendlyFallbackMessage() {
        handler.handleMessageException(
                new IllegalStateException("Nested room mutations cannot cross room boundaries"),
                principal, frame("{}", "other"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Request failed. Please try again."));
    }

    /** Domain errors preserve friendly copy on unrecoverable action frames. */
    @Test
    @DisplayName("Domain error on unrecoverable action frame preserves friendly message")
    void domainErrorOnUnrecoverableActionFramePreservesFriendlyMessage() {
        handler.handleMessageException(
                new BadRequestException("Action not allowed right now"),
                principal, frame("{\"action\":\"PUSH\"}", "action"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.notice("Action not allowed right now"));
    }

    /** Nested domain causes preserve friendly copy on readiness frames. */
    @Test
    @DisplayName("Nested domain error on readiness frame preserves friendly message")
    void nestedDomainErrorOnReadinessFramePreservesFriendlyMessage() {
        RuntimeException wrapped = new RuntimeException("internal wrapper",
                new UnauthorisedActionException("The ready check has already closed."));
        handler.handleMessageException(wrapped, principal, frame("{}", "ready"));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", RejectedAction.READY, "The ready check has already closed."));
    }

    /** Persistence or deserialization text on readiness does not show action-amount copy or leak internals. */
    @ParameterizedTest
    @ValueSource(strings = {"ready", "unready"})
    @DisplayName("PersistenceException on readiness uses readiness fallback instead of action-format copy")
    void persistenceExceptionOnReadinessUsesReadinessFallback(String suffix) {
        handler.handleMessageException(
                new PersistenceException("Cannot deserialize WAL snapshot"),
                principal, frame("{}", suffix));
        RejectedAction expected = suffix.equals("ready") ? RejectedAction.READY : RejectedAction.UNREADY;
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("ACTION_REJECTED", expected, "Could not update readiness. Please try again."));
    }

    private Message<String> actionFrame(PlayerAction action) {
        return MessageBuilder.withPayload("{\"action\":\"" + action + "\"}")
                .setHeader("simpDestination", "/app/" + gameId + "/action").build();
    }

    private Message<?> frame(Object payload, String suffix) {
        return MessageBuilder.withPayload(payload)
                .setHeader("simpDestination", "/app/" + gameId + "/" + suffix).build();
    }

    private static Throwable realJacksonDecodingFailure() {
        try {
            new ObjectMapper().readValue("{\"action\":\"RAISE\",\"amount\":\"not-a-number\"}",
                    PlayerActionRequest.class);
        } catch (RuntimeException decodingFailure) {
            return decodingFailure;
        }
        throw new AssertionError("Expected the configured mapper to reject a wrong-typed amount");
    }

    @SuppressWarnings("unused")
    private void dummyActionHandler(PlayerActionRequest request) {
    }

    private MethodParameter methodParameter() {
        try {
            Method method = WebSocketExceptionHandlerTest.class.getDeclaredMethod(
                    "dummyActionHandler", PlayerActionRequest.class);
            return new MethodParameter(method, 0);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private BindingResult bindingResultWithError(String message) {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "actionRequest");
        result.addError(new FieldError("actionRequest", "amount", message));
        return result;
    }

    private BindingResult emptyBindingResult() {
        return new BeanPropertyBindingResult(new Object(), "actionRequest");
    }

    @SuppressWarnings("unchecked")
    private ConstraintViolation<Object> violation(String message) {
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        when(violation.getMessage()).thenReturn(message);
        return violation;
    }

    private MethodValidationException methodValidationException(String message) {
        MethodValidationResult result = mock(MethodValidationResult.class);
        List<ParameterValidationResult> parameterResults = List.of();
        if (message != null) {
            ParameterValidationResult parameterResult = mock(ParameterValidationResult.class);
            when(parameterResult.getResolvableErrors())
                    .thenReturn(List.of(new DefaultMessageSourceResolvable(new String[] {"code"}, null, message)));
            parameterResults = List.of(parameterResult);
        }
        when(result.getParameterValidationResults()).thenReturn(parameterResults);
        return new MethodValidationException(result);
    }

    private void verifyInvalidActionFormat(Exception exception, String expectedMessage) {
        handler.handleMessageException(exception, principal, actionFrame(PlayerAction.CHECK));
        verify(messagingTemplate).convertAndSendToUser(principal.getName(), "/queue/private",
                PlayerFeedbackResponse.actionError("INVALID_ACTION_FORMAT", RejectedAction.from(PlayerAction.CHECK), expectedMessage));
    }
}
