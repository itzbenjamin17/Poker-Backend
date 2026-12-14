# 0008: Explicit Room Runtime With Immutable Room State

- Status: Accepted (replaces parts of [ADR-0001](0001-encrypted-state-image-wal-with-spring-aop.md))
- Date: 2026-12-13

## Context

ADR-0001 saved rooms through a Spring AOP aspect: service methods marked `@DurableMutation` were wrapped so that the aspect wrote a `PREPARE` record, let the method change the live `Room` and `Game` objects, captured a `RoomSnapshot` through `RoomSnapshotMapper`, and wrote a `COMMIT` record. A failed method was undone by restoring the snapshot taken before it. The health check reported `MEMORY_ONLY` and readiness events while saves failed.

That worked, but where a change began, where it was saved and how it was undone were not visible in the code that made it. The live objects could change, so they needed snapshot classes to be saved and restored, and a failure part-way through a method could leave memory half-changed unless the restore ran.

## Decision

**The room state is immutable.** `Room` and everything it holds are records. `Room.handle` returns a new `Room` (or a refusal) and never changes the one it is called on.

What immutability gives us, besides no half-changed state (below):

- **Saving needs no snapshot classes.** A `Room` holds only data, so `persistence` saves it as it is.
- **The rules are pure.** `Room.handle` gets everything it needs as arguments (the command, the time, a shuffled deck, the timings) and returns an outcome, so `room` tests use plain values and no mocks.
- **Timers follow the state.** After each change the runtime makes the running timers match what the new `Room` wants. A failed command needs no timer clean-up, because the old `Room`'s timers are still the right ones.
- **A restart is an ordinary command.** A loaded `Room` is the same record that ran before the restart, and `ServerRestarted` is handled like any other command, so there is no restore code.

One runtime, `com.pokergame.runtime.RoomService`, is the only way to change a room. Every create, join, command, read, WebSocket connect or disconnect, and timer firing takes the room lock once (ADR-0007). Commands (join included), timer firings, the restart at startup, and a membership's first connect and last disconnect go through `Room.handle`; create goes through `Room.create`. Reads do not change the room and do not go through either, except that a read of an expired lobby closes it. Only if the room accepted the change does the runtime make the new `Room` live, save it, keep its timers in step and send its views and domain events. There is no aspect and no annotation: the steps are plain calls in that order.

These parts of ADR-0001 are replaced:

- **The Spring AOP / `@DurableMutation` boundary and the aspect-driven `PREPARE`/`COMMIT` sequence.** `RoomStore.save(roomId, room)` now writes one self-contained encrypted `COMMIT` record per save (dropping the empty `PREPARE` record and halving `fsync`s), plus a checkpoint after an uncertain tail, the compaction check, and recording write failures. The runtime knows nothing about records, checkpoints or compaction.
- **`RoomSnapshot` and `RoomSnapshotMapper`.** `Room` records are serialized to JSON directly by `persistence`'s own strict Jackson mapper and stored in the same encrypted frames. Record constructors check the same rules on load as on creation, so a saved room that breaks one is quarantined.
- **The `MEMORY_ONLY` health report and the readiness events.** Health reports only whether startup recovery has finished: DOWN until then, UP after. Save failures show in the logs.
- **Rolling back a failed change by restoring the pre-change snapshot.** The runtime keeps the old, immutable `Room`; see below.
- **`PersistenceRecovery`.** `RoomService.start()` brings the saved rooms back; see below.
- **The rejected alternative "serializing live Java domain objects directly".** It was rejected because locks and schedulers would leak into save files. Immutable `Room` records hold neither (the lock lives in `RoomLocks`, timers in `timers`, connections and the name index in the runtime), so the reason no longer applies, and this ADR reverses that rejection.

The rest of ADR-0001 stands: one encrypted WAL per room, AES-256-GCM with the keyring and key rotation, quarantine of a room that cannot be loaded, fail-fast startup on a missing key or unreadable directory, and the save-failure policy (accepted play continues in memory while saves are retried).

### Why a failed command leaves no half-changed state

`Room.handle` never changes the `Room` it is called on. The runtime builds the views for the new state before it puts the new `Room` into the live map, so anything that throws before that point (the shuffle, the rules, building the views) leaves the old `Room` live, untouched, with its timers still running. There is nothing to restore, because nothing was changed. A refused command changes nothing for the same reason.

### Save failure, retry, startup and shutdown

- `RoomStore.save` and `delete` never throw. A failure is logged and the room joins the store's set of unsaved rooms; accepted play stays in memory and its domain events are sent once.
- Once startup recovery has finished, the runtime retries every `poker.persistence.retry-interval-ms`: for each room in `RoomStore.unsavedRoomIds()`, under that room's lock, it saves the latest live state, or deletes the room if it is no longer live. It keeps no count of its own. The next change to the room saves it as well.
- At startup the runtime loads every saved room. For each, under its lock, it makes the room live and runs `ServerRestarted`, which marks everyone disconnected with a fresh grace and starts its timers again; until then a loaded room is not live. A room that throws or is refused there is quarantined and the others go on. Then, under each room's lock, it fills the name index from the rooms still live and unfinished, so of two with the same name the first loaded that is still open keeps it. Then it sets the "recovery finished" flag.
- At shutdown the runtime, a Spring `SmartLifecycle`, stops after the web server's graceful wait. It sets one `shuttingDown` flag. From then on creates, joins and commands throw `ServerShuttingDownException` (a subclass of `IllegalStateException`), socket changes and timer firings are ignored (so closing tabs cannot start forfeits), and a read of an expired lobby is refused without closing it, so the lobby stays saved and `ServerRestarted` closes it at the next startup. It takes each live room's lock once, so a change to a live room that began before the flag finishes first; then it stops every timer and writes each unsaved room one last time under its lock.

## Consequences

- A reader sees every step of a change, in order, in one class.
- There are no snapshot classes to keep in step with the domain records; a new record component is saved by default, and a load that does not match the records fails and is quarantined.
- Rooms can be saved in parallel; the store's own maps are thread-safe, and the runtime holds the room lock around every store call for that room.
- Health no longer shows that saves are failing; operators read it from the logs.
- Stopping the server while the store still fails can lose the unsaved changes, as under ADR-0001.
- Every change builds a new copy of each record on the path from `Room` down to the changed value, even for a one-field change.
- Each field that changes needs a copy method (a `with...` method) or a named consequence that builds the new record, so the records carry more methods than a mutable class would.
- A small change deep in the state, such as one player's chips, takes more code than an assignment: each record above it must be rebuilt around the new value.
- `room` has no Jackson annotations, so `persistence`'s mapper must supply what they would: a mixin for the sealed `Stage`, a key serializer for `ScheduledEventKey`, and a rule that saves only record fields, never `get` or `is` methods.
- Reads still take the room lock, although nothing can change a `Room` under them. A read can close an expired lobby, and a read must see the same state as a command running at the same moment (ADR-0007). Reads could skip the lock later if they ever become a bottleneck.

## Alternatives rejected

- **A mutable `Room` with a snapshot taken before each command and restored on failure, as ADR-0001 did.** A missed restore leaves memory half-changed, and the snapshot classes must be kept in step with the domain.
- **Keeping the aspect with immutable records.** The aspect would still hide where a change is saved, and it needs Spring proxies around every entry point.
- **Saving inside each rule.** Rules in `room` stay free of I/O, locks and Spring, so they can be tested with plain values.
