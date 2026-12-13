# Backend Redesign Plan

Temporary working document for the `redesign` branch (cut from `dev` at `34e1a14`). Delete it in step 9, after `docs/ai/PROJECT.md`, `GLOSSARY.md`, `AGENTS.md`, `CODING_STANDARDS.md` and the ADRs describe the new design.

**On this branch, this document overrides `AGENTS.md`, `docs/ai/PROJECT.md`, `CODING_STANDARDS.md` and the ADRs where they conflict.** Those files describe the old code until each step updates them.

## Goal

Replace the tangle of shallow lifecycle services, Spring AOP mutations, scattered timers and cross-wired listeners with a few deep modules:

- One immutable `Room` aggregate that decides everything.
- One room runtime that every entry point goes through.
- Plain adapters at the edges.

The work is a clean rewrite from the bottom up. Parts that are already good are copied across: the WAL store and keyring, security and rate limits, `HandEvaluator`, `PotCalculator` and `ShowdownResolver`. Old code is reference only; read it from the `../Poker-dev` worktree, from `git show dev:<path>`, or with IntelliJ's "Compare with Branch".

### Old and new packages

Old packages, from today's imports. `enums` and `exception` are left out, because almost every package imports them. Double arrows are import cycles. The dotted arrow is not an import: the AOP aspect wraps service methods at run time.

```mermaid
flowchart LR
    controller --> service
    advice --> service
    controller --> security
    advice --> security
    controller --> dto
    advice --> dto
    config <-->|cycle| service
    config --> security
    config --> model
    service --> model
    service --> dto
    service --> security
    service --> persistence
    persistence --> model
    persistence --> dto
    model <-->|cycle| dto
    security <-->|cycle| util
    persistence -.->|AOP aspect wraps| service
```

New packages. Solid arrows are imports and all point one way. Dotted arrows are interfaces: the package at the tail implements an interface that the package at the head owns.

```mermaid
flowchart LR
    web --> runtime
    web --> room
    web --> views
    timers --> room
    runtime --> room
    runtime --> views
    runtime --> persistence
    views --> room
    persistence --> room
    web -.->|implements RoomPublisher| runtime
    timers -.->|implements RoomTimers| runtime
    runtime -.->|implements RecoveryStatus| persistence
```

## Fixed constraints

- **Frontend contract frozen.** These stay exactly as they are:
  - REST paths and status codes
  - STOMP destinations
  - DTO JSON shapes
  - `ProblemDetail` errors
  - JWT claims
  - `(handNumber, stateRevision)` ordering

  Step 1 adds one thing to the contract before it is frozen: a `RECEIPT` for every `SUBSCRIBE` that carries a `receipt` header. The only other allowed change is fewer redundant broadcasts: a view is sent only when it changed (see Runtime). `../frontend-poker` needs no change.
- **Configuration names kept.** `application*.properties` keys and environment variables keep their names, so deployment config and the test profiles still work. The one exception is a `logging.level.<package>` key whose package is deleted: it moves to the new package and keeps its environment variable (step 8).
- **Single server, permanently** (ADR-0003). The room lock, live state and timers are in memory, with one WAL writer per room.
- **`dev` is frozen** until `redesign` merges.

## Modules

All under `com.pokergame`. Helper classes inside a module are package-private; only each module's interface is public. For `room`, the interface is `Room.handle` plus its immutable records, which `views` and `persistence` read; the rule classes behind `handle` are package-private.

| Package | Owns | Must not contain |
| --- | --- | --- |
| `room` | The `Room` aggregate: config, members, host, lobby phase and optional `Game`, as immutable records. All poker rules (betting, pots, showdown, seating, ready gate, hand evaluation). Departure, forfeit, claim-win and game-end rules. Commands, outcomes, domain events. The scheduled events the room wants. The `Deck` record (a shuffled deck is passed in; the room never shuffles). | Spring, Jackson annotations, logging, locks, `Clock` (time is passed in), randomness, I/O, DTOs |
| `runtime` | `RoomService`, with the methods `web` calls: `create`, `findRoomId`, `join`, `submit`, the named read methods, `checkMembership`, `onSocketConnected` / `onSocketDisconnected`. The timing settings records (`poker.game`, `poker.room`) and the `Clock` bean. The room lock (`RoomLocks`), the live rooms map, the case-insensitive room-name index, open WebSocket connections per membership and the last-tab rule, `roomId` and `membershipId` generation, choosing which views to send, the `DeckSource` seam (secure shuffle in prod, stacked deck in runtime tests), the `membershipId` check, lazy lobby expiry, keeping the old state on failure, calling `RoomStore.save` / `delete` and the save-retry loop, startup steps 2–3, the "recovery finished" flag (it implements `persistence`'s `RecoveryStatus`), sending domain events, shutdown, logging outcomes, MDC log context (`MdcKeys`, `MdcUtils`). The outward interfaces `RoomTimers` (implemented by `timers`) and `RoomPublisher` (implemented by `web`). | Poker rules, WAL details (records, checkpoints, compaction); handing a `Room` to `web` |
| `timers` | Starting and stopping timers so that running timers match the scheduled events the room wants: it implements `runtime`'s `RoomTimers`. The `TaskScheduler` adapter and its Spring setup (the virtual-thread scheduler, `@EnableScheduling`). When a timer fires, it calls the callback `runtime` passed with `sync`. | Deciding what a timer does |
| `views` | Public snapshot, `PrivatePlayerState` and `RoomDataResponse` projections (pure functions of `Room` and the current time), the game-end summary, and the state DTOs, including the compact card strings the frontend reads (`"AS"`, `"10D"`). | Changing state, sending messages |
| `persistence` | The `RoomStore` interface and its encrypted WAL implementation: the whole write sequence (PREPARE/COMMIT, checkpoints, compaction thresholds, write-failure tracking), keyring, quarantine, deletion tombstones, and the health indicator (DOWN until startup recovery finishes, then UP). Serializes `Room` records directly as JSON. Loads every saved room at startup and quarantines the ones that fail. It is the only owner of which rooms are unsaved. The `RecoveryStatus` interface the health indicator reads. A no-op `RoomStore` when `poker.persistence.enabled=false`. Its own strict JSON mapper. | Anything from `runtime`, `timers` or `web`; locks; servlet filters |
| `web` | REST controllers, STOMP handlers, JWT and security filters (the JWT filter and the STOMP auth interceptor also set the MDC keys for each request), rate limits, payload caps, CORS, trusted-proxy handling, error mapping to `ProblemDetail`, the STOMP auth interceptor (authentication and destination whitelist; it asks `runtime.checkMembership` on `CONNECT`, `SUBSCRIBE` and `SEND`), the subscribe-receipt interceptor, the recovery traffic gate (always created; 503 until `runtime` reports recovery finished), request DTOs, `TokenResponse` and `PlayerFeedbackResponse`, password hashing, Spring configuration, the WebSocket connect/disconnect listener (it tells `runtime`), WebSocket rate-limit bucket cleanup, `SecurityUtils`, `LogThrottler`, and the `RoomPublisher` implementation that sends over STOMP. WebSocket classes live in `com.pokergame.web.socket`. | Its own `membershipId` checks (it asks `runtime`), `Room` objects, room rules |

**Dependency direction:** every import points one way, so each step compiles before the next one exists.
- `web` calls `runtime`. `web` also imports `room`'s commands and refusal codes and `views`' DTOs.
- `timers` implements `runtime`'s `RoomTimers` and reads `room`'s `ScheduledEvent` records. It reaches `runtime` only through the callback passed with each `sync` call.
- `runtime` calls `room`, `views` and `persistence`.
- `views` and `persistence` call `room` (to read and to serialize its records) and nothing else in the project.
- `room` depends on nothing in the project.
- Interfaces that `runtime` calls outward live in `runtime` and are implemented further out: `RoomTimers` by `timers`, `RoomPublisher` by `web`. The exceptions are `RoomStore` and `RecoveryStatus`, which live in `persistence`, because `runtime` → `persistence` already points the right way; `runtime` implements `RecoveryStatus`, so the health indicator needs no bean looked up by name. `runtime` tests use fakes of all three; no mocks.

**Spring wiring:** there is no central wiring class. Each implementation is a `@Component` in its own module, found by component scanning, and `runtime`'s constructor asks for `RoomTimers`, `RoomPublisher` and `RoomStore` and gets whatever implements them. `timers` never holds a reference to `runtime`: `runtime` passes a "timer fired" callback with every `sync` call, the same way Spring's `TaskScheduler.schedule(Runnable, …)` takes the work to run. So there is no bean cycle between our modules, and no `@Lazy` or `ObjectProvider` between them.

The one place `@Lazy` is allowed is where our beans meet Spring's WebSocket configuration. Spring's broker configuration needs our STOMP interceptors, and they lead to beans (the messaging template, the outbound channel) that the same configuration creates. Today's code already does this (`@Lazy RoomService` in `WebSocketAuthInterceptor`, the `@Lazy` broker scheduler in `WebSocketConfig`). Two `TaskScheduler` beans exist, ours and Spring's `messageBrokerTaskScheduler`, so each is asked for by name: `timers` asks for `taskScheduler`, `WebSocketConfig` for `messageBrokerTaskScheduler`.

## Key shapes

These are illustrative sketches, not complete signatures. Names and field lists may change during the steps; the responsibilities may not.

### Room state: immutable records

```java
record Room(String roomId, RoomConfig config, List<Member> members, String host,
            Optional<Game> game,
            Map<ScheduledEventKey, ScheduledEvent> scheduledEvents, long timerVersionCounter) {
    Room { members = List.copyOf(members); scheduledEvents = Map.copyOf(scheduledEvents); }
    LobbyPhase phase() { ... }   // derived: no game -> LOBBY, InReview -> FINISHED, otherwise IN_GAME
    static Outcome create(CreateRoom command, Instant now, RoomTimings timings) { ... }   // not a RoomCommand: there is no room to handle it yet
    // named consequences (addMember, markDisconnected, endGame, ...) return a new Room; nothing ever changes an existing one
}

sealed interface Stage {
    record TurnToAct(GamePhase street, String currentPlayer) implements Stage {}                        // street != SHOWDOWN
    record RunningOut(GamePhase street) implements Stage {}                                             // street != SHOWDOWN; AUTO_ADVANCE runs
    record BetweenHands(HandPayout payout, ReadyGateState gate, Set<String> readyPlayers) implements Stage {}
    record InReview(GameEnd end, GamePhase phase, Optional<HandPayout> lastHandPayout) implements Stage {}
}
```

- **One stage value.** `Game` holds one `Stage` instead of separate `phase`, `readyGate`, `lastHandPayout`, `finalPotSettled` and `gameEnd` fields, and `Room` derives `LobbyPhase` from `game` and `stage`. The turn (`currentPlayer`) lives in `TurnToAct` and the ready marks (`readyPlayers`) live in `BetweenHands`; `Game` checks that every named player is in the game.

- **Room settings.** `RoomSettings` holds what the creator chose: room name, player cap, blinds, buy-in and the hashed password. Its constructor checks only that no part is null, so `web` can always build one. `RoomConfig` is `RoomSettings` plus `createdAt`. `CreateRoom` carries `roomId`, the host's name and `membershipId`, and a `RoomSettings`. `Room.create` is the one place that refuses settings that break a game rule or have a blank room name (`INVALID_ROOM_SETTINGS`); the `RoomConfig` constructor repeats that check only as a last defence.
- Every field is a record, an enum, a primitive, a `String`, an `Instant`, an `Optional` of one of these, or an unmodifiable collection. A unit test checks that every collection refuses changes.
- **Redacted `toString()`.** A record prints every field by default, so any record holding a password hash, hole cards or deck cards overrides `toString()` to hide them. A unit test checks that those values never appear in `toString()`.
- A deal returns the cards and a new `Deck` whose next-card position has moved forward past them. The shuffled list is shared, never copied:

  ```java
  record Deck(List<Card> cards, int next) {
      Deck { cards = List.copyOf(cards); }
      DealtCards deal(int count) { return new DealtCards(cards.subList(next, next + count), new Deck(cards, next + count)); }
  }
  record DealtCards(List<Card> cards, Deck rest) {}
  ```
- New state reuses every unchanged part, so a command creates only a few small objects.
- **Read-only queries** such as `legalActions()`, `minRaise()`, `claimWinEligible(player)` and `lobbyExpired(now)` are public methods on the records, so `views` never repeats a betting rule. They are not record components, so they are never saved.
- **The `roomId` is also the `gameId`** (ADR-0004).

### Rules: a command in, an outcome out

There is no separate rules class: callers tell the room what happened. Only the runtime calls `handle`. Inside the `room` package the code has four layers, and a call only goes down a layer:

1. **Router:** `Room.handle`, `route` and `handleTimer`. A fired timer goes to a handler, or straight to `GameFlow` when there is nothing to check first.
2. **Handlers**, one package-private class per kind of command: `LobbyRules` (join, leave, start the game), `BettingRules` (act, legal actions, minimum raise), `ReadyRules` (ready, unready) and `DepartureRules` (disconnect, reconnect, claim win, server restarted, a turn or a disconnect grace running out in a game). A handler checks everything first, applies one consequence, then calls `GameFlow`. **Handlers never call each other.**
3. **`GameFlow`**, package-private: the one place that decides what happens next and starts or stops the hand timers (`TURN_TIMEOUT`, `AUTO_ADVANCE`, `READY_OPEN`, `READY_TIMEOUT`, `GAME_END`). It settles the hand, runs the board out, deals the next street, starts the turn timer, opens the ready gate, deals the next hand, takes players out of a game and ends the game. It never calls a handler.
4. **Consequences:** named poker methods on `Room`, `Game`, `Player`, `Seating` and `BettingRound` (`call`, `dealNextStreet`, `settleHand`, `markDisconnected`, `endByForfeit`, ...). They change state and return the new record; they never decide what comes next and never call `GameFlow`. `Game` consequences take no `Instant` and no `RoomTimings`, and each returns a legal resting state (after `call`, the turn has already passed on). `Room` consequences own disconnect grace, the two inactivity timers and `CLEANUP`. Below them sit the stateless maths: `PotCalculator`, `ShowdownResolver`, `HandEvaluator` and `Deck`.

The `withX` copy methods are private to their record, except `Room.withGame`, which is package-private for `GameFlow`. So no rule builds state field by field. The `stateRevision` rule stays in one place, `Room.countRevision`, and the stale-timer check in `Room.handleTimer`.

```java
// on Room: the router
public Outcome handle(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
    return countRevision(route(command, now, freshDeck, timings));
}

private Outcome route(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
    return switch (command) {
        case StartGame s   -> LobbyRules.startGame(this, s, now, freshDeck, timings);
        case PlayerReady r -> ReadyRules.markReady(this, r, now, freshDeck, timings);   // may start a hand
        case PlayerActed a -> BettingRules.apply(this, a, now, timings);                // ignores the deck
        case TimerFired f  -> handleTimer(f, now, freshDeck, timings);
        // ...
    };
}

// a handler: check everything, apply one consequence, then ask GameFlow what happens next
static Outcome markReady(Room room, PlayerReady command, Instant now, Deck freshDeck, RoomTimings timings) {
    // ... refuse if the countdown is closed, the player is out, ...
    Room ready = room.markReady(command.playerName(), now, timings);
    return new Applied(GameFlow.completeCountdownIfEveryoneReady(ready, now, freshDeck, timings), List.of());
}

sealed interface RoomCommand  // JoinRoom, LeaveRoom, StartGame, PlayerActed, PlayerReady, PlayerUnready,
                              // ClaimWin, PlayerDisconnected, PlayerReconnected, TimerFired, ServerRestarted
sealed interface Outcome      // Applied(Room next, List<DomainEvent> events) | Rejected(RejectionCode code, String reason)
sealed interface DomainEvent  // PlayerNotice, MembershipEnded, RoomClosed(Optional<ClosedReason> reason)
```

- **Fresh deck on every command.** The runtime shuffles a new `Deck` before every command and passes it in. The room uses it only if the command starts a hand; one command never starts more than one hand. The room stays pure (same inputs, same output), and room tests pass the exact cards they want, with no fake.
- **Timings are passed in.** `RoomTimings` holds the durations from the `poker.game` and `poker.room` settings (turn allowance, ready countdown, disconnect grace and so on). It is a plain value passed to every `handle` call, never stored in `Room` and never saved.
- **No randomness, I/O or logging inside `room`.** `runtime` generates `roomId` and `membershipId` and puts them in `CreateRoom` and `JoinRoom`. `web` hashes the room password on create and checks it on join (see Join); `room` receives only whether the password matched. Input sanitizing stays in `web`. `runtime` logs outcomes; `room` never logs.
- **`stateRevision` lives on `Game`,** since a lobby has no game state to order. It is a `long`. `room` sets it to `1` when a hand starts and adds 1 whenever the `Game` record changes within a hand. Records compare by value, so the check is cheap and exact, and no DTOs are built to find out.
- **Validation boundary.** `web` checks the request format (lengths, characters, required fields). `Room.create` checks the game rules (blinds, buy-in, player count) and returns `Rejected`. Record constructors stay as a last defensive check.
- **Validate before building.** `handle` checks everything first. It returns `Rejected` with a code and a plain-words reason, or builds the new state. It never throws for a normal refusal.
- **Refusal codes say what happened, not which HTTP status to send.** `RejectionCode` is a plain enum with no HTTP or STOMP meaning, so two refusals that share a status today can still be told apart:
  - joining: `WRONG_PASSWORD`, `NAME_TAKEN`, `ROOM_FULL`, `ROOM_EXPIRED`
  - starting: `NOT_HOST`, `NOT_ENOUGH_PLAYERS`
  - playing: `NOT_YOUR_TURN`, `HAND_COMPLETE`, `INSUFFICIENT_CHIPS`, `CHECK_NOT_AVAILABLE`, `ILLEGAL_ACTION`, `TURN_EXPIRED`, `GAME_EXPIRED`
  - membership and lookup (from `runtime`): `MEMBERSHIP_ENDED`, `ROOM_NOT_FOUND`, `GAME_NOT_FOUND`
  - review: `GAME_STILL_RUNNING`

  The list is a starting point; step 1's mapping table decides the final set. `room` returns `Rejected`; `runtime` returns `Refused`. Rate limits, malformed JSON and bean validation never reach the runtime; they stay in `web`.
- **Rules that live in `room`:**
  - host-only start, whose turn it is, legal actions, claim-win eligibility
  - disconnect grace and forfeit, including a player who joins and never opens a WebSocket: their grace starts at join, as `WebSocketEventListener.registerInitialConnection` does today
  - host transfer
  - game end
  - lobby and game inactivity
  - overdue deadlines before their timer fires (see Runtime)
  - what happens after a server restart
- **Scheduled events are data.** Each scheduled event in `Room.scheduledEvents` has a kind (`ScheduledEventKind`: which timer it is, and so what happens when it fires), an `Instant`, a `timerVersion` (ADR-0006) and, for disconnect grace, the player's name. The kinds are today's `ScheduledGameTask` values (`AUTO_ADVANCE`, `READY_OPEN`, `READY_TIMEOUT`, `CLEANUP`, `TURN_TIMEOUT`, `GAME_END`; `NEW_HAND` is dropped because nothing starts it) plus disconnect grace, game inactivity and lobby inactivity. They form one enum, `ScheduledEventKind`. Scheduled events are kept in a map keyed by `ScheduledEventKey` (kind, plus the player for disconnect grace), so there is never more than one per key. Each new scheduled event takes its `timerVersion` from `timerVersionCounter`, which only ever goes up, so a version is never reused, even after disconnect, reconnect and disconnect again. A fired timer arrives as `TimerFired(kind, playerName, timerVersion)`, with `playerName` empty except for disconnect grace. It is current when all three match a scheduled event the room still wants; otherwise the room ignores it.
- **One disconnect deadline per player.** Each player whose grace is running has their own deadline, so several players can be in grace at once, each with their own version.

### Runtime: the only way to change a room

```java
private Outcome execute(String roomId, Caller caller, RoomCommand command) {
    try (RoomLease lease = roomLocks.acquire(roomId)) {        // ADR-0007, taken once
        Room before = rooms.get(roomId);
        if (before == null) {
            return new Rejected(ROOM_NOT_FOUND);
        }
        Instant now = clock.instant();                           // one time for the whole command
        Optional<Rejected> notMember = caller.checkMembership(before);  // ADR-0002; Anonymous skips
        if (notMember.isPresent()) {
            return notMember.get();                              // MEMBERSHIP_ENDED, checked before anything else
        }
        if (before.lobbyExpired(now)) {
            apply(roomId, before, before.closeExpiredLobby(now), now);  // same path as TimerFired(LOBBY_INACTIVITY)
            return new Rejected(ROOM_EXPIRED);
        }
        Outcome outcome = before.handle(command, now, decks.shuffled(), timings);
        if (outcome instanceof Applied applied) {
            apply(roomId, before, applied, now);
        }
        return outcome;                                          // Rejected, or a throw before rooms.put: `before` is still live
    }
}

// Every change goes through here: commands, create (before = null) and startup.
private void apply(String roomId, Room before, Applied applied, Instant now) {
    Room next = applied.next();                                  // stateRevision already set by room
    Optional<RoomClosed> closed = applied.findRoomClosed();     // the outcome carries a RoomClosed event, or not
    Broadcasts out = closed.isPresent()
            ? Broadcasts.none()                                  // the RoomClosed event carries the closing message
            : broadcasts(before, next, now);                     // runtime picks which views to build; build first: a failure here keeps `before`
    if (closed.isPresent()) {
        rooms.remove(roomId);
        roomNames.release(before);
        connections.clear(roomId);
        store.delete(roomId);                                    // never throws: a failed delete is retried
    } else {
        rooms.put(roomId, next);                                  // keep the new state
        roomNames.update(before, next);                              // free the name when the game ends
        connections.remove(roomId, applied.events());      // MembershipEnded: drop that player's sessions
        store.save(roomId, next);                                // never throws: failures are retried (ADR-0001)
    }
    roomTimers.sync(roomId, List.copyOf(next.scheduledEvents().values()),   // a closed room wants no timers: this stops them all
            fired -> timerFired(roomId, fired));
    publisher.send(out, applied.events());                        // a send failure is logged; the new state stays
}

// What web calls. Each returns Result<T>: Ok(T) or Refused. None of them hands web a Room.
public Result<CreatedRoom> create(RoomSettings settings, String hostName);   // web builds RoomSettings, with the password already hashed
public Optional<String> findRoomId(String roomName);             // name index, no room lock
public Result<Optional<String>> findPasswordHash(String roomId);  // the lobby's hash, or the refusal a join gets first
public Result<Joined> join(String roomId, String playerName, boolean passwordMatched);
public Result<Optional<PublicGameStateResponse>> submit(String roomId, Caller.Player caller, RoomCommand.PlayerCommand command);
public Result<RoomDataResponse> readRoom(String roomId, Caller.Player caller);
public Result<PublicGameStateResponse> readPublicState(String roomId, Caller.Player caller);
public Result<PrivatePlayerState> readPrivateState(String roomId, Caller.Player caller);
public Result<PublicGameStateResponse> readReview(String roomId, Caller.Player caller);
public Result<Void> checkMembership(String roomId, Caller.Player caller);   // STOMP CONNECT, SUBSCRIBE and SEND
public Result<Void> onSocketConnected(Caller.Player caller, String sessionId);
public void onSocketDisconnected(Caller.Player caller, String sessionId);
```

- **`Caller`** has two variants: `Player`, carrying the name, roomId and membershipId from the JWT, and `Anonymous`. Work the server starts itself (timers, connection changes, recovery) has no caller: it checks only that the room still exists. Only `POST /api/room/create` and `POST /api/room/join` use `Anonymous`. Every other route, including `GET /api/room/{roomId}`, uses a `Player` caller with an active membership, as today. `checkMembership` returns `Rejected(MEMBERSHIP_ENDED)` instead of throwing, and runs before anything else, so a stale token can never close an expired lobby or learn more than "membership ended".
- **`web` never holds a `Room`.** Every method `web` calls returns one result type: `Ok` with what `web` needs (the new `membershipId` on join, the public state on claim-win, a DTO from a read), or the `Rejected`. `execute` is private. The read methods check what may be viewed under the room lock (ADR-0007): `GAME_NOT_FOUND` before a game exists or after its cleanup deadline, `GAME_STILL_RUNNING` on review while play goes on.
- **Membership on STOMP frames.** The STOMP auth interceptor calls `checkMembership(roomId, caller)` on `CONNECT`, `SUBSCRIBE` and `SEND`. It takes the room lock and checks the `membershipId` (ADR-0002) without changing anything, and answers `MEMBERSHIP_ENDED` or `ROOM_NOT_FOUND` truthfully. The interceptor throws only on `MEMBERSHIP_ENDED`: as today, a room that no longer exists passes (`WebSocketAuthInterceptor` line 237), so a `SEND` to it then gets a `GAME_NOT_FOUND` feedback message and the session stays open. That is a STOMP rule, so it lives in `web`. Step 1's refusal mapping table records this. On a refusal the interceptor throws, so Spring sends an `ERROR` frame and closes the session, as today. Checking `SEND` only inside `execute` would instead send a feedback message and leave the session open, which breaks the contract. `execute` still checks again.
- **Overdue deadlines before their timer fires.** A deadline can pass a moment before its timer runs. Today's server already checks four of them on the request itself, in two different ways:
  - **Closing: lobby inactivity.** Before any command or read for a `Player` or anonymous caller, the runtime asks `Room.lobbyExpired(now)`. If it is true, it closes the lobby on the normal `TimerFired(LOBBY_INACTIVITY)` path (deletion tombstone, `RoomClosed` event, timers stopped) and returns `Rejected(ROOM_EXPIRED)`. `web` maps that to today's responses: `400` "Room has expired due to inactivity." on join, `404` "Room not found" on the other routes. So a read is not always read-only.
  - **Refuse only: the other three.** These refuse the request and change nothing; the timer does the work when it fires.
    - An action after the turn deadline: `TURN_EXPIRED`.
    - An action, ready, unready or claim-win after the game-inactivity deadline: `GAME_EXPIRED`.
    - `/state`, `/private-state` or `/review` after the cleanup deadline: `GAME_NOT_FOUND` (today's `404` "Game not found").

  `room` checks the first two inside `handle`, using the `now` it is given; the read methods check the third.
- **Room names** live in the name index, a concurrent map that is never held while waiting for a room lock (ADR-0007 rule 6). Names are matched ignoring case, as today.
  - `create` takes the new room's lock first, then reserves the name with one atomic `putIfAbsent`, calls `Room.create`, and passes the result to `apply`, which puts it in `rooms` and starts its timers. The host's first-connection grace starts here, as it does for a joiner. A join that finds the name waits on that lock, so it always finds the room. If the name is taken, `create` returns `NAME_TAKEN`; if building fails, it releases the name.
  - Releasing a name uses `roomNames.remove(name, roomId)`, which removes it only if it still points at this room, so cleaning up a finished room can never take the name from a new room that reused it.
  - The name is released as soon as the game finishes, not when the finished room is removed, so a new room can take the name while players still read the review (`eaaa3b6`).
  - The name is released when the room closes.
  - At startup, if two loaded unfinished rooms have the same name, the first keeps it and a warning is logged.
- **Join:** `web` first calls `findRoomId(roomName)` (the name index, without the room lock, ADR-0007 rule 6), so it has the `roomId` for today's join-password rate limit, keyed by `(clientIp, roomId)`. It checks that limit, then calls `findPasswordHash(roomId)`. Under the room lock, that refuses a missing, expired or already-started room exactly as `join` would, so no password hashing runs for those, and otherwise returns the room's hash, or empty when it has none. `web` runs `passwordEncoder.matches` itself, outside the lock, because a BCrypt check takes tens of milliseconds and would hold up every command and timer of the room; a room without a password counts as matched. It then calls `join(roomId, playerName, passwordMatched)`, which takes the lock, makes the same refusals again (the room may have changed in between) and passes the flag to `room` in `JoinRoom`, so the refusal order is unchanged. `web` records a failed attempt for `(clientIp, roomId)` only on `WRONG_PASSWORD`. The hash leaves `runtime` only for this check, and is never logged or sent. The result carries the new `membershipId`, and `web` mints the JWT.
- **Which messages go out.** After an applied change, `runtime` compares the records and builds only the views that changed; `views` builds one view from one state. The room view goes to `/room/{roomId}` if members, host, phase or config changed. Once a game exists, the public view goes to `/game/{gameId}` if `Game` or the members changed (player connection status shows in the public game state). Each player's private view goes to that player if `Game` changed, routed by `playerName:roomId:membershipId`, the principal name Spring's `/user/queue/private` destination uses, so `Broadcasts` carries each player's `membershipId`. Nothing else is sent. This is the "fewer redundant broadcasts" allowed by the frozen contract.
- **Messages are sent while holding the room lock.** Room data and private state carry no `stateRevision`, so their order on the wire must match the order of changes. Spring's in-memory broker channel does not block, so this costs little.
- **What `RoomPublisher` does with each domain event.** `PlayerNotice`: today's `PLAYER_NOTIFICATION`, a `PlayerFeedbackResponse` sent to that player on `/user/queue/private`, for example when the room turns the action a player sent into a different one and says why (`PlayerActionService` lines 128–132). `MembershipEnded`: clears that player's WebSocket rate-limit bucket (`runtime` removes the connections itself). `RoomClosed`: if it has a reason (`HOST_LEFT`, `INACTIVITY`), the room message with that `closedReason`; the review cleanup has no reason and sends nothing, as today. Either way it clears every member's bucket.
- **Shutdown.** `server.shutdown=graceful` is set in `application.properties`. `runtime` stops as a `SmartLifecycle` in a later shutdown phase than the web server's graceful wait, so no REST request is still being handled when it sets its one `shuttingDown` flag. From then on it ignores new commands, socket changes and timer firings without replying, so tabs closing during shutdown cannot start forfeits. Then `RoomTimers.cancelAll()`, then one last save or delete for each unsaved room, each under that room's lock.
- **Save failure** (ADR-0001):
  - Accepted play stays in memory and its domain events are sent once.
  - The room is marked unsaved.
  - The latest state is retried every `poker.persistence.retry-interval-ms` (5 s by default) and on the next change, under the room lock.
  - Each failure is logged. Health stays UP: it reports only whether startup recovery has finished.
- **Room closed** (the `RoomClosed` branch above, which builds no views): the room leaves `rooms`, its name and connections are released, its timers stop, and `RoomStore.delete` removes it. A failed delete is retried like a failed save.

#### Connections (inside `runtime`)

Connection counting lives in `runtime`, not in its own module, so it changes only under the room lock. A separate module would count outside the lock, so a quick close-and-reopen could deliver "disconnected" after "reconnected"; it would also form a cycle, because `runtime` must tell it when a membership ends.

Connections are tracked as a set of session IDs per `(roomId, playerName, membershipId)`, not a number, so a repeated disconnect event for the same session cannot count twice, and tabs from an old membership never count for a new one after a rejoin. `web`'s WebSocket listener calls `onSocketConnected` and `onSocketDisconnected` with the `Player` caller from the session. Both check the membership under the same room lock as the count, so a membership that ended a moment after `CONNECT` was checked can never cause a `PlayerReconnected`. `web` keeps a `sessionId` → principal map, because a disconnect event does not always carry the user, and removes the entry on disconnect. If `onSocketConnected` refuses, `web` closes that session.

| Sessions before | After | Runs |
| --- | --- | --- |
| 0 | 1 | `PlayerReconnected` |
| 1 | 2+ | nothing |
| 2+ | 1+ | nothing |
| 1 | 0 | `PlayerDisconnected` |

- A player's first connection after joining is also 0 → 1: `PlayerReconnected` stops the grace started at join.
- When a membership ends or the room closes, `runtime` removes or clears its connections directly.
- The count starts empty after a restart.
- Closing the last tab does **not** clear the player's WebSocket rate-limit bucket. Exceeding the limit closes the session, so clearing on disconnect would let a spammer reconnect with a fresh bucket. Buckets are cleared when the membership ends or the room closes (see `RoomPublisher`), and idle buckets are evicted periodically, as today (`RateLimitService.periodicWsCleanup`).

### Timers

`timers` implements `runtime`'s `RoomTimers` interface:

```java
interface RoomTimers {
    void sync(String roomId, List<ScheduledEvent> wanted, Consumer<ScheduledEvent> onFire);
    void cancelAll();                                            // shutdown
}
```

`sync` compares the scheduled events the room wants with the timers running now. Timers are keyed by kind plus player name (for disconnect grace). It starts missing timers, stops unwanted ones, and replaces any whose time or `timerVersion` changed. It cancels with `future.cancel(false)`, never `true`, so a timer whose callback is running never interrupts itself, and when a timer finishes it removes its entry only if the entry is still that same timer. It asks Spring for the `TaskScheduler` named `taskScheduler`.

The runtime calls `sync` after every applied change and after startup loading. A failed command needs no call, because the old state's timers are still the running ones.

A timer that fires calls the `onFire` callback it was given, and `runtime` runs `TimerFired(kind, playerName, timerVersion)`, skipping a room that closed while the timer waited for the lock. The room ignores old versions. A scheduled event already in the past at startup fires immediately. If the scheduler refuses a task while shutting down (`TaskRejectedException`), `timers` logs it and drops it.

### Views

Views are pure functions of `Room` and the current time: `publicView(room, now)`, `privateView(room, playerName)` and `roomView(room, now)`, plus `roomView(room, now, closedReason)` for a room that has just closed. The time fills `serverTimeEpochMs`.

- **Contents:** hole-card and deck hiding, legal actions, minimum raise, turn deadline, dealer and blind seats, showdown results and the game-end summary.
- **The review endpoint** is the public view of a finished room.
- **Game-end data** is stored as a domain record, never as a DTO. It carries everything `/review` shows today: winner, winning chips, reason, final standings, whether it was a forfeit or abandoned, the forfeited players, the message, and the final roster, kept after players leave.

### Persistence and startup

- **Copied with two changes.** `EncryptedWalStore`, `EncryptionKeyring`, quarantine and compaction are copied across, except:
  - **No lock code.** The store no longer imports `RoomCoordinator` or `LockLease` or asserts the room lock. `runtime` holds the room lock around every call into the store.
  - **One `save` call.** Today `DurableMutationAspect` drives the store step by step: PREPARE, COMMIT, a checkpoint after an uncertain tail, the `compactAfterRecords` / `compactAfterBytes` check, and recording write failures. All of that moves inside `RoomStore.save(roomId, room)`, so `runtime` knows nothing about records, checkpoints or compaction.
- **`RoomStore`** is the interface `runtime` uses: `save`, `loadAll`, `delete`, `quarantine(roomId, reason)` and `unsavedRoomIds`. `runtime` calls `quarantine` for a room that loads but fails `ServerRestarted`, as today's recovery quarantines restoration errors. The store is the only owner of which rooms are unsaved; a successful save clears that room. It holds no room locks, but different rooms can call it at the same time, so its own maps are thread-safe.
- **Health.** `PersistenceHealthIndicator` stays in `persistence`, cut down to what is used. It is DOWN until startup recovery finishes and UP after that, with no detail fields: `/actuator/health` never shows details (Spring's default), and the Docker and compose health checks read only the HTTP status (`503` or `200`). It reads recovery from `RecoveryStatus`, a one-method interface in `persistence` that `runtime` implements, so `persistence` imports nothing from `runtime`. Today's `MEMORY_ONLY` mode, unsaved-room count, WAL count and last-error fields, and the readiness events (`REFUSING_TRAFFIC` / `ACCEPTING_TRAFFIC`), are dropped: nothing reads them, because readiness is exposed only on Kubernetes. Save failures still show in the logs.
- **Persistence off.** `poker.persistence.enabled` is `false` by default and in the `test` and `frontend-e2e` profiles. Then a no-op `RoomStore` saves nothing and loads nothing, and the WAL beans and the health indicator are not created, as today. The switch stays inside `PersistenceConfiguration` as `@ConditionalOnProperty`. The traffic gate in `web` is always created; with persistence off, recovery counts as finished straight away, so it never refuses.
- `Room` records go to JSON with Jackson and then into the existing encrypted frames. There are no snapshot classes and no mapper. Record constructors check the same rules on load as on creation.
- **Save wrapper.** Each saved payload is a small `persistence`-only record, `StoredRoom(boolean deleted, Room room)` (not `WalRecord`, which `EncryptedWalStore` already uses for its frames). `runtime` never sees it.
- **Delete** writes a tombstone (`deleted = true`, no room), then removes `<roomId>.wal`. If the removal fails, the room stays in the unsaved set and the retry only tries to remove the file again, without writing another tombstone; if the server stops first, `loadAll` sees the tombstone, skips the room and removes the file.
- **Jackson setup lives in `persistence`.** `room` has no Jackson annotations, so `persistence` builds its own Jackson 3 (`tools.jackson`) mapper, separate from the one `web` uses for HTTP and STOMP: mixins where a sealed type or a value such as `Card` needs them, and today's strict `FAIL_ON_UNKNOWN_PROPERTIES` and `FAIL_ON_MISSING_CREATOR_PROPERTIES`, so a corrupt file is quarantined instead of loaded half-filled. Cards are saved in `persistence`'s own format; the frontend's `"AS"` strings come from `views`. One round-trip test saves and loads a `Room` that uses every sealed subtype.
- **Startup:** step 1 is `persistence`; steps 2–3 are `runtime`.
  1. `RoomStore.loadAll()` loads every room. A file that fails to load, or whose room ID does not match its file name, is quarantined. A `.wal` file whose name is not a room ID is logged and left alone. A missing encryption key or an unreadable save directory stops startup (ADR-0001).
  2. Fill `rooms`, and the name index with every room whose game has not finished.
  3. Run `ServerRestarted(now)` for every room, with no caller check, finished ones included, so their cleanup timers start again. This marks everyone disconnected with a fresh grace deadline (ADR-0001), and `apply` starts that room's timers. If `ServerRestarted` throws or is rejected for a room, `runtime` removes that room from `rooms` and the name index, calls `RoomStore.quarantine`, logs it, and goes on with the other rooms. Then set the "recovery finished" flag, which turns health UP and opens the traffic gate.

  The traffic gate in `web` returns 503 until the flag is set.
- **Save retry** is `runtime`'s. It does nothing until recovery has finished. After that, every `poker.persistence.retry-interval-ms` it asks `RoomStore.unsavedRoomIds()` and, under each room's lock, saves that room's latest live state again, or calls `delete` if the room is no longer in `rooms`. It keeps no count of its own.

## Tests

### Tiers

The Maven setup is unchanged: `*Test` runs with `.\mvnw.cmd test`; `*IT` and `*E2E` run with `verify`.

| Tier | Contents |
| --- | --- |
| `*Test` | No Spring. `room` through `Room.handle`, `views` with a fixed time, `timers` with a fake scheduler and clock, `runtime` with fake adapters (in-memory store, recording room publisher, fake scheduler, fake clock, stacked `DeckSource`). |
| `*IT` | One real piece of infrastructure each: the WAL on disk (including storage-fault injection), Spring security and filters, web slices with a real runtime. |
| `*E2E` | The full server over HTTP and STOMP only (the referee). |

### Banned

These rules go into `CODING_STANDARDS.md#tests`.

- Mocking any `com.pokergame` class. Fakes are allowed only for outbound adapters: the WAL store, room publisher, room timers, clock and `DeckSource`.
- `ReflectionTestUtils` and `setAccessible`.
- Mockito `verify(...)` to check which calls were made. Assert on outcomes, views, sent messages and running timers instead.
- Room-lock code in tests, except in the lock classes' own unit test.
- Testing a module's package-private helpers directly. The exception is pure stateless maths inside `room` (`HandEvaluator`, `PotCalculator`, `ShowdownResolver`), which may be tested directly.

If a test needs any of these, the module is the wrong shape. Fix the design, not the test.

Test file names and layout follow [`CODING_STANDARDS.md#test-files`](../CODING_STANDARDS.md#test-files).

### Referee E2E suite

#### Why it exists

This is a clean rewrite. Step 2 deletes all the old production code and almost all the old tests, and the server does not run again until step 8 wires up `web`. Unit tests on each new module show that the module does what *we designed*. They can't show that the new server still behaves like the old one *from the outside*. The referee does that.

It is a set of `*E2E` tests that treat the server as a black box. They connect over HTTP and STOMP as `../frontend-poker` does (plus subscribe receipts), and they check only the frozen contract: status codes, payload shapes, the messages sent, and the order and timing of game events.

**It decides when the rewrite is done:**
- **In step 1** it is written and run against the **old** code. A pass there proves it describes how the server behaves today, not how we imagine the new one should behave.
- **After step 2** it is expected to fail, because there is no server.
- **In step 8** the **same tests, unchanged**, must pass against the new code. If a referee test seems to need a change after step 1, that is a change to the frozen contract. Stop and get the owner's approval first.

After the merge it stays as the project's permanent `*E2E` tier.

#### Why the current E2E and IT tests can't do this job

A survey of the current suite found that none of the `*IT` or `*E2E` classes is purely black-box.
- **The cleanest ones still use internals.** `GameplayLifecycleE2E` (11 tests), `RoomLobbyE2E` (4) and `PlayerReconnectE2E` (1) talk HTTP and STOMP, but their base class:
  - uses `RoomService`, `RoomAggregates` and `RoomCoordinator` (now `RoomLocks`) to tear rooms down;
  - waits for subscriptions through Spring's broker registries;
  - decodes tokens with `JwtService`;
  - and `GameplayLifecycleE2E` and `PlayerReconnectE2E` import internal DTOs and enums.
- **The ITs reach deeper.** `WebSocketAdviceAndBoundaryIT` and `LifecycleCoordinationIT` drive play through service classes. `TimingAndInactivityIT` and `PersistenceRestartIT` also change `Room` and `Game` objects directly and swap the clock and scheduler beans. `PersistenceCoordinationIT` and `LifecycleCoordinationIT` are worth reading in step 1 for behaviours to cross-check.

All of those classes are gone after step 2, so those tests could neither compile nor act as an independent judge.

#### Rules

- **Imports:** nothing from `com.pokergame` except `PokerApplication`. No DTO classes either: JSON is decoded as `JsonNode` or `Map`.
  - Maven compiles all test code together, so this is what lets the referee still compile after step 2.
  - The referee has its own small HTTP/STOMP client support in the same package. It does not use today's `testutil` classes, which depend on internals.
- **Location and running:** `src/test/java/com/pokergame/e2e/`, with class names ending in `E2E` and every class tagged `@Tag("e2e")`; without the tag, `-Dgroups=e2e` passes with zero tests. Run it with `.\mvnw.cmd verify "-Dgroups=e2e"`. It is not part of `.\mvnw.cmd test`, so steps 3–7 can run their unit tests while the referee is failing.
- **Isolation:** every test creates rooms with unique names (a random suffix), so tests are independent and can run in any order. There is no teardown through internals; rooms are left or expire.
- **Waiting:** the referee follows the same order as the frontend.
  1. `CONNECT`.
  2. `SUBSCRIBE` with a `receipt` header, then wait for the `RECEIPT`. The receipt proves the subscription is ready before any action or snapshot read, so no test can lose a message to that race. Spring's broker registries are not used.
  3. Read the snapshot over HTTP once.
  4. For public game state (`/game/{gameId}` and `GET …/state`), merge the snapshot and later pushes by `(handNumber, stateRevision)`, keeping the newest. `stateRevision` alone is not enough because it resets to `1` each hand. Room data and private state carry no `stateRevision`, so for them the latest message received is the current one.
  5. Every later change must arrive by push on `/game/{gameId}`, `/room/{roomId}` (including `closedReason`) or `/user/queue/private` (`PrivatePlayerState` and `PlayerFeedbackResponse`). There is no HTTP polling fallback, because it would hide a broken push. The one exception: when the review cleanup removes a finished room, the server pushes nothing, so a test polls `GET /api/room/{roomId}` until it returns `404`, as today's `awaitRoomDestruction` does.

  Message waits use Awaitility with a timeout, as the current E2E tests do. Old checks of Spring's own records, such as `awaitNoBrokerSubscription` in `PlayerReconnectE2E`, are deleted: no client can see them, and the test already checks that the player shows as `DISCONNECTED`.
- **Tokens:** read the player name from the `sub` claim, and `roomId` and `membershipId` from their claims, by Base64URL-decoding the JWT payload, not through `JwtService`.
- **Timers:** an `e2e` test profile (`src/test/resources/application-e2e.properties`, used with `@ActiveProfiles({"test", "e2e"})`) sets every timing setting short, so real timers fire within seconds: `poker.game.game-end-display-delay-ms`, `round-end-display-delay-ms`, `ready-countdown-ms`, `turn-allowance-ms`, `auto-advance-step-delay-ms`, `final-showdown-display-delay-ms` and `game-inactivity-allowance-ms`, and `poker.room.disconnect-grace-period-ms` and `lobby-inactivity-ms`. The property names are kept, so the same profile works on the old and the new code.
- **Separate contexts:** tests that turn on `poker.rate-limiting.enabled`, or need much shorter timeouts than the rest, run in their own Spring context, so they cannot slow down or block unrelated tests.
- **Restarts:** a restart test stops the server and boots a second one on the same WAL directory and keys, then checks over HTTP and STOMP that the game carried on.
- **Assertions:** cards are random and can't be chosen from outside, so the referee checks flows and invariants rather than specific hands:
  - **Chips:** the total of all chip stacks plus pots never changes.
  - **Turns:** the turn always moves to a player who can act.
  - **Phases:** they advance in order, `PRE_FLOP` → `FLOP` → `TURN` → `RIVER` → `SHOWDOWN`. A hand won by a fold goes straight to `SHOWDOWN`, with no more community cards dealt and no hole cards shown.
  - **Ordering:** `stateRevision` increases within a hand and resets to `1` when a new hand starts.
  - **Payloads:** the fields and types the frontend decodes are present.
  - **Privacy:** a player's private state carries only their own hole cards; public state carries no hole cards before showdown and never the deck.
  - **Errors:**
    - HTTP errors are `ProblemDetail` with the right status.
    - Gameplay and ready refusals over STOMP reach `/user/queue/private` as a `PlayerFeedbackResponse` with today's `type`, `code`, `action` and plain-words `message`.
    - STOMP security refusals (stale membership, another room's destination) and STOMP rate limits get an `ERROR` frame, and the session closes.

  Rules that depend on exact cards (split pots, side pots, short all-ins, hand rankings) are tested in `room` unit tests with a stacked deck.

#### Coverage

Start from the three existing E2E classes, rewritten to the rules above. Then add tests until the referee covers what today's ITs check through the contract, including what `HttpSecurityIT`, `WebSocketSecurityAndRateLimitIT`, `WebSocketAdviceAndBoundaryIT`, `TimingAndInactivityIT` and `PersistenceRestartIT` check today.

The minimum before step 2 may start:
- create, join, leave, start (including the host-only start and a wrong password)
- a full hand to showdown, a fold win, an all-in runout
- the ready gate: ready, unready, countdown
- turn timeout
- disconnect grace: reconnect in time, and expiry
- claim-win, game end and the review endpoint
- lobby inactivity and game inactivity
- stale tokens and other-room tokens rejected over REST and STOMP, including STOMP `CONNECT`, `SUBSCRIBE` and `SEND` with a token whose membership has ended (an `ERROR` frame, then the session closes)
- subscribe receipts: one for each kind of destination, none for a refused `SUBSCRIBE`
- `GET /api/room/{roomId}` refused without a token bound to that room
- rate limits and payload caps
- a restart in the middle of a hand

**Not in the referee:**
- **Storage outage behaviour** (save retry). It needs fault injection inside the server. Disk faults and failure tracking become `*IT`s against the WAL store in step 5; the retry loop becomes `runtime` unit tests with a failing fake `RoomStore` in step 6.
- **Card-specific rules.** These are `room` unit tests.
- **Overdue deadlines before their timer fires:** lobby expiry (`400` on join, `404` elsewhere), `TURN_EXPIRED`, `GAME_EXPIRED`, and `GAME_NOT_FOUND` on reads after the cleanup deadline. The referee cannot reliably hit the moment between the deadline passing and the timer firing. They are covered by `docs/behaviours.md` and by `room` and `runtime` unit tests with a fixed clock.

### Behaviour checklist (`docs/behaviours.md`)

#### Why it exists

The old tests hold years of edge cases, many of them added with bug fixes. Some examples from the history:
- CALL omitted for short stacks (`d41cd82`);
- player names that differ only by case rejected at join (`59fbe48`);
- disconnect grace expiring for eliminated players (`bbee000`);
- a finished room's name freed as soon as its game ends (`eaaa3b6`);
- plain-words reasons when an action or ready-up is refused (`d6dc29b`).

Most test **code** is not carried over. It is built on mocks of the project's own classes, `verify(...)` call checks and internal access, which the new rules ban, and the classes it tests are deleted. The exceptions are tests of classes copied across unchanged or nearly so (the pure maths classes, the WAL store, the lock classes), which may be copied where they meet the new rules. The checklist carries the **knowledge** instead: a plain list of every behaviour the old tests protect. Each line must be protected again by a new test before the redesign is done.

#### How it is built (step 1, before anything is deleted)

1. Go through every old test file, `*Test`, `*IT` and `*E2E`, and write each test case as one line in plain words. Describe the behaviour, not the code. For example, "a player who disconnects and returns within the grace period keeps their seat, chips and cards", not "markPlayerReconnected clears the flag".
2. Cross-check against the `fix:` commits in `git log dev`. For each one, find the line that covers the bug it fixed, and add a line only if none exists. Skip commits that aren't behaviour, for example "Fixing ai doc structure", "Fixes for linux" or "remove duplicate constructor". The cross-check catches:
   - fixes that came with no test (8 of the 82 `fix:` commits changed no test files);
   - regression tests that a later test rework merged or weakened;
   - real behaviour behind a test that item 4 below would otherwise drop as `plumbing`. For example, `088f159` ("cancel turn timer after validation") means a refused action must not cancel the player's turn timer.
3. Group the lines by area:
   - lobby and membership
   - betting
   - pots and showdown
   - hand progression and the ready gate
   - timers
   - disconnect and reconnect
   - departure, host transfer, forfeit and claim-win
   - game end and review
   - views and privacy
   - tokens and security
   - rate limits and payload caps
   - persistence and restart
4. Drop redundant cases, but keep each one in the file, struck through and marked with a one-word reason so the owner can challenge it:
   - `duplicate`: the same behaviour as another line;
   - `plumbing`: checks only machinery that disappears, such as call order, lock assertions, `ObjectProvider` wiring or mapper field copies;
   - `implied`: fully covered by a broader line.

#### Line format

The test names below are made-up examples.

```markdown
- [ ] L-042 A raise smaller than the minimum is refused with a plain-words reason. (BettingRoundTest#rejectsUndersizedRaise)
- [x] L-043 A short all-in does not reopen betting for players who already acted. (BettingRoundTest#shortAllIn) → room/BettingTest#shortAllInDoesNotReopen
- ~~L-044 processPlayerAction calls cancelTask before applyTurnOutcome. (PlayerActionServiceTest#ordering)~~ plumbing
```

#### How it is used

- Each new test goes in the tier the behaviour belongs to:
  - poker and room rules: `room` unit tests;
  - projections and privacy: `views`;
  - lock, save, domain events and connection counting: `runtime`;
  - timer starting and stopping: `timers`;
  - disk, faults and security filters: `*IT`;
  - transport-level behaviour: the referee.
- A line is ticked only when a new test covers it, and the line names that test.
- At the end of each step, every line belonging to that step's module is ticked.
- Step 9 needs every line ticked or struck through. Then the file is deleted.

## Work order

Run Maven checks as described in `AGENTS.md` (logs in `.scratch/`).

**Review gates.** The owner reviews the code at each gate before any work past it starts. There are 15: one at the end of every step, plus extra ones inside steps 1, 3, 6 and 8, placed where later work builds on a shape that is still cheap to change, and before anything hard to undo.
- Each gate ends with a commit, so the owner reviews `git diff <previous gate>..HEAD`.
- At each gate the agent stops and gives a short note: the commit range, the test commands run and their results, the checklist lines ticked, and anything done differently from this plan, with the reason.
- Work past a gate starts only when the owner says go. Requested changes are made and shown before moving on.

| Gate | Where | What the owner looks at | Why here |
| --- | --- | --- | --- |
| 1a | The subscribe-receipt commit | The interceptor and `SubscribeReceiptE2E` | The one change to the frozen contract, small enough to review alone |
| 1b | Referee support and the three rewritten E2E classes, before more tests | The HTTP/STOMP client, the waiting rules, token decoding | Every later referee test copies this style |
| 1c | End of step 1 | `docs/behaviours.md`, the refusal mapping table, a passing referee | Last chance before the old code is deleted; steps 3–8 are measured against it |
| 2 | End of step 2 | `pom.xml`, `PokerApplication`, the list of kept tests | The rest is deletions |
| 3a | `room` shapes, no rules yet | Records, commands, outcomes, domain events, `RejectionCode`, `ScheduledEvent` / `ScheduledEventKey` / `ScheduledEventKind`, `Room.create`, the `handle` switch, the immutability and `toString()` tests | `views`, `persistence` and `runtime` all read these records |
| 3b | Lobby and hand play | Join, leave, start, host transfer, betting, pots, showdown, the ready gate | The bulk of the poker rules |
| 3c | End of step 3 | Time-driven rules, disconnect and forfeit, claim-win, game end, restart, the ticked `room` checklist lines | The checklist's edge cases live here |
| 4 | End of step 4 | Views and the privacy tests | Small step |
| 5 | End of step 5 | The store's changes from `dev` (no locks, one `save`), the JSON mapper, tombstones, the ITs | Mostly copied code: review the diff from `dev`'s version |
| 6a | `execute`, `apply`, `Caller`, `Result`, `create` / `join` / `submit`, with fakes | The core loop | Everything else in `runtime` hangs off it |
| 6b | End of step 6 | Connections, startup, save retry, shutdown, ADR-0008 | Concurrency and restart details |
| 7 | End of step 7 | `sync` and its tests | Small step |
| 8a | The server boots: controllers, STOMP handlers, `RoomPublisher`, the refusal `switch` | The code and the first referee run, with which tests fail and why | First time the whole server runs |
| 8b | End of step 8 | A full `verify` passing, security ITs | The referee judges |
| 9 | Before the merge | The doc updates, every checklist line ticked or struck through | Final sign-off |

- [ ] **1. Referee and checklist, on the old code**
  - First, in its own commit: subscribe receipts. Spring's simple broker never answers a `SUBSCRIBE` with a `RECEIPT`, so add `SubscribeReceiptInterceptor` (in `com.pokergame.config`), an `ExecutorChannelInterceptor` on the client inbound channel, registered in `WebSocketConfig`. It sends the `RECEIPT` once, after the handler that actually records the subscription (the simple broker for `/game/…` and `/room/…`, the user-destination handler for `/user/queue/private`), and only if that handler finished without an exception (`ex == null`). (That second case works because the broker channel has no thread pool, so the broker records the subscription before the user-destination handler returns.) Clients that send no `receipt` header see no change. Cover it with `SubscribeReceiptE2E` in `src/test/java/com/pokergame/e2e/`, so it survives step 2: it subscribes to each of the three kinds of destination, plus one refused `SUBSCRIBE` (another room's destination) that must get an `ERROR` and no `RECEIPT`. **Gate 1a.**
  - Add the "redesign branch" pointer to `AGENTS.md`. In `CODING_STANDARDS.md`'s Tests section, replace the lines that conflict with the rules above ("unit tests map 1:1 to production classes" and "internal beans are allowed in E2E for setup, cleanup and waiting") with the tiers, the banned list and the referee rules.
  - Add `src/test/resources/application-e2e.properties` with the short timings.
  - Rewrite the E2E support and the existing `GameplayLifecycleE2E`, `RoomLobbyE2E` and `PlayerReconnectE2E` to the referee rules. **Gate 1b.** Then add tests until the minimum coverage is met.
  - Build `docs/behaviours.md` from every old test file, cross-checked against the `fix:` commits, with redundant lines struck through and given a reason.
  - Add a refusal mapping table to `docs/behaviours.md`: every refusal the old server makes, with its HTTP status and `ProblemDetail` text, or its STOMP feedback `code` and `action`, or its `ERROR` frame, and whether it charges the join-password counter. The referee covers the common cases; this table covers every code, and step 8 must reproduce it.
  - Done when `.\mvnw.cmd verify "-Dgroups=e2e"` passes against the production code, unchanged except for the subscribe-receipt interceptor, and the owner has reviewed `docs/behaviours.md` and its refusal mapping table. **Gate 1c.**
- [ ] **2. Clear the old code**
  - Delete everything under `src/main/java/com/pokergame` except `PokerApplication.java`.
  - Strip `PokerApplication` to a bare `@SpringBootApplication` (keeping the `UserDetailsServiceAutoConfiguration` exclude): remove `@EnableConfigurationProperties(…)` and its imports, which name the deleted timing settings records. From here on it never lists another module's classes. Each module that has settings registers them in its own Spring configuration class with `@EnableConfigurationProperties`, as `PersistenceConfiguration` does today.
  - Delete every test except the referee suite and its support, and `testutil/MutableClock` and `testutil/DeterministicTaskScheduler`, which import nothing from the project and are already the fake clock and scheduler later steps need.
  - Remove `spring-boot-starter-aspectj` from `pom.xml`: the aspect is gone.
  - Done when `.\mvnw.cmd test` compiles and passes. The referee is expected to fail until step 8. **Gate 2.**
- [ ] **3. `room`**
  - **Shapes first:** records, `Room.create`, commands (including `TimerFired`), outcomes, domain events, `RejectionCode`, `ScheduledEvent`, `ScheduledEventKey` and `ScheduledEventKind`, `Deck`, and the `handle` switch with no rules behind it yet. Add the immutability and redacted-`toString()` tests. The immutability test builds a sample room and outcome with every part filled in, from modifiable inputs, and names each `List`, `Set` and `Map` field in turn: each must refuse changes. It uses no reflection, so a new collection field adds a row to it. **Gate 3a.**
  - **Lobby and hand play:** join, leave, start, host transfer, betting, pots, showdown, the ready gate and the `stateRevision` rule, in package-private helpers behind `handle`. **Gate 3b.**
  - **Time and endings:** time-driven rules, disconnect grace and forfeit, claim-win, game end, what happens after a restart, and the overdue-deadline refusals.
  - Copy `HandEvaluator` across as it is: it is already pure. Copy `PotCalculator` and `ShowdownResolver` and rework the parts that read or change the old models (`PotCalculator.trackContribution`, `ShowdownResolver`) to take and return values. `ShowdownResolver` loses its SLF4J logger, because `room` never logs. Their existing tests may be copied too, where they meet the test rules. This is part of gate 3b.
  - Done when `.\mvnw.cmd test` passes and the `room` unit tests cover every checklist line that belongs to rules. **Gate 3c.**
- [ ] **4. `views`**
  - State DTOs copied with the same JSON shape. Pure projections of `Room` and the current time.
  - Unit tests, including privacy guards (no deck, no other player's hole cards).
  - Done when `.\mvnw.cmd test` passes and every views-and-privacy checklist line is ticked. **Gate 4.**
- [ ] **5. `persistence`**
  - Copy the WAL store (without lock code or `@VisibleForTesting`, which step 2 deleted), keyring, quarantine and health indicator, cut down to DOWN until `RecoveryStatus` reports recovery finished, then UP.
  - Copy `PersistenceConfiguration` without `@EnableAspectJAutoProxy`, which no longer compiles once `spring-boot-starter-aspectj` is gone. It keeps the `poker.persistence.enabled` switch.
  - The no-op `RoomStore` for `poker.persistence.enabled=false`.
  - `RoomStore` and its WAL implementation, with the old aspect's write sequence and compaction thresholds inside `save`.
  - `PersistenceConfiguration` keeps registering `PersistenceProperties` (`poker.persistence`).
  - JSON serialization of `Room` through `StoredRoom`, with `persistence`'s own mapper and the round-trip test. `delete` with its tombstone. `quarantine`. `loadAll` with quarantine and the room-ID check, skipping and removing tombstoned rooms.
  - ITs on a temp directory, covering disk faults, write-failure tracking, quarantine, compaction, tombstones and the health status during and after recovery. Their existing tests may be copied where they meet the test rules; a copied `EncryptedWalStoreTest` must be renamed `EncryptedWalStoreIT` and tagged `@Tag("integration")` (Surefire runs only `*Test`, Failsafe only `*IT` and `*E2E`, so a retag alone runs it nowhere), and lose its `RoomCoordinator` / `LockLease` code and the test that checks writes without the lock fail.
  - Done when `.\mvnw.cmd test` and `.\mvnw.cmd verify "-Dgroups=integration"` pass (the referee is still failing, so not a full `verify`) and every persistence checklist line except restart is ticked. **Gate 5.**
- [ ] **6. `runtime`**
  - Merge `dev`'s `RoomCoordinator`, `KeyedLockRegistry` and `LockLease` into one `RoomLocks` class with a nested `RoomLease` (dropping `@VisibleForTesting`), tested in `RoomLocksTest`. Copy `MdcKeys` and `MdcUtils` from `dev`.
  - `RoomService`: `create` (through `Room.create`), `findRoomId`, `findPasswordHash` and `join` (with whether the password matched), `submit`, the read methods with their viewing checks, `checkMembership`, `Caller`, the `Result` type, `execute` and `apply` (including the `RoomClosed` branch), lazy lobby expiry, the name index with conditional release, ID generation, `DeckSource`, choosing which views to send, domain-event sending, the `shuttingDown` flag and shutdown, logging, MDC.
  - The timing settings records, keeping the `poker.game` and `poker.room` keys, registered in `runtime`'s own Spring configuration class, which also provides the `Clock`. `runtime` turns them into the `RoomTimings` value it passes to `room`; `room` never sees Spring.
  - **Gate 6a**, once `execute`, `apply`, `Caller`, `Result` and `create` / `join` / `submit` work against the fakes, before connections, startup, save retry and shutdown.
  - Connections per membership as session-ID sets: `onSocketConnected`, `onSocketDisconnected`, the last-tab rule.
  - The `RoomTimers` and `RoomPublisher` interfaces. Startup steps 2–3 (with quarantine when `ServerRestarted` fails), `RecoveryStatus`. The save-retry loop driven by `unsavedRoomIds` and `poker.persistence.retry-interval-ms`, including retried deletes.
  - Unit tests with fakes of `RoomStore`, `RoomTimers`, `RoomPublisher` and `DeckSource`, including a failing `RoomStore` for save retry. This step compiles before `timers` exists.
  - Write `docs/adr/0008-explicit-room-runtime-with-immutable-room-state.md` (see ADRs below).
  - Done when `.\mvnw.cmd test` passes, ADR-0008 is written, and every lock, save, domain events and connection checklist line is ticked. **Gate 6b.**
- [ ] **7. `timers`**
  - Implement `RoomTimers` (`sync` with the per-call callback, `cancelAll`) and the `TaskScheduler` adapter, with `cancel(false)` and identity-checked removal. Handle `TaskRejectedException` during shutdown.
  - Recreate the scheduler setup from `dev`'s `AsyncConfiguration`: the virtual-thread `SimpleAsyncTaskScheduler` and a 15 s shutdown timeout, and `@EnableScheduling`. No `MdcTaskDecorator`: `runtime`'s `runTimer` sets the timer's MDC itself, and copying the scheduling thread's MDC would label a timer with whichever player's request started it.
  - Unit tests with a fake scheduler and clock.
  - Done when `.\mvnw.cmd test` passes and every timers checklist line is ticked. **Gate 7.**
- [ ] **8. `web`**
  - Copy security, filters, rate limits, payload caps, CORS and error mapping across, with `SecurityUtils` and `LogThrottler`. Controllers and STOMP handlers become translation only.
  - The WebSocket connect/disconnect listener: it calls `runtime.onSocketConnected` / `onSocketDisconnected` with the session's `Player` caller and keeps the `sessionId` → principal map. Rate-limit buckets are cleared through `RoomPublisher` on `MembershipEnded` and `RoomClosed`, never on the last tab closing; keep the periodic idle-bucket eviction.
  - Password hashing on create. On join: `runtime.findRoomId`, the `(clientIp, roomId)` rate-limit check, `runtime.findPasswordHash`, the password check outside the room lock, `runtime.join` with its result, and a failed attempt recorded only on `WRONG_PASSWORD`.
  - Change `logging.level.com.pokergame.config=${LOG_LEVEL_WEBSOCKET:INFO}` to `logging.level.com.pokergame.web.socket`, keeping `LOG_LEVEL_WEBSOCKET`. Add `server.shutdown=graceful`.
  - One `switch` over `RejectionCode` turns each refusal into today's response: HTTP status and `ProblemDetail` for REST, feedback `code` and `action` for STOMP. `POST /api/room/join` charges the join-password counter only for `WRONG_PASSWORD`. It must match step 1's refusal mapping table line for line.
  - The STOMP auth interceptor keeps authentication and the destination whitelist, and calls `runtime.checkMembership` on `CONNECT`, `SUBSCRIBE` and `SEND`.
  - Rebuild the subscribe-receipt interceptor from step 1. The referee waits for receipts, so it fails without it. It is not on `dev` and step 2 deletes it, so read it from this branch's history: `git show f3dadc6:src/main/java/com/pokergame/config/SubscribeReceiptInterceptor.java`.
  - Move `RecoveryTrafficGate` here, always created, reading `runtime`'s "recovery finished" flag.
  - Implement `RoomPublisher` (STOMP sending, private messages routed by `playerName:roomId:membershipId`, no room message for a `RoomClosed` without a reason, rate-limit bucket cleanup).
  - Recreate `PasswordEncoder` from `dev`. (The scheduler setup is step 7, the `Clock` and timing settings step 6, the persistence switch step 5.)
  - Spring wiring by component scanning (see Modules): no central wiring class, and `@Lazy` only where our beans meet Spring's WebSocket configuration. Copy `WebSocketConfig` and `SecurityConfig` details as they are: broker heartbeats `[10000, 10000]` with the `messageBrokerTaskScheduler`, the `@AuthenticationPrincipal PlayerPrincipal` argument resolver, filter order, and `/actuator/health` open to everyone.
  - **Gate 8a**, once the server boots with the controllers, STOMP handlers, `RoomPublisher` and the refusal `switch`: the first referee run, with which tests fail and why.
  - `web` `*IT`s for security and filters.
  - Done when the full `.\mvnw.cmd verify` passes, including the referee, and every tokens, security, rate-limit and payload-cap checklist line is ticked. **Gate 8b.**
- [ ] **9. Finish**
  - Full `.\mvnw.cmd verify` passes, and every checklist line is ticked or marked redundant.
  - **Bring every document up to date with the new code, not only class names.** Read each Markdown file outside `src/` line by line against the new code: `AGENTS.md`, `CLAUDE.md`, `GEMINI.md`, `CODING_STANDARDS.md`, `GLOSSARY.md`, `README.md`, `docs/ai/PROJECT.md`, every ADR, and every file in `docs/agents/`. Fix everything that is no longer true:
    - architecture, module and package descriptions, and diagrams;
    - class, method, package and file names, and links;
    - descriptions of behaviour, startup, persistence, health, timers, locking and messaging;
    - configuration keys, environment variables and commands;
    - test rules, tiers and examples;
    - anything describing old mechanisms (`@DurableMutation`, the aspect, snapshots, rollback, `MEMORY_ONLY`, readiness events, scattered timer services).
  - Names that still exist but now mean something different need the same care, because a search for missing names will not find them: `RoomService`, `Room`, `Game`, `Player`, and any other kept name whose class changed.
  - In `GLOSSARY.md`, add the new terms (Command, Outcome, Domain event, Scheduled event, Timers, Views, and the rest the new code uses), and rewrite or remove every entry for something that changed or no longer exists.
  - The ADRs' decisions stand; bring their descriptions of the code up to date. Two exceptions, because an ADR is a record of a decision: ADR-0001's replaced parts were marked in step 6 with ADR-0008, not rewritten, and ADR-0005 stays as it is, already superseded by ADR-0007. Add ADR-0008 to the ADR list in `docs/agents/domain.md`.
  - Done when a search of those files finds no deleted class, package, annotation or property name, and the owner has read every changed document at gate 9.
  - Run `../frontend-poker`'s end-to-end tests against the server started with `.\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.profiles=test,frontend-e2e"`. The `frontend-e2e` profile only works together with `test`.
  - Remove the temporary "redesign branch" pointer from `AGENTS.md`.
  - Delete `docs/behaviours.md` and this file.
  - **Gate 9**, before the merge.

## ADRs

**New ADR (step 6): `docs/adr/0008-explicit-room-runtime-with-immutable-room-state.md`.**
- It replaces these parts of ADR-0001, which are marked as replaced there in the same step:
  - the Spring AOP / `@DurableMutation` boundary and the aspect-driven PREPARE/COMMIT sequence (now inside `RoomStore.save`);
  - `RoomSnapshot` and `RoomSnapshotMapper`;
  - the `MEMORY_ONLY` health report and the readiness events (health now reports only whether startup recovery has finished; save failures show in the logs);
  - rolling back a failed change by restoring the pre-change snapshot (now: the runtime keeps the old, immutable `Room`);
  - the rejected alternative "serializing live Java domain objects directly". It was rejected because locks and schedulers would leak into save files. Immutable `Room` records hold neither, so the reason no longer applies, and the new ADR reverses that rejection.

  The rest of ADR-0001 stands: WAL, encryption, quarantine, fail-fast startup and the save-failure policy.
- It also records why a failed command leaves no half-changed state: the runtime keeps the old, immutable `Room`.

The decisions in ADRs 0002, 0003, 0004, 0006 and 0007 stand; step 9 updates the class names they mention. ADR-0005 stays as it is, superseded by ADR-0007.

## Kept unchanged

- WAL frame format, AES-256-GCM, keyring and key rotation, quarantine, compaction thresholds, health DOWN until recovery finishes, the traffic gate's 503 behaviour.
- JWT format and `PlayerPrincipal` routing (`playerName:roomId:membershipId`), rate limits, payload caps, CORS, trusted-proxy handling, input sanitization rules.
- The logging rules in `CODING_STANDARDS.md` and the MDC keys.
- Every external contract listed under "Fixed constraints".
