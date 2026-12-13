package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.runtime.Broadcasts;
import com.pokergame.runtime.Caller;
import com.pokergame.testutil.MutableClock;
import com.pokergame.views.PrivatePlayerState;
import com.pokergame.web.RateLimitService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/** Runs {@link StompRoomPublisher} with a real messaging template whose sent messages are kept. */
@Tag("unit")
class StompRoomPublisherTest {

    private final List<Message<?>> sent = new ArrayList<>();
    private final StompRoomPublisher publisher = new StompRoomPublisher(buildTemplate(),
            new RateLimitService(true, new MutableClock(1_700_000_000_000L)));

    @Test
    void givenRejoinedPlayer_whenTheirPrivateStateIsSent_thenOnlyTheNewMembershipReceivesIt() {
        Caller.Player replacement = new Caller.Player("alice", "room-1", "new-membership");
        Broadcasts broadcasts = new Broadcasts("room-1", Optional.empty(), Optional.empty(),
                List.of(new Broadcasts.PrivateState(replacement,
                        new PrivatePlayerState("alice", 1, List.of("AS", "KD")))));

        publisher.send(broadcasts, List.of());

        assertThat(sent).extracting(message -> SimpMessageHeaderAccessor.getDestination(message.getHeaders()))
                .containsExactly("/user/alice:room-1:new-membership/queue/private");
    }

    private SimpMessagingTemplate buildTemplate() {
        SimpMessagingTemplate template = new SimpMessagingTemplate((message, timeout) -> sent.add(message));
        template.setMessageConverter(new JacksonJsonMessageConverter());
        return template;
    }
}
