# Coding Standards

Reviewers enforce these standards on every change. System architecture and runtime invariants live in [docs/ai/PROJECT.md](docs/ai/PROJECT.md); domain terms live in [GLOSSARY.md](GLOSSARY.md).

## Naming And Javadoc

- **Plain-English identifiers:** Use clear verb phrases (`findRoomId`, `checkMembership`, `buildRoomData`, `retryUnsavedRooms`, `getPlayersInHand`).
- **Distinct names:** Names in the same area must not differ only by a suffix, a prefix or letter case (`Applied`, `apply`, `AppliedCommand`, `appliedCommand`). If two things need a table to tell them apart, rename one of them.
- **Domain terms:** Prefer plain-English terms from [GLOSSARY.md](GLOSSARY.md) (`Command`, `Outcome`, `Domain event`, `Scheduled event`, `timerVersion`, `Membership`, and plain *"room lock"*); avoid internal jargon (*mutation*, *aggregate snapshot*, *terminal result / terminal review / terminal room*, *cleanup intent*, *rehydrated*, *state image*, *room lease*, or *coordination lease*).
- **Javadoc scope:** Document classes and non-`private` methods (`public`, `protected`, and package-private collaborator entry points) in plain English covering contract, side effects, and exceptions, with `@param`, `@return`, and `@throws` tags where relevant; leave trivial getters and setters undocumented.
- **Javadoc length:** Keep it to the contract: one or two sentences saying what the type or method guarantees, plus `@throws` where it throws. Omit `@param` for a record component whose name already says what it holds, and don't explain another module's job in a class's Javadoc.
- **Private methods and inline comments:** Let descriptive `private` method names carry intent without Javadoc; add a short comment only to explain a non-obvious *why*, domain edge case, room-lock assumption, or ordering dependency.

## Class Layout, Imports, And Dependency Injection

- **Imports:** Write explicit single-type imports (no wildcard `import ...*;`). Order `static` imports alphabetically first, then a blank line, then standard imports alphabetically.
- **Member order (across `src/main/java/com/pokergame/`):**
  1. `logger`
  2. `static final` constants
  3. `private final` Spring-injected fields (grouped with no blank lines between them)
  4. One blank line
  5. Mutable state fields / collections
  6. Single constructor
  7. `public` methods
  8. Package-private methods
  9. `private` helper methods
  10. Simple getters and setters
  11. Nested records, enums, or helper types
- **Constructors and DI:** Use a single constructor per `@Service`, `@Component`, or controller bean injected directly by Spring (omit test-only constructor overloads, `@Autowired(required = false)` setters, and `Objects.requireNonNull` on Spring-injected beans). Wire our own modules without `@Lazy`, `ObjectProvider` or self-references: an outward call goes through an interface the calling module owns (`RoomTimers`, `RoomPublisher`, `RoomStore`), and a timer reaches the runtime only through the callback passed with `sync`. `@Lazy` is allowed only where our beans meet Spring's WebSocket configuration.
- **Null-handling:** `import static java.util.Objects.requireNonNull;` and use `requireNonNull(arg, "arg must not be null");` as a standalone statement for arguments validated without logging. Keep `if (obj == null)` checks when logging or throwing a domain exception.
- **Validation and exceptions:** Annotate validated REST request bodies with `@Valid`. A rule refusal is a value, not an exception: `room` returns `Outcome.Rejected` with a `RejectionCode`, the runtime returns `Result.Refused`, and `web` maps it to a status and text through `RefusalResponses`. Throw `UnauthorisedActionException` (403) for a token bound to another room, `TooManyRequestsException` (429) for rate limits, and `IllegalArgumentException` (400) for a bad argument. Throw `IllegalStateException` (500) directly when an internal invariant is broken and let `ControllerExceptionHandler` log the error once.
- **Plain sequential code:** Write methods top to bottom with `if` and early `return`, so the order things happen in is on the page. Don't pass lambdas between your own methods, take `Function` / `BiFunction` / `Supplier` parameters, or chain `map` / `flatMap` on your own result types just to share a few lines of setup: put the shared checks in one helper and repeat the one or two lines that call it. Lambdas are fine for streams and for callbacks another module or library asks for.

## Response Envelope

- **REST endpoints** return the resource DTO directly at the top level (`TokenResponse`, `RoomDataResponse`, `PublicGameStateResponse`, `PrivatePlayerState`) or `204 No Content` (`POST /api/room/{roomId}/leave`, `POST /api/room/{roomId}/start-game`).
- **WebSocket broadcasts and private feedback** send bare DTOs directly (`RoomDataResponse` on `/room/{roomId}`, `PublicGameStateResponse` on `/game/{gameId}`, `PrivatePlayerState` and `PlayerFeedbackResponse` on `/user/queue/private`).
- **Errors** return Spring `ProblemDetail` (`application/problem+json`) from `ControllerExceptionHandler` and security/rate/payload filters.
- See [docs/ai/PROJECT.md](docs/ai/PROJECT.md#api-and-real-time-contracts) for frontend decoder coordination.

## Tests

### Tiers

- **Unit (`@Tag("unit")` `*Test.java`):** No Spring context. Test `room` through `Room.handle`, `views` with a fixed time, `timers` with a fake scheduler and clock, and `runtime` with fake adapters (in-memory store, recording room publisher, fake scheduler, fake clock, stacked `DeckSource`).
- **Integration (`@Tag("integration")` `*IT.java`):** One real piece of infrastructure each: the WAL on disk (including storage-fault injection), Spring security and filters, and web slices with a real runtime.
- **E2E (`@Tag("e2e")` `*E2E.java`):** The full server over HTTP and STOMP only.

### Banned

If a test needs any of these, fix the module shape rather than the test:

- Mocking any `com.pokergame` class. Fakes are allowed only for outbound adapters: the WAL store, room publisher, room timers, clock, and `DeckSource`.
- Reflection in test code: `java.lang.reflect`, `ReflectionTestUtils` and `setAccessible`.
- Mockito `verify(...)` to check which calls were made; assert outcomes, views, sent messages, and running timers instead.
- Room-lock code in tests, except in the lock classes' own unit test.
- Testing a module's package-private helpers directly, except pure stateless maths inside `room` (`HandEvaluator`, `PotCalculator`, `ShowdownResolver`).

### Test Files

- Name a unit test file after the public class it drives: `<Class>Test`, in the same package.
- Name an integration test file after the class or the piece of infrastructure it exercises: `<Class>IT` or, for example, `HttpSecurityIT`. One group of ITs may share one base or configuration class.
- E2E test files and their support classes follow the E2E Rules below.
- When one public class covers many behaviours, split its tests by behaviour area into `<Class><Area>Test` files. Each file still calls only that class's public methods.
- Do not give a package-private helper its own test file; test it through the public class that uses it. The exceptions are the maths classes the Banned list allows to be tested directly; each gets one `<Class>Test`.
- A module may also have guard tests that check a property of the whole module (for example, that its state cannot change, or that secrets never appear in `toString()`), named after that property.
- Unit test support classes are limited to fakes for outbound adapters and one sample-data class per module.
- Add a new test file only for a new public class or a new behaviour area. Otherwise add the case to the existing file for that behaviour.

### E2E Rules

- Keep E2E tests in `src/test/java/com/pokergame/e2e/`, named `*E2E.java`, each annotated with `@Tag("e2e")`.
- Import nothing from `com.pokergame` except `PokerApplication` (no DTOs, enums, `RoomService`, `JwtService`, or `testutil` classes); decode JSON as `JsonNode` or `Map`.
- Isolate every test with unique room names (random suffix) and no teardown through internals.
- Follow the frontend waiting order: `CONNECT`; `SUBSCRIBE` with a `receipt` header and wait for `RECEIPT` (never Spring's broker registries); read the HTTP snapshot once; merge public game state by `(handNumber, stateRevision)` keeping the newest (`stateRevision` resets to `1` each hand), and keep the latest received message for room data and private state. Every later change must arrive by push with no HTTP polling fallback, except polling `GET /api/room/{roomId}` until `404` after finished-room review cleanup.
- Read JWT claims (`sub`, `roomId`, `membershipId`) by Base64URL-decoding the payload, never through `JwtService`.
- Use `@ActiveProfiles({"test", "e2e"})` for short timings, and isolate tests that enable `poker.rate-limiting.enabled` or need much shorter timeouts in their own Spring context.

### Test Hygiene

- Keep `@Tag` aligned with the class suffix and keep tests distinct without duplicates.
- Name test methods `given<State>_when<Action>_then<Result>` (for example `givenFullRoom_whenJoining_thenRoomFull`): one behaviour per test, no `test` prefix.
- Use Awaitility or state conditions instead of timing sleeps, and clean up threads, sockets, and Spring contexts.

## Logging

- Use parameterized SLF4J logs for bounded operational detail.
- Never log JWTs, passwords, encryption keys or hole cards before showdown.
- Keep the MDC keys (`roomId`, `playerName`, `sessionId`) on background threads and clear them in a `finally` block.

## Design Invariants

Check every diff against [docs/ai/PROJECT.md](docs/ai/PROJECT.md):
- **Room-lock rule:** the [Room, Runtime, And Concurrency Model](docs/ai/PROJECT.md#room-runtime-and-concurrency-model) section: only `RoomService` takes the room lock, once per call.
- **Package boundary:** the [Code Map](docs/ai/PROJECT.md#code-map) section: every import points one way (`room` imports nothing from the project; `views` and `persistence` import only `room`; `web` holds no `Room`).
- **Immutable state:** `room` records are never changed in place; a rule returns a new record. Keep `room` free of Spring, Jackson annotations, logging, locks, `Clock`, randomness and I/O.
