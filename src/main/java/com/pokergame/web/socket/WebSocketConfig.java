package com.pokergame.web.socket;

import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP over WebSocket at {@code /ws}: the simple broker for {@code /room}, {@code /game} and {@code /queue} with
 * 10-second heartbeats, {@code /app} for client sends, {@code /user} for private queues, and the inbound
 * interceptors in order: authentication, rate limit, subscribe receipts.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    // Spring caches subscribers for 1,024 destinations by default. A six-player room uses about 8 (room, game, and one
    // private queue per player), so past about 128 rooms most sends miss the cache and search every subscription.
    // 8192 covers about 1,000 rooms.
    private static final int SUBSCRIPTION_CACHE_LIMIT = 8192;

    private final WebSocketAuthInterceptor webSocketAuthInterceptor;
    private final WebSocketRateLimitInterceptor webSocketRateLimitInterceptor;
    private final SubscribeReceiptInterceptor subscribeReceiptInterceptor;
    private final TaskScheduler messageBrokerTaskScheduler;
    private final List<String> allowedOrigins;

    /**
     * Creates the configuration.
     *
     * @param messageBrokerTaskScheduler Spring's broker scheduler, asked for by name because the timers have their
     *                                   own; lazy, because this configuration helps create it
     */
    public WebSocketConfig(WebSocketAuthInterceptor webSocketAuthInterceptor,
            WebSocketRateLimitInterceptor webSocketRateLimitInterceptor,
            SubscribeReceiptInterceptor subscribeReceiptInterceptor,
            @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler messageBrokerTaskScheduler,
            @Value("${app.security.cors.allowed-origins}") List<String> allowedOrigins) {
        this.webSocketAuthInterceptor = webSocketAuthInterceptor;
        this.webSocketRateLimitInterceptor = webSocketRateLimitInterceptor;
        this.subscribeReceiptInterceptor = subscribeReceiptInterceptor;
        this.messageBrokerTaskScheduler = messageBrokerTaskScheduler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        config.enableSimpleBroker("/room", "/game", "/queue")
                .setHeartbeatValue(new long[] {10000, 10000})
                .setTaskScheduler(messageBrokerTaskScheduler);
        config.setApplicationDestinationPrefixes("/app");
        config.setUserDestinationPrefix("/user");
        config.setCacheLimit(SUBSCRIPTION_CACHE_LIMIT);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] patterns = allowedOrigins.stream()
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
        registry.addEndpoint("/ws").setAllowedOriginPatterns(patterns.length > 0 ? patterns : new String[] {"*"});
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(webSocketAuthInterceptor, webSocketRateLimitInterceptor,
                subscribeReceiptInterceptor);
    }
}
