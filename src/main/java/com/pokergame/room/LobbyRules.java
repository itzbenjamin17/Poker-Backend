package com.pokergame.room;

import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Joining and leaving a room, and passing the host on. */
final class LobbyRules {

    private LobbyRules() {
    }

    /** Adds a player to the lobby; their disconnect grace runs until they open a WebSocket. */
    static Outcome join(Room room, JoinRoom command, Instant now, RoomTimings timings) {
        if (room.phase() != LobbyPhase.LOBBY) {
            return new Rejected(RejectionCode.GAME_ALREADY_STARTED, "Cannot join room. The game has already started.");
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
        List<Member> members = new ArrayList<>(room.members());
        members.add(new Member(command.playerName(), command.membershipId(), false));
        Room joined = room.withMembers(members)
                .withGraceStarted(command.playerName(), now.plus(timings.disconnectGracePeriod()));
        return new Applied(EndingRules.resetLobbyInactivity(joined, now, timings), List.of());
    }

    /**
     * Takes a player out of the room. The host leaving the lobby closes it; leaving a game may end it by forfeit,
     * and leaving a game past its inactivity deadline abandons it first.
     */
    static Outcome leave(Room room, LeaveRoom command, Instant now, Deck freshDeck, RoomTimings timings) {
        Optional<Member> leaving = room.member(command.playerName());
        if (leaving.isEmpty()) {
            return new Applied(room, List.of());
        }
        List<String> names = List.of(leaving.get().name());
        return switch (room.phase()) {
            case LOBBY -> leaveLobby(room, leaving.get(), now, timings);
            case IN_GAME -> EndingRules.hasGameExpired(room, now)
                    ? removeMembers(EndingRules.abandonGame(room, now, timings), names)
                    : DepartureRules.removePlayersFromGame(room, names, ForfeitReason.PLAYER_LEFT, now, freshDeck,
                            timings);
            case FINISHED -> removeMembers(room, names);
        };
    }

    /** Takes a member out of the lobby and gives it a fresh inactivity deadline; the host leaving closes it. */
    static Outcome leaveLobby(Room room, Member leaving, Instant now, RoomTimings timings) {
        if (room.host().equals(leaving.name())) {
            return EndingRules.closeRoom(room, Optional.of(ClosedReason.HOST_LEFT));
        }
        Room next = withoutMember(room, leaving.name()).withoutEvent(ScheduledEventKey.disconnectGrace(leaving.name()));
        return new Applied(EndingRules.resetLobbyInactivity(next, now, timings),
                List.of(new MembershipEnded(leaving.name(), leaving.membershipId())));
    }

    /**
     * Takes members out of a room whose game has started, passing the host on if they leave. A running game's
     * room closes once nobody is left; a finished room stays until its review cleanup.
     */
    static Applied removeMembers(Room room, List<String> names) {
        List<Member> leaving = room.members().stream().filter(member -> names.contains(member.name())).toList();
        boolean nobodyLeft = leaving.size() == room.members().size();
        if (nobodyLeft && room.phase() != LobbyPhase.FINISHED) {
            return EndingRules.closeRoom(room, Optional.of(ClosedReason.HOST_LEFT));
        }
        Room next = nobodyLeft ? room : room.withHost(selectNextHost(room, names));
        List<DomainEvent> events = new ArrayList<>();
        for (Member member : leaving) {
            next = withoutMember(next, member.name()).withoutEvent(ScheduledEventKey.disconnectGrace(member.name()));
            events.add(new MembershipEnded(member.name(), member.membershipId()));
        }
        return new Applied(next, events);
    }

    // The host stays if they are still here; otherwise the first remaining connected contender in join order
    // takes over, then the first contender, then the first member.
    private static String selectNextHost(Room room, List<String> departing) {
        List<Member> remaining = room.members().stream()
                .filter(member -> !departing.contains(member.name()))
                .toList();
        if (remaining.stream().anyMatch(member -> member.name().equals(room.host()))) {
            return room.host();
        }
        Game game = room.game().orElseThrow();
        return remaining.stream()
                .filter(member -> member.connected() && isContender(game, member))
                .findFirst()
                .or(() -> remaining.stream().filter(member -> isContender(game, member)).findFirst())
                .orElse(remaining.getFirst())
                .name();
    }

    private static boolean isContender(Game game, Member member) {
        return game.player(member.name()).filter(game::isContender).isPresent();
    }

    private static Room withoutMember(Room room, String playerName) {
        return room.withMembers(room.members().stream()
                .filter(member -> !member.name().equals(playerName))
                .toList());
    }
}
