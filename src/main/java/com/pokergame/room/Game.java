package com.pokergame.room;

import static java.util.Objects.requireNonNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The poker match inside a room, sharing the room's id. Its package-private methods are the named consequences
 * of poker events: each returns the new game, never decides what happens next, and takes no time.
 *
 * @param stateRevision 1 when a hand starts, plus 1 for every change to this record
 * @param gameEnd present once the game is over
 */
public record Game(
        long handNumber,
        long stateRevision,
        GamePhase phase,
        List<Player> players,
        Seating seating,
        Deck deck,
        List<Card> communityCards,
        int pot,
        int carryOverPot,
        Map<String, Integer> handContributions,
        BettingRound betting,
        ReadyGateState readyGate,
        Optional<HandPayout> lastHandPayout,
        boolean finalPotSettled,
        Optional<DisconnectedPause> disconnectedPause,
        Optional<GameEnd> gameEnd) {

    private static final int HOLE_CARDS = 2;
    private static final int FLOP_CARDS = 3;
    private static final String ABANDONED_MESSAGE = "Game abandoned due to inactivity.";

    /**
     * Copies the collections and checks that player names are unique ignoring case.
     *
     * @throws IllegalArgumentException if a number is out of range or two players share a name
     */
    public Game {
        if (handNumber < 1) {
            throw new IllegalArgumentException("handNumber must be at least 1.");
        }
        if (stateRevision < 1) {
            throw new IllegalArgumentException("stateRevision must be at least 1.");
        }
        requireNonNull(phase, "phase must not be null");
        requireNonNull(seating, "seating must not be null");
        requireNonNull(deck, "deck must not be null");
        requireNonNull(betting, "betting must not be null");
        requireNonNull(readyGate, "readyGate must not be null");
        requireNonNull(lastHandPayout, "lastHandPayout must not be null");
        requireNonNull(disconnectedPause, "disconnectedPause must not be null");
        requireNonNull(gameEnd, "gameEnd must not be null");
        if (pot < 0 || carryOverPot < 0) {
            throw new IllegalArgumentException("Pot amounts cannot be negative.");
        }
        players = List.copyOf(players);
        communityCards = List.copyOf(communityCards);
        handContributions = Map.copyOf(handContributions);
        Set<String> names = new HashSet<>();
        for (Player player : players) {
            if (!names.add(player.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate player in game: " + player.name());
            }
        }
    }

    /** Tells whether the game has ended. */
    public boolean gameOver() {
        return gameEnd.isPresent();
    }

    /** Returns the player with this exact name. */
    public Optional<Player> player(String name) {
        return players.stream().filter(player -> player.name().equals(name)).findFirst();
    }

    /** Returns the players still in the game (not out), in seat order. */
    public List<Player> activePlayers() {
        return players.stream().filter(player -> !player.out()).toList();
    }

    /** Returns the player whose turn it is. */
    public Optional<Player> currentPlayer() {
        return seating.currentPlayer().flatMap(this::player);
    }

    /** Tells whether the current hand has been paid out. */
    public boolean handSettled() {
        return lastHandPayout.isPresent();
    }

    /** Tells whether the settled hand was decided by comparing two or more hands. */
    public boolean wentToShowdown() {
        return lastHandPayout.map(HandPayout::wentToShowdown).orElse(false);
    }

    /** Returns the pot as players see it, main pot first; chips that will go back to a bettor are left out. */
    public List<Integer> potBreakdown() {
        return PotCalculator.getPotBreakdown(potInputs());
    }

    /** Returns the chips that will go back to a bettor because nobody can call them. */
    public int uncalledAmount() {
        return PotCalculator.getUncalledAmount(potInputs());
    }

    /** Tells whether a hand is being played: not yet at the showdown, or not yet paid out. */
    boolean isHandInProgress() {
        return phase != GamePhase.SHOWDOWN || !handSettled();
    }

    /** Tells whether at most one player still has chips. */
    boolean isGameDecided() {
        return players.stream().filter(player -> !player.out() && player.chips() > 0).count() <= 1;
    }

    /** Tells whether the player can still win the game: not out, and in a live hand or holding chips. */
    boolean isContender(Player player) {
        return !player.out() && (isHandInProgress() || player.chips() > 0);
    }

    /** Returns the names of the players who can still win the game, in seat order. */
    List<String> getContenders() {
        return players.stream().filter(this::isContender).map(Player::name).toList();
    }

    /** Tells whether the game waits for its one disconnected contender. */
    boolean paused() {
        return disconnectedPause.isPresent();
    }

    /** Tells whether nothing is left to play: the game is over, or a paid-out hand left one player with chips. */
    boolean isMatchConcluded() {
        return !paused() && (gameOver() || (handSettled() && isGameDecided()));
    }

    /** Returns the players still holding a live hand, in seat order. */
    List<Player> getPlayersInHand() {
        return activePlayers().stream().filter(Player::inHand).toList();
    }

    /** Returns the chips the player must put in to match the highest bet. */
    int getAmountOwed(Player player) {
        return Math.max(0, betting.currentHighestBet() - player.currentBet());
    }

    /** Returns the smallest full raise: the last full raise in this round, or the big blind if there was none. */
    int getFullRaiseSize(int bigBlind) {
        return betting.lastFullRaise() > 0 ? betting.lastFullRaise() : bigBlind;
    }

    /** Tells whether it is this player's turn. */
    boolean isTurnOf(String playerName) {
        return currentPlayer().filter(player -> player.name().equals(playerName)).isPresent();
    }

    /** Tells whether another player who still has chips can act against this one. */
    boolean hasOpponentWhoCanAct(Player player) {
        return activePlayers().stream()
                .anyMatch(other -> !other.name().equals(player.name()) && other.canAct() && other.chips() > 0);
    }

    // A player who already acted may raise again only if the bet has risen by a full raise since their turn.
    boolean canRaise(int bigBlind, Player player) {
        Integer betAtLastTurn = betting.previousBets().get(player.name());
        if (betAtLastTurn == null) {
            return true;
        }
        return betting.currentHighestBet() - betAtLastTurn >= getFullRaiseSize(bigBlind);
    }

    /** Returns the actions the player may take now; none unless it is their turn. */
    List<PlayerAction> getLegalActions(int bigBlind, String playerName) {
        Optional<Player> found = player(playerName);
        if (found.isEmpty() || !found.get().canAct() || phase == GamePhase.SHOWDOWN || !isTurnOf(playerName)) {
            return List.of();
        }
        Player player = found.get();
        List<PlayerAction> actions = new ArrayList<>(List.of(PlayerAction.FOLD));
        int owed = getAmountOwed(player);
        if (owed == 0) {
            actions.add(PlayerAction.CHECK);
        } else if (player.chips() > owed) {
            actions.add(PlayerAction.CALL);
        }
        if (hasOpponentWhoCanAct(player) && canRaise(bigBlind, player) && player.chips() > owed) {
            actions.add(betting.currentHighestBet() == 0 ? PlayerAction.BET : PlayerAction.RAISE);
            actions.add(PlayerAction.ALL_IN);
        } else if (player.chips() > 0 && player.chips() <= owed) {
            actions.add(PlayerAction.ALL_IN);
        }
        return List.copyOf(actions);
    }

    /** Returns the chips the player must put in for the smallest full raise. */
    int getMinRaise(int bigBlind, String playerName) {
        return player(playerName).map(player -> getAmountOwed(player) + getFullRaiseSize(bigBlind)).orElse(0);
    }

    /** Tells whether every player who can still bet has matched the highest bet and had a turn. */
    boolean isRoundComplete() {
        List<Player> active = activePlayers();
        boolean owed = PotCalculator.anyPlayerNeedsToCall(active, betting.currentHighestBet());
        long canActCount = active.stream().filter(Player::canAct).count();
        return (canActCount <= 1 || betting.allPlayersHadInitialTurn()) && !owed;
    }

    /** Tells whether the hand is over: one player or none is left in it, or the river betting is complete. */
    boolean isHandOver() {
        return getPlayersInHand().size() <= 1 || (isRoundComplete() && phase == GamePhase.RIVER);
    }

    /** Tells whether the rest of the board is to be dealt out: nobody can bet and nobody owes a call. */
    boolean isRunoutDue() {
        List<Player> active = activePlayers();
        long canActCount = active.stream().filter(Player::canAct).count();
        return canActCount <= 1 && !PotCalculator.anyPlayerNeedsToCall(active, betting.currentHighestBet());
    }

    /** Creates the game of these players, each with the buy-in and no cards, the button on the first seat. */
    static Game seatPlayers(List<String> names, int buyIn, Deck deck) {
        List<Player> players = names.stream().map(name -> Player.seated(name, buyIn)).toList();
        Seating seating = new Seating(names, Optional.of(names.getFirst()), Optional.empty(), Optional.empty(),
                Optional.empty());
        return new Game(1, 1, GamePhase.PRE_FLOP, players, seating, deck, List.of(), 0, 0, Map.of(),
                BettingRound.start(), ReadyGateState.CLOSED, Optional.empty(), false, Optional.empty(),
                Optional.empty());
    }

    /**
     * Deals hand number {@code newHandNumber}: players with no chips go out, the button moves on, the cards and
     * the blinds go out, and the first turn is set. The pot left from the last hand becomes the carry-over.
     */
    Game dealHand(Deck freshDeck, RoomSettings settings, long newHandNumber) {
        List<String> brokePlayers = activePlayers().stream()
                .filter(player -> player.chips() == 0)
                .map(Player::name)
                .toList();
        return markOut(brokePlayers)
                .clearTable(freshDeck)
                .moveButton()
                .dealHoleCards()
                .postBlinds(settings)
                .withHandNumber(newHandNumber);
    }

    /** Plays the player's fold and passes the turn on. */
    Game fold(String playerName) {
        return withPlayer(player(playerName).orElseThrow().fold()).recordTurnAndPass(playerName);
    }

    /** Plays the player's check and passes the turn on. */
    Game check(String playerName) {
        return recordTurnAndPass(playerName);
    }

    /**
     * Plays the player's call and passes the turn on. A call the player cannot cover puts in every chip they have.
     */
    Game call(String playerName, int bigBlind) {
        Player player = player(playerName).orElseThrow();
        return commitChips(playerName, Math.min(getAmountOwed(player), player.chips()))
                .recordBetAndPass(playerName, bigBlind);
    }

    /** Plays the player's bet or raise of {@code amount} more chips and passes the turn on. */
    Game bet(String playerName, int amount, int bigBlind) {
        return commitChips(playerName, amount).recordBetAndPass(playerName, bigBlind);
    }

    /** Plays the player's all-in and passes the turn on. */
    Game goAllIn(String playerName, int bigBlind) {
        int chips = player(playerName).orElseThrow().chips();
        return commitChips(playerName, chips).recordBetAndPass(playerName, bigBlind);
    }

    /** Records that every player who can act has had a first turn, once all of them have. */
    Game markInitialTurnsDoneIfAllActed() {
        if (isRoundComplete() || !allPlayersWhoCanActHaveActed()) {
            return this;
        }
        return withBetting(betting.markInitialTurnsDone());
    }

    /**
     * Deals the next street and starts its betting round, with the turn on the first player after the button who
     * can bet.
     *
     * @throws IllegalStateException if the hand is already past the river
     */
    Game dealNextStreet() {
        return switch (phase) {
            case PRE_FLOP -> dealToBoard(FLOP_CARDS).startBettingRound(GamePhase.FLOP);
            case FLOP -> dealToBoard(1).startBettingRound(GamePhase.TURN);
            case TURN -> dealToBoard(1).startBettingRound(GamePhase.RIVER);
            case RIVER -> throw new IllegalStateException("No street follows the river.");
            case SHOWDOWN -> throw new IllegalStateException("No street follows the showdown.");
        };
    }

    /** Plays out the showdown now and pays the hand out; with nobody left in the hand, the pot stays for later. */
    Game settleHand() {
        // Once the hand is over, the minimum raise falls back to the big blind. No new street will start to reset
        // the round, so clear the last full raise here, or getMinRaise would still show a finished round's raise.
        Game settling = withPhase(GamePhase.SHOWDOWN).withBetting(betting.clearFullRaise());
        List<Player> showdownPlayers = settling.getPlayersInHand();
        if (showdownPlayers.isEmpty()) {
            // Everyone still in the hand left.
            settling = settling.withLastHandPayout(
                    Optional.of(new HandPayout(Map.of(), Map.of(), Set.of(), settling.pot(), false)));
        } else {
            boolean wentToShowdown = showdownPlayers.size() > 1;
            if (wentToShowdown) {
                for (Player evaluated : ShowdownResolver.evaluateHands(settling.communityCards(), showdownPlayers)) {
                    settling = settling.withPlayer(evaluated);
                }
            }
            PotCalculator.PotAllocations allocations = PotCalculator.allocatePots(settling.pot(),
                    settling.carryOverPot(), settling.handContributions(), settling.activePlayers(),
                    settling.players());
            ShowdownResolver.Distribution distribution = ShowdownResolver.distribute(
                    allocations, settling.players(), settling.seating(), wentToShowdown);
            settling = settling.withPlayers(distribution.players())
                    .withPot(distribution.payout().remainder(), settling.carryOverPot(), settling.handContributions())
                    .withLastHandPayout(Optional.of(distribution.payout()));
        }
        return settling.withPot(settling.pot(), settling.carryOverPot(), Map.of())
                .withBetting(settling.betting().clearActedPlayers())
                .clearTurn();
    }

    /** Returns a copy in which nobody has the turn: the hand is over, or the cards are being dealt out. */
    Game clearTurn() {
        return withSeating(seating.clearTurn());
    }

    /**
     * Takes departed players out of the hand, passing the turn on if it was theirs. Unless the hand is already
     * settled, if at most one player can still bet then nobody owes more than the most that is left in the hand.
     */
    Game removePlayers(List<String> names) {
        Game left = this;
        for (String name : names) {
            left = left.removePlayer(name);
        }
        if (left.phase == GamePhase.SHOWDOWN) {
            return left;
        }
        long actionable = left.activePlayers().stream().filter(p -> p.canAct() && p.chips() > 0).count();
        if (actionable > 1) {
            return left;
        }
        int highest = left.getPlayersInHand().stream().mapToInt(Player::currentBet).max().orElse(0);
        return left.withBetting(left.betting().capHighestBet(highest));
    }

    /** Returns a copy in which the named players are out of the game. */
    Game markOut(List<String> names) {
        return withPlayers(players.stream()
                .map(player -> names.contains(player.name()) ? player.markOut() : player)
                .toList());
    }

    /** Opens the ready countdown with nobody marked ready. */
    Game openReadyGate() {
        return markEveryoneUnready().withReadyGate(ReadyGateState.COUNTING_DOWN);
    }

    /** Closes the countdown to wait for players, with nobody marked ready. */
    Game waitForPlayers() {
        return markEveryoneUnready().withReadyGate(ReadyGateState.WAITING_FOR_PLAYERS);
    }

    /** Closes the ready gate: the next hand is being dealt. */
    Game closeReadyGate() {
        return withReadyGate(ReadyGateState.CLOSED);
    }

    /** Marks the player ready for the next hand. */
    Game markReady(String playerName) {
        return withPlayer(player(playerName).orElseThrow().markReady());
    }

    /** Takes back the player's ready mark. */
    Game markUnready(String playerName) {
        return withPlayer(player(playerName).orElseThrow().markUnready());
    }

    /** Takes back every ready mark. */
    Game markEveryoneUnready() {
        return withPlayers(players.stream().map(Player::markUnready).toList());
    }

    /** Marks the named players ready, because the countdown ran out. */
    Game forceReady(List<String> names) {
        return withPlayers(players.stream()
                .map(player -> names.contains(player.name()) ? player.markReady() : player)
                .toList());
    }

    /**
     * Marks the forfeited players out and holds the game for its one disconnected contender, with the ready gate
     * waiting for players.
     */
    Game pauseForDisconnectedSurvivor(List<String> forfeited, ForfeitReason reason) {
        return markOut(forfeited)
                .withDisconnectedPause(Optional.of(new DisconnectedPause(Optional.of(reason), forfeited)))
                .waitForPlayers();
    }

    /** Ends the game after the final showdown: the chip leader wins and takes what is left in the pot. */
    Game endWithChipLeaderWinning() {
        String winnerName = findChipLeader().name();
        Game paid = payFinalPot(winnerName);
        Player winner = paid.player(winnerName).orElseThrow();
        return paid.finishWith(new GameEnd(Optional.of(winner.name()), winner.chips(), false, false,
                Optional.empty(), List.of(), buildWinMessage(winner), paid.buildFinalStandings(),
                paid.buildFinalRoster()));
    }

    /**
     * Ends the game for the one player left after the others forfeited: they are marked out, any hand still open
     * is played out, and the pot goes to the winner.
     */
    Game endByForfeit(String winnerName, List<String> forfeited, Optional<ForfeitReason> reason) {
        Game marked = markOut(forfeited);
        Game settled = marked.handSettled() ? marked : marked.settleHand();
        Game paid = settled.payFinalPot(winnerName);
        Player winner = paid.player(winnerName).orElseThrow();
        return paid.finishWith(new GameEnd(Optional.of(winnerName), winner.chips(), true, false,
                reason.map(r -> GameEndReason.valueOf(r.name())), forfeited, buildWinMessage(winner),
                paid.buildFinalStandings(), paid.buildFinalRoster()));
    }

    /** Ends the game with no winner because nobody played in time; the pot is not paid out. */
    Game abandon() {
        return finishWith(new GameEnd(Optional.empty(), 0, false, true, Optional.of(GameEndReason.INACTIVITY),
                List.of(), ABANDONED_MESSAGE, buildFinalStandings(), buildFinalRoster()));
    }

    /** Returns a copy with another state revision. */
    Game advanceRevisionFrom(long previousRevision) {
        return withStateRevision(previousRevision + 1);
    }

    // Shared by every decision that put chips in: a bigger bet raises the highest bet, and a raise of a full
    // raise or more sets the next minimum raise.
    private Game recordBetAndPass(String playerName, int bigBlind) {
        int highestBeforeTurn = betting.currentHighestBet();
        int betAfter = player(playerName).orElseThrow().currentBet();
        BettingRound round = betting.raiseHighestBet(betAfter);
        int increase = betAfter - highestBeforeTurn;
        if (increase > 0 && increase >= getFullRaiseSize(bigBlind)) {
            round = round.recordFullRaise(increase);
        }
        return withBetting(round.recordTurn(playerName, betAfter)).passTurn();
    }

    private Game recordTurnAndPass(String playerName) {
        int betAfter = player(playerName).orElseThrow().currentBet();
        return withBetting(betting.raiseHighestBet(betAfter).recordTurn(playerName, betAfter)).passTurn();
    }

    private boolean allPlayersWhoCanActHaveActed() {
        List<Player> canAct = activePlayers().stream().filter(Player::canAct).toList();
        return !canAct.isEmpty() && canAct.stream().allMatch(p -> betting.actedPlayers().contains(p.name()));
    }

    private Game dealToBoard(int count) {
        Deck.DealtCards dealt = deck.deal(count);
        List<Card> board = new ArrayList<>(communityCards);
        board.addAll(dealt.cards());
        return withDeck(dealt.rest()).withCommunityCards(board);
    }

    // The first turn of a street goes to the first player after the button who can still bet.
    private Game startBettingRound(GamePhase street) {
        List<Player> cleared = players.stream()
                .map(player -> player.out() ? player : player.clearCurrentBet())
                .toList();
        Game reset = withPhase(street).withPlayers(cleared).withBetting(BettingRound.start());
        return reset.giveTurnTo(reset.findNextToAct(reset.seating().dealer()).name());
    }

    private Game passTurn() {
        return giveTurnTo(findNextToAct(seating.currentPlayer()).name());
    }

    // The first player after `anchor`, going clockwise, who can still bet; if nobody can, the first one after it.
    private Player findNextToAct(Optional<String> anchor) {
        List<Player> clockwise = seating.clockwiseAfter(activePlayers(), anchor);
        return clockwise.stream().filter(Player::canAct).findFirst().orElse(clockwise.getFirst());
    }

    private Game giveTurnTo(String playerName) {
        return withSeating(seating.giveTurnTo(playerName));
    }

    private Game removePlayer(String name) {
        Game left = withPlayers(players.stream().filter(player -> !player.name().equals(name)).toList());
        if (!seating.currentPlayer().equals(Optional.of(name))) {
            return left;
        }
        return left.giveTurnTo(left.findNextToAct(Optional.of(name)).name());
    }

    // Puts more of the player's chips into the pot; refuses an amount that is negative or more than their stack.
    private Game commitChips(String name, int amount) {
        return withPlayer(player(name).orElseThrow().pay(amount))
                .withPot(pot + amount, carryOverPot, PotCalculator.trackContribution(handContributions, name, amount));
    }

    // A fresh deck, an empty board and no bets; the pot left from the last hand becomes the carry-over.
    private Game clearTable(Deck freshDeck) {
        return new Game(handNumber, stateRevision, GamePhase.PRE_FLOP,
                players.stream().map(Player::clearForNewHand).toList(), seating, freshDeck, List.of(), pot, pot,
                Map.of(), BettingRound.start(), ReadyGateState.CLOSED, Optional.empty(), finalPotSettled,
                disconnectedPause, gameEnd);
    }

    // The button moves to the next active player clockwise. The first pre-flop turn is the button's
    // heads-up, otherwise the third seat after it.
    private Game moveButton() {
        List<Player> active = activePlayers();
        Player dealer = seating.clockwiseAfter(active, seating.dealer()).getFirst();
        int dealerIndex = active.indexOf(dealer);
        int firstTurn = active.size() == 2 ? dealerIndex : (dealerIndex + 3) % active.size();
        return withSeating(seating.moveButtonTo(dealer.name()).giveTurnTo(active.get(firstTurn).name()));
    }

    private Game dealHoleCards() {
        Deck remaining = deck;
        List<Player> dealt = new ArrayList<>();
        for (Player player : players) {
            if (player.out()) {
                dealt.add(player);
                continue;
            }
            Deck.DealtCards cards = remaining.deal(HOLE_CARDS);
            dealt.add(player.receiveHoleCards(cards.cards()));
            remaining = cards.rest();
        }
        return withPlayers(dealt).withDeck(remaining);
    }

    // The two seats after the button post the blinds (heads-up, the button is the small blind); a stack no
    // bigger than its blind goes all-in.
    private Game postBlinds(RoomSettings settings) {
        List<Player> active = activePlayers();
        String smallBlind = active.get(getSmallBlindIndex(active)).name();
        String bigBlind = active.get((getSmallBlindIndex(active) + 1) % active.size()).name();
        int smallBlindAmount = Math.min(player(smallBlind).orElseThrow().chips(), settings.smallBlind());
        Game posted = commitChips(smallBlind, smallBlindAmount);
        int bigBlindAmount = Math.min(posted.player(bigBlind).orElseThrow().chips(), settings.bigBlind());
        posted = posted.commitChips(bigBlind, bigBlindAmount);
        int highestBet = Math.max(posted.player(smallBlind).orElseThrow().currentBet(),
                posted.player(bigBlind).orElseThrow().currentBet());
        return posted.withSeating(posted.seating().assignBlinds(smallBlind, bigBlind))
                .withBetting(posted.betting().raiseHighestBet(highestBet));
    }

    private int getSmallBlindIndex(List<Player> active) {
        String dealer = seating.dealer().orElseThrow();
        int dealerIndex = active.stream().map(Player::name).toList().indexOf(dealer);
        return active.size() == 2 ? dealerIndex : (dealerIndex + 1) % active.size();
    }

    private Game payFinalPot(String winnerName) {
        Player winner = player(winnerName).orElseThrow();
        return withPlayer(winner.winChips(pot)).withFinalPotSettled();
    }

    // The player still in the game with the most chips; a tie goes to the earliest seat.
    private Player findChipLeader() {
        Player leader = null;
        for (Player player : activePlayers()) {
            if (leader == null || player.chips() > leader.chips()) {
                leader = player;
            }
        }
        if (leader == null) {
            throw new IllegalStateException("No player is left to win the game.");
        }
        return leader;
    }

    private static String buildWinMessage(Player winner) {
        return winner.name() + " wins the game with " + winner.chips() + " chips!";
    }

    private List<GameEnd.FinalStanding> buildFinalStandings() {
        return players.stream().map(player -> new GameEnd.FinalStanding(player.name(), player.chips())).toList();
    }

    private List<String> buildFinalRoster() {
        return players.stream().map(Player::name).toList();
    }

    // A finished game has no ready gate, turn or disconnected pause left.
    private Game finishWith(GameEnd end) {
        return withReadyGate(ReadyGateState.CLOSED)
                .clearTurn()
                .withDisconnectedPause(Optional.empty())
                .withGameEnd(end);
    }

    private PotCalculator.PotInputs potInputs() {
        return new PotCalculator.PotInputs(pot, carryOverPot, handContributions, activePlayers(), players,
                handSettled(), betting.currentHighestBet());
    }

    private Game withPlayers(List<Player> newPlayers) {
        return new Game(handNumber, stateRevision, phase, newPlayers, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    // Replaces the player with the same name.
    private Game withPlayer(Player updated) {
        return withPlayers(players.stream()
                .map(player -> player.name().equals(updated.name()) ? updated : player)
                .toList());
    }

    // The new hand's stateRevision starts at 1.
    private Game withHandNumber(long newHandNumber) {
        return new Game(newHandNumber, 1, phase, players, seating, deck, communityCards, pot, carryOverPot,
                handContributions, betting, readyGate, lastHandPayout, finalPotSettled, disconnectedPause,
                gameEnd);
    }

    private Game withStateRevision(long newStateRevision) {
        return new Game(handNumber, newStateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withPhase(GamePhase newPhase) {
        return new Game(handNumber, stateRevision, newPhase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withSeating(Seating newSeating) {
        return new Game(handNumber, stateRevision, phase, players, newSeating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withDeck(Deck newDeck) {
        return new Game(handNumber, stateRevision, phase, players, seating, newDeck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withCommunityCards(List<Card> newCommunityCards) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, newCommunityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withPot(int newPot, int newCarryOverPot, Map<String, Integer> newHandContributions) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, newPot,
                newCarryOverPot, newHandContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withBetting(BettingRound newBetting) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, newBetting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withReadyGate(ReadyGateState newReadyGate) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, newReadyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withLastHandPayout(Optional<HandPayout> newLastHandPayout) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, newLastHandPayout, finalPotSettled,
                disconnectedPause, gameEnd);
    }

    private Game withDisconnectedPause(Optional<DisconnectedPause> newDisconnectedPause) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                newDisconnectedPause, gameEnd);
    }

    private Game withGameEnd(GameEnd newGameEnd) {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, pot,
                carryOverPot, handContributions, betting, readyGate, lastHandPayout, finalPotSettled,
                disconnectedPause, Optional.of(newGameEnd));
    }

    // The pot went to the winner: nothing is left in it.
    private Game withFinalPotSettled() {
        return new Game(handNumber, stateRevision, phase, players, seating, deck, communityCards, 0, 0,
                handContributions, betting, readyGate, lastHandPayout, true, disconnectedPause, gameEnd);
    }
}
