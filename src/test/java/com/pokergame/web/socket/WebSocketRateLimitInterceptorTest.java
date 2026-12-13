package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.testutil.MutableClock;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.RateLimitService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/** Sends STOMP frames through {@link WebSocketRateLimitInterceptor} with a real rate limiter and a stopped clock. */
@Tag("unit")
class WebSocketRateLimitInterceptorTest {

    private static final int WS_CAPACITY = 5;
    private static final PlayerPrincipal ALICE = new PlayerPrincipal("alice", "room-1", "membership-1");

    private final RateLimitService rateLimitService = new RateLimitService(true, new MutableClock(1_700_000_000_000L));
    private final WebSocketRateLimitInterceptor interceptor = new WebSocketRateLimitInterceptor(rateLimitService);

    @Test
    void givenSendCommandUnderLimit_whenPreSend_thenConsumesTokenAndAllowsMessage() {
        Message<byte[]> message = buildFrame(StompCommand.SEND, ALICE);

        for (int i = 0; i < WS_CAPACITY; i++) {
            assertThat(interceptor.preSend(message, null)).isSameAs(message);
        }

        assertThat(rateLimitService.tryConsumeWs("alice", "room-1")).isFalse();
    }

    @Test
    void givenSendCommandOverLimit_whenPreSend_thenThrowsMessageDeliveryException() {
        Message<byte[]> message = buildFrame(StompCommand.SEND, ALICE);
        for (int i = 0; i < WS_CAPACITY; i++) {
            interceptor.preSend(message, null);
        }

        assertThatThrownBy(() -> interceptor.preSend(message, null))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessage("Message rate limit exceeded. Maximum 5 messages per second allowed.");
    }

    @Test
    void givenConnectCommand_whenPreSend_thenDoesNotConsumeToken() {
        for (int i = 0; i < WS_CAPACITY * 2; i++) {
            interceptor.preSend(buildFrame(StompCommand.CONNECT, ALICE), null);
        }

        assertThat(rateLimitService.tryConsumeWs("alice", "room-1")).isTrue();
    }

    @Test
    void givenSubscribeCommand_whenPreSend_thenDoesNotConsumeToken() {
        for (int i = 0; i < WS_CAPACITY * 2; i++) {
            interceptor.preSend(buildFrame(StompCommand.SUBSCRIBE, ALICE), null);
        }

        assertThat(rateLimitService.tryConsumeWs("alice", "room-1")).isTrue();
    }

    @Test
    void givenSamePlayerNameInTwoRooms_whenOneRoomIsOverTheLimit_thenTheOtherRoomStillSends() {
        Message<byte[]> firstRoom = buildFrame(StompCommand.SEND, ALICE);
        for (int i = 0; i < WS_CAPACITY; i++) {
            interceptor.preSend(firstRoom, null);
        }
        Message<byte[]> secondRoom = buildFrame(StompCommand.SEND, new PlayerPrincipal("alice", "room-2", "m-2"));

        assertThatThrownBy(() -> interceptor.preSend(firstRoom, null)).isInstanceOf(MessageDeliveryException.class);
        assertThat(interceptor.preSend(secondRoom, null)).isSameAs(secondRoom);
    }

    private static Message<byte[]> buildFrame(StompCommand command, PlayerPrincipal user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination("/app/" + user.roomId() + "/action");
        accessor.setUser(user);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
