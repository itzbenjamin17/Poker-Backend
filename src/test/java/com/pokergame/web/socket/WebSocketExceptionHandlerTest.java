package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.persistence.PersistenceException;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.UnauthorisedActionException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs {@link WebSocketExceptionHandler} with a real messaging template whose sent messages are kept, and checks
 * who each feedback message goes to and what it says.
 */
@Tag("unit")
class WebSocketExceptionHandlerTest {

    private static final PlayerPrincipal ALICE = new PlayerPrincipal("alice", "room-1", "membership-1");

    private final List<Message<?>> sent = new ArrayList<>();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final WebSocketExceptionHandler handler = new WebSocketExceptionHandler(buildTemplate(), objectMapper);

    @Test
    void givenFailureFromARetiredMembership_whenHandled_thenOnlyThatMembershipIsTold() {
        PlayerPrincipal retired = new PlayerPrincipal("alice", "room-1", "old-membership");

        handler.handleMessageException(new IllegalStateException("late"), retired,
                buildFrame("/app/room-1/claim", "{}"));

        assertThat(sent).hasSize(1);
        assertThat(readDestination(sent.getFirst())).isEqualTo("/user/alice:room-1:old-membership/queue/private");
    }

    @Test
    void givenActionFrameWithASpoofedDestination_whenItFails_thenTheFeedbackGoesToTheTokensPlayer() {
        handler.handleMessageException(new IllegalStateException("refused"), ALICE,
                buildFrame("/app/another-room/action", "{\"action\":\"CALL\"}"));

        assertThat(readDestination(sent.getFirst())).isEqualTo("/user/" + ALICE.getName() + "/queue/private");
        JsonNode feedback = readPayload(sent.getFirst());
        assertThat(feedback.path("type").asString()).isEqualTo("ACTION_ERROR");
        assertThat(feedback.path("code").asString()).isEqualTo("ACTION_REJECTED");
        assertThat(feedback.path("action").asString()).isEqualTo("CALL");
    }

    @Test
    void givenNonActionFrameWithASpoofedDestination_whenItFails_thenTheNoticeGoesToTheTokensPlayer() {
        handler.handleMessageException(new UnauthorisedActionException("Token is not valid for this game."), ALICE,
                buildFrame("/app/another-room/claim", "{}"));

        assertThat(readDestination(sent.getFirst())).isEqualTo("/user/" + ALICE.getName() + "/queue/private");
        JsonNode feedback = readPayload(sent.getFirst());
        assertThat(feedback.path("type").asString()).isEqualTo("PLAYER_NOTIFICATION");
        assertThat(feedback.path("message").asString()).isEqualTo("Token is not valid for this game.");
    }

    @Test
    void givenUnexpectedFailureOnANonActionFrame_whenHandled_thenAGenericNoticeHidesTheDetails() {
        handler.handleMessageException(new IllegalStateException("db password=hunter2 at Pool.java:42"), ALICE,
                buildFrame("/app/room-1/claim", "{}"));

        JsonNode feedback = readPayload(sent.getFirst());
        assertThat(feedback.path("type").asString()).isEqualTo("PLAYER_NOTIFICATION");
        assertThat(feedback.path("message").asString()).isEqualTo("Request failed. Please try again.");
    }

    @ParameterizedTest
    @CsvSource({"/app/room-1/ready, READY", "/app/room-1/unready, UNREADY"})
    void givenStoreFailureOnAReadinessFrame_whenHandled_thenTheReadinessFallbackHidesTheDetails(String destination,
            String action) {
        handler.handleMessageException(new PersistenceException("WAL /data/rooms/room-1.wal is corrupt"), ALICE,
                buildFrame(destination, "{}"));

        JsonNode feedback = readPayload(sent.getFirst());
        assertThat(feedback.path("type").asString()).isEqualTo("ACTION_ERROR");
        assertThat(feedback.path("code").asString()).isEqualTo("ACTION_REJECTED");
        assertThat(feedback.path("action").asString()).isEqualTo(action);
        assertThat(feedback.path("message").asString()).isEqualTo("Could not update readiness. Please try again.");
    }

    @Test
    void givenFeedbackLongerThanANotice_whenAnActionFrameFails_thenTheWholeMessageIsSent() {
        String longMessage = "Raises must be at least the size of the last raise, so enter 40 chips or more to raise.";
        handler.handleMessageException(new InvalidActionRequestException("refused", "MIN_RAISE", longMessage), ALICE,
                buildFrame("/app/room-1/action", "{\"action\":\"RAISE\",\"amount\":25}"));

        JsonNode feedback = readPayload(sent.getFirst());
        assertThat(longMessage).hasSizeGreaterThan(80);
        assertThat(feedback.path("code").asString()).isEqualTo("MIN_RAISE");
        assertThat(feedback.path("action").asString()).isEqualTo("RAISE");
        assertThat(feedback.path("message").asString()).isEqualTo(longMessage);
    }

    private SimpMessagingTemplate buildTemplate() {
        SimpMessagingTemplate template = new SimpMessagingTemplate((message, timeout) -> sent.add(message));
        template.setMessageConverter(new JacksonJsonMessageConverter());
        return template;
    }

    private static Message<byte[]> buildFrame(String destination, String json) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        accessor.setUser(ALICE);
        return MessageBuilder.createMessage(json.getBytes(StandardCharsets.UTF_8), accessor.getMessageHeaders());
    }

    private static String readDestination(Message<?> message) {
        return SimpMessageHeaderAccessor.getDestination(message.getHeaders());
    }

    private JsonNode readPayload(Message<?> message) {
        return objectMapper.readTree((byte[]) message.getPayload());
    }
}
