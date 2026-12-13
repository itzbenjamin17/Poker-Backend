package com.pokergame.web.socket;

import com.pokergame.runtime.Caller;
import com.pokergame.runtime.MdcUtils;
import com.pokergame.runtime.MdcUtils.MdcScope;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.web.PlayerPrincipal;
import com.pokergame.web.SecurityUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * Tells the runtime when a player's STOMP session opens and closes, and closes a session whose connect the runtime
 * refuses. A session's disconnect can arrive before its connect when the socket dies right after {@code CONNECT};
 * that connect is then skipped, so the player keeps the grace already running and nothing is sent.
 */
@Component
public class WebSocketEventListener {
    private static final Logger logger = LoggerFactory.getLogger(WebSocketEventListener.class);
    // How long a disconnect seen before its connect is remembered; a late connect comes within moments.
    private static final Duration EARLY_DISCONNECT_MEMORY = Duration.ofMinutes(1);

    private final RoomService roomService;
    private final MessageChannel clientOutboundChannel;
    private final Clock clock;

    // Session id to what is known about it, from its first event until its disconnect, or until a remembered early
    // disconnect has skipped its connect or expired. Each session's events are handled one at a time on its entry.
    private final ConcurrentMap<String, SessionEntry> sessions = new ConcurrentHashMap<>();

    /** @param clientOutboundChannel where a refused session's closing {@code ERROR} frame goes */
    public WebSocketEventListener(RoomService roomService,
            @Qualifier("clientOutboundChannel") MessageChannel clientOutboundChannel, Clock clock) {
        this.roomService = roomService;
        this.clientOutboundChannel = clientOutboundChannel;
        this.clock = clock;
    }

    /** Counts the session with the runtime, unless its disconnect already arrived; closes it if refused. */
    @EventListener
    public void handleSessionConnect(SessionConnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        PlayerPrincipal principal = SecurityUtils.getPlayerOrNull(accessor.getUser());
        if (principal == null || sessionId == null) {
            logger.warn("Ignored a WebSocket connect with no player or session");
            return;
        }
        Caller.Player caller = principal.toCaller();
        try (MdcScope _ = MdcUtils.setContext(caller.roomId(), caller.name(), sessionId)) {
            SessionEntry entry = sessions.computeIfAbsent(sessionId, _ -> new SessionEntry());
            synchronized (entry) {
                if (entry.disconnectedAt != null) {
                    // The socket is already gone: counting it now would leave the player connected with no grace.
                    sessions.remove(sessionId, entry);
                    logger.info("Skipped the connect of a session that had already disconnected");
                    return;
                }
                entry.caller = caller;
                Result<Void> connected = roomService.onSocketConnected(caller, sessionId);
                if (connected instanceof Result.Refused<Void> refused) {
                    logger.warn("Closing a WebSocket session the runtime refused: {}", refused.code());
                    closeSession(sessionId, refused.reason());
                }
            }
        }
    }

    /** Stops counting the session with the runtime; a disconnect before the connect is remembered instead. */
    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        if (sessionId == null) {
            return;
        }
        SessionEntry entry = sessions.computeIfAbsent(sessionId, _ -> new SessionEntry());
        synchronized (entry) {
            Caller.Player caller = entry.caller;
            if (caller == null) {
                // The runtime never counted this session, so there is nothing to tell it.
                PlayerPrincipal principal = SecurityUtils.getPlayerOrNull(event.getUser());
                try (MdcScope _ = principal == null
                        ? MdcUtils.setContext(null, null, sessionId)
                        : MdcUtils.setContext(principal.roomId(), principal.playerName(), sessionId)) {
                    entry.disconnectedAt = clock.instant();
                    forgetExpiredEarlyDisconnects();
                    logger.info("Remembered a disconnect that arrived before its connect");
                }
                return;
            }
            sessions.remove(sessionId, entry);
            try (MdcScope _ = MdcUtils.setContext(caller.roomId(), caller.name(), sessionId)) {
                roomService.onSocketDisconnected(caller, sessionId);
            }
        }
    }

    // Keeps the memory of early disconnects bounded: one whose connect never came is forgotten after a while.
    private void forgetExpiredEarlyDisconnects() {
        Instant cutoff = clock.instant().minus(EARLY_DISCONNECT_MEMORY);
        sessions.values().removeIf(entry -> entry.disconnectedAt != null && entry.disconnectedAt.isBefore(cutoff));
    }

    // Sends an ERROR frame; Spring closes the session after sending it.
    private void closeSession(String sessionId, String reason) {
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setSessionId(sessionId);
        error.setMessage(reason);
        clientOutboundChannel.send(MessageBuilder.createMessage(new byte[0], error.getMessageHeaders()));
    }

    // What is known about one session. The caller is read and written only while holding the entry's monitor;
    // disconnectedAt is also read by the expiry sweep, without it.
    private static final class SessionEntry {
        Caller.Player caller;
        volatile Instant disconnectedAt;
    }
}
