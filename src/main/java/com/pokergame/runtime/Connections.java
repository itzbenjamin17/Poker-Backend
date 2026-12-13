package com.pokergame.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The open WebSocket sessions of each membership, as session id sets, so the same session can never count twice and
 * an old membership's tabs never count for a new one. Call every method under the room lock of the room it names.
 */
final class Connections {

    // Shared by every room. A room's inner map and its sets are only touched under that room's lock.
    // maps room id -> membership -> session ids
    private final Map<String, Map<Caller.Player, Set<String>>> sessionsByRoom = new ConcurrentHashMap<>();

    /** Returns whether the membership has this session open. */
    boolean hasSession(Caller.Player membership, String sessionId) {
        return findSessions(membership).contains(sessionId);
    }

    /** Returns whether the membership has any session open. */
    boolean hasAnySession(Caller.Player membership) {
        return !findSessions(membership).isEmpty();
    }

    /** Counts the session as open for the membership. */
    void addSession(Caller.Player membership, String sessionId) {
        sessionsByRoom.computeIfAbsent(membership.roomId(), _ -> new HashMap<>())
                .computeIfAbsent(membership, _ -> new HashSet<>())
                .add(sessionId);
    }

    /** Stops counting the session for the membership. */
    void removeSession(Caller.Player membership, String sessionId) {
        Map<Caller.Player, Set<String>> room = sessionsByRoom.get(membership.roomId());
        if (room == null) {
            return;
        }
        Set<String> sessions = room.get(membership);
        if (sessions == null) {
            return;
        }
        sessions.remove(sessionId);
        if (sessions.isEmpty()) {
            room.remove(membership);
        }
        if (room.isEmpty()) {
            sessionsByRoom.remove(membership.roomId());
        }
    }

    /** Forgets every session of a membership that ended. */
    void forgetMembership(String roomId, String playerName, String membershipId) {
        Map<Caller.Player, Set<String>> room = sessionsByRoom.get(roomId);
        if (room == null) {
            return;
        }
        room.remove(new Caller.Player(playerName, roomId, membershipId));
        if (room.isEmpty()) {
            sessionsByRoom.remove(roomId);
        }
    }

    /** Forgets every session in a room that closed. */
    void forgetRoom(String roomId) {
        sessionsByRoom.remove(roomId);
    }

    private Set<String> findSessions(Caller.Player membership) {
        Map<Caller.Player, Set<String>> room = sessionsByRoom.get(membership.roomId());
        if (room == null) {
            return Set.of();
        }
        return room.getOrDefault(membership, Set.of());
    }
}
