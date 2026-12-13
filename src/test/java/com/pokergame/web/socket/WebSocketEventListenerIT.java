package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.RoomCommand.StartGame;
import com.pokergame.room.RoomSettings;
import com.pokergame.runtime.CreatedRoom;
import com.pokergame.runtime.Joined;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.web.PlayerPrincipal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionConnectEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import tools.jackson.databind.ObjectMapper;

/**
 * Drives {@link WebSocketEventListener} with Spring's session events against a real runtime, and reads the player's
 * connection status from the public game state.
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class WebSocketEventListenerIT {

    @Autowired
    private WebSocketEventListener listener;

    @Autowired
    private RoomService roomService;

    @Autowired
    private ObjectMapper objectMapper;

    private PlayerPrincipal host;

    @BeforeEach
    void startGame() {
        String roomName = "Listener-" + UUID.randomUUID().toString().substring(0, 8);
        CreatedRoom created = ((Result.Ok<CreatedRoom>) roomService.create(
                new RoomSettings(roomName, 6, 10, 20, 1000, Optional.empty()), "host")).value();
        host = new PlayerPrincipal("host", created.roomId(), created.hostMembershipId());
        Joined joined = ((Result.Ok<Joined>) roomService.join(created.roomId(), "guest", true)).value();
        PlayerPrincipal guest = new PlayerPrincipal("guest", created.roomId(), joined.membershipId());
        connect(guest, "guest");
        assertThat(roomService.submit(created.roomId(), host.toCaller(), new StartGame("host")))
                .isInstanceOf(Result.Ok.class);
    }

    @Test
    void givenConnectedSession_whenItDisconnects_thenThePlayerShowsDisconnected() {
        connect(host, "session-1");
        assertThat(readStatus("host")).isEqualTo("ACTIVE");

        disconnect(host, "session-1");

        assertThat(readStatus("host")).isEqualTo("DISCONNECTED");
    }

    @Test
    void givenDisconnectReportedBeforeConnect_whenTheConnectArrives_thenItIsSkippedAndThePlayerStaysDisconnected() {
        disconnect(host, "session-1");

        connect(host, "session-1");

        assertThat(readStatus("host")).isEqualTo("DISCONNECTED");
    }

    @Test
    void givenSkippedLateConnect_whenTheSameSessionIdConnectsAgain_thenItCounts() {
        disconnect(host, "session-1");
        connect(host, "session-1");

        connect(host, "session-1");

        assertThat(readStatus("host")).isEqualTo("ACTIVE");
    }

    @Test
    void givenTwoTabs_whenOneCloses_thenThePlayerStaysConnected() {
        connect(host, "session-1");
        connect(host, "session-2");

        disconnect(host, "session-1");

        assertThat(readStatus("host")).isEqualTo("ACTIVE");
    }

    // Session ids are made unique per room, so a session left open by one test never meets the next.
    private void connect(PlayerPrincipal player, String session) {
        String sessionId = player.roomId() + "-" + session;
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId(sessionId);
        accessor.setUser(player);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        listener.handleSessionConnect(new SessionConnectEvent(this, message, player));
    }

    private void disconnect(PlayerPrincipal player, String session) {
        String sessionId = player.roomId() + "-" + session;
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId(sessionId);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        listener.handleSessionDisconnect(
                new SessionDisconnectEvent(this, message, sessionId, CloseStatus.NORMAL, player));
    }

    private String readStatus(String playerName) {
        PublicGameStateResponse state = ((Result.Ok<PublicGameStateResponse>) roomService.readPublicState(
                host.roomId(), host.toCaller())).value();
        for (var player : objectMapper.valueToTree(state).path("players")) {
            if (playerName.equals(player.path("name").asString())) {
                return player.path("status").asString();
            }
        }
        throw new AssertionError("No player " + playerName);
    }
}
