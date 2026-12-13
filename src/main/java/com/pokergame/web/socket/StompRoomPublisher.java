package com.pokergame.web.socket;

import com.pokergame.room.DomainEvent;
import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.PlayerNotice;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.runtime.Broadcasts;
import com.pokergame.runtime.Caller;
import com.pokergame.runtime.RoomPublisher;
import com.pokergame.web.PlayerFeedbackResponse;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.RateLimitService;
import java.util.List;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Sends a room change over STOMP: the room view to {@code /room/{roomId}}, the public view to {@code /game/{gameId}}
 * and each private view to its player's {@code /user/queue/private}, routed by {@code playerName:roomId:membershipId}.
 * A notice goes to its player the same way. A membership that ends, or a room that closes, loses its STOMP
 * rate-limit buckets.
 */
@Component
public class StompRoomPublisher implements RoomPublisher {

    private final SimpMessagingTemplate messagingTemplate;
    private final RateLimitService rateLimitService;

    public StompRoomPublisher(SimpMessagingTemplate messagingTemplate, RateLimitService rateLimitService) {
        this.messagingTemplate = messagingTemplate;
        this.rateLimitService = rateLimitService;
    }

    @Override
    public void send(Broadcasts broadcasts, List<DomainEvent> events) {
        String roomId = broadcasts.roomId();
        if (broadcasts.roomData().isPresent()) {
            messagingTemplate.convertAndSend("/room/" + roomId, broadcasts.roomData().get());
        }
        if (broadcasts.publicState().isPresent()) {
            messagingTemplate.convertAndSend("/game/" + roomId, broadcasts.publicState().get());
        }
        for (Broadcasts.PrivateState privateState : broadcasts.privateStates()) {
            Caller.Player player = privateState.player();
            String user = new PlayerPrincipal(player.name(), player.roomId(), player.membershipId()).getName();
            messagingTemplate.convertAndSendToUser(user, GameMessageController.PRIVATE_QUEUE, privateState.state());
        }
        for (DomainEvent event : events) {
            switch (event) {
                case PlayerNotice notice -> messagingTemplate.convertAndSendToUser(
                        new PlayerPrincipal(notice.playerName(), roomId, notice.membershipId()).getName(),
                        GameMessageController.PRIVATE_QUEUE, PlayerFeedbackResponse.notice(notice.message()));
                case MembershipEnded ended -> rateLimitService.clearWsBucket(ended.playerName(), roomId);
                // The closing room view, when there is a reason, came in the broadcasts.
                case RoomClosed _ -> rateLimitService.clearWsBucketsOfRoom(roomId);
            }
        }
    }
}
