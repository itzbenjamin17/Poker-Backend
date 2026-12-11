package com.pokergame.views;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pokergame.room.GamePhase;
import com.pokergame.room.HandRank;
import com.pokergame.room.PlayerAction;
import com.pokergame.room.ReadyGateState;
import java.util.List;

/**
 * Public snapshot of a poker game: the live hand, a settled hand, or the final result of a finished game.
 *
 * @param uncalledAmount                chips eligible only to a single player
 * @param currentPlayerName             current acting player's display name, or {@code null}
 * @param currentPlayerId               current acting player's id (their name), or {@code null}
 * @param winningsPerPlayer             equal chip award per winner when all winners won the same amount
 * @param claimWinAvailable             whether an immediate disconnect win claim is available
 * @param handSettled                   whether the current hand has been paid out
 * @param carryOverAmount               unresolved chip amount carried to a later hand
 * @param minimumBetAmount              minimum incremental bet, or {@code null} when no actor can bet
 * @param minimumRaiseAmount            minimum incremental full raise, or {@code null} when no actor can raise
 * @param stateRevision                 increases within a hand and restarts at 1 for each new hand
 * @param turnDeadlineEpochMs           absolute deadline for the current turn, or {@code null}
 * @param inactivityDeadlineEpochMs     deadline for game inactivity abandonment, or {@code null}
 * @param gameEnd                       final match summary once the game is over, otherwise {@code null}
 */
public record PublicGameStateResponse(
        int maxPlayers,
        int pot,
        List<Integer> pots,
        Integer uncalledAmount,
        GamePhase phase,
        int currentBet,
        List<String> communityCards,
        List<PlayerState> players,
        String currentPlayerName,
        String currentPlayerId,
        List<String> winners,
        Integer winningsPerPlayer,
        Boolean isAutoAdvancing,
        String autoAdvanceMessage,
        Boolean isReadyCountdownActive,
        Long readyCountdownDeadlineEpochMs,
        Boolean claimWinAvailable,
        String claimWinPlayerName,
        Boolean handSettled,
        Integer carryOverAmount,
        List<PlayerAction> legalActions,
        Integer minimumBetAmount,
        Integer minimumRaiseAmount,
        long handNumber,
        ReadyGateState readyGateState,
        long serverTimeEpochMs,
        long stateRevision,
        Long turnDeadlineEpochMs,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long inactivityDeadlineEpochMs,
        @JsonInclude(JsonInclude.Include.NON_NULL) GameEnd gameEnd) {

    /** Copies the lists. */
    public PublicGameStateResponse {
        pots = pots == null ? null : List.copyOf(pots);
        communityCards = communityCards == null ? null : List.copyOf(communityCards);
        players = players == null ? null : List.copyOf(players);
        winners = winners == null ? null : List.copyOf(winners);
        legalActions = legalActions == null ? null : List.copyOf(legalActions);
    }

    /**
     * Public state of one seated player.
     *
     * @param id         the player's id, which is their name
     * @param status     {@code OUT}, {@code FOLDED}, {@code DISCONNECTED}, {@code ALL_IN} or {@code ACTIVE}
     * @param handRank   evaluated hand rank once the hand is settled, or {@code null}
     * @param holeCards  hole cards as compact card strings, shown only at a contested showdown, or {@code null}
     */
    public record PlayerState(
            String id,
            String name,
            int chips,
            int currentBet,
            String status,
            boolean isAllIn,
            boolean isCurrentPlayer,
            boolean hasFolded,
            boolean isSmallBlind,
            boolean isBigBlind,
            boolean isDealer,
            HandRank handRank,
            List<String> bestHand,
            Boolean isWinner,
            Integer chipsWon,
            List<String> holeCards,
            Long disconnectDeadlineEpochMs,
            Boolean isReadyForNextHand) {

        /** Copies the card lists. */
        public PlayerState {
            bestHand = bestHand == null ? null : List.copyOf(bestHand);
            holeCards = holeCards == null ? null : List.copyOf(holeCards);
        }
    }

    /**
     * Final match summary.
     *
     * @param winner      winning player's name, or {@code null} when abandoned
     * @param winnerChips winner's final chip stack, or {@code null} when abandoned
     * @param reason      the game end reason name, or {@code null}
     */
    public record GameEnd(
            String winner,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer winnerChips,
            boolean isForfeit,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean abandoned,
            @JsonInclude(JsonInclude.Include.NON_NULL) String reason,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> forfeitedPlayers,
            String message) {

        /** Copies the forfeited players. */
        public GameEnd {
            forfeitedPlayers = forfeitedPlayers == null ? null : List.copyOf(forfeitedPlayers);
        }
    }
}
