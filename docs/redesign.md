# Backend Redesign Plan

Temporary working document for the `redesign` branch (cut from `dev` at `34e1a14`). Delete it in step 9, after `docs/ai/PROJECT.md`, `GLOSSARY.md`, `AGENTS.md`, `CODING_STANDARDS.md` and the ADRs describe the new design.

**On this branch, this document overrides `AGENTS.md`, `docs/ai/PROJECT.md` and `CODING_STANDARDS.md` where they conflict.** Those files describe the old code until each step updates them.

## Goal

Replace the tangle of shallow lifecycle services, Spring AOP mutations, scattered timers and cross-wired listeners with a few deep modules:

- One immutable `Room` aggregate that decides everything.
- One room runtime that every entry point goes through.
- Plain adapters at the edges.

The work is a clean rewrite from the bottom up. Parts that are already good are copied across: the WAL store and keyring, security and rate limits, `HandEvaluator`, `PotCalculator` and `ShowdownResolver`. Old code is reference only; read it from the `../Poker-dev` worktree, from `git show dev:<path>`, or with IntelliJ's "Compare with Branch".

## Fixed constraints

- **Frontend contract frozen.** These stay exactly as they are:
  - REST paths and status codes
  - STOMP destinations
  - DTO JSON shapes
  - `ProblemDetail` errors
  - JWT claims
  - `(handNumber, stateRevision)` ordering
  - a `RECEIPT` for every `SUBSCRIBE` that carries a `receipt` header (added in step 1)

  The only other allowed change is fewer redundant broadcasts: a view is sent only when it changed (see Runtime). `../frontend-poker` needs no change.
- **Configuration names kept.** `application*.properties` keys and environment variables keep their names, so deployment config and the test profiles still work. The one exception is a `logging.level.<package>` key whose package is deleted: it moves to the new package and keeps its environment variable (step 8).
- **Single server, permanently** (ADR-0003). The room lock, live state and timers are in memory, with one WAL writer per room.
- **`dev` is frozen** until `redesign` merges.

## Modules

All under `com.pokergame`. Helper classes inside a module are package-private; only each module's interface is public.

| Package | Owns | Must not contain |
| --- | --- | --- |
| `room` | The `Room` aggregate: config, members, host, lobby phase and optional `Game`, as immutable records. All poker rules (betting, pots, showdown, seating, ready gate, hand evaluation). Departure, forfeit, claim-win and game-end rules. Commands, outcomes, effects. The deadlines the room wants. The `Deck` record (a shuffled deck is passed in; the room never shuffles). | Spring, Jackson annotations, locks, `Clock` (time is passed in), randomness, I/O, DTOs |
| `runtime` | `create`, `execute`, the named read methods, `checkMember`, and `onSocketConnected` / `onSocketDisconnected`. The room lock (`RoomCoordinator`, `KeyedLockRegistry`, `LockLease`), the live rooms map, the room-name index, open WebSocket connections per membership and the last-tab rule, `roomId` and `membershipId` generation, the `stateRevision` bump and choosing which views to send, the `DeckSource` seam (secure shuffle in prod, stacked deck in runtime tests), the `membershipId` check, lazy lobby expiry, keeping the old state on failure, calling `RoomStore.save` and the 5-second save-retry loop, startup steps 2–3 and the "recovery finished" flag, sending effects, shutdown, MDC log context. The outward interfaces `DeadlineScheduler` (implemented by `timers`) and `EffectSink` (implemented by `web`). | Poker rules, WAL details (records, checkpoints, compaction); handing a `Room` to `web` |
| `timers` | Starting and stopping timers so that running timers match the deadlines the room wants: it implements `runtime`'s `DeadlineScheduler`. The `TaskScheduler` adapter. A fired timer becomes a `TimerFired` command. | Deciding what a timer does |
| `views` | Public snapshot, `PrivatePlayerState` and `RoomDataResponse` projections, the game-end summary, and the response DTOs, including the compact card strings the frontend reads (`"AS"`, `"10D"`). | Changing state, sending messages |
| `persistence` | The `RoomStore` interface and its encrypted WAL implementation: the whole write sequence (PREPARE/COMMIT, checkpoints, compaction thresholds, write-failure tracking), keyring, quarantine, deletion tombstones, and the health indicator. Serializes `Room` records directly as JSON. Loads every saved room at startup and quarantines the ones that fail. It is the only owner of which rooms are unsaved. | Anything from `runtime`, `timers` or `web`; locks; servlet filters |
| `web` | REST controllers, STOMP handlers, JWT and security filters, rate limits, payload caps, CORS, trusted-proxy handling, error mapping to `ProblemDetail`, the STOMP auth interceptor (authentication and destination whitelist; it asks `runtime.checkMember` on `CONNECT` and `SUBSCRIBE`), the recovery traffic gate (503 until `runtime` reports recovery finished), request DTOs, password hashing, Spring configuration and wiring, the WebSocket connect/disconnect listener (it tells `runtime` and cleans up rate-limit buckets when `runtime` reports the last tab closed), and the `EffectSink` implementation that sends over STOMP. | Its own `membershipId` checks (it asks `runtime`), `Room` objects, room rules |

**Dependency direction:** every import points one way, so each step compiles before the next one exists.
- `web` and `timers` call `runtime`.
- `runtime` calls `room`, `views` and `persistence`.
- `persistence` calls `room` (to serialize it) and nothing else in the project.
- `room` depends on nothing in the project.
- Interfaces that `runtime` calls outward live in `runtime` and are implemented further out: `DeadlineScheduler` by `timers`, `EffectSink` by `web`. The exception is `RoomStore`, which lives in `persistence`, because `runtime` → `persistence` already points the right way. `runtime` tests use fakes of all three; no mocks.

## Key shapes

These are illustrative sketches, not complete signatures. Names and field lists may change during the steps; the responsibilities may not.

### Room state: immutable records

```java
record Room(String roomId, RoomConfig config, List<Member> members, String host,
            LobbyPhase phase, Optional<Game> game, List<Deadline> deadlines, long stateRevision) {
    Room { members = List.copyOf(members); deadlines = List.copyOf(deadlines); }
    // withX(...) methods return a new Room; nothing ever changes an existing one
}
```

- Every field is a record, an enum, a primitive, a `String`, an `Instant`, an `Optional` of one of these, or an unmodifiable collection. A unit test checks this for every record in `room`.
- **Redacted `toString()`.** A record prints every field by default, so any record holding a password hash, hole cards or deck cards overrides `toString()` to hide them. A unit test checks that those values never appear in `toString()`.
- A deal returns the card and a new `Deck` whose next-card position has moved forward by one. The shuffled list is shared, never copied:

  ```java
  record Deck(List<Card> cards, int next) {
      Deck { cards = List.copyOf(cards); }
      Dealt deal() { return new Dealt(cards.get(next), new Deck(cards, next + 1)); }
  }
  record Dealt(Card card, Deck rest) {}
  ```
- New state reuses every unchanged part, so a command creates only a few small objects.

### Rules: a command in, an outcome out

There is no separate rules class: callers tell the room what happened. Only the runtime calls `handle`; inside the `room` package it routes to package-private helpers.

```java
// on Room
public Outcome handle(RoomCommand command, Instant now, Deck freshDeck, RoomTimings timings) {
    return switch (command) {
        case StartGame s   -> HandStart.firstHand(this, s, now, freshDeck, timings);
        case PlayerReady r -> ReadyGate.markReady(this, r, now, freshDeck, timings);   // may start a hand
        case PlayerActed a -> Betting.apply(this, a, now, timings);                   // ignores the deck
        // ...
    };
}

sealed interface RoomCommand  // JoinRoom, LeaveRoom, StartGame, PlayerActed, PlayerReady, PlayerUnready,
                              // ClaimWin, PlayerDisconnected, PlayerReconnected, TimerFired, ServerRestarted
sealed interface Outcome      // Applied(Room next, List<Effect> effects) | Rejected(RejectionCode code, String reason)
sealed interface Effect       // NoticeToPlayer, MembershipEnded, RoomClosed(reason)
```

- **Fresh deck on every command.** The runtime shuffles a new `Deck` before every command and passes it in. The room uses it only if the command starts a hand; one command never starts more than one hand. The room stays pure (same inputs, same output), and room tests pass the exact cards they want, with no fake.
- **Timings are passed in.** `RoomTimings` holds the durations from the `poker.game` and `poker.room` settings (turn allowance, ready countdown, disconnect grace and so on). It is a plain value passed to every `handle` call, never stored in `Room` and never saved.
- **No randomness or I/O inside `room`.** `runtime` generates `roomId` and `membershipId` and puts them in `CreateRoom` and `JoinRoom`. `web` hashes the room password on create and checks it on join; `room` stores the hash and receives only whether the password matched. Input sanitizing stays in `web`.
- **Validate before building.** `handle` checks everything first. It returns `Rejected` with a code and a plain-words reason, or builds the new state. It never throws for a normal refusal.
- **Refusal codes say what happened, not which HTTP status to send.** `RejectionCode` is a plain enum with no HTTP or STOMP meaning, so two refusals that share a status today can still be told apart:
  - joining: `WRONG_PASSWORD`, `NAME_TAKEN`, `ROOM_FULL`, `ROOM_EXPIRED`
  - starting: `NOT_HOST`, `NOT_ENOUGH_PLAYERS`
  - playing: `NOT_YOUR_TURN`, `HAND_COMPLETE`, `INSUFFICIENT_CHIPS`, `CHECK_NOT_AVAILABLE`, `ILLEGAL_ACTION`
  - membership and lookup (from `runtime`): `MEMBERSHIP_ENDED`, `ROOM_NOT_FOUND`, `GAME_NOT_FOUND`
  - review: `GAME_STILL_RUNNING`

  The list is a starting point; step 1's mapping table decides the final set. `room` and `runtime` both return `Rejected`. Rate limits, malformed JSON and bean validation never reach the runtime; they stay in `web`.
- **Rules that live in `room`:**
  - host-only start, whose turn it is, legal actions, claim-win eligibility
  - disconnect grace and forfeit, including a player who joins and never opens a WebSocket: their grace starts at join, as `WebSocketEventListener.registerInitialConnection` does today
  - host transfer
  - game end
  - lobby and game inactivity
  - what happens after a server restart
- **Deadlines are data.** Each deadline in `Room.deadlines` has a kind, an `Instant`, a `timerVersion` (ADR-0006) and, for disconnect grace, the player's name. The kinds are today's `ScheduledGameTask` values (`AUTO_ADVANCE`, `READY_OPEN`, `READY_TIMEOUT`, `NEW_HAND`, `CLEANUP`, `TURN_TIMEOUT`) plus disconnect grace, game inactivity and lobby inactivity. They form one enum. A fired timer is current when its kind, player name and `timerVersion` match a deadline the room still wants; otherwise the room ignores it.
- **One disconnect deadline per player.** Each player whose grace is running has their own deadline, so several players can be in grace at once, each with their own version.

### Runtime: the only way to change a room

```java
public Outcome execute(String roomId, Caller caller, RoomCommand command) {
    try (LockLease lease = coordinator.acquire(roomId)) {        // ADR-0007, taken once
        Room before = live.get(roomId);
        if (!caller.isSystem() && before.lobbyExpired(clock.instant())) {
            closeExpiredLobby(roomId, before);                   // same path as TimerFired(LOBBY_INACTIVITY)
            return new Rejected(ROOM_EXPIRED);
        }
        caller.checkMembership(before);                          // ADR-0002; System callers skip
        Outcome outcome = before.handle(command, clock.instant(), decks.shuffled(), timings);
        if (outcome instanceof Applied applied) {
            Room next = bumpRevisionIfPublicViewChanged(before, applied.next());
            Broadcasts nextViews = views.changed(before, next);   // build views first: a failure here keeps `before`
            live.put(roomId, next);                              // keep the new state
            names.update(before, next);                          // free the name when the game ends or the room closes
            store.save(roomId, next);                            // never throws: failures are retried (ADR-0001)
            scheduler.reconcile(roomId, next.deadlines());       // DeadlineScheduler, implemented by timers
            effects.send(nextViews, applied.effects());          // a send failure is logged; the new state stays
        }
        return outcome;                                          // Rejected, or a throw before live.put: `before` is still live
    }
}
// What web calls. None of these hands web a Room; each returns DTOs or a Rejected.
public CommandResult submit(String roomId, Caller caller, RoomCommand command);  // execute, then what REST needs
public CreatedRoom create(CreateRoomRequest request);            // new id, reserve name, build, save
public RoomDataResponse readRoom(String roomId, Caller caller);  // the read methods may close an expired lobby
public PublicGameStateResponse readPublicState(String roomId, Caller caller);
public PrivatePlayerState readPrivateState(String roomId, Caller caller);
public PublicGameStateResponse readReview(String roomId, Caller caller);   // GAME_STILL_RUNNING while play goes on
public void checkMember(String roomId, Caller caller);           // STOMP CONNECT and SUBSCRIBE; changes nothing
public void onSocketConnected(Caller.Player caller, String sessionId);
public boolean onSocketDisconnected(Caller.Player caller, String sessionId);   // true when the last tab closed
```

- **`Caller`** has three variants: `Player`, carrying the name, roomId and membershipId from the JWT; `System`, for timers, connection changes and recovery; and `Anonymous`. Only `POST /api/room/create` and `POST /api/room/join` use `Anonymous`. Every other route, including `GET /api/room/{roomId}`, uses a `Player` caller with an active membership, as today.
- **`web` never holds a `Room`.** `submit` returns a `CommandResult`: accepted, with what REST needs (the new `membershipId` on join, the public state on claim-win), or the `Rejected`. The read methods return DTOs built by `views`, and check what may be viewed (for example `GAME_NOT_FOUND` before a game exists, `GAME_STILL_RUNNING` on review) under the room lock (ADR-0007).
- **Membership on STOMP `CONNECT` and `SUBSCRIBE`.** These frames stop at Spring's broker and never reach `execute`, so the STOMP auth interceptor calls `checkMember(roomId, caller)`. It takes the room lock and checks the `membershipId` (ADR-0002) without changing anything. On `CONNECT` it runs before `runtime` counts the connection, so a stale token can never cause a `PlayerReconnected`, which runs as `System` and skips the check. `SEND` goes through `execute` and is checked there.
- **Lazy lobby expiry.** A lobby can pass its inactivity deadline before its timer fires. Before any `execute` or `read` for a `Player` or anonymous caller, the runtime asks `Room.lobbyExpired(now)`. If it is true, it closes the lobby on the normal `TimerFired(LOBBY_INACTIVITY)` path (save, `RoomClosed` effect, stop timers) and returns `Rejected(ROOM_EXPIRED)`. `web` maps that to today's responses: `400` "Room has expired due to inactivity." on join, `404` "Room not found" on the other routes. This applies to the lobby deadline only; applying other overdue deadlines early (a turn timeout, for example) would refuse late actions that are accepted today. It also means `read` is not always read-only.
- **Room names** live in the name index, a concurrent map that is never held while waiting for a room lock (ADR-0007 rule 6).
  - `create` reserves the name with one atomic `putIfAbsent`. If creating the room fails after that, it releases the name.
  - The name is released as soon as the game finishes, not when the finished room is removed, so a new room can take the name while players still read the review (`eaaa3b6`).
  - The name is released when the room closes.
- **Join** looks up the room name in the name index without taking the room lock (ADR-0007 rule 6). It then calls `execute(roomId, anonymous, JoinRoom)`. The outcome carries the new `membershipId`, and `web` mints the JWT.
- **`stateRevision`** is a `long`. `runtime` raises it by one only when the public view changed, ignoring `serverTimeEpochMs`, which changes on every read. `room` sets it to `1` when a hand starts, and `runtime` does not raise it again for that same change.
- **Which messages go out.** After an applied change, `runtime` sends each view that changed: the room view to `/room/{roomId}`, the public view to `/game/{gameId}`, and each player's private view to that player. A view that did not change is not sent. This is the "fewer redundant broadcasts" allowed by the frozen contract.
- **Shutdown.** `runtime` stops every timer through `DeadlineScheduler`, ignores tasks the scheduler refuses while shutting down, and makes one last save attempt for unsaved rooms.
- **Save failure** (ADR-0001):
  - Accepted play stays in memory and its effects are sent once.
  - The room is marked unsaved.
  - The latest state is retried every 5 s and on the next change, under the room lock.
  - Health reports `MEMORY_ONLY` while any room is unsaved.
- **Room closed:** the room is removed from `live`, and the WAL gets a deletion tombstone.

### Timers

`timers` implements `runtime`'s `DeadlineScheduler` interface, whose only method is `reconcile(roomId, wanted)`. It compares the deadlines the room wants with the timers running now. Timers are keyed by kind plus player name (for disconnect grace). It starts missing timers, stops unwanted ones, and replaces any whose time or `timerVersion` changed.

The runtime calls `reconcile` after every applied change and after startup loading. A failed command needs no call, because the old state's timers are still the running ones.

A timer that fires calls `runtime.execute(roomId, System, TimerFired(kind, timerVersion))`. The room ignores old versions. A deadline already in the past at startup fires immediately.

### Connections (inside `runtime`)

Connection counting lives in `runtime`, not in its own module, so it changes only under the room lock. A separate module would count outside the lock, so a quick close-and-reopen could deliver "disconnected" after "reconnected"; it would also form a cycle, because `runtime` must tell it when a membership ends.

Connections are counted per `(roomId, playerName, membershipId)`, so tabs from an old membership never count for a new one after a rejoin. `web`'s WebSocket listener calls `onSocketConnected` and `onSocketDisconnected`.

| Connections before | After | Runs |
| --- | --- | --- |
| 0 | 1 | `PlayerReconnected` |
| 1 | 2+ | nothing |
| 2+ | 1+ | nothing |
| 1 | 0 | `PlayerDisconnected` |

- When a membership ends or the room closes, `runtime` forgets its connections directly.
- The count starts empty after a restart.
- `onSocketDisconnected` returns `true` when the last tab closed, and `web` then cleans up that player's WebSocket rate-limit buckets.

### Views

Views are pure functions of `Room`: `publicView(room)`, `privateView(room, player)` and `roomView(room)`.

- **Contents:** hole-card and deck hiding, legal actions, minimum raise, turn deadline, dealer and blind seats, showdown results and the game-end summary.
- **The review endpoint** is the public view of a finished room.
- **Game-end data** is stored as a domain record, never as a DTO. It carries everything `/review` shows today: winner, winning chips, reason, final standings, whether it was a forfeit or abandoned, the forfeited players, the message, and the final roster, kept after players leave.

### Persistence and startup

- **Copied with two changes.** `EncryptedWalStore`, `EncryptionKeyring`, quarantine and compaction are copied across, except:
  - **No lock code.** The store no longer imports `RoomCoordinator` or `LockLease` or asserts the room lock. `runtime` holds the room lock around every call into the store.
  - **One `save` call.** Today `DurableMutationAspect` drives the store step by step: PREPARE, COMMIT, a checkpoint after an uncertain tail, the `compactAfterRecords` / `compactAfterBytes` check, and recording write failures. All of that moves inside `RoomStore.save(roomId, room)`, so `runtime` knows nothing about records, checkpoints or compaction.
- **`RoomStore`** is the interface `runtime` uses: `save`, `loadAll`, `delete` and `unsavedRoomIds`. The store is the only owner of which rooms are unsaved; a successful save clears that room.
- **Health.** `PersistenceHealthIndicator` stays in `persistence`. It reads `unsavedRoomCount`, healthy, last error and WAL count from the store, and `recoveryComplete` from a `BooleanSupplier` that step 8 connects to `runtime`. So `persistence` imports nothing from `runtime`.
- `Room` records go to JSON with Jackson and then into the existing encrypted frames. There are no snapshot classes and no mapper. Record constructors check the same rules on load as on creation.
- **Save wrapper.** Each saved payload is a small `persistence`-only record, `WalRecord(boolean deleted, Room room)`. A deletion tombstone is `deleted = true` with no room. `runtime` never sees the wrapper.
- **Jackson setup lives in `persistence`.** `room` has no Jackson annotations, so `persistence` configures the mapper: mixins where a sealed type or a value such as `Card` needs them, and today's strict `FAIL_ON_UNKNOWN_PROPERTIES` and `FAIL_ON_MISSING_CREATOR_PROPERTIES`, so a corrupt file is quarantined instead of loaded half-filled. Cards are saved in `persistence`'s own format; the frontend's `"AS"` strings come from `views`.
- **Startup:** step 1 is `persistence`; steps 2–3 are `runtime`.
  1. `RoomStore.loadAll()` loads every room. A file that fails to load is quarantined. A missing encryption key or an unreadable save directory stops startup (ADR-0001).
  2. Fill `live`, and the name index with every room whose game has not finished.
  3. Run `execute(roomId, System, ServerRestarted(now))` for each room. This marks everyone disconnected with a fresh grace deadline (ADR-0001), and `execute` starts that room's timers. Then set the "recovery finished" flag.

  The traffic gate in `web` returns 503 until the flag is set.
- **Save retry** is `runtime`'s. Every 5 s it asks `RoomStore.unsavedRoomIds()` and, under each room's lock, saves that room's latest live state again. It keeps no count of its own.

## Tests

### Tiers

The Maven setup is unchanged: `*Test` runs with `.\mvnw.cmd test`; `*IT` and `*E2E` run with `verify`.

| Tier | Contents |
| --- | --- |
| `*Test` | No Spring. `room` through `Room.handle`, `views`, `timers` with a fake scheduler and clock, `runtime` with fake adapters (in-memory store, recording effect sink, fake scheduler, fake clock, stacked `DeckSource`). |
| `*IT` | One real piece of infrastructure each: the WAL on disk (including storage-fault injection and `MEMORY_ONLY` health), Spring security and filters, web slices with a real runtime. |
| `*E2E` | The full server over HTTP and STOMP only (the referee). |

### Banned

These rules go into `CODING_STANDARDS.md#tests`.

- Mocking any `com.pokergame` class. Fakes are allowed only for outbound adapters: the WAL store, effect sink, scheduler, clock and `DeckSource`.
- `ReflectionTestUtils` and `setAccessible`.
- Mockito `verify(...)` to check which calls were made. Assert on outcomes, views, sent messages and running timers instead.
- Room-lock code in tests, except in the lock classes' own unit test.
- Testing a module's package-private helpers directly. The exception is pure stateless maths inside `room` (`HandEvaluator`, `PotCalculator`), which may be tested directly.

If a test needs any of these, the module is the wrong shape. Fix the design, not the test.

### Referee E2E suite

#### Why it exists

This is a clean rewrite. Step 2 deletes all the old production code and all the old tests, and nothing runs again until step 8 wires up `web`. Unit tests on each new module show that the module does what *we designed*. They can't show that the new server still behaves like the old one *from the outside*. The referee does that.

It is a set of `*E2E` tests that treat the server as a black box. They connect over HTTP and STOMP exactly as `../frontend-poker` does, and they check only the frozen contract: status codes, payload shapes, the messages sent, and the order and timing of game events.

**It decides when the rewrite is done:**
- **In step 1** it is written and run against the **old** code. A pass there proves it describes how the server behaves today, not how we imagine the new one should behave.
- **After step 2** it is expected to fail, because there is no server.
- **In step 8** the **same tests, unchanged**, must pass against the new code. If a referee test seems to need a change after step 1, that is a change to the frozen contract. Stop and get the owner's approval first.

After the merge it stays as the project's permanent `*E2E` tier.

#### Why the current E2E and IT tests can't do this job

A survey of the current suite found that none of the `*IT` or `*E2E` classes is purely black-box.
- **The cleanest ones still use internals.** `GameplayLifecycleE2E` (11 tests), `RoomLobbyE2E` (4) and `PlayerReconnectE2E` (1) talk HTTP and STOMP, but their base class:
  - uses `RoomService`, `RoomAggregates` and `RoomCoordinator` to tear rooms down;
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
  5. Every later change must arrive by push on `/game/{gameId}`, `/room/{roomId}` (including `closedReason`) or `/user/queue/private` (`PrivatePlayerState` and `PlayerFeedbackResponse`). There is no HTTP polling fallback, because it would hide a broken push.

  Message waits use Awaitility with a timeout, as the current E2E tests do. Old checks of Spring's own records, such as `awaitNoBrokerSubscription` in `PlayerReconnectE2E`, are deleted: no client can see them, and the test already checks that the player shows as `DISCONNECTED`.
- **Tokens:** read the player name from the `sub` claim, and `roomId` and `membershipId` from their claims, by Base64URL-decoding the JWT payload, not through `JwtService`.
- **Timers:** an `e2e` test profile sets every timing setting short, so real timers fire within seconds: `poker.game.game-end-display-delay-ms`, `round-end-display-delay-ms`, `ready-countdown-ms`, `turn-allowance-ms`, `auto-advance-step-delay-ms`, `final-showdown-display-delay-ms` and `game-inactivity-allowance-ms`, and `poker.room.disconnect-grace-period-ms` and `lobby-inactivity-ms`. The property names are kept, so the same profile works on the old and the new code.
- **Separate contexts:** tests that turn on `poker.rate-limiting.enabled`, or need much shorter timeouts than the rest, run in their own Spring context, so they cannot slow down or block unrelated tests.
- **Restarts:** a restart test stops the server and boots a second one on the same WAL directory and keys, then checks over HTTP and STOMP that the game carried on.
- **Assertions:** cards are random and can't be chosen from outside, so the referee checks flows and invariants rather than specific hands:
  - **Chips:** the total of all chip stacks plus pots never changes.
  - **Turns:** the turn always moves to a player who can act.
  - **Phases:** they advance in order, `PRE_FLOP` → `FLOP` → `TURN` → `RIVER` → `SHOWDOWN`.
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
- stale tokens and other-room tokens rejected over REST and STOMP, including STOMP `CONNECT` and `SUBSCRIBE` with a token whose membership has ended
- `GET /api/room/{roomId}` refused without a token bound to that room
- rate limits and payload caps
- a restart in the middle of a hand

**Not in the referee:**
- **Storage outage behaviour** (`MEMORY_ONLY` health, save retry). It needs fault injection inside the server. Disk faults, failure tracking and `MEMORY_ONLY` health become `*IT`s against the WAL store in step 5; the retry loop becomes `runtime` unit tests with a failing fake `RoomStore` in step 6.
- **Card-specific rules.** These are `room` unit tests.
- **Lazy lobby expiry** (`400` on join, `404` on other routes). The referee cannot reliably hit the moment between the deadline passing and the timer firing; once the timer fires the room is gone. It is covered by `docs/behaviours.md` and by `room` and `runtime` unit tests with a fixed clock.

### Behaviour checklist (`docs/behaviours.md`)

#### Why it exists

The old tests hold years of edge cases, many of them added with bug fixes. Some examples from the history:
- the pending forfeit surviving a disconnected survivor's reconnect and a restart (`360e98a`);
- CALL omitted for short stacks (`d41cd82`);
- player names that differ only by case rejected at join (`59fbe48`);
- disconnect grace expiring for eliminated players (`bbee000`);
- a finished room's name freed as soon as its game ends (`eaaa3b6`);
- plain-words reasons when an action or ready-up is refused (`d6dc29b`).

The test **code** is not carried over. It is built on mocks of the project's own classes, `verify(...)` call checks and internal access, which the new rules ban, and the classes it tests are deleted. The checklist carries the **knowledge** instead: a plain list of every behaviour the old tests protect. Each line must be protected again by a new test before the redesign is done.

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
  - lock, save, effects and connection counting: `runtime`;
  - timer starting and stopping: `timers`;
  - disk, faults and security filters: `*IT`;
  - transport-level behaviour: the referee.
- A line is ticked only when a new test covers it, and the line names that test.
- At the end of each step, every line belonging to that step's module is ticked.
- Step 9 needs every line ticked or struck through. Then the file is deleted.

## Work order

Each step ends with its own tests passing and a review by the owner before the next step starts. Run Maven checks as described in `AGENTS.md` (logs in `.scratch/`).

- [ ] **1. Referee and checklist, on the old code**
  - First, in its own commit: subscribe receipts. Spring's simple broker never answers a `SUBSCRIBE` with a `RECEIPT`, so add an `ExecutorChannelInterceptor` on the client inbound channel in `WebSocketConfig`. It sends the `RECEIPT` once, only when that handler finished without an exception (`ex == null`), after the handler that actually records the subscription: the simple broker for `/game/…` and `/room/…`, the user-destination handler for `/user/queue/private`. (That second case works because the broker channel has no thread pool, so the broker records the subscription before the user-destination handler returns.) Clients that send no `receipt` header see no change. Cover it with a test that subscribes to each of the three kinds of destination, plus one refused `SUBSCRIBE` (another room's destination) that must get an `ERROR` and no `RECEIPT`.
  - Add the "redesign branch" pointer to `AGENTS.md` and the test rules above to `CODING_STANDARDS.md`.
  - Rewrite the E2E support and the existing `GameplayLifecycleE2E`, `RoomLobbyE2E` and `PlayerReconnectE2E` to the referee rules. Add tests until the minimum coverage is met.
  - Build `docs/behaviours.md` from every old test file, cross-checked against the `fix:` commits, with redundant lines struck through and given a reason.
  - Add a refusal mapping table to `docs/behaviours.md`: every refusal the old server makes, with its HTTP status and `ProblemDetail` text, or its STOMP feedback `code` and `action`, or its `ERROR` frame, and whether it charges the join-password counter. The referee covers the common cases; this table covers every code, and step 8 must reproduce it.
  - Done when `.\mvnw.cmd verify "-Dgroups=e2e"` passes against the production code, unchanged except for the subscribe-receipt interceptor.
- [ ] **2. Clear the old code**
  - Delete everything under `src/main/java/com/pokergame` except `PokerApplication.java`.
  - Strip `PokerApplication` to a bare `@SpringBootApplication` (keeping the `UserDetailsServiceAutoConfiguration` exclude): remove `@EnableConfigurationProperties(…)` and its imports, which name the deleted timing settings records. From here on it never lists another module's classes. Each module that has settings registers them in its own Spring configuration class with `@EnableConfigurationProperties`, as `PersistenceConfiguration` does today.
  - Delete every test except the referee suite and its support.
  - Done when `.\mvnw.cmd test` compiles and passes. The referee is expected to fail until step 8.
- [ ] **3. `room`**
  - Records, `Room.handle` and its package-private helpers, commands, outcomes, effects, deadlines, `Deck`.
  - Copy `HandEvaluator` across as it is: it is already pure. Copy `PotCalculator` and `ShowdownResolver` and rework the parts that read or change the old models (`PotCalculator.trackContribution`, `ShowdownResolver`) to take and return values. Their existing tests may be copied too, where they meet the test rules.
  - Add the immutability and redacted-`toString()` tests. The immutability test finds the records by scanning the `room` package.
  - Done when `.\mvnw.cmd test` passes and the `room` unit tests cover every checklist line that belongs to rules.
- [ ] **4. `views`**
  - Response DTOs copied with the same JSON shape. Pure projections.
  - Unit tests, including privacy guards (no deck, no other player's hole cards).
  - Done when `.\mvnw.cmd test` passes and every views-and-privacy checklist line is ticked.
- [ ] **5. `persistence`**
  - Copy the WAL store (without lock code), keyring, quarantine and health indicator (with its `BooleanSupplier`).
  - `RoomStore` and its WAL implementation, with the old aspect's write sequence and compaction thresholds inside `save`.
  - `PersistenceConfiguration` keeps registering `PersistenceProperties` (`poker.persistence`).
  - JSON serialization of `Room`. `loadAll` with quarantine.
  - ITs on a temp directory, covering disk faults, write-failure tracking, quarantine, compaction, tombstones and `MEMORY_ONLY` health. Their existing tests may be copied where they meet the test rules.
  - Done when `.\mvnw.cmd verify "-Dgroups=integration"` passes (the referee is still failing, so not a full `verify`) and every persistence checklist line except restart is ticked.
- [ ] **6. `runtime`**
  - Copy `RoomCoordinator`, `KeyedLockRegistry` and `LockLease` across as they are, with their own tests.
  - `create`, `execute`, `submit`, the read methods, `checkMember`, `Caller`, lazy lobby expiry, name index, ID generation, `DeckSource`, revision bump, choosing which views to send, effect sending, shutdown, MDC.
  - Connection counting per membership: `onSocketConnected`, `onSocketDisconnected`, the last-tab rule.
  - The `DeadlineScheduler` and `EffectSink` interfaces. Startup steps 2–3 and the "recovery finished" flag. The save-retry loop driven by `unsavedRoomIds`.
  - Unit tests with fakes of `RoomStore`, `DeadlineScheduler`, `EffectSink` and `DeckSource`, including a failing `RoomStore` for save retry. This step compiles before `timers` exists.
  - Write `docs/adr/0008-explicit-room-runtime-with-immutable-room-state.md` (see ADRs below).
  - Done when `.\mvnw.cmd test` passes and every lock, save, effects and connection checklist line is ticked.
- [ ] **7. `timers`**
  - Implement `DeadlineScheduler` (`reconcile`), the `TaskScheduler` adapter, `TimerFired`.
  - Unit tests with a fake scheduler and clock.
  - Done when `.\mvnw.cmd test` passes and every timers checklist line is ticked.
- [ ] **8. `web`**
  - Copy security, filters, rate limits, payload caps, CORS and error mapping across. Controllers and STOMP handlers become translation only.
  - The WebSocket connect/disconnect listener: it calls `runtime.onSocketConnected` / `onSocketDisconnected` and cleans up rate-limit buckets when the last tab closes.
  - Password hashing on create and checking on join.
  - Remove `spring-boot-starter-aspectj` from `pom.xml`. Move `logging.level.com.pokergame.config=${LOG_LEVEL_WEBSOCKET:INFO}` to the new WebSocket package, keeping `LOG_LEVEL_WEBSOCKET`.
  - One `switch` over `RejectionCode` turns each refusal into today's response: HTTP status and `ProblemDetail` for REST, feedback `code` and `action` for STOMP. `POST /api/room/join` charges the join-password counter only for `WRONG_PASSWORD`. It must match step 1's refusal mapping table line for line.
  - The STOMP auth interceptor keeps authentication and the destination whitelist.
  - Rebuild the subscribe-receipt interceptor from step 1. The referee waits for receipts, so it fails without it. It is not on `dev` and step 2 deletes it, so read it from this branch's history: `git show <step-1 receipt commit>:src/main/java/com/pokergame/config/<file>`.
  - Move `RecoveryTrafficGate` here, reading `runtime`'s "recovery finished" flag.
  - Implement `EffectSink` (STOMP sending).
  - Recreate the Spring infrastructure step 2 deleted (read it from `dev`):
    - the virtual-thread `SimpleAsyncTaskScheduler` with `MdcTaskDecorator` and a 15 s shutdown timeout (`AsyncConfiguration`), and `@EnableScheduling`;
    - the `Clock` bean (`GameClockConfig`);
    - `PasswordEncoder`;
    - the `poker.persistence.enabled` condition.
  - Wire Spring configuration: `persistence`'s WAL store as `RoomStore`, `timers` as `DeadlineScheduler`, `web` as `EffectSink`, and the health indicator's `BooleanSupplier` to `runtime`.
  - Recreate the timing settings records, keeping the `poker.game` and `poker.room` keys, and register them in `web`'s own Spring configuration class. Their values reach `runtime` and `room` as plain values; `room` never sees Spring.
  - `web` `*IT`s for security and filters, and every tokens, security, rate-limit and payload-cap checklist line ticked.
  - Done when the referee passes.
- [ ] **9. Finish**
  - Full `.\mvnw.cmd verify` passes, and every checklist line is ticked or marked redundant.
  - Update `docs/ai/PROJECT.md`, `GLOSSARY.md` (Room runtime, Command, Outcome, Effect, Deadline, Timers, Views), `AGENTS.md`, `CODING_STANDARDS.md` and `README.md`.
  - Update class names in ADRs 0001–0007 that no longer exist. Their decisions stand.
  - Update `docs/ai/LOGGING.md`, `docs/persistence-operations.md` and `docs/agents/domain.md` (its ADR list) where they name deleted classes or miss ADR-0008.
  - Run `../frontend-poker`'s end-to-end tests against the server with the `frontend-e2e` profile.
  - Delete `docs/behaviours.md` and this file.

## ADRs

**New ADR (step 6): `docs/adr/0008-explicit-room-runtime-with-immutable-room-state.md`.**
- It replaces these parts of ADR-0001, which must be marked as replaced there:
  - the Spring AOP / `@DurableMutation` boundary and the aspect-driven PREPARE/COMMIT sequence (now inside `RoomStore.save`);
  - `RoomSnapshot` and `RoomSnapshotMapper`;
  - the rejected alternative "serializing live Java domain objects directly". It was rejected because locks and schedulers would leak into save files. Immutable `Room` records hold neither, so the reason no longer applies, and the new ADR reverses that rejection.

  The rest of ADR-0001 stands: WAL, encryption, quarantine, fail-fast startup and the save-failure policy.
- It also records why a failed command leaves no half-changed state: the runtime keeps the old, immutable `Room`.

ADRs 0002, 0003, 0004, 0006 and 0007 stand unchanged.

## Kept unchanged

- WAL frame format, AES-256-GCM, keyring and key rotation, quarantine, compaction thresholds, the health indicator fields, the traffic gate's 503 behaviour.
- JWT format and `PlayerPrincipal` routing (`playerName:roomId:membershipId`), rate limits, payload caps, CORS, trusted-proxy handling, input sanitization rules.
- Logging standards (`docs/ai/LOGGING.md`) and MDC keys.
- Every external contract listed under "Fixed constraints".
