package com.pokergame.web.socket;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.DefaultUserDestinationResolver;
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * Sends a STOMP {@code RECEIPT} frame after a {@code SUBSCRIBE} message carrying a {@code receipt}
 * header has been recorded by the handler that owns that destination.
 */
@Component
public class SubscribeReceiptInterceptor implements ExecutorChannelInterceptor {

    private static final byte[] EMPTY_PAYLOAD = new byte[0];

    private final MessageChannel clientOutboundChannel;

    /**
     * Creates the interceptor.
     *
     * @param clientOutboundChannel where {@code RECEIPT} frames go; lazy, because the broker configuration that
     *                              registers this interceptor creates it
     */
    public SubscribeReceiptInterceptor(
            @Lazy @Qualifier("clientOutboundChannel") MessageChannel clientOutboundChannel) {
        this.clientOutboundChannel = clientOutboundChannel;
    }

    /** Sends one {@code RECEIPT} once the handler that records the subscription has finished without error. */
    @Override
    public void afterMessageHandled(
            Message<?> message,
            MessageChannel channel,
            MessageHandler handler,
            @Nullable Exception ex) {
        if (ex != null) {
            return;
        }
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || !StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            return;
        }
        String receiptId = accessor.getReceipt();
        String sessionId = accessor.getSessionId();
        String destination = accessor.getDestination();
        if (receiptId == null || sessionId == null || accessor.getSubscriptionId() == null || destination == null) {
            return;
        }
        if (!handlerRecordsSubscription(handler, destination)) {
            return;
        }

        StompHeaderAccessor receiptHeaders = StompHeaderAccessor.create(StompCommand.RECEIPT);
        receiptHeaders.setSessionId(sessionId);
        receiptHeaders.setReceiptId(receiptId);
        clientOutboundChannel.send(MessageBuilder.createMessage(EMPTY_PAYLOAD, receiptHeaders.getMessageHeaders()));
    }

    private boolean handlerRecordsSubscription(MessageHandler handler, String destination) {
        if (handler instanceof SimpleBrokerMessageHandler broker) {
            return broker.getDestinationPrefixes().stream().anyMatch(destination::startsWith);
        }
        if (handler instanceof UserDestinationMessageHandler userHandler
                && userHandler.getUserDestinationResolver() instanceof DefaultUserDestinationResolver resolver) {
            // brokerChannel has no executor, so SimpleBrokerMessageHandler records the translated
            // subscription synchronously before UserDestinationMessageHandler returns.
            return destination.startsWith(resolver.getDestinationPrefix());
        }
        return false;
    }
}
