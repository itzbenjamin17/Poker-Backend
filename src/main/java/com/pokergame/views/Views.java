package com.pokergame.views;

import static java.util.Objects.requireNonNull;

import com.pokergame.room.Card;
import com.pokergame.room.ClosedReason;
import com.pokergame.room.Game;
import com.pokergame.room.GameEnd;
import com.pokergame.room.HandPayout;
import com.pokergame.room.LobbyPhase;
import com.pokergame.room.Member;
import com.pokergame.room.Player;
import com.pokergame.room.ReadyGateState;
import com.pokergame.room.Room;
import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventKey;
import com.pokergame.room.ScheduledEventType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pure projections of a {@link Room} and the current time into the JSON the frontend reads. They change no state
 * and send nothing; the runtime decides when to build and send them.
 *
 * <p>Nothing here repeats a betting rule: legal actions, the minimum raise and claim-win eligibility come from
 * the room's own queries. The deck is never read.
 */
public final class Views {

    /** Status banner shown while an all-in hand is dealt out on its own. */
    static final String AUTO_ADVANCE_MESSAGE = "All in: dealing the remaining cards...";

    private Views() {
    }

    /**
     * Builds the public table state of the room's game: the live hand, a settled hand, or the final result of a
     * finished game (the review).
     *
     * <p>Hole cards are shown only for a contested showdown, and only for players still in the hand.
     *
     * @throws IllegalArgumentException if the room has no game yet
     */
    public static PublicGameStateResponse publicView(Room room, Instant now) {
        requireNonNull(now, "now must not be null");
        Game game = requireGame(room);
        Optional<GameEnd> end = game.gameEnd();
        boolean abandoned = end.map(GameEnd::abandoned).orElse(false);
        // An abandoned game keeps the payout of an earlier hand, which is not part of its result.
        Optional<HandPayout> payout = abandoned ? Optional.empty() : game.lastHandPayout();
        // The room clears the turn whenever nobody may act, so the current player is the actor.
        Optional<Player> actor = game.currentPlayer();
        String actorName = actor.map(Player::name).orElse(null);
        boolean autoAdvancing = room.autoAdvancing();
        boolean countingDown = game.readyGate() == ReadyGateState.COUNTING_DOWN;
        Optional<String> claimWinPlayer = game.players().stream()
                .map(Player::name)
                .filter(room::claimWinEligible)
                .findFirst();

        List<PublicGameStateResponse.PlayerState> players = game.players().stream()
                .map(player -> buildPlayerState(room, game, player, actor, end, payout))
                .toList();

        return new PublicGameStateResponse(
                room.config().settings().maxPlayers(),
                game.pot(),
                game.potBreakdown(),
                game.uncalledAmount(),
                game.phase(),
                game.betting().currentHighestBet(),
                formatCards(game.communityCards()),
                players,
                actorName,
                actorName,
                findWinnerNames(game, end, payout),
                end.isPresent() ? null : payout.flatMap(Views::findEqualAward).orElse(null),
                autoAdvancing,
                autoAdvancing ? AUTO_ADVANCE_MESSAGE : null,
                countingDown,
                countingDown ? findEventTime(room, ScheduledEventType.READY_TIMEOUT) : null,
                claimWinPlayer.isPresent(),
                claimWinPlayer.orElse(null),
                game.handSettled(),
                end.isPresent() ? null : payout.map(HandPayout::remainder).orElse(null),
                actor.map(player -> room.legalActions(player.name())).orElse(List.of()),
                actor.map(player -> room.config().settings().bigBlind()).orElse(null),
                actor.map(player -> room.minRaise(player.name())).orElse(null),
                game.handNumber(),
                game.readyGate(),
                now.toEpochMilli(),
                game.stateRevision(),
                actor.map(player -> findEventTime(room, ScheduledEventType.TURN_TIMEOUT))
                        .orElse(null),
                findEventTime(room, ScheduledEventType.GAME_INACTIVITY),
                end.map(Views::buildGameEnd).orElse(null));
    }

    /**
     * Builds one player's private state: their own hole cards and nothing else.
     *
     * @throws IllegalArgumentException if the room has no game yet or the player is not in it
     */
    public static PrivatePlayerState privateView(Room room, String playerName) {
        requireNonNull(playerName, "playerName must not be null");
        Game game = requireGame(room);
        Player player = game.player(playerName)
                .orElseThrow(() -> new IllegalArgumentException("Player is not in the game."));
        return new PrivatePlayerState(player.name(), game.handNumber(), formatCards(player.holeCards()));
    }

    /** Builds the lobby data of an open room. */
    public static RoomDataResponse roomView(Room room, Instant now) {
        return buildRoomData(room, now, null);
    }

    /** Builds the lobby data sent to a room that has just closed, with the reason it closed. */
    public static RoomDataResponse roomView(Room room, Instant now, ClosedReason closedReason) {
        requireNonNull(closedReason, "closedReason must not be null");
        return buildRoomData(room, now, closedReason.name());
    }

    private static RoomDataResponse buildRoomData(Room room, Instant now, String closedReason) {
        requireNonNull(room, "room must not be null");
        requireNonNull(now, "now must not be null");
        List<RoomDataResponse.RoomPlayer> players = room.members().stream()
                .map(member -> new RoomDataResponse.RoomPlayer(member.name(), member.name().equals(room.host())))
                .toList();
        Long inactivityDeadline = room.phase() == LobbyPhase.LOBBY
                ? findEventTime(room, ScheduledEventType.LOBBY_INACTIVITY)
                : findEventTime(room, ScheduledEventType.GAME_INACTIVITY);
        return new RoomDataResponse(
                room.roomId(),
                room.config().settings().roomName(),
                room.config().settings().maxPlayers(),
                room.config().settings().buyIn(),
                room.config().settings().smallBlind(),
                room.config().settings().bigBlind(),
                players,
                room.canStartGame(),
                room.phase() != LobbyPhase.LOBBY,
                room.phase() == LobbyPhase.FINISHED,
                inactivityDeadline,
                now.toEpochMilli(),
                closedReason);
    }

    private static Game requireGame(Room room) {
        requireNonNull(room, "room must not be null");
        return room.game().orElseThrow(() -> new IllegalArgumentException("The room has no game yet."));
    }

    private static PublicGameStateResponse.PlayerState buildPlayerState(Room room, Game game, Player player,
            Optional<Player> actor, Optional<GameEnd> end, Optional<HandPayout> payout) {
        boolean abandoned = end.map(GameEnd::abandoned).orElse(false);
        boolean inHand = player.inHand();
        boolean showResults = !abandoned && (end.isPresent() || payout.map(p -> !p.winners().isEmpty()).orElse(false));
        boolean revealCards = payout.map(HandPayout::wentToShowdown).orElse(false) && inHand;
        Boolean winner = end.isPresent()
                ? end.get().winner().map(player.name()::equals).orElse(false)
                : payout.map(p -> p.winners().contains(player.name())).orElse(null);
        Integer chipsWon = end.isPresent() ? null : payout.map(p -> p.potWinnings().getOrDefault(player.name(), 0))
                .orElse(null);
        return new PublicGameStateResponse.PlayerState(
                player.name(),
                player.name(),
                player.chips(),
                player.currentBet(),
                resolveStatus(room, player),
                player.allIn(),
                actor.map(player::equals).orElse(false),
                player.folded(),
                game.seating().smallBlind().map(player.name()::equals).orElse(false),
                game.seating().bigBlind().map(player.name()::equals).orElse(false),
                game.seating().dealer().map(player.name()::equals).orElse(false),
                showResults && inHand ? player.handRank() : null,
                showResults && inHand ? formatCards(player.bestHand()) : (end.isPresent() ? List.of() : null),
                winner,
                chipsWon,
                revealCards ? formatCards(player.holeCards()) : null,
                findEventTime(room, ScheduledEventKey.disconnectGrace(player.name())),
                game.isReadyForNextHand(player.name()));
    }

    // A player who left the room but is still on the game's roster is not shown as disconnected.
    private static String resolveStatus(Room room, Player player) {
        if (player.out()) {
            return "OUT";
        }
        if (player.folded()) {
            return "FOLDED";
        }
        if (room.members().stream().anyMatch(member -> isDisconnected(member, player))) {
            return "DISCONNECTED";
        }
        return player.allIn() ? "ALL_IN" : "ACTIVE";
    }

    private static boolean isDisconnected(Member member, Player player) {
        return member.name().equals(player.name()) && !member.connected();
    }

    private static List<String> findWinnerNames(Game game, Optional<GameEnd> end, Optional<HandPayout> payout) {
        if (end.isPresent()) {
            return end.get().winner().map(List::of).orElse(List.of());
        }
        return payout.map(p -> game.players().stream()
                .map(Player::name)
                .filter(p.winners()::contains)
                .toList()).orElse(null);
    }

    // The award every winner got, or nothing when the winners were paid different amounts.
    private static Optional<Integer> findEqualAward(HandPayout payout) {
        Map<String, Integer> winnings = payout.potWinnings();
        List<Integer> awards = payout.winners().stream().map(name -> winnings.getOrDefault(name, 0)).distinct().toList();
        return awards.size() == 1 ? Optional.of(awards.getFirst()) : Optional.empty();
    }

    private static PublicGameStateResponse.GameEnd buildGameEnd(GameEnd end) {
        return new PublicGameStateResponse.GameEnd(
                end.winner().orElse(null),
                end.abandoned() ? null : end.winnerChips(),
                end.forfeit(),
                end.abandoned(),
                end.reason().map(Enum::name).orElse(null),
                end.forfeitedPlayers().isEmpty() ? null : end.forfeitedPlayers(),
                end.message());
    }

    private static Long findEventTime(Room room, ScheduledEventType type) {
        return findEventTime(room, ScheduledEventKey.of(type));
    }

    private static Long findEventTime(Room room, ScheduledEventKey key) {
        ScheduledEvent event = room.scheduledEvents().get(key);
        return event == null ? null : event.at().toEpochMilli();
    }

    private static List<String> formatCards(List<Card> cards) {
        return cards.stream().map(Views::formatCard).toList();
    }

    // The compact code the frontend reads: rank then the first letter of the suit, such as "AS" or "10D".
    private static String formatCard(Card card) {
        String rank = switch (card.rank()) {
            case JACK -> "J";
            case QUEEN -> "Q";
            case KING -> "K";
            case ACE -> "A";
            default -> String.valueOf(card.rank().getValue());
        };
        return rank + card.suit().name().charAt(0);
    }
}
