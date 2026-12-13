# 0007: RoomCoordinator Single-Boundary Concurrency Model

**Status**: Accepted (Supersedes [ADR-0005](0005-hierarchical-monitor-locking-order.md))

We decided to protect all concurrent reads and updates to a room and its game behind a single per-room lock inside `com.pokergame.runtime.RoomService` (managed by package-private `com.pokergame.runtime.RoomLocks`), replacing the old four-layer lock hierarchy from [ADR-0005](0005-hierarchical-monitor-locking-order.md).

## Context

Under ADR-0005, thread safety relied on four nested locks spread across the codebase: a per-room `ReentrantLock` in an AOP boundary, a per-player `ReentrantLock` in the WebSocket listener, `synchronized (room)` blocks, and `synchronized (game)` blocks.

Spreading four locks across controllers, aspects, listeners, and services caused three problems:
- **Hard to Verify**: Checking whether a REST request, WebSocket action, disconnect handler, or timer callback was thread-safe required tracing locks across multiple classes and packages.
- **Replaced Instances**: Whenever a room record or state in memory is replaced by a newer instance under the same `roomId`, any `synchronized` monitor tied to an earlier object reference no longer serializes callers looking up the room by ID.
- **Deadlock Risk**: Any refactor that accidentally acquired `Room` and `Game` locks in the wrong order risked deadlocking the server.

### Why Not Just `synchronized (room)` and `synchronized (game)`?

In a codebase where a single mutable object instance stays fixed in place for the lifetime of a table, `synchronized (room)` might seem enough. In this server, `synchronized` on `Room` and `Game` breaks down for four concrete reasons:

1. **Immutable `Room` Replacement Can Leave a Request Holding an Outdated Reference ([ADR-0008](0008-explicit-room-runtime-with-immutable-room-state.md)).** Every accepted command in `RoomService` creates a new immutable `Room` record and replaces the entry in `RoomService`'s live rooms map. Consider what happens if the `Room` object's monitor is the only lock:

   - Thread A locks the current `Room` instance. Thread B looks up the same instance and waits for its monitor.
   - Thread A applies a change, stores the new `Room` record under the same `roomId`, and releases the old instance's monitor.
   - Thread B acquires the old monitor and acts on an outdated `Room`, missing A's change.

   To prevent this, Thread A and Thread B acquire the same lock by `roomId` **before looking up the live `Room`**. Thread A holds that lock through the rule check, store write, timer sync, and view broadcast; Thread B waits on `roomId` and looks up the latest `Room` only after acquiring the lock.
2. **Locking Before the Object Exists (or While It Is Being Deleted)**: When `RoomService.create` creates a new room or `StartGame` starts a match inside it, the `Room` or `Game` does not exist yet (you cannot write `synchronized (game)` on `null`). Similarly, checking a player's `membershipId`, applying a change, saving through `RoomStore.save` (or `delete` on close), and syncing timers must happen inside one continuous lock; if you only locked `synchronized (room)` *after* looking it up in the map, another thread could replace or remove the room between the map lookup and the `synchronized` block.
3. **Two Objects (`Room` + `Game`) Mean Constant Deadlock Risk**: Because a table has both a `Room` (config, members, host, scheduled events) and a `Game` (cards, pots, turns), using `synchronized` on separate objects would require every caller to acquire locks in a fixed order. One lock per `roomId` covers both `Room` and `Game` together.
4. **`try-with-resources` and Cross-Room Guard (`RoomLocks.RoomLease`)**: `RoomLocks.RoomLease` implements `AutoCloseable` over a `ReentrantLock` (`try (RoomLease _ = roomLocks.acquire(roomId))`) inside `RoomService`. Because `RoomLocks` is package-private to `com.pokergame.runtime` and every entry point goes through `RoomService`, no code outside the runtime can touch room state without holding the lock, and cross-room lock attempts fail immediately with `IllegalStateException`.

## Decision

1. **One Gatekeeper per Room (`RoomService` + `RoomLocks`)**: Every operation that reads or changes a room—REST endpoints, WebSocket actions, connect/disconnect events, scheduled timers, background WAL save retries, startup recovery, and shutdown—enters `RoomService` and acquires the room lock once through `RoomLocks.acquire(roomId)`.
2. **Lock by `roomId` String, Not Object Instance**: `RoomLocks` locks on the room's UUID string using per-room `ReentrantLock` entries, reserving an entry while waiters are queued and removing it once nobody holds or waits for it. Callers acquire that lock before looking up the live `Room` and hold it through `Room.handle`, `RoomStore.save` / `delete`, `RoomTimers.sync`, and `RoomPublisher.send`.
3. **No Cross-Room Locking**: A thread that already holds the lock for Room A is forbidden from acquiring the lock for Room B (`IllegalStateException` is thrown immediately via a `ThreadLocal` guard). Rooms never lock each other.
4. **Same-Room Reentrancy**: If a method already holding `RoomLocks` for Room A acquires it again for Room A on the same thread, it re-enters cleanly without deadlocking until the outermost `RoomLease` closes.
5. **No Locks Elsewhere**: Nothing outside `com.pokergame.runtime` acquires room locks, and `room` records contain no locks or `synchronized` blocks.
6. **Global Lookup Maps**: Server-wide state outside per-room entries (the case-insensitive room-name index in `RoomService`, session-to-principal maps in `web.socket`, and rate-limit bucket maps) uses `ConcurrentHashMap` or brief isolated locks. A thread must never hold a global map lock while waiting to acquire a room lock.
7. **DTO Views at the Boundary**: Callers outside `com.pokergame.runtime` never receive a `Room`; `RoomService` returns immutable DTO views (`RoomDataResponse`, `PublicGameStateResponse`, `PrivatePlayerState`) or `Result` values built under the lock.

## Consequences

- Developers only need to follow one rule for thread safety: go through `RoomService`, which acquires `RoomLocks` once per `roomId`.
- Prevents race conditions and half-updated state across player actions, state broadcasts, disconnect cleanup, and timers.
- Different poker rooms run completely in parallel without blocking each other.
- Any accidental attempt to lock two rooms at once fails immediately with a clear `IllegalStateException` instead of freezing the server in a deadlock.