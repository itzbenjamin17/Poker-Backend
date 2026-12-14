package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomSettings;
import com.pokergame.runtime.CreatedRoom;
import com.pokergame.runtime.Joined;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.web.JwtService;
import com.pokergame.web.PlayerPrincipal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;

/**
 * Sends STOMP frames through {@link WebSocketAuthInterceptor} with real tokens and a real runtime. A refused frame
 * throws, which makes Spring send an {@code ERROR} frame and close the session; the E2E suite checks that part.
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class WebSocketAuthInterceptorIT {

    @Autowired
    private WebSocketAuthInterceptor interceptor;

    @Autowired
    private RoomService roomService;

    @Autowired
    private JwtService jwtService;

    private PlayerPrincipal host;
    private PlayerPrincipal guest;
    private PlayerPrincipal outsider;

    @BeforeEach
    void createRooms() {
        host = createRoom("host");
        guest = joinRoom(host.roomId(), "guest");
        outsider = createRoom("host");
    }

    @Test
    void givenMissingToken_whenConnect_thenThrowException() {
        assertThatThrownBy(() -> send(connect(null)))
                .isInstanceOf(MessagingException.class)
                .hasMessage("Missing WebSocket authorization token");
    }

    @Test
    void givenNonBearerHeader_whenConnect_thenThrowException() {
        String token = jwtService.generateToken(host.playerName(), host.roomId(), host.membershipId());

        assertThatThrownBy(() -> send(connect("Basic " + token)))
                .isInstanceOf(MessagingException.class)
                .hasMessage("Missing WebSocket authorization token");
    }

    @Test
    void givenInvalidToken_whenConnect_thenThrowException() {
        assertThatThrownBy(() -> send(connect("Bearer not-a-token")))
                .isInstanceOf(MessagingException.class)
                .hasMessage("Invalid WebSocket authorization token");
    }

    @Test
    void givenValidToken_whenConnect_thenThePlayerIsTheSessionUser() {
        String token = jwtService.generateToken(host.playerName(), host.roomId(), host.membershipId());

        Message<?> sent = send(connect("Bearer " + token));

        assertThat(StompHeaderAccessor.wrap(sent).getUser()).isEqualTo(host);
    }

    @Test
    void givenStaleMembershipToken_whenConnect_thenRefusedWhileTheActiveMemberConnects() {
        PlayerPrincipal stale = guest;
        leave(stale);
        PlayerPrincipal rejoined = joinRoom(host.roomId(), "guest");
        String staleToken = jwtService.generateToken(stale.playerName(), stale.roomId(), stale.membershipId());
        String activeToken = jwtService.generateToken(rejoined.playerName(), rejoined.roomId(),
                rejoined.membershipId());

        assertThatThrownBy(() -> send(connect("Bearer " + staleToken))).isInstanceOf(AccessDeniedException.class);
        assertThat(StompHeaderAccessor.wrap(send(connect("Bearer " + activeToken))).getUser()).isEqualTo(rejoined);
    }

    @Test
    void givenUnauthenticated_whenSubscribe_thenThrowMessagingException() {
        assertThatThrownBy(() -> send(subscribe(null, "/room/" + host.roomId())))
                .isInstanceOf(MessagingException.class)
                .hasMessage("Unauthorized: No principal found for subscription");
    }

    @Test
    void givenOwnRoomGameAndPrivateQueue_whenSubscribe_thenAllowed() {
        assertThatCode(() -> {
            send(subscribe(host, "/room/" + host.roomId()));
            send(subscribe(host, "/game/" + host.roomId()));
            send(subscribe(host, "/user/queue/private"));
        }).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/room/", "/game/"})
    void givenAnotherRoomsTopic_whenSubscribe_thenThrowException(String prefix) {
        assertThatThrownBy(() -> send(subscribe(host, prefix + outsider.roomId())))
                .isInstanceOf(MessagingException.class)
                .hasMessage("Forbidden: You are not authorized to subscribe to this destination.");
    }

    @Test
    void givenStaleMembershipId_whenSubscribe_thenThrowAccessDeniedException() {
        leave(guest);

        assertThatThrownBy(() -> send(subscribe(guest, "/room/" + guest.roomId())))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void givenIdentityWithoutMembership_whenSubscribeToThePrivateQueue_thenThrowAccessDeniedException() {
        PlayerPrincipal noMembership = new PlayerPrincipal(host.playerName(), host.roomId(), "");

        assertThatThrownBy(() -> send(subscribe(noMembership, "/user/queue/private")))
                .isInstanceOf(AccessDeniedException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/game/%s", "/room/%s", "/topic/%s", "/app", "/app/", "/app///"})
    void givenBrokerOrBlankAppDestination_whenSend_thenThrowAccessDeniedException(String destination) {
        assertThatThrownBy(() -> send(sendTo(host, destination.formatted(host.roomId()))))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Access denied: SEND destination must start with /app/");
    }

    @Test
    void givenUnauthenticated_whenSend_thenThrowAccessDeniedException() {
        assertThatThrownBy(() -> send(sendTo(null, "/app/" + host.roomId() + "/action")))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("User not authorized for this room destination");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/app/%s/action", "/app/%s/ready", "/app/%%E0%%A4%%A/action"})
    void givenMismatchedOrMalformedEncodedRoom_whenSend_thenThrowAccessDeniedException(String destination) {
        assertThatThrownBy(() -> send(sendTo(host, destination.formatted(outsider.roomId()))))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("User not authorized for this room destination");
    }

    @Test
    void givenAuthorizedDestination_whenSend_thenAllow() {
        String encodedRoom = URLEncoder.encode(host.roomId(), StandardCharsets.UTF_8).replace("-", "%2D");

        assertThatCode(() -> {
            send(sendTo(host, "/app/" + host.roomId() + "/action"));
            send(sendTo(host, "/app/" + encodedRoom + "/ready"));
            send(sendTo(host, "/app/heartbeat"));
        }).doesNotThrowAnyException();
    }

    @Test
    void givenStaleMembership_whenSend_thenThrowAccessDeniedException() {
        leave(guest);
        joinRoom(host.roomId(), "guest");

        assertThatThrownBy(() -> send(sendTo(guest, "/app/" + guest.roomId() + "/action")))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void givenRemovedPlayer_whenSend_thenThrowAccessDeniedException() {
        leave(guest);

        assertThatThrownBy(() -> send(sendTo(guest, "/app/" + guest.roomId() + "/action")))
                .isInstanceOf(AccessDeniedException.class);
    }

    private Message<?> send(Message<byte[]> message) {
        Message<?> sent = interceptor.preSend(message, null);
        interceptor.afterSendCompletion(sent, null, true, null);
        return sent;
    }

    private static Message<byte[]> connect(String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        if (authorization != null) {
            accessor.setNativeHeader("Authorization", authorization);
        }
        return buildMessage(accessor, null);
    }

    private static Message<byte[]> subscribe(Principal user, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setSubscriptionId("sub-0");
        return buildMessage(accessor, user);
    }

    private static Message<byte[]> sendTo(Principal user, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        return buildMessage(accessor, user);
    }

    private static Message<byte[]> buildMessage(StompHeaderAccessor accessor, Principal user) {
        accessor.setSessionId("session-" + UUID.randomUUID());
        accessor.setUser(user);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private PlayerPrincipal createRoom(String hostName) {
        String roomName = "Auth-" + UUID.randomUUID().toString().substring(0, 8);
        CreatedRoom created = ((Result.Ok<CreatedRoom>) roomService.create(
                new RoomSettings(roomName, 6, 10, 20, 1000, Optional.empty()), hostName)).value();
        return new PlayerPrincipal(hostName, created.roomId(), created.hostMembershipId());
    }

    private PlayerPrincipal joinRoom(String roomId, String playerName) {
        Joined joined = ((Result.Ok<Joined>) roomService.join(roomId, playerName, true)).value();
        return new PlayerPrincipal(playerName, roomId, joined.membershipId());
    }

    private void leave(PlayerPrincipal player) {
        assertThat(roomService.submit(player.roomId(), player.toCaller(), new LeaveRoom(player.playerName())))
                .isInstanceOf(Result.Ok.class);
    }
}
