package com.pokergame.room;

import com.pokergame.room.BettingRules.Moved;
import com.pokergame.room.DomainEvent.MembershipEnded;
import com.pokergame.room.DomainEvent.RoomClosed;
import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.Outcome.Rejected;
import com.pokergame.room.RoomCommand.JoinRoom;
import com.pokergame.room.RoomCommand.LeaveRoom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Joining and leaving a room, and passing the host on. */
final class LobbyRules {

    private LobbyRules() {
    }

    /** Adds a player to the lobby. */
    static Outcome join(Room room, JoinRoom command) {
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
        return new Applied(room.withMembers(members), List.of());
    }

    /** Takes a player out of the room; the host leaving the lobby closes it. */
    static Outcome leave(Room room, LeaveRoom command, Instant now, Deck freshDeck, RoomTimings timings) {
        Optional<Member> leaving = room.member(command.playerName());
        if (leaving.isEmpty()) {
            return new Applied(room, List.of());
        }
        return switch (room.phase()) {
            case LOBBY -> leaveLobby(room, leaving.get());
            case IN_GAME -> leaveGame(room, leaving.get(), now, freshDeck, timings);
            case FINISHED -> throw new UnsupportedOperationException("leaving a finished room");
        };
    }

    // The host leaving closes the whole room, so its members and host stay as they were and only its timers
    // stop.
    private static Outcome leaveLobby(Room room, Member leaving) {
        if (room.host().equals(leaving.name())) {
            return new Applied(room.withScheduledEvents(Map.of()),
                    List.of(new RoomClosed(Optional.of(ClosedReason.HOST_LEFT))));
        }
        Room next = withoutMember(room, leaving.name()).withoutEvent(ScheduledEventKey.disconnectGrace(leaving.name()));
        return new Applied(next, List.of(new MembershipEnded(leaving.name(), leaving.membershipId())));
    }

    private static Outcome leaveGame(Room room, Member leaving, Instant now, Deck freshDeck, RoomTimings timings) {
        Game game = room.game().orElseThrow();
        if (game.handSettled() && game.gameDecided()) {
            throw new UnsupportedOperationException("leaving a decided game");
        }
        Optional<Player> seated = game.player(leaving.name());
        if (seated.isPresent() && game.isContender(seated.get()) && game.countContenders() - 1 <= 1) {
            throw new UnsupportedOperationException("forfeit on leaving");
        }
        Room next = withoutMember(room, leaving.name())
                .withHost(selectNextHost(room, game, leaving.name()))
                .withoutEvent(ScheduledEventKey.disconnectGrace(leaving.name()));
        if (seated.isPresent()) {
            Game left = BettingRules.withoutPlayer(game, leaving.name());
            next = next.withGame(left);
            if (left.phase() != GamePhase.SHOWDOWN) {
                Moved moved = BettingRules.afterRemoval(left);
                next = BettingRules.applyProgression(next.withGame(moved.game()), moved.progression(), now, timings);
            }
            next = ReadyRules.completeCountdownIfEveryoneReady(next, now, freshDeck, timings);
        }
        return new Applied(next, List.of(new MembershipEnded(leaving.name(), leaving.membershipId())));
    }

    // The host stays if they are still here; otherwise the first remaining connected contender in join order
    // takes over, then the first contender.
    private static String selectNextHost(Room room, Game game, String departing) {
        if (!room.host().equals(departing)) {
            return room.host();
        }
        List<Member> remaining = room.members().stream()
                .filter(member -> !member.name().equals(departing))
                .toList();
        return remaining.stream()
                .filter(member -> member.connected() && isContender(game, member))
                .findFirst()
                .or(() -> remaining.stream().filter(member -> isContender(game, member)).findFirst())
                .orElseThrow()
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
