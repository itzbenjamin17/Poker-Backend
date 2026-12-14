package com.pokergame.web.socket;

import com.pokergame.web.LogThrottler;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.RateLimitService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/** Allows each player at most 5 STOMP {@code SEND} frames a second in a room; the next one closes the session. */
@Component
public class WebSocketRateLimitInterceptor implements ChannelInterceptor {
    private static final Logger logger = LoggerFactory.getLogger(WebSocketRateLimitInterceptor.class);

    private final RateLimitService rateLimitService;

    private final LogThrottler logThrottler = new LogThrottler(5000L);

    public WebSocketRateLimitInterceptor(RateLimitService rateLimitService) {
        this.rateLimitService = rateLimitService;
    }

    /**
     * Spends one frame from the sender's allowance. Runs after the authentication interceptor, which refuses a
     * {@code SEND} without a player.
     *
     * @throws MessageDeliveryException when the sender is over the limit
     */
    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || !StompCommand.SEND.equals(accessor.getCommand())) {
            return message;
        }
        // Keyed by player and room, like the bucket cleanup; the broker's principal name also has the membership.
        PlayerPrincipal player = (PlayerPrincipal) accessor.getUser();
        if (!rateLimitService.tryConsumeWs(player.playerName(), player.roomId())) {
            String playerKey = player.playerName() + ":" + player.roomId();
            if (logThrottler.shouldLog(playerKey)) {
                logger.warn("WebSocket rate limit exceeded for player {}, destination {}", playerKey,
                        accessor.getDestination());
            }
            throw new MessageDeliveryException("Message rate limit exceeded. Maximum 5 messages per second allowed.");
        }
        return message;
    }
}
