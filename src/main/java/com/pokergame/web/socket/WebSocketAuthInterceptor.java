package com.pokergame.web.socket;

import com.pokergame.room.RejectionCode;
import com.pokergame.runtime.MdcUtils;
import com.pokergame.runtime.MdcUtils.MdcScope;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.web.JwtService;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.SecurityUtils;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Authenticates and authorises STOMP frames. {@code CONNECT} must carry a valid token; {@code SUBSCRIBE} may only
 * name the caller's own room and game; {@code SEND} must go to {@code /app/} and the caller's own room. On all three
 * it asks {@link RoomService#checkMembership} and refuses a membership that ended, which makes Spring send an
 * {@code ERROR} frame and close the session. A room that no longer exists passes, so a {@code SEND} to it gets
 * feedback and the session stays open. While a frame is handled, the log context names its room, player and session.
 */
@Component
public class WebSocketAuthInterceptor implements ExecutorChannelInterceptor {
    private static final Logger logger = LoggerFactory.getLogger(WebSocketAuthInterceptor.class);
    private static final String SEND_NOT_AUTHORISED = "User not authorized for this room destination";
    private static final String SEND_PREFIX_REQUIRED = "Access denied: SEND destination must start with /app/";
    private static final Pattern LEADING_SLASHES = Pattern.compile("^/+");
    private static final Pattern SLASHES = Pattern.compile("/+");

    private final JwtService jwtService;
    private final RoomService roomService;

    // The log context of the frame being sent, and of the frame being handled; on a channel without an executor
    // both are on one thread, so they are kept apart.
    private final ThreadLocal<MdcScope> sendScope = new ThreadLocal<>();
    private final ThreadLocal<MdcScope> handleScope = new ThreadLocal<>();

    /**
     * Creates the interceptor.
     *
     * @param roomService lazy, because the broker configuration that registers this interceptor creates the
     *                    messaging beans the room service's publisher needs
     */
    public WebSocketAuthInterceptor(JwtService jwtService, @Lazy RoomService roomService) {
        this.jwtService = jwtService;
        this.roomService = roomService;
    }

    /**
     * Checks the frame and sets the log context until {@link #afterSendCompletion}.
     *
     * @throws MessagingException if {@code CONNECT} has no valid token or a {@code SUBSCRIBE} is not allowed
     * @throws AccessDeniedException if a {@code SEND} is not allowed or the caller's membership ended
     */
    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        PlayerPrincipal principal = StompCommand.CONNECT.equals(command)
                ? authenticate(accessor)
                : SecurityUtils.getPlayerOrNull(accessor.getUser());
        MdcScope scope = openScope(principal, accessor.getSessionId());
        try {
            if (StompCommand.CONNECT.equals(command)) {
                checkMembership(principal);
                accessor.setUser(principal);
                logger.debug("WebSocket authenticated");
            } else if (StompCommand.SUBSCRIBE.equals(command)) {
                authoriseSubscribe(accessor, principal);
            } else if (StompCommand.SEND.equals(command)) {
                authoriseSend(accessor, principal);
            }
        } catch (RuntimeException e) {
            // Spring calls afterSendCompletion only for interceptors whose preSend returned.
            scope.close();
            throw e;
        }
        sendScope.set(scope);
        return message;
    }

    @Override
    public void afterSendCompletion(Message<?> message, MessageChannel channel, boolean sent, Exception ex) {
        closeScope(sendScope);
    }

    /** Sets the log context on the thread that handles the frame, until {@link #afterMessageHandled}. */
    @Override
    public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        handleScope.set(openScope(SecurityUtils.getPlayerOrNull(accessor.getUser()), accessor.getSessionId()));
        return message;
    }

    @Override
    public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
            Exception ex) {
        closeScope(handleScope);
    }

    private PlayerPrincipal authenticate(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            logger.warn("No Authorization header in WebSocket CONNECT");
            throw new MessagingException("Missing WebSocket authorization token");
        }
        Optional<PlayerPrincipal> principal = jwtService.parseValidPrincipal(authHeader.substring(7));
        if (principal.isEmpty()) {
            logger.warn("Invalid JWT token in WebSocket CONNECT");
            throw new MessagingException("Invalid WebSocket authorization token");
        }
        return principal.get();
    }

    private void authoriseSubscribe(StompHeaderAccessor accessor, PlayerPrincipal principal) {
        if (principal == null) {
            throw new MessagingException("Unauthorized: No principal found for subscription");
        }
        checkMembership(principal);
        String destination = accessor.getDestination();
        if (destination == null) {
            return;
        }
        // /room/{roomId} and /game/{gameId} are public to the room; /user/queue/private is routed by Spring.
        if (destination.startsWith("/room/") || destination.startsWith("/game/")) {
            String resourceId = destination.substring(destination.lastIndexOf('/') + 1);
            if (!principal.roomId().equals(resourceId)) {
                logger.warn("Refused a subscription to another room's destination {}", destination);
                throw new MessagingException("Forbidden: You are not authorized to subscribe to this destination.");
            }
        }
    }

    private void authoriseSend(StompHeaderAccessor accessor, PlayerPrincipal principal) {
        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith("/app/")) {
            logger.warn("Blocked SEND to unauthorized destination: {}", destination);
            throw new AccessDeniedException(SEND_PREFIX_REQUIRED);
        }
        String rest = LEADING_SLASHES.matcher(destination.substring(5)).replaceFirst("");
        if (rest.isBlank()) {
            logger.warn("Blocked SEND to blank application destination: {}", destination);
            throw new AccessDeniedException(SEND_PREFIX_REQUIRED);
        }
        if (principal == null) {
            logger.warn("Forbidden unauthenticated SEND attempt to destination {}", destination);
            throw new AccessDeniedException(SEND_NOT_AUTHORISED);
        }
        String destinationRoomId = findRoomIdOfSend(rest);
        if (destinationRoomId != null && !isOwnRoom(principal, destinationRoomId)) {
            logger.warn("Forbidden SEND attempt to another room's destination {}", destination);
            throw new AccessDeniedException(SEND_NOT_AUTHORISED);
        }
        checkMembership(principal);
    }

    // Refuses only a membership that ended. A room that no longer exists passes, as on dev.
    private void checkMembership(PlayerPrincipal principal) {
        Result<Void> result = roomService.checkMembership(principal.roomId(), principal.toCaller());
        if (result instanceof Result.Refused<Void> refused && refused.code() == RejectionCode.MEMBERSHIP_ENDED) {
            logger.warn("Rejecting STOMP frame: the membership ended");
            throw new AccessDeniedException(refused.reason());
        }
    }

    // Returns the room segment of /app/{roomId}/{action}, or null for a destination with no room segment.
    private static String findRoomIdOfSend(String destinationAfterApp) {
        String[] parts = SLASHES.split(destinationAfterApp);
        if (parts.length >= 2 && !parts[0].isBlank()) {
            return parts[0];
        }
        return null;
    }

    private static boolean isOwnRoom(PlayerPrincipal principal, String destinationRoomId) {
        if (principal.roomId().equals(destinationRoomId)) {
            return true;
        }
        try {
            return principal.roomId().equals(URLDecoder.decode(destinationRoomId, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException _) {
            return false;
        }
    }

    private static MdcScope openScope(PlayerPrincipal principal, String sessionId) {
        return principal == null
                ? MdcUtils.setContext(null, null, sessionId)
                : MdcUtils.setContext(principal.roomId(), principal.playerName(), sessionId);
    }

    private static void closeScope(ThreadLocal<MdcScope> holder) {
        MdcScope scope = holder.get();
        if (scope != null) {
            holder.remove();
            scope.close();
        }
    }
}
