package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.PlayerAction;
import com.pokergame.room.RoomCommand.StartGame;
import com.pokergame.room.RoomSettings;
import com.pokergame.runtime.CreatedRoom;
import com.pokergame.runtime.Joined;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.UnauthorisedActionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Drives {@link GameMessageController} against a real {@link RoomService} and captures private feedback frames
 * sent to {@code /user/queue/private}.
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class GameMessageControllerIT {

    @Autowired
    private GameMessageController wiredController;

    @Autowired
    private RoomService roomService;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<Message<?>> sent = new ArrayList<>();
    private GameMessageController controller;
    private PlayerPrincipal host;
    private PlayerPrincipal guest;

    @BeforeEach
    void setUp() {
        sent.clear();
        SimpMessagingTemplate template = new SimpMessagingTemplate((message, _) -> sent.add(message));
        template.setMessageConverter(new JacksonJsonMessageConverter());
        controller = new GameMessageController(roomService, template);

        String roomName = "Gmc-" + UUID.randomUUID().toString().substring(0, 8);
        CreatedRoom created = ((Result.Ok<CreatedRoom>) roomService.create(
                new RoomSettings(roomName, 6, 10, 20, 1000, Optional.empty()), "host")).value();
        host = new PlayerPrincipal("host", created.roomId(), created.hostMembershipId());
        Joined joined = ((Result.Ok<Joined>) roomService.join(created.roomId(), "guest", true)).value();
        guest = new PlayerPrincipal("guest", created.roomId(), joined.membershipId());
        assertThat(roomService.submit(host.roomId(), host.toCaller(), new StartGame("host")))
                .isInstanceOf(Result.Ok.class);
        assertThat(roomService.onSocketConnected(host.toCaller(), host.roomId() + "-host"))
                .isInstanceOf(Result.Ok.class);
        assertThat(roomService.onSocketConnected(guest.toCaller(), guest.roomId() + "-guest"))
                .isInstanceOf(Result.Ok.class);
    }

    @Test
    void givenApplicationContext_whenAutowired_thenControllerBeanIsPresent() {
        assertThat(wiredController).isNotNull();
    }

    @Test
    void givenCurrentPlayer_whenPerformingValidAction_thenStateAdvancesWithoutErrorFeedback() {
        PublicGameStateResponse before = readPublicState();
        PlayerPrincipal actor = findCurrentPlayer(before);

        controller.performAction(host.roomId(), new PlayerActionRequest(PlayerAction.CALL, 0), actor);

        assertThat(sent).isEmpty();
        assertThat(readPublicState().stateRevision()).isEqualTo(before.stateRevision() + 1);
    }

    @Test
    void givenWaitingPlayer_whenPerformingOutOfTurnAction_thenSendsActionErrorToPrivateQueue() {
        PublicGameStateResponse state = readPublicState();
        PlayerPrincipal current = findCurrentPlayer(state);
        PlayerPrincipal waiting = current.equals(host) ? guest : host;

        controller.performAction(host.roomId(), new PlayerActionRequest(PlayerAction.CHECK, 0), waiting);

        assertThat(sent).hasSize(1);
        assertThat(SimpMessageHeaderAccessor.getDestination(sent.getFirst().getHeaders()))
                .isEqualTo("/user/" + waiting.getName() + GameMessageController.PRIVATE_QUEUE);
        JsonNode payload = objectMapper.readTree((byte[]) sent.getFirst().getPayload());
        assertThat(payload.path("type").asString()).isEqualTo("ACTION_ERROR");
        assertThat(payload.path("code").asString()).isEqualTo("NOT_YOUR_TURN");
        assertThat(payload.path("action").asString()).isEqualTo("CHECK");
    }

    @Test
    void givenMismatchedGameId_whenCallingAnyMapping_thenThrowsUnauthorisedActionException() {
        String otherGame = host.roomId() + "-other";

        assertThatThrownBy(() -> controller.performAction(
                otherGame, new PlayerActionRequest(PlayerAction.FOLD, 0), host))
                .isInstanceOf(UnauthorisedActionException.class);
        assertThatThrownBy(() -> controller.markReady(otherGame, host))
                .isInstanceOf(UnauthorisedActionException.class);
        assertThatThrownBy(() -> controller.unmarkReady(otherGame, host))
                .isInstanceOf(UnauthorisedActionException.class);
        assertThat(sent).isEmpty();
    }

    @Test
    void givenLiveHand_whenMarkingOrUnmarkingReady_thenSendsReadinessErrorToPrivateQueue() {
        controller.markReady(host.roomId(), host);
        controller.unmarkReady(host.roomId(), host);

        assertThat(sent).hasSize(2);
        assertThat(sent).allSatisfy(msg -> assertThat(SimpMessageHeaderAccessor.getDestination(msg.getHeaders()))
                .isEqualTo("/user/" + host.getName() + GameMessageController.PRIVATE_QUEUE));
        JsonNode readyPayload = objectMapper.readTree((byte[]) sent.get(0).getPayload());
        JsonNode unreadyPayload = objectMapper.readTree((byte[]) sent.get(1).getPayload());
        assertThat(readyPayload.path("type").asString()).isEqualTo("ACTION_ERROR");
        assertThat(readyPayload.path("code").asString()).isEqualTo("ACTION_REJECTED");
        assertThat(readyPayload.path("action").asString()).isEqualTo("READY");
        assertThat(unreadyPayload.path("action").asString()).isEqualTo("UNREADY");
    }

    @Test
    void givenBetweenHandsStage_whenMarkingAndUnmarkingReady_thenAcceptedWithoutErrorFeedback() {
        PlayerPrincipal current = findCurrentPlayer(readPublicState());
        controller.performAction(host.roomId(), new PlayerActionRequest(PlayerAction.FOLD, 0), current);
        assertThat(readPublicState().isReadyCountdownActive()).isTrue();

        controller.markReady(host.roomId(), host);
        assertThat(findPlayerState("host").isReadyForNextHand()).isTrue();
        controller.unmarkReady(host.roomId(), host);

        assertThat(sent).isEmpty();
        assertThat(findPlayerState("host").isReadyForNextHand()).isFalse();
    }

    private PublicGameStateResponse readPublicState() {
        return ((Result.Ok<PublicGameStateResponse>) roomService.readPublicState(host.roomId(), host.toCaller()))
                .value();
    }

    private PublicGameStateResponse.PlayerState findPlayerState(String playerName) {
        return readPublicState().players().stream()
                .filter(player -> player.name().equals(playerName))
                .findFirst()
                .orElseThrow();
    }

    private PlayerPrincipal findCurrentPlayer(PublicGameStateResponse state) {
        String currentName = state.players().stream()
                .filter(PublicGameStateResponse.PlayerState::isCurrentPlayer)
                .map(PublicGameStateResponse.PlayerState::name)
                .findFirst()
                .orElseThrow();
        return currentName.equals(host.playerName()) ? host : guest;
    }
}
