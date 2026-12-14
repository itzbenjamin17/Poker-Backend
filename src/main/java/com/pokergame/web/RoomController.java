package com.pokergame.web;

import com.pokergame.room.RejectionCode;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.StartGame;
import com.pokergame.room.RoomSettings;
import com.pokergame.runtime.CreatedRoom;
import com.pokergame.runtime.Joined;
import com.pokergame.runtime.Result;
import com.pokergame.runtime.RoomService;
import com.pokergame.views.PublicGameStateResponse;
import com.pokergame.views.RoomDataResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The room routes: create and join (which issue tokens), leave, start the game, and read the lobby. Each turns the
 * request into one {@link RoomService} call and its result into today's response.
 */
@RestController
@RequestMapping("/api/room")
public class RoomController {
    private static final Logger logger = LoggerFactory.getLogger(RoomController.class);
    private static final String WRONG_ROOM = "Token is not valid for this room.";

    private final RoomService roomService;
    private final JwtService jwtService;
    private final RateLimitService rateLimitService;
    private final PasswordEncoder passwordEncoder;
    private final boolean trustProxy;

    public RoomController(RoomService roomService, JwtService jwtService, RateLimitService rateLimitService,
            PasswordEncoder passwordEncoder, @Value("${poker.security.trust-proxy:false}") boolean trustProxy) {
        this.roomService = roomService;
        this.jwtService = jwtService;
        this.rateLimitService = rateLimitService;
        this.passwordEncoder = passwordEncoder;
        this.trustProxy = trustProxy;
    }

    /**
     * Creates a lobby hosted by the caller and returns the host's token.
     *
     * @throws ErrorResponseException for a taken room name or settings that break a game rule (400)
     */
    @PostMapping("/create")
    public ResponseEntity<TokenResponse> createRoom(@Valid @RequestBody CreateRoomRequest createRequest) {
        logger.info("Creating a room: {}", createRequest);
        // Bean Validation has already refused control, format and HTML characters; only the spaces go.
        String roomName = createRequest.roomName().trim();
        String hostName = createRequest.playerName().trim();
        Optional<String> passwordHash = createRequest.hasPassword()
                ? Optional.of(passwordEncoder.encode(createRequest.password()))
                : Optional.empty();
        RoomSettings settings = new RoomSettings(roomName, createRequest.maxPlayers(), createRequest.smallBlind(),
                createRequest.bigBlind(), createRequest.buyIn(), passwordHash);
        switch (roomService.create(settings, hostName)) {
            case Result.Refused<CreatedRoom> refused -> throw RefusalResponses.toException(refused);
            case Result.Ok<CreatedRoom> ok -> {
                CreatedRoom created = ok.value();
                String token = jwtService.generateToken(hostName, created.roomId(), created.hostMembershipId());
                return ResponseEntity.ok(new TokenResponse(token, created.roomId(), hostName));
            }
        }
    }

    /**
     * Joins the lobby with this name and returns the player's token. The password is checked without the room lock.
     * Wrong passwords are counted per client IP and room; once that allowance is spent, every attempt on the room
     * waits until it refills.
     *
     * @throws ErrorResponseException when no open room has the name (404) or the room refuses the join (400)
     * @throws TooManyRequestsException when this client has used up its wrong-password allowance for the room
     */
    @PostMapping("/join")
    public ResponseEntity<TokenResponse> joinRoom(@Valid @RequestBody JoinRoomRequest joinRequest,
            HttpServletRequest request) {
        logger.info("Player {} asks to join room {}", joinRequest.playerName(), joinRequest.roomName());
        String roomName = joinRequest.roomName().trim();
        String playerName = joinRequest.playerName().trim();
        Optional<String> roomId = roomService.findRoomId(roomName);
        if (roomId.isEmpty()) {
            Result.Refused<Joined> noRoom = new Result.Refused<>(RejectionCode.ROOM_NOT_FOUND, "Room not found");
            throw RefusalResponses.toJoinException(noRoom);
        }
        String clientIp = SecurityUtils.getClientIp(request, trustProxy);
        RateLimitService.Decision attempt = rateLimitService.checkJoinPasswordAttempt(clientIp, roomId.get());
        if (!attempt.allowed()) {
            throw new TooManyRequestsException(RateLimitService.tooManyRequestsMessage(attempt.retryAfterSeconds()),
                    attempt.retryAfterSeconds());
        }
        Optional<String> passwordHash = switch (roomService.findPasswordHash(roomId.get())) {
            case Result.Refused<Optional<String>> refused -> throw RefusalResponses.toJoinException(refused);
            case Result.Ok<Optional<String>> ok -> ok.value();
        };
        String rawPassword = joinRequest.password();
        boolean passwordMatched = passwordHash.isEmpty()
                || rawPassword != null && passwordEncoder.matches(rawPassword, passwordHash.get());
        switch (roomService.join(roomId.get(), playerName, passwordMatched)) {
            case Result.Refused<Joined> refused -> {
                if (refused.code() == RejectionCode.WRONG_PASSWORD) {
                    rateLimitService.recordFailedJoinPassword(clientIp, roomId.get());
                }
                throw RefusalResponses.toJoinException(refused);
            }
            case Result.Ok<Joined> ok -> {
                String token = jwtService.generateToken(playerName, roomId.get(), ok.value().membershipId());
                logger.info("Player {} joined room {}", playerName, roomId.get());
                return ResponseEntity.ok(new TokenResponse(token, roomId.get(), playerName));
            }
        }
    }

    /** Leaves the room; a host leaving a lobby closes it. */
    @PostMapping("/{roomId}/leave")
    public ResponseEntity<Void> leaveRoom(@PathVariable String roomId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(roomId, WRONG_ROOM);
        Result<Optional<PublicGameStateResponse>> result = roomService.submit(roomId, playerPrincipal.toCaller(),
                new LeaveRoom(playerPrincipal.playerName()));
        if (result instanceof Result.Refused<Optional<PublicGameStateResponse>> refused) {
            throw RefusalResponses.toException(refused);
        }
        return ResponseEntity.noContent().build();
    }

    /** Returns the lobby data of the caller's room. */
    @GetMapping("/{roomId}")
    public ResponseEntity<RoomDataResponse> getRoomInfo(@PathVariable String roomId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(roomId, WRONG_ROOM);
        return switch (roomService.readRoom(roomId, playerPrincipal.toCaller())) {
            case Result.Refused<RoomDataResponse> refused -> throw RefusalResponses.toException(refused);
            case Result.Ok<RoomDataResponse> ok -> ResponseEntity.ok(ok.value());
        };
    }

    /** Starts the game; only the host may. */
    @PostMapping("/{roomId}/start-game")
    public ResponseEntity<Void> startGame(@PathVariable String roomId,
            @AuthenticationPrincipal PlayerPrincipal playerPrincipal) {
        playerPrincipal.assertBoundTo(roomId, WRONG_ROOM);
        Result<Optional<PublicGameStateResponse>> result = roomService.submit(roomId, playerPrincipal.toCaller(),
                new StartGame(playerPrincipal.playerName()));
        if (result instanceof Result.Refused<Optional<PublicGameStateResponse>> refused) {
            throw RefusalResponses.toException(refused);
        }
        logger.info("Game started");
        return ResponseEntity.noContent().build();
    }
}
