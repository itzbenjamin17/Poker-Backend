package com.pokergame.room;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import com.pokergame.room.RoomCommand.StartGame;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Joining and leaving a room, and starting the game. */
final class LobbyRules {

    private LobbyRules() {
    }

    /** Adds a player to the lobby; their disconnect grace runs until they open a WebSocket. */
    static Outcome join(Room room, JoinRoom command, Instant now, RoomTimings timings) {
        Optional<Rejected> refusal = room.findJoinRefusal();
        if (refusal.isPresent()) {
            return refusal.get();
        }
        if (room.config().settings().passwordHash().isPresent() && !command.passwordMatched()) {
            return new Rejected(RejectionCode.WRONG_PASSWORD, "Invalid password");
        }
        if (room.members().size() >= room.config().settings().maxPlayers()) {
            return new Rejected(RejectionCode.ROOM_FULL, "Room is full");
        }
        String wanted = command.playerName().toLowerCase(Locale.ROOT);
        if (room.members().stream().anyMatch(member -> member.name().toLowerCase(Locale.ROOT).equals(wanted))) {
            return new Rejected(RejectionCode.NAME_TAKEN, "Player name already taken");
        }
        Room joined = room.addMember(command.playerName(), command.membershipId(), now, timings);
        return new Applied(joined.restartLobbyInactivity(now, timings), List.of());
    }

    /** Lets the host start the game for everyone in the lobby and deals the first hand. */
    static Outcome startGame(Room room, StartGame command, Instant now, Deck freshDeck, RoomTimings timings) {
        if (!room.host().equals(command.playerName())) {
            return new Rejected(RejectionCode.NOT_HOST,
                    "Only the room host can start the game. Please ask the host to start.");
        }
        if (room.phase() != LobbyPhase.LOBBY) {
            return new Rejected(RejectionCode.GAME_ALREADY_STARTED, "Game has already started for this room.");
        }
        if (room.members().size() < RoomConfig.MIN_PLAYERS) {
            return new Rejected(RejectionCode.NOT_ENOUGH_PLAYERS,
                    "Need at least 2 players to start game. Please wait for more players to join.");
        }
        Room started = room.startGame(freshDeck, now, timings);
        return new Applied(GameFlow.dealFirstHand(started, freshDeck, now, timings), List.of());
    }

    /**
     * Takes a player out of the room. The host leaving the lobby closes it; leaving a game may end it by forfeit,
     * and leaving a game past its inactivity deadline abandons it first.
     */
    static Outcome leave(Room room, LeaveRoom command, Instant now, Deck freshDeck, RoomTimings timings) {
        Optional<Member> leaving = room.findMember(command.playerName());
        if (leaving.isEmpty()) {
            return new Applied(room, List.of());
        }
        List<String> names = List.of(leaving.get().name());
        if (room.phase() == LobbyPhase.LOBBY) {
            return leaveLobby(room, leaving.get(), now, timings);
        }
        if (room.phase() == LobbyPhase.FINISHED) {
            return GameFlow.removeMembersOrCloseRoom(room, names);
        }
        if (room.hasGameExpired(now)) {
            return GameFlow.removeMembersOrCloseRoom(GameFlow.abandonGame(room, now, timings), names);
        }
        return GameFlow.removePlayers(room, names, ForfeitReason.PLAYER_LEFT, now, freshDeck, timings);
    }

    /** Takes a lobby member out when their disconnect grace has run out. */
    static Outcome onGraceExpired(Room room, String playerName, Instant now, RoomTimings timings) {
        return leaveLobby(room, room.findMember(playerName).orElseThrow(), now, timings);
    }

    // The host leaving closes the lobby; anyone else leaving gives it a fresh inactivity deadline.
    private static Outcome leaveLobby(Room room, Member leaving, Instant now, RoomTimings timings) {
        if (room.host().equals(leaving.name())) {
            return room.closeRoom(Optional.of(ClosedReason.HOST_LEFT));
        }
        return new Applied(room.removeFromLobby(leaving, now, timings),
                List.of(new MembershipEnded(leaving.name(), leaving.membershipId())));
    }
}
