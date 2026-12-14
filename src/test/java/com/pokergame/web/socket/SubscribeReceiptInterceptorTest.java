package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.SubscribableChannel;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.DefaultUserDestinationResolver;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpSubscriptionMatcher;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;

/** Unit tests for {@link SubscribeReceiptInterceptor}. */
@Tag("unit")
class SubscribeReceiptInterceptorTest {

    private final List<Message<?>> outbound = new ArrayList<>();
    private final SubscribeReceiptInterceptor interceptor =
            new SubscribeReceiptInterceptor((message, _) -> outbound.add(message));
    private final SubscribableChannel noopChannel = new ExecutorSubscribableChannel();
    private final SimpleBrokerMessageHandler brokerHandler = new SimpleBrokerMessageHandler(
            noopChannel, noopChannel, noopChannel, List.of("/room/", "/game/", "/queue/"));
    private final UserDestinationMessageHandler userHandler = new UserDestinationMessageHandler(
            noopChannel, noopChannel, new DefaultUserDestinationResolver(new EmptyUserRegistry()));

    @Test
    void givenBrokerSubscribeWithReceipt_whenAfterMessageHandled_thenSendsReceipt() {
        Message<?> subscribe = subscribeMessage("sub-receipt-1", "session-1", "sub-0", "/room/room-1");

        interceptor.afterMessageHandled(subscribe, noopChannel, brokerHandler, null);

        assertThat(outbound).hasSize(1);
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(outbound.getFirst());
        assertThat(headers.getCommand()).isEqualTo(StompCommand.RECEIPT);
        assertThat(headers.getSessionId()).isEqualTo("session-1");
        assertThat(headers.getReceiptId()).isEqualTo("sub-receipt-1");
        assertThat((byte[]) outbound.getFirst().getPayload()).isEmpty();
    }

    @Test
    void givenUserDestinationSubscribeWithReceipt_whenAfterMessageHandled_thenSendsReceipt() {
        Message<?> subscribe = subscribeMessage("sub-receipt-2", "session-2", "sub-1", "/user/queue/private");

        interceptor.afterMessageHandled(subscribe, noopChannel, userHandler, null);

        assertThat(outbound).hasSize(1);
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(outbound.getFirst());
        assertThat(headers.getCommand()).isEqualTo(StompCommand.RECEIPT);
        assertThat(headers.getSessionId()).isEqualTo("session-2");
        assertThat(headers.getReceiptId()).isEqualTo("sub-receipt-2");
    }

    @Test
    void givenExceptionDuringHandling_whenAfterMessageHandled_thenNoReceiptSent() {
        Message<?> subscribe = subscribeMessage("sub-receipt-1", "session-1", "sub-0", "/room/room-1");

        interceptor.afterMessageHandled(subscribe, noopChannel, brokerHandler, new IllegalStateException("boom"));

        assertThat(outbound).isEmpty();
    }

    @Test
    void givenNonSubscribeCommand_whenAfterMessageHandled_thenNoReceiptSent() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setReceipt("send-receipt");
        accessor.setSessionId("session-1");
        accessor.setDestination("/app/room-1/action");
        Message<?> send = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        interceptor.afterMessageHandled(send, noopChannel, brokerHandler, null);

        assertThat(outbound).isEmpty();
    }

    static Stream<Arguments> missingHeaderSubscribes() {
        return Stream.of(
                argumentSet("missing receipt", subscribeMessage(null, "session-1", "sub-0", "/room/room-1")),
                argumentSet("missing sessionId", subscribeMessage("r-1", null, "sub-0", "/room/room-1")),
                argumentSet("missing subscriptionId", subscribeMessage("r-1", "session-1", null, "/room/room-1")),
                argumentSet("missing destination", subscribeMessage("r-1", "session-1", "sub-0", null)));
    }

    @ParameterizedTest
    @MethodSource("missingHeaderSubscribes")
    void givenSubscribeMissingRequiredHeader_whenAfterMessageHandled_thenNoReceiptSent(Message<?> subscribe) {
        interceptor.afterMessageHandled(subscribe, noopChannel, brokerHandler, null);

        assertThat(outbound).isEmpty();
    }

    @Test
    void givenUnmatchedDestinationForBroker_whenAfterMessageHandled_thenNoReceiptSent() {
        Message<?> subscribe = subscribeMessage("r-1", "session-1", "sub-0", "/app/room-1");

        interceptor.afterMessageHandled(subscribe, noopChannel, brokerHandler, null);

        assertThat(outbound).isEmpty();
    }

    @Test
    void givenUnmatchedDestinationForUserHandler_whenAfterMessageHandled_thenNoReceiptSent() {
        Message<?> subscribe = subscribeMessage("r-1", "session-1", "sub-0", "/room/room-1");

        interceptor.afterMessageHandled(subscribe, noopChannel, userHandler, null);

        assertThat(outbound).isEmpty();
    }

    @Test
    void givenOtherHandler_whenAfterMessageHandled_thenNoReceiptSent() {
        Message<?> subscribe = subscribeMessage("r-1", "session-1", "sub-0", "/room/room-1");
        MessageHandler otherHandler = _ -> { };

        interceptor.afterMessageHandled(subscribe, noopChannel, otherHandler, null);

        assertThat(outbound).isEmpty();
    }

    private static Message<?> subscribeMessage(String receipt, String sessionId, String subscriptionId,
            String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        if (receipt != null) {
            accessor.setReceipt(receipt);
        }
        if (sessionId != null) {
            accessor.setSessionId(sessionId);
        }
        if (subscriptionId != null) {
            accessor.setSubscriptionId(subscriptionId);
        }
        if (destination != null) {
            accessor.setDestination(destination);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static final class EmptyUserRegistry implements SimpUserRegistry {

        @Override
        public SimpUser getUser(String userName) {
            return null;
        }

        @Override
        public Set<SimpUser> getUsers() {
            return Set.of();
        }

        @Override
        public int getUserCount() {
            return 0;
        }

        @Override
        public Set<SimpSubscription> findSubscriptions(SimpSubscriptionMatcher matcher) {
            return Set.of();
        }
    }
}
