package com.pokergame.room;

import com.pokergame.room.Outcome.Applied;
import com.pokergame.room.RoomCommand.ClaimWin;
import com.pokergame.room.RoomCommand.PlayerDisconnected;
import com.pokergame.room.RoomCommand.PlayerReconnected;
import com.pokergame.room.RoomCommand.ServerRestarted;
import com.pokergame.room.RoomCommand.TimerFired;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Players who disconnect, reconnect, forfeit or claim the win, and the room after a restart. */
final class DepartureRules {

    private DepartureRules() {
    }

    /** Lets the last connected player claim the win. */
    static Outcome claimWin(Room room, ClaimWin command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("claim-win");
    }

    /** Starts a player's disconnect grace when their last WebSocket closes. */
    static Outcome disconnect(Room room, PlayerDisconnected command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("disconnect");
    }

    /** Marks a player connected again; a ready gate waiting for players can then open. */
    static Outcome reconnect(Room room, PlayerReconnected command, Instant now, RoomTimings timings) {
        String name = command.playerName();
        Optional<Member> member = room.member(name);
        if (member.isEmpty() || member.get().connected()) {
            return new Applied(room, List.of());
        }
        Room connected = room.withMembers(room.members().stream()
                        .map(m -> m.name().equals(name) ? new Member(name, m.membershipId(), true) : m)
                        .toList())
                .withoutEvent(ScheduledEventKey.disconnectGrace(name));
        boolean gateCanOpen = connected.game()
                .filter(game -> game.readyGate() == ReadyGateState.WAITING_FOR_PLAYERS)
                .isPresent() && ReadyRules.readyEligibleCount(connected) >= 2;
        return new Applied(gateCanOpen ? ReadyRules.openReadyGate(connected, now, timings) : connected, List.of());
    }

    /** Marks everyone disconnected with a fresh grace after a restart. */
    static Outcome serverRestarted(Room room, ServerRestarted command, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("server restarted");
    }

    /** Removes a player whose disconnect grace ran out. */
    static Outcome onTimer(Room room, TimerFired fired, Instant now, RoomTimings timings) {
        throw new UnsupportedOperationException("disconnect grace");
    }
}
