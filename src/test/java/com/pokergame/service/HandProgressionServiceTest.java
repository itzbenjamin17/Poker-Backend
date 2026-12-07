package com.pokergame.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.pokergame.enums.GamePhase;
import com.pokergame.enums.PlayerAction;
import com.pokergame.enums.Rank;
import com.pokergame.enums.ReadyGateState;
import com.pokergame.enums.ScheduledGameTask;
import com.pokergame.enums.Suit;
import com.pokergame.exception.BadRequestException;
import com.pokergame.exception.ResourceNotFoundException;
import com.pokergame.exception.UnauthorisedActionException;
import com.pokergame.model.Card;
import com.pokergame.model.Game;
import com.pokergame.model.HandPayout;
import com.pokergame.model.Player;
import com.pokergame.model.Room;
import com.pokergame.model.TurnOutcome;
import com.pokergame.testutil.MutableClock;
import com.pokergame.testutil.TestTimings;
import com.pokergame.util.LockLease;
import com.pokergame.util.RoomCoordinator;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.TaskScheduler;

/**
 * Unit tests for {@link HandProgressionService} hand initialization, turn-outcome transitions,
 * auto-advance stepping, post-showdown scheduling, and between-hand ready-gate coordination.
 */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("HandProgressionService unit tests")
class HandProgressionServiceTest {

    private static final String GAME_ID = "progression-room";
    private static final long BASE_EPOCH_MS = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
    private static final long READY_COUNTDOWN_MS = 10_000L;

    @Mock
    private TaskScheduler springScheduler;

    @Mock
    private RoomService roomService;

    @Mock
    private GameStateService gameStateService;

    @Mock
    private ObjectProvider<GameLifecycleService> lifecycleProvider;

    private MutableClock mutableClock;
    private RoomCoordinator roomCoordinator;
    private ActiveGameRegistry activeGames;
    private GameTimerRegistry timerRegistry;
    private GameTaskScheduler taskScheduler;
    private GameCompletionHandler completionHandler;
    private Room room;

    @BeforeEach
    void setUp() {
        mutableClock = new MutableClock(BASE_EPOCH_MS);
        roomCoordinator = new RoomCoordinator();
        activeGames = new ActiveGameRegistry(roomCoordinator);
        timerRegistry = new GameTimerRegistry(springScheduler, mutableClock);
        taskScheduler = new GameTaskScheduler(
                activeGames, timerRegistry, roomService, roomCoordinator, mutableClock,
                TestTimings.DEFAULT_GAME, lifecycleProvider);
        completionHandler = new GameCompletionHandler(
                activeGames, roomService, gameStateService, timerRegistry, taskScheduler,
                mutableClock, TestTimings.game(30_000L, 4_000L, READY_COUNTDOWN_MS));

        lenient().when(springScheduler.schedule(any(Runnable.class), any(Instant.class)))
                .thenAnswer(_ -> mock(ScheduledFuture.class));

        room = new Room(GAME_ID, "Room", "Host", 6, 5, 10, 100, null);
        room.addPlayer("Host");
        room.addPlayer("Player2");
        room.setInactivityDeadlineEpochMs(BASE_EPOCH_MS + TestTimings.GAME_INACTIVITY_ALLOWANCE_MS);
        lenient().when(roomService.getRoom(GAME_ID)).thenReturn(room);
    }

    private HandProgressionService createProgression(long roundEndDisplayDelayMs) {
        return new HandProgressionService(
                activeGames,
                timerRegistry,
                taskScheduler,
                completionHandler,
                gameStateService,
                mutableClock,
                TestTimings.game(30_000L, roundEndDisplayDelayMs, READY_COUNTDOWN_MS));
    }

    private Game createGame(List<Player> players) {
        Game game = new Game(GAME_ID, players, 6, 5, 10);
        try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
            activeGames.replace(game);
        }
        return game;
    }

    private Game createStartedGame() {
        Game game = createGame(List.of(
                new Player("Host", "host", 1000),
                new Player("Player2", "p2", 1000)));
        try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
            createProgression(4_000L).startNewHand(GAME_ID);
        }
        return game;
    }

    private Game createShowdownGame(List<Player> players) {
        Game game = new Game(GAME_ID, players, 6, 5, 10);
        try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
            activeGames.replace(game);
            createProgression(4_000L).startNewHand(GAME_ID);
            game.dealFlop();
            game.dealTurn();
            game.dealRiver();
            game.conductShowdown();
        }
        return game;
    }

    @Nested
    @DisplayName("startNewHand")
    class StartNewHandTests {

        @Test
        @DisplayName("starts hand, deals cards, posts blinds, and schedules turn timeout")
        void startNewHand_NormalStart_DealsAndSchedulesTurnTimeout() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            game.scheduleTask(ScheduledGameTask.CLEANUP, BASE_EPOCH_MS + 10_000L);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.startNewHand(GAME_ID);
            }

            assertFalse(game.isReadyCountdownActive());
            assertEquals(1L, game.getHandNumber());
            assertEquals(GamePhase.PRE_FLOP, game.getCurrentPhase());
            assertNotNull(game.getCurrentPlayer());
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.CLEANUP));
            assertEquals(BASE_EPOCH_MS + TestTimings.TURN_ALLOWANCE_MS,
                    game.getScheduledTaskTime(ScheduledGameTask.TURN_TIMEOUT));
            verify(gameStateService).broadcastGameState(game);
        }

        @Test
        @DisplayName("guards missing game, paused for disconnected survivor, game over, unsettled hand, and a finished game")
        void startNewHand_GuardsNonStartableStates() {
            HandProgressionService progression = createProgression(4_000L);

            try (LockLease _ = roomCoordinator.acquire("missing")) {
                progression.startNewHand("missing");
            }
            verifyNoInteractions(gameStateService, springScheduler);

            Game game = createStartedGame();
            clearInvocations(gameStateService, springScheduler);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                // Hand 1 is mid-round -> unsettled -> ignored
                progression.startNewHand(GAME_ID);
                assertEquals(1L, game.getHandNumber());

                // Paused for disconnected survivor -> ignored
                game.pauseForDisconnectedSurvivor(List.of());
                progression.startNewHand(GAME_ID);
                assertEquals(1L, game.getHandNumber());
                game.clearPausedForDisconnectedSurvivor();

                // Game over without settled final pot -> settles via completion handler
                game.dealFlop();
                game.dealTurn();
                game.dealRiver();
                game.markGameOver();
                progression.startNewHand(GAME_ID);
                assertTrue(game.isFinalPotSettled());
                verify(gameStateService).advanceRevisionAndBuildGameEnd(eq(game), any(Player.class), eq(false));
                verify(gameStateService).sendGameEnd(eq(GAME_ID), any());
            }
        }

        @Test
        @DisplayName("triggers completion handler when zero-chip elimination leaves single contender on reset")
        void startNewHand_SingleContenderAfterReset_TriggersGameEnd() {
            HandProgressionService progression = createProgression(4_000L);
            Player p1 = new Player("Host", "host", 1000);
            Player p2 = new Player("Player2", "p2", 0);
            Game game = createGame(List.of(p1, p2));

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.startNewHand(GAME_ID);
            }

            assertFalse(game.isReadyCountdownActive());
            assertTrue(game.isGameOver());
            verify(gameStateService).advanceRevisionAndBuildGameEnd(game, p1, false);
            verify(gameStateService).sendGameEnd(eq(GAME_ID), any());
        }
    }

    @Nested
    @DisplayName("applyTurnOutcome")
    class ApplyTurnOutcomeTests {

        @Test
        @DisplayName("NEXT_PLAYER cancels auto-advance, schedules turn timeout, and broadcasts state")
        void applyTurnOutcome_NextPlayer_SchedulesTurnAndCancelsAutoAdvance() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createStartedGame();
            @SuppressWarnings("unchecked")
            ScheduledFuture<Object> autoFuture = mock(ScheduledFuture.class);
            doReturn(autoFuture).when(springScheduler).schedule(any(Runnable.class), any(Instant.class));
            timerRegistry.schedule(GAME_ID, ScheduledGameTask.AUTO_ADVANCE, BASE_EPOCH_MS + 2000L, () -> {});
            game.scheduleTask(ScheduledGameTask.AUTO_ADVANCE, BASE_EPOCH_MS + 2000L);
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.NEXT_PLAYER, null));
            }

            assertFalse(game.isReadyCountdownActive());
            verify(autoFuture).cancel(false);
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.AUTO_ADVANCE));
            assertNotNull(game.getScheduledTaskTime(ScheduledGameTask.TURN_TIMEOUT));
            verify(gameStateService).broadcastGameState(game);
        }

        @Test
        @DisplayName("SHOWDOWN cancels a scheduled auto-advance timer, not just its recorded deadline")
        void applyTurnOutcome_Showdown_CancelsScheduledAutoAdvanceTimer() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createStartedGame();
            @SuppressWarnings("unchecked")
            ScheduledFuture<Object> autoFuture = mock(ScheduledFuture.class);
            doReturn(autoFuture).when(springScheduler).schedule(any(Runnable.class), any(Instant.class));
            timerRegistry.schedule(GAME_ID, ScheduledGameTask.AUTO_ADVANCE, BASE_EPOCH_MS + 2000L, () -> {});
            game.scheduleTask(ScheduledGameTask.AUTO_ADVANCE, BASE_EPOCH_MS + 2000L);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.SHOWDOWN, null));
            }

            assertNull(game.getScheduledTaskTime(ScheduledGameTask.AUTO_ADVANCE));
            verify(autoFuture).cancel(false);
        }

        @Test
        @DisplayName("AUTO_ADVANCING clears turn timeout, schedules auto-advance, and uses selected broadcast")
        void applyTurnOutcome_AutoAdvancing_SchedulesAndBroadcastsNotification() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createStartedGame();
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.AUTO_ADVANCING, null), true);
            }

            assertFalse(game.isReadyCountdownActive());
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.TURN_TIMEOUT));
            assertNotNull(game.getScheduledTaskTime(ScheduledGameTask.AUTO_ADVANCE));
            verify(gameStateService).broadcastAutoAdvanceNotification(game);

            clearInvocations(gameStateService);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.AUTO_ADVANCING, null), false);
            }
            verify(gameStateService).broadcastGameStateWithAutoAdvance(game, "All in: dealing the remaining cards...");
        }

        @Test
        @DisplayName("SHOWDOWN broadcasts results and opens ready gate immediately when display delay is zero")
        void applyTurnOutcome_ShowdownZeroDelay_OpensReadyGateImmediately() {
            HandProgressionService progression = createProgression(0L);
            Game game = createShowdownGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.SHOWDOWN, null));
            }

            assertTrue(game.isReadyCountdownActive());
            assertEquals(BASE_EPOCH_MS + READY_COUNTDOWN_MS,
                    game.getScheduledTaskTime(ScheduledGameTask.READY_TIMEOUT));
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.READY_OPEN));
            verify(gameStateService).broadcastShowdownResults(game);
            verify(gameStateService).broadcastGameState(game);
        }

        @Test
        @DisplayName("SHOWDOWN with a display delay schedules READY_OPEN and leaves the ready gate to the timer")
        void applyTurnOutcome_ShowdownWithDelay_SchedulesReadyOpen() {
            HandProgressionService progression = createProgression(2_500L);
            Game game = createStartedGame();
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.SHOWDOWN, null));
            }

            assertFalse(game.isReadyCountdownActive());
            assertEquals(BASE_EPOCH_MS + 2_500L, game.getScheduledTaskTime(ScheduledGameTask.READY_OPEN));
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.READY_TIMEOUT));
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.GAME_END));
            verify(gameStateService).broadcastShowdownResults(game);
        }

        @Test
        @DisplayName("a SHOWDOWN that decides the game schedules GAME_END instead of the ready gate")
        void applyTurnOutcome_FinalShowdown_SchedulesGameEnd() {
            HandProgressionService progression = createProgression(0L);
            Game game = createStartedGame();
            game.dealFlop();
            game.dealTurn();
            game.dealRiver();
            game.conductShowdown();
            Player loser = game.getPlayers().getLast();
            loser.doAction(PlayerAction.BET, loser.getChips());
            assertTrue(game.isGameDecided());
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyTurnOutcome(
                        game, new TurnOutcome(TurnOutcome.TurnOutcomeType.SHOWDOWN, null));
            }

            assertFalse(game.isReadyCountdownActive());
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.READY_OPEN));
            assertEquals(BASE_EPOCH_MS + TestTimings.FINAL_SHOWDOWN_DISPLAY_DELAY_MS,
                    game.getScheduledTaskTime(ScheduledGameTask.GAME_END));
            verify(gameStateService).broadcastShowdownResults(game);
        }
    }

    @Nested
    @DisplayName("Auto-advance stepping")
    class AutoAdvanceTests {

        @Test
        @DisplayName("applyAutoAdvanceTimeout deals flop, turn, river, then resolves showdown")
        void applyAutoAdvanceTimeout_WalksAllStreetsThenShowdown() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createStartedGame();
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyAutoAdvanceTimeout(game);
                assertEquals(GamePhase.FLOP, game.getCurrentPhase());
                assertEquals(3, game.getCommunityCards().size());
                verify(gameStateService).broadcastGameStateWithAutoAdvance(game, "Dealing flop...");

                progression.applyAutoAdvanceTimeout(game);
                assertEquals(GamePhase.TURN, game.getCurrentPhase());
                assertEquals(4, game.getCommunityCards().size());
                verify(gameStateService).broadcastGameStateWithAutoAdvance(game, "Dealing turn...");

                progression.applyAutoAdvanceTimeout(game);
                assertEquals(GamePhase.RIVER, game.getCurrentPhase());
                assertEquals(5, game.getCommunityCards().size());
                verify(gameStateService).broadcastGameStateWithAutoAdvance(game, "Dealing river...");

                progression.applyAutoAdvanceTimeout(game);
                assertEquals(GamePhase.SHOWDOWN, game.getCurrentPhase());
                assertEquals(BASE_EPOCH_MS + 4_000L,
                        game.getScheduledTaskTime(ScheduledGameTask.READY_OPEN));
                verify(gameStateService).broadcastShowdownResults(game);
            }
        }

        @Test
        @DisplayName("applyAutoAdvanceTimeout schedules next step, GAME_END on tournament end, or READY_OPEN on hand end")
        void applyAutoAdvanceTimeout_BranchesCleanly() {
            HandProgressionService delayedProgression = createProgression(5_000L);
            Game preFlopGame = createStartedGame();
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                delayedProgression.applyAutoAdvanceTimeout(preFlopGame);
            }
            assertEquals(GamePhase.FLOP, preFlopGame.getCurrentPhase());
            assertNotNull(preFlopGame.getScheduledTaskTime(ScheduledGameTask.AUTO_ADVANCE));

            // Finish river with display delay -> schedules READY_OPEN
            preFlopGame.dealTurn();
            preFlopGame.dealRiver();
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                delayedProgression.applyAutoAdvanceTimeout(preFlopGame);
            }
            assertEquals(GamePhase.SHOWDOWN, preFlopGame.getCurrentPhase());
            assertEquals(BASE_EPOCH_MS + 5_000L,
                    preFlopGame.getScheduledTaskTime(ScheduledGameTask.READY_OPEN));

            // Finish river with zero display delay -> opens ready gate immediately
            HandProgressionService immediateProgression = createProgression(0L);
            Game riverZeroDelay = createGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                immediateProgression.startNewHand(GAME_ID);
                riverZeroDelay.dealFlop();
                riverZeroDelay.dealTurn();
                riverZeroDelay.dealRiver();
                immediateProgression.applyAutoAdvanceTimeout(riverZeroDelay);
            }
            assertTrue(riverZeroDelay.isReadyCountdownActive());
            assertEquals(BASE_EPOCH_MS + READY_COUNTDOWN_MS,
                    riverZeroDelay.getScheduledTaskTime(ScheduledGameTask.READY_TIMEOUT));
            assertNull(riverZeroDelay.getScheduledTaskTime(ScheduledGameTask.READY_OPEN));

            // Finish river when tournament decided -> schedules GAME_END after display delay
            Game riverTournamentOver = createGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 5)));
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                delayedProgression.startNewHand(GAME_ID);
                riverTournamentOver.dealFlop();
                riverTournamentOver.dealTurn();
                riverTournamentOver.dealRiver();
                Player winner = riverTournamentOver.getPlayers().get(0);
                Player loser = riverTournamentOver.getPlayers().get(1);
                riverTournamentOver.getCommunityCards().clear();
                riverTournamentOver.getCommunityCards().addAll(List.of(
                        new Card(Rank.TEN, Suit.SPADES), new Card(Rank.JACK, Suit.SPADES),
                        new Card(Rank.QUEEN, Suit.SPADES), new Card(Rank.TWO, Suit.DIAMONDS),
                        new Card(Rank.THREE, Suit.CLUBS)));
                winner.setHoleCards(List.of(new Card(Rank.ACE, Suit.SPADES), new Card(Rank.KING, Suit.SPADES)));
                loser.setHoleCards(List.of(new Card(Rank.FOUR, Suit.HEARTS), new Card(Rank.NINE, Suit.DIAMONDS)));
                delayedProgression.applyAutoAdvanceTimeout(riverTournamentOver);
            }
            assertTrue(riverTournamentOver.isGameDecided());
            assertEquals(BASE_EPOCH_MS + TestTimings.FINAL_SHOWDOWN_DISPLAY_DELAY_MS,
                    riverTournamentOver.getScheduledTaskTime(ScheduledGameTask.GAME_END));
        }

        @Test
        @DisplayName("applyAutoAdvanceTimeout in SHOWDOWN returns without dealing or broadcasting")
        void applyAutoAdvanceTimeout_InShowdown_NoOpsWithoutDealingOrBroadcasting() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createStartedGame();
            game.dealFlop();
            game.dealTurn();
            game.dealRiver();
            game.conductShowdown();
            HandPayout settled = game.getLastHandPayout();
            clearInvocations(gameStateService, springScheduler);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.applyAutoAdvanceTimeout(game);
            }

            assertSame(settled, game.getLastHandPayout());
            verifyNoInteractions(gameStateService, springScheduler);
        }
    }

    @Nested
    @DisplayName("openReadyGate")
    class OpenReadyGateTests {

        @Test
        @DisplayName("opens countdown and schedules READY_TIMEOUT when >= 2 connected eligible players remain")
        void openReadyGate_OpensCountdownAndSchedulesTimeout() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createShowdownGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            clearInvocations(gameStateService, springScheduler);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }

            assertTrue(game.isReadyCountdownActive());
            assertEquals(ReadyGateState.COUNTING_DOWN, game.getReadyGateState());
            assertEquals(BASE_EPOCH_MS + READY_COUNTDOWN_MS,
                    game.getScheduledTaskTime(ScheduledGameTask.READY_TIMEOUT));
            verify(gameStateService).broadcastGameState(game);
        }

        @Test
        @DisplayName("enters WAITING_FOR_PLAYERS without starting next hand when fewer than 2 connected players remain")
        void openReadyGate_OnlyOneConnectedEligiblePlayer_Waits() {
            HandProgressionService progression = createProgression(4_000L);
            Player host = new Player("Host", "host", 1000);
            Player p2 = new Player("Player2", "p2", 1000);
            Game game = createShowdownGame(List.of(host, p2));
            p2.setDisconnected(true);
            long handBefore = game.getHandNumber();
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }

            assertFalse(game.isReadyCountdownActive());
            assertEquals(ReadyGateState.WAITING_FOR_PLAYERS, game.getReadyGateState());
            assertEquals(handBefore, game.getHandNumber());
            verify(gameStateService).broadcastGameState(game);
        }

        @Test
        @DisplayName("ends game via completion handler when game is already decided at ready gate")
        void openReadyGate_WhenGameDecided_EndsGame() {
            HandProgressionService progression = createProgression(4_000L);
            Player host = new Player("Host", "host", 1000);
            Player p2 = new Player("Player2", "p2", 0);
            Game game = createShowdownGame(List.of(host, p2));

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }

            assertTrue(game.isGameOver());
            verify(gameStateService).advanceRevisionAndBuildGameEnd(game, host, false);
            verify(gameStateService).sendGameEnd(eq(GAME_ID), any());
        }
    }

    @Nested
    @DisplayName("markPlayerReadyForNextHand & unmarkPlayerReadyForNextHand")
    class PlayerReadinessTests {

        @Test
        @DisplayName("throws ResourceNotFoundException when game is missing")
        void missingGame_ThrowsResourceNotFound() {
            HandProgressionService progression = createProgression(4_000L);
            try (LockLease _ = roomCoordinator.acquire("missing")) {
                assertThrows(ResourceNotFoundException.class,
                        () -> progression.markPlayerReadyForNextHand("missing", "Host"));
                assertThrows(ResourceNotFoundException.class,
                        () -> progression.unmarkPlayerReadyForNextHand("missing", "Host"));
            }
        }

        @Test
        @DisplayName("rejects mark/unmark with the exact reason when countdown closed, player unknown, out, disconnected, or zero chips")
        void validationRejectsIneligibleRequestsWithoutMutatingState() {
            HandProgressionService progression = createProgression(4_000L);
            Player host = new Player("Host", "host", 1000);
            Player p2 = new Player("Player2", "p2", 1000);
            Player p3 = new Player("Player3", "p3", 0);
            Player p4 = new Player("Player4", "p4", 1000);
            Game game = createShowdownGame(List.of(host, p2, p3, p4));
            clearInvocations(gameStateService);

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                // Gate closed: a rejected request leaves the stored readiness untouched
                host.setReadyForNextHand(true);
                assertRejected("The ready check has already closed.",
                        () -> progression.unmarkPlayerReadyForNextHand(GAME_ID, "Host"));
                assertTrue(host.isReadyForNextHand());
                host.setReadyForNextHand(false);
                assertRejected("The ready check has already closed.",
                        () -> progression.markPlayerReadyForNextHand(GAME_ID, "Host"));
                assertFalse(host.isReadyForNextHand());
                assertFalse(game.isReadyCountdownActive());

                progression.openReadyGate(game);
                clearInvocations(gameStateService);

                // Unknown player
                assertRejected("You are no longer part of this game.",
                        () -> progression.markPlayerReadyForNextHand(GAME_ID, "Stranger"));
                assertRejected("You are no longer part of this game.",
                        () -> progression.unmarkPlayerReadyForNextHand(GAME_ID, "Stranger"));

                // Zero chips but still seated
                p4.doAction(PlayerAction.BET, p4.getChips());
                assertRejected("You have no chips left, so you can't ready up.",
                        () -> progression.markPlayerReadyForNextHand(GAME_ID, "Player4"));
                p4.setReadyForNextHand(true);
                assertRejected("You can't change your ready status right now.",
                        () -> progression.unmarkPlayerReadyForNextHand(GAME_ID, "Player4"));

                // Out player (busted before the hand started)
                assertRejected("You are out of this game.",
                        () -> progression.markPlayerReadyForNextHand(GAME_ID, "Player3"));
                p3.setReadyForNextHand(true);
                assertRejected("You are out of this game.",
                        () -> progression.unmarkPlayerReadyForNextHand(GAME_ID, "Player3"));

                // Disconnected player
                p2.setDisconnected(true);
                assertRejected("Reconnect before marking ready.",
                        () -> progression.markPlayerReadyForNextHand(GAME_ID, "Player2"));
                p2.setReadyForNextHand(true);
                assertRejected("You can't change your ready status right now.",
                        () -> progression.unmarkPlayerReadyForNextHand(GAME_ID, "Player2"));
                assertTrue(p2.isReadyForNextHand());
            }

            assertTrue(game.isReadyCountdownActive(), "A rejected ready change must leave the countdown open");
            verifyNoInteractions(gameStateService);
        }

        private void assertRejected(String expectedMessage, Runnable action) {
            UnauthorisedActionException ex = assertThrows(UnauthorisedActionException.class, action::run);
            assertEquals(expectedMessage, ex.getMessage());
        }

        @Test
        @DisplayName("toggling ready resets game inactivity only on state change and deals next hand when all ready")
        void markAndUnmarkReady_ResetsInactivityOnChangeAndStartsWhenAllReady() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createShowdownGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }
            long handBefore = game.getHandNumber();
            long initialInactivity = room.getInactivityDeadlineEpochMs();

            // Host marks ready -> resets inactivity and broadcasts without starting
            mutableClock.setMillis(BASE_EPOCH_MS + 1_000L);
            clearInvocations(gameStateService);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.markPlayerReadyForNextHand(GAME_ID, "Host");
            }
            assertEquals(BASE_EPOCH_MS + 1_000L + TestTimings.GAME_INACTIVITY_ALLOWANCE_MS,
                    room.getInactivityDeadlineEpochMs());
            assertEquals(handBefore, game.getHandNumber());
            verify(gameStateService).broadcastGameState(game);

            // Idempotent re-mark does NOT extend inactivity again
            long afterFirstReady = room.getInactivityDeadlineEpochMs();
            mutableClock.setMillis(BASE_EPOCH_MS + 2_000L);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.markPlayerReadyForNextHand(GAME_ID, "Host");
            }
            assertEquals(afterFirstReady, room.getInactivityDeadlineEpochMs());

            // Unmark extends inactivity since ready state changed back to false
            mutableClock.setMillis(BASE_EPOCH_MS + 3_000L);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.unmarkPlayerReadyForNextHand(GAME_ID, "Host");
            }
            assertEquals(BASE_EPOCH_MS + 3_000L + TestTimings.GAME_INACTIVITY_ALLOWANCE_MS,
                    room.getInactivityDeadlineEpochMs());
            assertNotEquals(initialInactivity, room.getInactivityDeadlineEpochMs());

            // Both mark ready -> completes countdown and starts next hand
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.markPlayerReadyForNextHand(GAME_ID, "Host");
                progression.markPlayerReadyForNextHand(GAME_ID, "Player2");
            }
            assertEquals(handBefore + 1, game.getHandNumber());
            assertFalse(game.isReadyCountdownActive());
            assertNull(game.getScheduledTaskTime(ScheduledGameTask.READY_TIMEOUT));
        }

        @Test
        @DisplayName("rejects mark ready with GAME_EXPIRED without abandoning when inactivity deadline elapsed")
        void markPlayerReady_ExpiredInactivity_ThrowsWithoutAbandoning() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createShowdownGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }
            mutableClock.setMillis(room.getInactivityDeadlineEpochMs());

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                BadRequestException ex = assertThrows(BadRequestException.class,
                        () -> progression.markPlayerReadyForNextHand(GAME_ID, "Host"));
                assertEquals("GAME_EXPIRED", ex.actionErrorCode());
            }
            assertFalse(game.isGameOver());
        }
    }

    @Nested
    @DisplayName("handleReadyTimeout")
    class HandleReadyTimeoutTests {

        @Test
        @DisplayName("ignores stale deadline")
        void handleReadyTimeout_StaleDeadline() {
            HandProgressionService progression = createProgression(4_000L);
            Game game = createShowdownGame(List.of(
                    new Player("Host", "host", 1000),
                    new Player("Player2", "p2", 1000)));
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }
            long expectedDeadline = game.getReadyCountdownDeadlineEpochMs();
            long handBefore = game.getHandNumber();

            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.handleReadyTimeout(game, expectedDeadline - 100L);
            }
            assertTrue(game.isReadyCountdownActive());
            assertEquals(handBefore, game.getHandNumber());
        }

        @Test
        @DisplayName("forces next hand on matching deadline or transitions to WAITING_FOR_PLAYERS if player disconnected")
        void handleReadyTimeout_ForcedReadyVsWaitingForPlayers() {
            HandProgressionService progression = createProgression(4_000L);
            Player host = new Player("Host", "host", 1000);
            Player p2 = new Player("Player2", "p2", 1000);
            Game game = createShowdownGame(List.of(host, p2));
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }
            long deadline = game.getReadyCountdownDeadlineEpochMs();
            long hand1 = game.getHandNumber();

            // Player2 disconnects before timeout fires -> transitions to WAITING_FOR_PLAYERS
            p2.setDisconnected(true);
            clearInvocations(gameStateService);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.handleReadyTimeout(game, deadline);
            }
            assertEquals(ReadyGateState.WAITING_FOR_PLAYERS, game.getReadyGateState());
            assertEquals(hand1, game.getHandNumber());
            verify(gameStateService).broadcastGameState(game);

            // Reconnect, showdown hand 1 again, open gate, let timeout force hand 2
            p2.setDisconnected(false);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
                long secondDeadline = game.getReadyCountdownDeadlineEpochMs();
                progression.handleReadyTimeout(game, secondDeadline);
            }
            assertEquals(hand1 + 1, game.getHandNumber());
            assertFalse(game.isReadyCountdownActive());
        }
    }

    @Nested
    @DisplayName("completeReadyCountdownIfEveryoneReady")
    class CompleteReadyCountdownIfEveryoneReadyTests {

        @Test
        @DisplayName("deals the next hand only when the countdown is open and every eligible player is ready")
        void completesCountdownOnlyWhenCountdownOpenAndEveryoneReady() {
            HandProgressionService progression = createProgression(4_000L);
            Player host = new Player("Host", "host", 1000);
            Player p2 = new Player("Player2", "p2", 1000);
            Game game = createShowdownGame(List.of(host, p2));
            long handBefore = game.getHandNumber();

            // Countdown not open yet: nothing happens even though everyone is ready
            host.setReadyForNextHand(true);
            p2.setReadyForNextHand(true);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                assertFalse(progression.completeReadyCountdownIfEveryoneReady(game));
            }
            assertEquals(handBefore, game.getHandNumber());

            // Countdown open but one player not ready: nothing happens
            host.setReadyForNextHand(false);
            p2.setReadyForNextHand(false);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                progression.openReadyGate(game);
            }
            host.setReadyForNextHand(true);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                assertFalse(progression.completeReadyCountdownIfEveryoneReady(game));
            }
            assertTrue(game.isReadyCountdownActive());
            assertEquals(handBefore, game.getHandNumber());

            // Countdown open and everyone ready: next hand is dealt
            p2.setReadyForNextHand(true);
            try (LockLease _ = roomCoordinator.acquire(GAME_ID)) {
                assertTrue(progression.completeReadyCountdownIfEveryoneReady(game));
            }
            assertEquals(handBefore + 1, game.getHandNumber());
        }
    }
}
