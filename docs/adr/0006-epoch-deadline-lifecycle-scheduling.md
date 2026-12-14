# 0006: Epoch-Deadline Lifecycle Scheduling and Recovery Resumption

We decided to store all game timer deadlines as exact wall-clock timestamps (milliseconds since the Unix epoch) in the room state, and have background timer callbacks verify their timer version counter before running so timers can safely resume after a server restart.

## Context

A Texas Hold'em match relies on several background timers (`ScheduledEventType`: `TURN_TIMEOUT`, `AUTO_ADVANCE`, `READY_OPEN`, `READY_TIMEOUT`, `GAME_END`, `CLEANUP`, `DISCONNECT_GRACE`, `GAME_INACTIVITY`, and `LOBBY_INACTIVITY`), including reconnect grace periods (120s default), round-end pauses (0ms default), between-hand ready countdowns (30s default), and finished-game cleanup delays (20s default). Standard Java `ScheduledFuture` handles live only in RAM and vanish when the server restarts, while persistent job schedulers like Quartz require an external database.

## Decision

1. **Save Deadlines in Game State**: Store each timer as a `ScheduledEvent` in `Room.scheduledEvents`: its exact wall-clock deadline (`at`) and a `timerVersion` taken from the room's `timerVersionCounter`, so they are saved to disk as part of the `Room` record.
2. **Ignore Outdated Timer Callbacks**: When a timer fires on the virtual-thread `taskScheduler` (`com.pokergame.timers.TimerRegistry`), `RoomService` locks the room and submits `TimerFired`; the room checks whether the timer's version is still the one it wants. If the game has already moved on (for example, a player acted before their turn timer ran out), the outdated callback does nothing.
3. **Resume Timers on Startup**: When `RoomService.start()` loads saved rooms on server startup, it submits `ServerRestarted` to each and then syncs its timers with the saved deadlines:
   - If the deadline is still in the future, it schedules a timer for the remaining time.
   - If the deadline already passed while the server was down, it runs the task immediately.

## Consequences

- Turn timers, ready countdowns, and disconnect grace periods survive server restarts without an external database.
- Outdated timer callbacks can never accidentally advance or corrupt a newer hand or betting round.
- Sending exact wall-clock deadlines (`turnDeadlineEpochMs`, `readyCountdownDeadlineEpochMs`) lets the frontend draw accurate countdown bars regardless of network delay.