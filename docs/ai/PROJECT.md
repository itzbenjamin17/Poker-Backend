# Poker Backend AI Project Context

This is the canonical architecture and runtime-invariant reference for agents. Root [AGENTS.md](../../AGENTS.md), [CLAUDE.md](../../CLAUDE.md), and [GEMINI.md](../../GEMINI.md) point here; review-time standards live in [CODING_STANDARDS.md](../../CODING_STANDARDS.md), and domain vocabulary lives in [GLOSSARY.md](../../GLOSSARY.md). Read relevant [ADRs](../adr/) before changing architecture and use source/configuration for exact behavior.

## Project Overview

A Java 25 / Spring Boot 4.0.9 real-time multiplayer Texas Hold'em backend paired with the React client in `../frontend-poker`. It owns room membership, poker rules, chip accounting, hand progression, deadlines, public/private views, and player authorization. Live rooms stay in memory as immutable `Room` records; an encrypted WAL per room brings them back after a single-server restart (no external database, user accounts, or multi-node writer support). Authoritative dependencies live in [pom.xml](../../pom.xml).

## Development And Configuration

[application.properties](../../src/main/resources/application.properties) maps required settings from environment variables; [.env.example](../../.env.example) documents local setup (dotenv supports a local ignored `.env`). `SERVER_PORT` sets the listen port (`8080` is expected by the companion frontend).

- **`test` profile** ([application-test.properties](../../src/test/resources/application-test.properties)): random port, test keys, short timings, and disabled rate limiting/persistence (persistence tests enable their own config).
- **`frontend-e2e` profile** ([application-frontend-e2e.properties](../../src/test/resources/application-frontend-e2e.properties)): layered with `test` via `.\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.profiles=test,frontend-e2e"` to bind port `8080` and the display/ready timings Playwright expects.

[Dockerfile](../../Dockerfile) packages a Java 25 runtime on port `8080` with `/actuator/health` and WAL/log mount paths; supply runtime configuration and persistent storage separately.

## Code Map

All production packages are under `src/main/java/com/pokergame/`. Each package's helper classes are package-private; only its interface is public. Every import points one way:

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

Dotted arrows are interfaces: the package at the tail implements an interface that the package at the head owns. There is no central wiring class: each implementation is a `@Component` in its own package, and `RoomService`'s constructor asks for `RoomTimers`, `RoomPublisher` and `RoomStore`.

| Package | Responsibility |
| --- | --- |
| `room` | The [Room](../../src/main/java/com/pokergame/room/Room.java) aggregate as immutable records (`RoomConfig`, `Member`, `Game`, `Player`, `Seating`, `BettingRound`, `Stage`, `Deck`, `ScheduledEvent`), and every rule behind `Room.handle(command, now, deck, timings)`: lobby, betting, pots, showdown, seating, ready gate, departure, forfeit, claim-win and game end. `Room.create` builds a lobby. Commands (`RoomCommand`), outcomes (`Outcome.Applied` / `Outcome.Rejected` with a `RejectionCode`), domain events (`DomainEvent`), and the scheduled events the room wants. No Spring, Jackson, logging, locks, clock, randomness or I/O: the time and a shuffled deck are passed in. |
| `runtime` | [RoomService](../../src/main/java/com/pokergame/runtime/RoomService.java), the only way to change or read a room: `create`, `findRoomId`, `findPasswordHash`, `join`, `submit`, `readRoom`, `readPublicState`, `readPrivateState`, `readGameEndReview`, `checkMembership`, `onSocketConnected`, `onSocketDisconnected`. It owns the room lock (`RoomLocks`), the live rooms map, the case-insensitive room-name index, open WebSocket connections per membership (`Connections`), `roomId` and `membershipId` generation, the `DeckSource` seam (`SecureDeckSource` in production), lazy lobby expiry, saving and the save-retry loop, startup and shutdown (a `SmartLifecycle`), the timing settings (`poker.game`, `poker.room`), the `Clock` bean, and MDC log context. Every call returns a `Result` (`Ok` or `Refused` with a `RejectionCode`). |
| `timers` | [TimerRegistry](../../src/main/java/com/pokergame/timers/TimerRegistry.java) implements `RoomTimers`: `sync(roomId, wanted, onFire)` starts and stops timers so the running ones match the room's scheduled events. It runs on the virtual-thread `taskScheduler`; when a timer fires it calls the callback the runtime passed. It decides nothing about what a timer does. |
| `views` | [Views](../../src/main/java/com/pokergame/views/Views.java): pure functions from a `Room` and the current time to `RoomDataResponse`, `PublicGameStateResponse` (with the `gameEnd` summary) and `PrivatePlayerState`, including the compact card strings the frontend reads (`"AS"`, `"10D"`). |
| `persistence` | The [RoomStore](../../src/main/java/com/pokergame/persistence/RoomStore.java) interface (`save`, `loadAll`, `delete`, `quarantine`, `unsavedRoomIds`) and its encrypted WAL implementation `EncryptedWalStore`, which serializes `Room` records directly as JSON with its own strict mapper. The keyring, quarantine, compaction, deletion tombstones, `NoOpRoomStore` when `poker.persistence.enabled=false`, the `RecoveryStatus` interface, and the `pokerPersistenceHealth` indicator. |
| `web` | REST controllers (`RoomController`, `GameController`), request DTOs, `TokenResponse`, `PlayerFeedbackResponse`, password hashing (BCrypt), JWT and security filters, rate limits, payload caps, CORS, trusted-proxy handling, `ProblemDetail` mapping (`RefusalResponses`, `ControllerExceptionHandler`), and the recovery traffic gate. `web.socket` holds the STOMP side: `GameMessageController`, `WebSocketAuthInterceptor`, `SubscribeReceiptInterceptor`, `WebSocketRateLimitInterceptor`, `WebSocketEventListener`, `WebSocketExceptionHandler`, and `StompRoomPublisher`, which implements `RoomPublisher`. `web` never holds a `Room` and never checks a `membershipId` itself: it asks `RoomService`. |

## Room, Runtime, And Concurrency Model

Rooms have UUID identities and user-visible names; joining resolves the room name case-insensitively. Create-room validation permits 2–10 players. The game reuses the room ID ([ADR-0004](../adr/0004-unified-room-and-game-identity-lifecycle.md)), so room/game paths and token binding refer to the same room.

A `Room` holds its config, members (with whether each is connected), host, optional `Game`, and the scheduled events it wants. A `Game` holds the hand number, `stateRevision`, `Stage` (`TurnToAct`, `RunningOut`, `BetweenHands`, `InReview`), players, seating, deck, board, pot, carry-over and the betting round. `Room.handle` never changes the `Room` it is called on: it returns `Outcome.Applied(next, events)` or `Outcome.Rejected(code, reason)` ([ADR-0008](../adr/0008-explicit-room-runtime-with-immutable-room-state.md)). Preserve legal-action checks, heads-up blind rules, all-in eligibility, uncalled refunds, split payouts, and chip conservation.

Every runtime call takes the room's lock once ([ADR-0007](../adr/0007-room-coordinator-single-boundary-concurrency.md)): `RoomLocks` locks by room ID string, lets a thread lock the room it already holds again, and throws `IllegalStateException` if a thread holding one room locks another. Nothing outside `runtime` takes the lock, and tests never do. Under the lock, a change runs in this order:

1. Find the live room (a lobby past its inactivity deadline is closed first).
2. Call `Room.handle` (or `Room.create`) with the time, a shuffled deck from `DeckSource`, and the timings.
3. On `Applied`, build the views for the new state, then make the new `Room` live. Anything that throws before this point leaves the old `Room` live with its timers still running, so nothing needs undoing.
4. Save it with `RoomStore.save` (or `delete` once the room closes), `sync` its timers, and send the views that changed and the domain events through `RoomPublisher`.

Reads take the lock too, so they see the same state as a command running at the same moment, but do not change the room (except that reading an expired lobby closes it).

Timers follow the state: each `ScheduledEvent` carries a type (`TURN_TIMEOUT`, `AUTO_ADVANCE`, `READY_OPEN`, `READY_TIMEOUT`, `GAME_END`, `CLEANUP`, `DISCONNECT_GRACE`, `GAME_INACTIVITY`, `LOBBY_INACTIVITY`), a deadline, and a timer version from the room's counter. When a timer fires, the runtime submits `TimerFired`; the room ignores it if its version no longer matches what the room wants, so a stale timer changes nothing.

WebSocket identity allows multiple browser tabs per membership: the runtime counts open sessions per membership and submits `PlayerDisconnected` (which starts the reconnect grace) only when the last tab closes, and `PlayerReconnected` when the first opens.

## API And Real-Time Contracts

| Transport | Endpoints / destinations |
| --- | --- |
| Public room commands | `POST /api/room/create`, `POST /api/room/join`; return bare `TokenResponse`. |
| Room view | `GET /api/room/{roomId}`; returns `RoomDataResponse`. |
| Secured room commands | `POST /api/room/{roomId}/start-game`, `POST /api/room/{roomId}/leave`; return `204 No Content`. |
| Secured game views | `GET /api/game/{gameId}/state`, `GET /api/game/{gameId}/private-state`, `GET /api/game/{gameId}/review`; return direct public/private DTOs (`review` carries `gameEnd`). |
| Secured game commands | `POST /api/game/{gameId}/claim-win`; returns bare completed `PublicGameStateResponse` (with `gameEnd` populated). |
| STOMP handshake | `/ws`; bearer token supplied in CONNECT headers. |
| Client SEND | `/app/{gameId}/action`, `/app/{gameId}/ready`, `/app/{gameId}/unready`. |
| Client SUBSCRIBE | `/room/{roomId}` (`RoomDataResponse`), `/game/{gameId}` (`PublicGameStateResponse`), `/user/queue/private` (`PrivatePlayerState`, `PlayerFeedbackResponse`). A `SUBSCRIBE` with a `receipt` header gets a `RECEIPT` once the subscription is registered. |

Use [WebSocketConfig](../../src/main/java/com/pokergame/web/socket/WebSocketConfig.java) and the controllers as exact mapping references; the simple broker serves `/room`, `/game`, and `/user/queue` prefixes. Public DTOs carry chips, players, board cards, turn/phase/pot state, and optional showdown/readiness/disconnect/claim-win/game-end metadata; private state carries player ID and hole cards. Keep optional/null payload fields compatible with frontend decoders.

Public views also carry `handNumber` and `stateRevision`: `stateRevision` is `1` when a hand starts and goes up by one each time the room changes within that hand, and it is saved with the `Game`, so clients can drop slower REST `/state` responses or out-of-order WebSocket messages, even across a server restart.

As documented in [CODING_STANDARDS.md](../../CODING_STANDARDS.md#response-envelope), all REST success endpoints return bare DTOs directly (`TokenResponse`, `RoomDataResponse`, `PublicGameStateResponse`, `PrivatePlayerState`) or `204 No Content` (`/start-game`, `/leave`). Room broadcasts on `/room/{roomId}` send bare `RoomDataResponse` (with `closedReason` set when the room closes), game broadcasts on `/game/{gameId}` send bare `PublicGameStateResponse` (with `gameEnd` set when the match ends), and private user feedback uses `PlayerFeedbackResponse`. A refused command becomes feedback through `RefusalResponses`; HTTP errors return RFC 9457 `ProblemDetail` (`application/problem+json`). Coordinate any contract changes with `../frontend-poker/src/services/api.ts` and `../frontend-poker/src/lib/payloads.ts`.

## Security And Boundaries

HTTP uses stateless JWT authentication: create/join, `/ws`, and health/info endpoints are public; remaining HTTP routes require JWT auth under [SecurityConfig](../../src/main/java/com/pokergame/web/SecurityConfig.java). JWTs bind player name, room ID, and active `membershipId` ([ADR-0002](../adr/0002-stateless-jwt-session-membership-validation.md)). [PlayerPrincipal](../../src/main/java/com/pokergame/web/PlayerPrincipal.java) uses `playerName:roomId:membershipId` for private user routing, while rate limits key by `playerName:roomId`. Derive actions from the authenticated principal; `RoomService.checkMembership` and every command check the room, the membership, and host rights.

`WebSocketAuthInterceptor` authenticates CONNECT, enforces `/app/` destination whitelisting, and checks room/game subscription binding and the active `membershipId` on CONNECT, SUBSCRIBE and SEND by asking `RoomService`. Preserve payload-size caps, REST/STOMP rate limiting, Bean Validation of names and passwords, CORS, and trusted-proxy handling.

## Durable Recovery

[ADR-0001](../adr/0001-encrypted-state-image-wal-with-spring-aop.md) defines the encrypted per-room WAL; [ADR-0008](../adr/0008-explicit-room-runtime-with-immutable-room-state.md) replaces its AOP boundary, snapshots and rollback.

`RoomStore.save(roomId, room)` does the whole write: one encrypted `COMMIT` record, a checkpoint after an uncertain tail, and compaction once a file passes `poker.persistence.compact-after-records` or `compact-after-bytes`. AES-256-GCM protects each record (passwords, private cards, deck order, chips, deadlines), binding associated data to the record and room identity. Keep encryption keys separate from WAL files; one room has one writer on one server (never share a WAL volume across instances).

`save` and `delete` never throw. A failure is logged and the room joins `unsavedRoomIds()`; accepted play stays in memory and its events are sent once. Once recovery has finished, the runtime retries every `poker.persistence.retry-interval-ms` under each unsaved room's lock, saving the latest live state or deleting a room that is no longer live; the next change to the room saves it as well.

At startup `RoomService.start()` loads every saved room. For each, under its lock, it makes the room live and submits `ServerRestarted`, which marks everyone disconnected with a fresh grace, closes a lobby or abandons a game whose inactivity deadline passed while the server was down, and starts its timers again. A room that cannot be loaded, or that throws or is refused there, is quarantined and the others go on. A missing decryption key or an unreadable directory stops startup. Until recovery finishes, `RecoveryTrafficGate` answers every non-health request with 503 and `pokerPersistenceHealth` reports DOWN; then it reports UP. Save failures show in the logs, not in health.

At shutdown the runtime stops after the web server's graceful wait: new creates, joins and commands throw `ServerShuttingDownException` (`503` for REST, ignored on STOMP), socket changes and timer firings are ignored, each live room's lock is taken once so a running change finishes, every timer stops, and each unsaved room is written one last time. The runtime starts only once; a second `start()` throws.
