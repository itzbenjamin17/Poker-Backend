package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.runtime.Broadcasts;
import com.pokergame.runtime.Caller;
import com.pokergame.testutil.MutableClock;
import com.pokergame.views.PrivatePlayerState;
import com.pokergame.web.RateLimitService;
import java.nio.charset.StandardCharsets;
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
    private final RateLimitService rateLimitService = new RateLimitService(true, new MutableClock(1_700_000_000_000L));
    private final StompRoomPublisher publisher = new StompRoomPublisher(buildTemplate(), rateLimitService);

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

    @Test
    void givenNoticeForAMembership_whenSent_thenItGoesToThatMembershipsPrivateQueue() {
        publisher.send(noBroadcasts(), List.of(new PlayerNotice("alice", "membership-2", "Your turn was skipped.")));

        assertThat(sent).extracting(message -> SimpMessageHeaderAccessor.getDestination(message.getHeaders()))
                .containsExactly("/user/alice:room-1:membership-2/queue/private");
        assertThat(new String((byte[]) sent.getFirst().getPayload(), StandardCharsets.UTF_8))
                .contains("PLAYER_NOTIFICATION", "Your turn was skipped.");
    }

    @Test
    void givenPlayerOverTheirFrameLimit_whenTheirMembershipEnds_thenTheirAllowanceStartsAfresh() {
        spendAllowance("alice", "room-1");
        spendAllowance("bob", "room-1");

        publisher.send(noBroadcasts(), List.of(new MembershipEnded("alice", "membership-1")));

        assertThat(rateLimitService.tryConsumeWs("alice", "room-1")).isTrue();
        assertThat(rateLimitService.tryConsumeWs("bob", "room-1")).isFalse();
    }

    @Test
    void givenPlayersOverTheirFrameLimit_whenTheRoomCloses_thenEveryAllowanceInThatRoomStartsAfresh() {
        spendAllowance("alice", "room-1");
        spendAllowance("bob", "room-1");
        spendAllowance("alice", "room-2");

        publisher.send(noBroadcasts(), List.of(new RoomClosed(Optional.empty())));

        assertThat(rateLimitService.tryConsumeWs("alice", "room-1")).isTrue();
        assertThat(rateLimitService.tryConsumeWs("bob", "room-1")).isTrue();
        assertThat(rateLimitService.tryConsumeWs("alice", "room-2")).isFalse();
        assertThat(sent).isEmpty();
    }

    private void spendAllowance(String playerName, String roomId) {
        while (rateLimitService.tryConsumeWs(playerName, roomId)) {
            // Spends one frame each time round.
        }
    }

    private static Broadcasts noBroadcasts() {
        return new Broadcasts("room-1", Optional.empty(), Optional.empty(), List.of());
    }

    private SimpMessagingTemplate buildTemplate() {
        SimpMessagingTemplate template = new SimpMessagingTemplate((message, timeout) -> sent.add(message));
        template.setMessageConverter(new JacksonJsonMessageConverter());
        return template;
    }
}
