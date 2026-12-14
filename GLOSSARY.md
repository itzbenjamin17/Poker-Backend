# Poker Backend

Plain-English domain vocabulary and code terms for the multiplayer poker game server.

## Room Lifecycle & Identity

**Room**:
A poker table: its settings (name, blinds, buy-in, player cap, optional password), its members, its host, the game being played in it (if any), and the timers it wants running. A room never changes: every change makes a new room.

**Lobby**:
A room whose game has not started yet. Players join and leave a lobby; the host starts the game from it. A lobby closes after a period with no joins or leaves.

**Host (`host`)**:
The member who created the room, or who took it over when the host left, and who may start the game.

**Player**:
A seat in the game, with its chips, current bet, hole cards and whether it has folded, gone all in or is out of the match. A player stays in the game's results after their membership ends.

**Member**:
A person who currently belongs to a room, and whether any of their browser tabs has a WebSocket open. A person becomes a member when they join, and stops being one when they leave, are removed (for example when their disconnect grace runs out), or the room closes. Rejoining starts a new membership with a new `membershipId`.

**membershipId**:
A unique pass generated each time a player joins a room and embedded in their JWT; if a player leaves and rejoins, their old token's `membershipId` no longer matches and is refused.

**Closed reason (`ClosedReason`)**:
Why a room closed while people could still see it: the host left the lobby (`HOST_LEFT`) or the lobby sat idle too long (`INACTIVITY`). A finished room whose review time is over closes quietly, with no reason.

## Commands, Outcomes & Events

**Command (`RoomCommand`)**:
Something that asks a room to change: a join, a leave, starting the game, a poker action, readying up or taking it back, claiming the win, a player's first tab opening or last tab closing, a timer firing, or the server restarting.

**Outcome (`Outcome`)**:
What a room answers to a command: *applied*, with the new room and its domain events, or *rejected*, with a refusal code and a plain-English reason. A rejected command changes nothing.

**Refusal code (`RejectionCode`)**:
The reason a command or a read was refused (for example `NOT_YOUR_TURN`, `ROOM_FULL`, `MEMBERSHIP_ENDED`). The web layer turns each code into the HTTP status, problem text or private feedback the client reads.

**Domain event (`DomainEvent`)**:
Something a change caused that the outside world must hear about but that is not part of any view: a notice to one player, a membership that ended, or the room closing.

**Scheduled event (`ScheduledEvent`)**:
A timer the room wants running: which kind it is (`ScheduledEventType`), when it should fire, which player it is for (if any), and its timer version. The room keeps at most one scheduled event of each kind per player.

**Timer version (`timerVersion`)**:
A number from the room's counter, stamped on each scheduled event and only ever going up. When a timer fires, the room ignores it unless its version is the one the room still wants, so a timer from an earlier turn, hand or restart changes nothing.

**Timers**:
The running clocks behind the scheduled events. After every change the server starts and stops timers so the running ones match what the new room wants; when one fires, it becomes a command to the room.

**Views**:
What clients are sent, built fresh from a room and the current time: the room view, the public game view and each player's private view. A view is sent only when it changed.

## Concurrency

**Room lock**:
The per-room lock, keyed by room ID, that lets one thread at a time read or change a room. Every call into the server's room runtime takes it once; a thread holding one room's lock may not take another's.

**Room runtime (`RoomService`)**:
The only way to change or read a room. It takes the room lock, asks the room to handle the command, and only if the room accepted it makes the new room live, saves it, brings its timers in step and sends its views and domain events.

## Game & Hand Progression

**Game**:
The poker match running inside a room (sharing the room's ID): the hand number, the stage, the seated players, the seating, the deck, the board, the pot and the betting round.

**Game flow (`GameFlow`)**:
The part of a room that decides what happens next in a running game once a command or a timer has been applied: settle the hand, run the board out, deal the next street, open the ready gate, deal the next hand, take players out, end the game. It also sets the scheduled events that go with each step.

**Hand / round**:
One deal and betting sequence ending in showdown, distinct from game completion.

**GamePhase**:
The current street of a poker hand: `PRE_FLOP`, `FLOP`, `TURN`, `RIVER`, or `SHOWDOWN`.

**Seating (`Seating`)**:
The order players sit in, who has the dealer button, and who posts the small and big blinds this hand.

**HandPayout**:
The payout summary at the end of a hand showing who won which pot, any uncalled bets returned, and any chips carried over from a void hand.

**Ready gate (`ReadyGateState`, ready countdown)**:
The pause between hands where players mark ready before the next hand is dealt: `CLOSED` while the result is on show, `COUNTING_DOWN` once players may ready up, and `WAITING_FOR_PLAYERS` when fewer than two players can play. The next hand starts when every eligible player is ready or the countdown runs out.

**stateRevision**:
A counter that is `1` when a hand starts (`handNumber`) and goes up by one every time the room changes within that hand. Clients compare `(handNumber, stateRevision)` so slow REST responses or out-of-order WebSocket messages never overwrite newer table state.

**Disconnect grace (`disconnectGracePeriodMs`)**:
The time (120 seconds by default) after a player's last WebSocket closes during which their seat, chips and cards are held. A player with several browser tabs stays connected while any one is open. If the grace runs out, the player is removed; in a heads-up game the other player wins by forfeit.

**Inactivity deadline**:
When an idle room is given up: a lobby closes if nobody joins or leaves in time, and a game is abandoned if nobody acts or readies up in time.

### Stages And End-State Rules

**`Stage`**:
Where a running match is up to, with four mutually exclusive cases:
- **`TurnToAct(street, currentPlayer)`**: A street (`PRE_FLOP`, `FLOP`, `TURN`, or `RIVER`) is being bet and `currentPlayer` names the seated player whose turn it is.
- **`RunningOut(street)`**: Nobody can bet and nobody owes a call; the remaining board cards are dealt on the `AUTO_ADVANCE` timer.
- **`BetweenHands(payout, gate, readyPlayers)`**: The hand is paid out at `SHOWDOWN`, and the ready gate plus `readyPlayers` decide when the next hand starts.
- **`InReview(end, phase, lastHandPayout)`**: The game has permanently ended (`end`), keeping the phase it ended on and any last hand payout until the review time is over; non-abandoned endings have settled the remaining pot.

**Room phase (`LobbyPhase`)**:
Derived from the room's game: `LOBBY` when no game exists, `FINISHED` when the game is in review, and `IN_GAME` otherwise.

**Game decided (`isGameDecided`)**:
At most one player who is not out still holds chips, so no further hand can begin once the current hand finishes.

**Match concluded (`isMatchConcluded`)**:
The game is in review, or is between hands with the game decided, so player departures no longer affect live play.

**Game end (`GameEnd`)**:
How a finished game ended: the winner and their chips, and whether it was won at the table, won because an opponent forfeited (their turn ran out, they left, or they disconnected), or abandoned for inactivity (`GameEndReason`).

**Claim win**:
Ending the game early as the only connected contender when every other contender is disconnected, without waiting for their grace to run out.

## Poker Rules & Betting

**Betting round (street)**:
One cycle of betting during a stage of a hand (`PRE_FLOP`, `FLOP`, `TURN`, or `RIVER`), ending once every player who can still act has had a turn and either matched the highest bet or folded.

**Blinds (`smallBlind`, `bigBlind`)**:
Mandatory starting bets posted before cards are dealt by the two players after the dealer (or by the dealer and opponent in a two-player game) so every hand begins with chips in the pot.

**Hole cards**:
The two private face-down cards dealt to each player at the start of a hand.

**Community cards (board)**:
Up to five shared face-up cards dealt to the center of the table across the flop (three cards), turn (fourth card), and river (fifth card).

**Check / Call / Bet / Raise / Fold (`PlayerAction`)**:
The five standard turn choices: pass without betting when nothing is owed (`CHECK`), match the current highest bet (`CALL`), place the first bet of a round (`BET`), increase an existing bet (`RAISE`), or give up the hand and any chips already put in (`FOLD`).

**All-in (`ALL_IN`)**:
Putting all of a player's remaining chips into the pot; an all-in player stays in the hand to contest the pot up to their contribution but takes no further turns.

**Full raise vs. short all-in (reopening betting)**:
A raise of at least the minimum raise increment (the previous full raise in the round, or the big blind if none yet). If an all-in player raises by less than that full increment (a *short all-in*), players who have already acted in the round may call or fold but cannot raise again unless someone else makes a full raise.

**Pots (`PotCalculator`)**:
The chips each player has put in during a hand (`handContributions`), split into a main pot, side pots, and uncalled bets returned when players go all in for different amounts.

**Auto-advance (runout)**:
Automatically dealing the remaining community cards on a timer to showdown when at most one player still has chips left to bet and no player owes a call.

**Contender**:
A player who is not out of the match and either is still in an unfinished hand or still holds chips.

## Client Payloads & Views

**Room view (`RoomDataResponse`)**:
The room's settings, members, host and whether the game can start, sent to everyone in the room; it carries the closed reason when the room closes.

**Public view (`PublicGameStateResponse`)**:
The shared table state sent to everyone in the room (community cards, pots, chip stacks, turn timers, and current bets), excluding live private hole cards and deck order.

**Private view (`PrivatePlayerState`)**:
A player's confidential view containing only their own player ID, hand number, and face-down hole cards, delivered only to that player.

**Game-end summary (`PublicGameStateResponse.GameEnd`)**:
The optional `gameEnd` summary attached to a completed public view, recording the overall winner, winning chip total, whether the win was by forfeit or abandonment, and the final table for post-game review.

## Persistence & Crash Recovery Terms

**WAL (`EncryptedWalStore`)**:
The per-room encrypted save file (`<roomId>.wal`, short for Write-Ahead Log) that keeps the room's latest saved state, not a history of hands. Each save appends one encrypted commit record holding the room's full state; compaction rewrites the file down to the latest state.

**Unsaved room**:
A room whose latest change could not be written. Play goes on in memory, and the server keeps retrying the save until it works.

**Tombstone**:
The record written when a room is deleted, so a restart does not bring a closed room back.

**Quarantine**:
Renaming a save file that cannot be read or loaded to `<roomId>.wal.corrupted`, so one bad file does not stop the server from starting.

**Startup recovery**:
Loading every saved room when the server starts and telling each one the server restarted: everyone is marked disconnected with a fresh grace, idle rooms past their deadline close or are abandoned, and their timers start again. Until it finishes, the server refuses every request except the health check.

**Transient**:
Something that is in-memory so it is not persisted to disk and is lost on server restart, such as open WebSocket connections and the running timers.
