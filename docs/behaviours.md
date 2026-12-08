# Behaviour Checklist and Refusal Mapping Table

Protection checklist extracted from all 71 pre-ticket-03 test files (1,224 test cases) and cross-checked against all 82 `fix:` commits on `dev` (`+1` uncovered fix `ef04b2b` = 1,225 total lines).

- Active lines stay `- [ ] L-NNNN ...` until covered by a new test in steps 3-8, then tick to `- [x] L-NNNN ... -> <module>/<NewTest#method>`.
- Redundant lines are struck through with a one-word reason (`duplicate`, `plumbing`, or `implied`).
- Ticket 03's new referee E2E tests are the contract yardstick rather than old tests and are excluded from this inventory.

## Summary Counts

| Area | Active | `duplicate` | `plumbing` | `implied` | Total |
| --- | ---: | ---: | ---: | ---: | ---: |
| Lobby and membership | 107 | 3 | 39 | 0 | 149 |
| Betting | 73 | 0 | 33 | 3 | 109 |
| Pots and showdown | 86 | 0 | 17 | 1 | 104 |
| Hand progression and the ready gate | 94 | 0 | 17 | 0 | 111 |
| Timers | 82 | 0 | 17 | 4 | 103 |
| Disconnect and reconnect | 28 | 1 | 13 | 2 | 44 |
| Departure, host transfer, forfeit and claim-win | 54 | 0 | 4 | 0 | 58 |
| Game end and review | 32 | 0 | 4 | 1 | 37 |
| Views and privacy | 72 | 1 | 9 | 0 | 82 |
| Tokens and security | 79 | 15 | 25 | 11 | 130 |
| Rate limits and payload caps | 32 | 1 | 8 | 3 | 44 |
| Persistence and restart | 184 | 2 | 68 | 0 | 254 |
| **Total** | **923** | **23** | **254** | **25** | **1225** |

## Lobby and membership

- [ ] L-0001 Creating a game rejects blank game IDs, null player entries, fewer than two players, and player caps outside 2 to 10. (GameTest#testGameCreationValidationRejectsInvalidInputs)
- ~~L-0002 Creating a player stores name, player ID, and starting chip stack. (PlayerTest#testPlayerCreation)~~ plumbing
- ~~L-0003 Allows creating a player with zero chips. (PlayerTest#testPlayerCreationWithZeroChips)~~ plumbing
- ~~L-0004 Creating a player rejects a null or blank name. (PlayerTest#testPlayerCreationWithNullOrBlankName)~~ plumbing
- ~~L-0005 Creating a player rejects negative chip counts. (PlayerTest#testPlayerCreationWithNegativeChips)~~ plumbing
- ~~L-0006 Creating a player rejects a null or blank player ID. (PlayerTest#testPlayerCreationWithBlankPlayerId)~~ plumbing
- ~~L-0007 Newly created player starts with zero bet, empty cards, no hand rank, and clear status flags. (PlayerTest#testInitialState)~~ plumbing
- [ ] L-0008 Creating a room stores its ID, name, host, player cap, blinds, buy-in, creation timestamp, and empty player list. (RoomTest#testRoomCreation)
- [ ] L-0009 Password-protected rooms verify matching passwords and reject wrong, empty, or null passwords. (RoomTest#testRoomCreationWithPassword)
- [ ] L-0010 A whitespace-only password creates an unprotected public room that accepts any password input. (RoomTest#testRoomCreationWithWhitespaceOnlyPassword)
- [ ] L-0011 Leading and trailing spaces in a non-blank room password are preserved during hashing and verification. (RoomTest#testRoomCreationWithPasswordPreservingSpaces)
- [ ] L-0012 Room creation enforces non-blank IDs and names, player cap 2 to 10, small blind at least 1, big blind at least twice small blind, and buy-in at least big blind. (RoomTest#testRoomCreationValidationInvariants)
- [ ] L-0013 Rooms add and remove players in join order, reject duplicate names, and reject removing absent players. (RoomTest#testAddRemoveAndHasPlayer)
- [ ] L-0014 Room case-insensitive name lookup matches differing case while exact lookup remains case-sensitive. (RoomTest#testHasPlayerNameIgnoringCase)
- [ ] L-0015 Room password verification is case-sensitive. (RoomTest#testCheckPasswordCaseSensitive)
- [ ] L-0016 Adding players updates room fullness at capacity, rejects duplicate members first, rejects new players when full, and reopens space on removal. (RoomTest#addPlayer_CapacityTransitionsAndFullRejection)
- ~~L-0017 Reading the room's membership ID map returns an isolated snapshot unaffected by subsequent joins or leaves. (RoomTest#playerMembershipIdsSnapshot_ReturnsIndependentCopy)~~ plumbing
- ~~L-0018 Public rooms without a password accept any password input including null or empty strings. (RoomTest#publicRoom_CheckPasswordAlwaysReturnsTrueRegardlessOfInput)~~ duplicate
- ~~L-0019 Room password checking rejects a null password encoder. (RoomTest#checkPassword_RejectsNullEncoder)~~ plumbing
- [ ] L-0020 A valid room creation request with room settings, player name, and password passes validation. (CreateRoomRequestTest#validRequestPassesValidation)
- [ ] L-0021 A whitespace-only password in a room creation request normalizes to null and treats the room as unprotected. (CreateRoomRequestTest#blankPasswordNormalizesToNull)
- [ ] L-0022 Room creation rejects multi-byte passwords exceeding the 72 UTF-8 byte BCrypt limit even when under 50 characters. (CreateRoomRequestTest#rejectsMultiBytePasswordExceedingBcryptByteLimit)
- [ ] L-0023 Room creation accepts a multi-byte password of exactly 72 UTF-8 bytes. (CreateRoomRequestTest#acceptsPasswordOfExact72Utf8Bytes)
- [ ] L-0024 Room creation rejects blank, overlong, or unsafe room, player, and password strings as well as out-of-range player caps, blinds, and buy-ins. (CreateRoomRequestTest#rejectsInvalidFieldConstraints)
- [ ] L-0025 Room creation rejects a big blind smaller than twice the small blind. (CreateRoomRequestTest#rejectsBigBlindSmallerThanTwiceSmallBlind)
- [ ] L-0026 Room creation rejects a buy-in smaller than the big blind. (CreateRoomRequestTest#rejectsBuyInSmallerThanBigBlind)
- ~~L-0027 Missing blind or buy-in fields report only required-field errors without spurious cross-field validation errors. (CreateRoomRequestTest#nullBlindsOrBuyInDoNotTriggerCrossFieldAssertTrue)~~ plumbing
- [ ] L-0028 A whitespace-only password in a join request normalizes to null while non-blank passwords preserve spaces. (JoinRoomRequestTest#blankPasswordNormalizesToNull)
- [ ] L-0029 Join requests accept passwords up to 72 UTF-8 bytes and reject multi-byte passwords exceeding 72 bytes. (JoinRoomRequestTest#enforcesBcryptByteLimitOnPassword)
- [ ] L-0030 Join requests reject blank, overlong, or unsafe room names, player names, and passwords. (JoinRoomRequestTest#rejectsInvalidFieldConstraints)
- [ ] L-0031 Input sanitization trims leading and trailing whitespace from names. (InputSanitizerTest#sanitize_TrimsWhitespace)
- ~~L-0032 Input sanitization returns null when given null input. (InputSanitizerTest#sanitize_ReturnsNullForNull)~~ plumbing
- [ ] L-0033 Input sanitization reduces empty or whitespace-only inputs to an empty string. (InputSanitizerTest#sanitize_ReturnsEmptyForEmptyOrBlank)
- [ ] L-0034 Input sanitization preserves letter casing, punctuation, and lone comparison angle brackets. (InputSanitizerTest#sanitize_PreservesCasingSpecialCharsAndLoneAngleBrackets)
- [ ] L-0035 Input sanitization rejects ASCII control characters anywhere in the input. (InputSanitizerTest#sanitize_RejectsControlCharacters)
- [ ] L-0036 Input sanitization rejects HTML tags and empty angle-bracket pairs. (InputSanitizerTest#sanitize_RejectsTags)
- [ ] L-0037 Input sanitization rejects invisible or directional Unicode format characters anywhere in the input. (InputSanitizerTest#sanitize_RejectsFormatCharacters)
- [ ] L-0038 Input sanitization preserves accented and non-Latin Unicode names without prohibited characters. (InputSanitizerTest#sanitize_PreservesOrdinaryUnicodeNames)
- ~~L-0039 Lock acquisition rejects null keys with a NullPointerException. (KeyedLockRegistryTest#nullKeyThrowsNullPointerException)~~ plumbing
- [ ] L-0040 Acquiring a keyed lock provides mutual exclusion for the same key and removes the lock entry when released. (KeyedLockRegistryTest#acquireProvidesMutualExclusionAndCleansUp)
- [ ] L-0041 Locks for different keys are acquired independently without blocking each other. (KeyedLockRegistryTest#differentKeysAreIndependent)
- [ ] L-0042 A failed non-blocking lock attempt leaves no lingering reservation and allows clean cleanup when the holder finishes. (KeyedLockRegistryTest#failedTryAcquireReleasesReservation)
- [ ] L-0043 Reentrant nested lock acquisitions stay held until the outermost lease closes even if an inner lease is closed twice. (KeyedLockRegistryTest#nestedAcquisitionAndReentrantDoubleClosePreserveOuterLock)
- [ ] L-0044 Closing a lock lease more than once is idempotent and does not underflow or fail. (KeyedLockRegistryTest#closingLeaseMultipleTimesIsIdempotent)
- [ ] L-0045 Closing a lock lease from a non-owning thread is rejected and leaves the owner's lock intact. (KeyedLockRegistryTest#wrongThreadClosePreservesLockAndReservation)
- ~~L-0046 Lock ownership checks return true only on the thread currently holding the key. (KeyedLockRegistryTest#isHeldByCurrentThreadReflectsOnlyOwningThread)~~ plumbing
- [ ] L-0047 A queued waiter keeps the lock entry alive across handoff until all waiters release. (KeyedLockRegistryTest#queuedWaiterHandoffTransitionsReservationCount)
- [ ] L-0048 Multiple contending threads acquiring and releasing the same key never overlap inside the critical section. (KeyedLockRegistryTest#concurrentWaitersAndReleasesMaintainMutualExclusion)
- [ ] L-0049 Coordinating a room acquires an exclusive lock for that room and cleans up its entry on release. (RoomCoordinatorTest#acquireProvidesExclusiveLockingAndReleasesEntry)
- [ ] L-0050 Non-blocking room coordination returns null when another thread holds the room without blocking acquisition of a different room. (RoomCoordinatorTest#tryAcquireSemanticsAndPostFailureAcquisition)
- [ ] L-0051 Nested coordination on the same room joins the active lock boundary without deadlocking. (RoomCoordinatorTest#sameRoomReentrancyJoinsBoundary)
- [ ] L-0052 Attempting to coordinate a second room while already holding a different room lock is rejected. (RoomCoordinatorTest#crossRoomNestedCoordinationRejection)
- ~~L-0053 Room lock ownership queries and assertions succeed only while the current thread holds the specified room lock. (RoomCoordinatorTest#ownershipAssertions)~~ plumbing
- [ ] L-0054 Throwing an exception inside a coordinated block cleanly releases the room lock and thread context. (RoomCoordinatorTest#exceptionSafetyReleasesLeaseAndDecrementsReservations)
- [ ] L-0055 Closing a room coordination lease more than once is idempotent. (RoomCoordinatorTest#closingLeaseMultipleTimesIsIdempotent)
- [ ] L-0056 Closing an inner reentrant room lease multiple times keeps the outer room lock and cross-room guard intact until the outer lease closes. (RoomCoordinatorTest#closingReentrantLeaseMultipleTimesIsIdempotentAndPreservesOuterLock)
- [ ] L-0057 Closing a room lease from another thread fails without disturbing either the owner's lock or the caller's own room context. (RoomCoordinatorTest#wrongThreadClosePreservesOwnerLockAndCallerContext)
- ~~L-0058 Room coordination methods reject null room IDs with a NullPointerException. (RoomCoordinatorTest#nullArgumentsValidation)~~ plumbing
- [ ] L-0059 A waiting thread acquiring a room lock observes all mutations performed before the prior holder released it. (RoomCoordinatorTest#queuedWaiterSeesCompleteCompoundMutation)
- [ ] L-0060 Concurrent operations targeting the same room are strictly serialized with at most one active execution at a time. (RoomCoordinatorTest#sameRoomContentionSerializesOperationsBounded)
- [ ] L-0061 Holding a lock on one room does not block or delay operations on another room. (RoomCoordinatorTest#roomIndependenceBlockedRoomADoesNotDelayRoomB)
- [ ] L-0062 Room password byte-limit checks accept null, empty, and multi-byte passwords up to 72 UTF-8 bytes. (RoomPasswordPolicyTest#isWithinByteLimitAcceptsNullAndPasswordsUpTo72Utf8Bytes)
- [ ] L-0063 Room password byte-limit checks reject passwords exceeding 72 UTF-8 bytes. (RoomPasswordPolicyTest#isWithinByteLimitRejectsPasswordsOver72Utf8Bytes)
- [ ] L-0064 Password length validation accepts null, empty, padded, and 50-character or 72-byte boundary passwords. (RoomPasswordPolicyTest#validateLengthAcceptsNullEmptyAndBoundaryInputs)
- [ ] L-0065 Password length validation rejects passwords over 50 characters including leading whitespace. (RoomPasswordPolicyTest#validateLengthRejectsMoreThan50CharactersIncludingLeadingWhitespace)
- [ ] L-0066 Password length validation rejects multi-byte passwords over 72 UTF-8 bytes even when under 50 characters. (RoomPasswordPolicyTest#validateLengthRejectsMultibytePasswordsExceeding72Utf8BytesWithinCharLimit)
- ~~L-0067 Maps BadRequestException to HTTP 400 ProblemDetail with its detail message. (ControllerExceptionHandlerTest#badRequest_Returns400)~~ plumbing
- ~~L-0068 Maps ResourceNotFoundException to HTTP 404 ProblemDetail with its detail message. (ControllerExceptionHandlerTest#resourceNotFound_Returns404)~~ plumbing
- ~~L-0069 Maps MethodArgumentNotValidException with field errors to HTTP 400 ProblemDetail using the field message. (ControllerExceptionHandlerTest#methodArgumentNotValidWithFieldError_Returns400)~~ plumbing
- ~~L-0070 Maps MethodArgumentNotValidException without field errors to HTTP 400 ProblemDetail with a default payload message. (ControllerExceptionHandlerTest#methodArgumentNotValidWithoutFieldErrors_ReturnsDefaultMessage)~~ plumbing
- ~~L-0071 Maps malformed JSON request bodies to HTTP 400 ProblemDetail with a stable message. (ControllerExceptionHandlerTest#malformedJson_Returns400)~~ plumbing
- ~~L-0072 Maps missing required request parameters to HTTP 400 ProblemDetail naming the parameter. (ControllerExceptionHandlerTest#missingRequestParameter_Returns400)~~ plumbing
- ~~L-0073 Room creation returns a JWT generated for the canonical player name, room ID, and admitted membership. (RoomControllerIT#createRoom_ValidRequest_ReturnsTokenForCanonicalNameAndMembership)~~ plumbing
- ~~L-0074 Joining a room acquires the room lock and returns a JWT generated for the canonical player name, room ID, and admitted membership. (RoomControllerIT#joinRoom_ValidRequest_ReturnsTokenForCanonicalNameAndMembership)~~ plumbing
- [ ] L-0075 Joining an unknown room name returns HTTP 404 without invoking join or issuing a token. (RoomControllerIT#joinRoom_UnknownRoomName_ReturnsNotFound)
- [ ] L-0076 Creating a room normalizes blank passwords to null while preserving leading and trailing spaces in non-blank passwords. (RoomControllerIT#createRoom_Password_NormalisedBeforeReachingService)
- [ ] L-0077 Joining a room normalizes blank passwords to null while preserving leading and trailing spaces in non-blank passwords. (RoomControllerIT#joinRoom_Password_NormalisedBeforeReachingService)
- [ ] L-0078 Invalid create-room inputs such as oversized names, illegal characters, HTML tags, single seat, invalid blinds or buy-in, or >72-byte passwords return HTTP 400 before reaching the service. (RoomControllerIT#createRoom_InvalidRequest_ReturnsBadRequestBeforeServiceInvocation)
- [ ] L-0079 Invalid join-room inputs such as oversized names, illegal characters, HTML tags, or >72-byte passwords return HTTP 400 before reaching the service. (RoomControllerIT#joinRoom_InvalidRequest_ReturnsBadRequestBeforeServiceInvocation)
- ~~L-0080 Malformed JSON on create-room returns HTTP 400 before reaching the room service. (RoomControllerIT#createRoom_MalformedJson_ReturnsBadRequest)~~ duplicate
- ~~L-0081 Fetching room info validates membership and returns room data under the room lock. (RoomControllerIT#getRoomInfo_Member_ReturnsRoomData)~~ plumbing
- [ ] L-0082 Fetching room info for an unknown room returns HTTP 404. (RoomControllerIT#getRoomInfo_UnknownRoom_ReturnsNotFound)
- ~~L-0083 Host starting a game validates membership, creates the game under the room lock, and returns HTTP 204. (RoomControllerIT#startGame_Host_ReturnsNoContent)~~ plumbing
- [ ] L-0084 Non-host attempting to start a game returns HTTP 403 Forbidden and creates no game. (RoomControllerIT#startGame_NonHost_ReturnsForbidden)
- [ ] L-0085 Starting a game with only one player in the room returns 403 Forbidden and keeps the room in the lobby. (GameplayLifecycleE2E#givenSinglePlayerRoom_whenStartGame_thenReturnForbiddenAndKeepRoomInLobby)
- [ ] L-0086 Creating a room issues host claims and a second player joining pushes a WebSocket room update showing both players and enabling game start. (RoomLobbyE2E#givenCreatedRoom_whenPlayerJoins_thenRoomInfoReflectsBothPlayers)
- [ ] L-0087 Concurrent room creations with the same room name allow only one request to succeed and reject duplicates with HTTP 400. (RoomLobbyE2E#givenConcurrentDuplicateCreates_whenCreateRoom_thenOnlyOneRequestSucceeds)
- [ ] L-0088 Starting a game rejects non-host members with HTTP 403 and succeeds for the room host. (HttpSecurityIT#startGameAuthorization)
- [ ] L-0089 Room or player names containing HTML tags are rejected with HTTP 400 without mutating lobby state. (HttpSecurityIT#htmlTagsReturn400)
- [ ] L-0090 Colons in player names are preserved safely and surrounding whitespace is trimmed consistently between response and JWT. (HttpSecurityIT#colonAndWhitespaceNamesSanitizedConsistently)
- [ ] L-0091 Joining a started room or calling start-game twice returns HTTP 400 ProblemDetail. (HttpSecurityIT#joinAndDoubleStartAfterStartReturn400)
- [ ] L-0092 Concurrent HTTP join requests respect the room maxPlayers capacity without oversubscription. (HttpSecurityIT#concurrentJoinsRespectMaxPlayersCap)
- [ ] L-0093 A delayed membership-ended event for an old membership does not evict or disconnect a rejoined player. (WebSocketEventListenerTest#lateMembershipEndedDoesNotEvictRejoinedPlayer)
- [ ] L-0094 Connect and disconnect events carrying a stale membership ID are ignored without disturbing the active player's connection state. (WebSocketEventListenerTest#staleMembershipConnectAndDisconnectAreIgnoredWithoutPoisoningActivePlayer)
- ~~L-0095 Room destruction cancels game and grace timers, cleans up WebSocket rate-limit buckets including colon-containing names, and clears sessions. (WebSocketEventListenerTest#roomDestructionCleansUpAllSessionsAndRegistrationsIncludingPlayerNamesWithColons)~~ plumbing
- ~~L-0096 Repeated room connection and destruction cycles release all session registrations and pending timers without leaks. (WebSocketEventListenerTest#repeatedConnectionAndDestructionCyclesReleaseAllRegistrationsWithoutLeak)~~ plumbing
- [ ] L-0097 Registering a WebSocket session for a new membership drops sockets from the older membership so old disconnects cannot affect the new member. (WebSocketEventListenerTest#registerSessionDropsSocketsFromOlderMembership)
- ~~L-0098 RoomMembershipEnded event listener schedules and executes session and rate-limit cleanup for the ended membership. (WebSocketEventListenerTest#onRoomMembershipEndedAdapterSchedulesAndRunsMembershipCleanup)~~ plumbing
- ~~L-0099 RoomDestroyed event listener schedules and executes timer, session, and rate-limit cleanup for the destroyed room. (WebSocketEventListenerTest#onRoomDestroyedAdapterSchedulesAndRunsRoomCleanup)~~ plumbing
- ~~L-0100 Rejects active game registry reads and mutations when the caller does not hold the room lock. (ActiveGameRegistryTest#uncoordinatedAccessThrowsIllegalStateException)~~ plumbing
- ~~L-0101 Registers, preserves on duplicate register, overwrites on replace, and removes active games under the room lock. (ActiveGameRegistryTest#registerReplaceAndRemoveRespectPresenceUnderLock)~~ plumbing
- ~~L-0102 Rejects null games and cross-room active game registry access under another room's lock. (ActiveGameRegistryTest#rejectsNullGamesAndCrossRoomLockAccess)~~ plumbing
- [ ] L-0103 Rejects game creation when the room is missing, the lobby has expired, fewer than two players are present, or a game has already started. (GameLifecycleServiceTest#createGameFromRoom_ValidationFailures)
- ~~L-0104 Enforces room-lock ownership on game query methods and filters out missing, null, and eliminated players in playerExistsInGame. (GameLifecycleServiceTest#gameAndPlayerQueriesRespectMissingAndOutPlayers)~~ plumbing
- ~~L-0105 Serializes player lookup behind an in-progress room-locked roster mutation. (GameLifecycleServiceTest#playerLookupWaitsForRosterMutationOnSameGame)~~ plumbing
- [ ] L-0106 Allows concurrent game creations across different rooms to register every game independently. (GameLifecycleServiceTest#concurrentRoomStartsRegisterAllGames)
- ~~L-0107 Returns the registered game consistently across concurrent room-locked reads. (GameLifecycleServiceTest#concurrentRegistryReadsReturnRegisteredGame)~~ plumbing
- ~~L-0108 Rejects uncoordinated internal service calls that lack the room lock and succeeds when the room lock or a public entry point is used. (LifecycleCoordinationIT#uncoordinatedInternalCallsThrowAndCoordinatedCallsSucceed)~~ plumbing
- ~~L-0109 Allows reentrant lock acquisition on the same room while rejecting nested acquisition of a different room's lock. (LifecycleCoordinationIT#nestedSameRoomJoinsAndCrossRoomThrows)~~ plumbing
- [ ] L-0110 Rejects a queued join when game start acquires the room lock first, keeping both room and game rosters consistent. (LifecycleCoordinationIT#startOrderedBeforeQueuedJoinRejectsLateJoin)
- [ ] L-0111 Admits a player whose join acquires the room lock before a queued game start, keeping their membership ID and both rosters consistent. (LifecycleCoordinationIT#joinOrderedBeforeQueuedStartAdmitsWithStableMembership)
- [ ] L-0112 Rejects room creation when the password exceeds 72 UTF-8 bytes without creating the room. (RoomServiceTest#rejectsPasswordAboveUtf8ByteLimitWithoutCreatingRoom)
- [ ] L-0113 Accepts a 72-byte UTF-8 password on create and join while rejecting a join over 72 UTF-8 bytes without adding the player. (RoomServiceTest#supportsUtf8BoundaryAndRejectsOverlongJoinWithoutAddingPlayer)
- [ ] L-0114 Creates a room with a valid request, sets the creator as host and first member, generates a membership ID, and broadcasts room state. (RoomServiceTest#givenValidRequest_whenCreateRoom_thenReturnPersistedRoomId)
- [ ] L-0115 Stores a BCrypt-hashed password when creating a private room and validates matching and non-matching passwords. (RoomServiceTest#givenPasswordProtectedRoom_whenCreateRoom_thenPasswordIsStoredAndValidated)
- [ ] L-0116 Rejects creating a room with a name matching an existing room regardless of letter case. (RoomServiceTest#givenDuplicateRoomName_whenCreateRoom_thenThrowBadRequestException)
- [ ] L-0117 Allows reusing a finished room's name for a new room while keeping the finished room readable by its ID. (RoomServiceTest#givenFinishedRoom_whenCreateRoomWithSameName_thenNewRoomTakesTheName)
- [ ] L-0118 Trims leading and trailing whitespace from room and host player names during room creation. (RoomServiceTest#createRoom_TrimsNames)
- [ ] L-0119 Rejects room names containing Unicode format characters during room creation. (RoomServiceTest#createRoom_RejectsFormatCharactersInRoomName)
- [ ] L-0120 Rejects host player names containing Unicode format characters during room creation. (RoomServiceTest#createRoom_RejectsFormatCharactersInPlayerName)
- [ ] L-0121 Treats a whitespace-only password as absent on room creation so anyone can join without a password. (RoomServiceTest#createRoom_WhitespaceOnlyPasswordTreatedAsAbsent)
- [ ] L-0122 Preserves leading and trailing spaces in room passwords so joins require the exact whitespace. (RoomServiceTest#createRoom_PreservesLeadingAndTrailingSpacesInPassword)
- [ ] L-0123 Rejects room creation when the big blind is smaller than twice the small blind. (RoomServiceTest#createRoom_RejectsBigBlindBelowTwiceSmallBlind)
- [ ] L-0124 Rejects room creation when the starting buy-in is smaller than the big blind. (RoomServiceTest#createRoom_RejectsBuyInBelowBigBlind)
- [ ] L-0125 Trims leading and trailing whitespace from the room name when resolving and joining a room. (RoomServiceTest#joinRoom_TrimsSearchName)
- [ ] L-0126 Trims leading and trailing whitespace from a joining player's name. (RoomServiceTest#joinRoom_TrimsPlayerName)
- [ ] L-0127 Adds a joining player to a public room and broadcasts the updated room state. (RoomServiceTest#givenJoinRequestForPublicRoom_whenJoinRoom_thenPlayerIsAdded)
- [ ] L-0128 Allows a player to join a password-protected room when supplying the correct password. (RoomServiceTest#givenCorrectPassword_whenJoinRoom_thenJoinSucceeds)
- [ ] L-0129 Rejects joining a password-protected room with InvalidRoomPasswordException when supplying a wrong password. (RoomServiceTest#givenWrongPassword_whenJoinRoom_thenThrowBadRequestException)
- [ ] L-0130 Rejects room name lookups containing Unicode format characters. (RoomServiceTest#resolveRoomIdByName_RejectsFormatCharactersInRoomName)
- [ ] L-0131 Rejects joining with a player name containing Unicode format characters. (RoomServiceTest#joinRoom_RejectsFormatCharactersInPlayerName)
- [ ] L-0132 Rejects joining a password-protected room when supplying a whitespace-only password. (RoomServiceTest#joinRoom_WhitespaceOnlyPasswordFailsWhenRoomHasPassword)
- [ ] L-0133 Rejects joins for missing rooms, full rooms, and duplicate player names with appropriate exceptions. (RoomServiceTest#givenInvalidJoinScenarios_whenJoinRoom_thenThrowMeaningfulExceptions)
- [ ] L-0134 Rejects joining with a player name that differs from a seated player only by letter case. (RoomServiceTest#givenNameDifferingOnlyByCase_whenJoinRoom_thenThrowNameTaken)
- ~~L-0135 Rejects joining a room at max capacity without adding the player. (RoomServiceTest#joinRoom_WhenRoomFull_ThrowsBadRequestException)~~ duplicate
- ~~L-0136 Requires the room lock to be held when calling non-durable RoomService query and expiration methods. (RoomServiceTest#givenUncoordinatedCalls_whenCallingNonDurableMethods_thenRequireHeldRoomLock)~~ plumbing
- [ ] L-0137 Blocks a room-data read until another thread holding the room lock releases it. (RoomServiceTest#givenRoomDataRequest_whenAnotherCallerHoldsTheRoomLock_thenWaitsForRelease)
- [ ] L-0138 Rejects null room IDs with NullPointerException and missing rooms with ResourceNotFoundException when querying room data. (RoomServiceTest#givenInvalidRoomIdentifiers_whenGetRoomData_thenThrowMeaningfulExceptions)
- [ ] L-0139 Resolves room IDs case-insensitively by name, throws not-found for unknown names, and reports host status accurately. (RoomServiceTest#givenRoomsExist_whenQuerying_thenReturnExpectedResults)
- [ ] L-0140 Removes a room on destroyRoom and ignores missing rooms without throwing. (RoomServiceTest#givenDestroyRoomRequest_whenDestroyRoom_thenRemoveRoomWithoutThrowing)
- [ ] L-0141 Admits exactly one room and rejects all concurrent duplicates when multiple threads create a room with the same name. (RoomServiceTest#concurrentSameNameRoomCreation_oneSucceedsOtherRejected)
- [ ] L-0142 Enforces maximum room capacity under concurrent join requests and rejects excess joiners with Room is full. (RoomServiceTest#joinRoom_highContentionJoinStorm_strictlyAdmitsMaxPlayers)
- [ ] L-0143 Enforces exact capacity and distinct duplicate-name versus room-full rejections during concurrent joins with colliding names. (RoomServiceTest#joinRoom_mixedCollisionsAndJoins_enforcesExactCapacityAndErrorTypes)
- [ ] L-0144 Allows joins and reads on room B to proceed immediately while room A's lock is held. (RoomServiceTest#roomIndependenceBlockedRoomADoesNotDelayRoomB)
- [ ] L-0145 Releases room name index entries and room lock reservations on destroy so the same room name can be recreated cleanly. (RoomServiceTest#cleanupWithoutStaleIndexEntriesAllowsNameRecreationAndReleasesLocks)
- [ ] L-0146 Assigns a membership ID and first-connect absence deadline to the host on room creation and publishes RoomMemberRegistered. (RoomServiceTest#createRoom_EstablishesFirstConnectionRegistrationWithFirstConnectDeadline)
- [ ] L-0147 Assigns a membership ID and first-connect absence deadline to a joining player and publishes RoomMemberRegistered. (RoomServiceTest#joinRoom_EstablishesFirstConnectionRegistrationWithFirstConnectDeadline)
- ~~L-0148 Publishes a RoomDestroyed event when an existing room is destroyed. (RoomServiceTest#destroyRoom_PublishesRoomDestroyed)~~ plumbing
- ~~L-0149 Does not publish a RoomDestroyed event when destroying a nonexistent room. (RoomServiceTest#destroyRoom_MissingRoom_DoesNotPublishRoomDestroyed)~~ plumbing

## Betting

- [ ] L-0150 A short all-in raise keeps raising closed with the prior minimum raise while a full raise reopens raising for already-acted players. (BettingRoundTest#shortRaiseDoesNotReopenUntilFullIncrementIsReached)
- [ ] L-0151 When raising is closed, a short-stack all-in that does not exceed the current highest bet is allowed while exceeding it is rejected. (BettingRoundTest#shortStackAllInAllowedWhenRaisesClosedAndDoesNotExceedHighestBet)
- [ ] L-0152 Legal actions offer check or bet when no bet is active, call or raise when facing a bet, and none at showdown, for non-members, or out of turn. (BettingRoundTest#legalActionsReflectCallCheckContestableRaiseAndShowdownOrNonMemberGuards)
- [ ] L-0153 Calling commits the exact chip difference owed to match the highest bet, and calling with insufficient chips converts to an all-in with a notice. (BettingRoundTest#normalPartialCallComputesExactDifferenceAndShortCallIsConvertedToAllIn)
- [ ] L-0154 All-in and folded players do not block automatic street runout once no call is owed, whereas an outstanding owed call continues betting. (BettingRoundTest#allInAndFoldedPlayersDoNotBlockAutoAdvanceButAnOwedCallDoes)
- [ ] L-0155 Removing a bettor caps the highest bet to remaining contenders when at most one actionable player remains, preserves it otherwise, and clears it if none remain. (BettingRoundTest#removalCapsBetWhenAtMostOneActionableRemainsAndPreservesOrResetsOtherwise)
- [ ] L-0156 Rejected betting decisions return the specific error code for each invalid action, ineligible player, uncontestable wager, closed raise, or insufficient chips. (BettingRoundTest#pinsExactExceptionTypeAndCodeForAllPlayerFacingRuleErrors)
- [ ] L-0157 Rejected betting decisions include plain-words guidance explaining why the action is invalid and what to do instead. (BettingRoundTest#explainsEachRejectedBettingDecisionInPlainWords)
- ~~L-0158 Minimum raise increments reset to the big blind at the start of each new betting street. (BettingRoundTest#fullRaiseHistoryIsScopedToTheBettingRound)~~ implied
- ~~L-0159 Resetting betting-round state clears per-street bets, highest bet, turn flags, and full-raise history cleanly. (BettingRoundTest#resetsRoundAndHandStateCleanly)~~ implied
- [ ] L-0160 Across standard, short-stack, big-blind, closed-raise, and uncontestable states, every offered legal action is accepted and unoffered actions are rejected except legacy short-stack call conversion. (BettingRoundTest#everyOfferedActionIsAcceptedAndEveryOtherActionIsRejected)
- [ ] L-0161 A raise is accepted at the exact minimum raise total and rejected with a minimum-raise error below it. (BettingRoundTest#raiseIsAcceptedAtTheExactMinimumAndRejectedBelowIt)
- [ ] L-0162 A player whose remaining stack is smaller than a minimum bet or full raise may still go all-in with their entire stack. (BettingRoundTest#shortAllInsAreAcceptedEvenWhenTheyAreNotAFullRaiseOrBet)
- [ ] L-0163 A short raise preserves the prior minimum raise increment while a full raise updates it until the street ends and resets to the big blind. (BettingRoundTest#shortRaiseKeepsTheMinimumRaiseButFullRaiseChangesItUntilTheStreetEnds)
- [ ] L-0164 Players whose stack is less than or equal to the call amount are offered all-in instead of call, and a submitted call converts to all-in with a notice. (BettingRoundTest#shortAndExactStackLegalActionsOmitCallAndKeepAllInWithShortConversionNotice)
- [ ] L-0165 Submitting a null player action is rejected with a bad-request error. (GameTest#processPlayerDecisionRejectsNullActionWithBadRequestException)
- [ ] L-0166 Posting blinds deducts small and big blinds from the two seats after the dealer, sets the highest bet, and forces short stacks all-in. (GameTest#testPostBlindsStandardAndShortStacks)
- [ ] L-0167 Folding marks the player as folded without adding chips to the pot. (GameTest#testProcessPlayerDecisionFold)
- [ ] L-0168 Checking leaves chips and bet unchanged when no bet is owed and is rejected when facing an active bet. (GameTest#testProcessPlayerDecisionCheckAndCheckWithActiveBet)
- [ ] L-0169 Betting adds chips to the pot and sets the highest bet when open, and is rejected when a bet is already active. (GameTest#testProcessPlayerDecisionBetAndBetWithActiveBet)
- [ ] L-0170 Calling matches the current bet, raising increases the highest bet, going all-in commits the full stack, and an undersized raise is rejected. (GameTest#testProcessPlayerDecisionCallRaiseAllInAndInvalidRaise)
- [ ] L-0171 A raise below the required minimum is rejected with MIN_RAISE and reports the full incremental minimum raise. (GameTest#nonIncreasingRaiseReportsFullIncrementalMinimum)
- [ ] L-0172 A full raise updates the minimum raise increment for subsequent raises and rejects smaller raises without mutating chips or highest bet. (GameTest#fullRaiseIncrementSetsNextMinimumAtTenToFiftyToNinety)
- [ ] L-0173 Once a hand reaches showdown, the minimum raise increment falls back to the big blind even after an earlier raise. (GameTest#minimumRaiseAtShowdownFallsBackToTheBigBlindEvenAfterARaise)
- [ ] L-0174 Multiple short all-ins whose combined increase reaches a full raise increment reopen raising and all-in for an already-acted player. (GameTest#shortAllInDoesNotReopenAlreadyActedPlayerButCumulativeShortRaisesDo)
- [ ] L-0175 A single short all-in keeps raising closed for an already-acted deep stack while allowing a short stack to go all-in for up to the bet. (GameTest#oneShortAllInLeavesRaiseClosedButAllowsCallOrCallingAllIn)
- [ ] L-0176 A player whose stack only covers the call is offered all-in without raise, whereas even one chip above the call offers raise and all-in. (GameTest#legalActionsOmitRaiseWhenOnlyCallFitsButAllowShortWholeStackRaise)
- [ ] L-0177 Invalid call or raise decisions are rejected before mutating the player's chips, pot, or highest bet. (GameTest#callWithoutOwedChipsAndRaiseWithoutWagerRejectBeforeMutation)
- [ ] L-0178 Enforces minimum bet and raise errors for deep stacks while allowing short stacks to bet, raise, or call all-in with a short-call notice. (GameTest#testMinBetRaiseAndAllInShortExceptionsAndConversions)
- [ ] L-0179 Removing a bettor caps the highest bet to trigger auto-advance or a bounded all-in call, and blocks raises when the only opponent is all-in. (GameTest#departureCapsUncallableAndGenuineAllInCallsAndAggressionRestrictions)
- [ ] L-0180 Checking commits zero chips without folding while folding marks the player folded without spending chips. (PlayerTest#testFoldAndCheckActions)
- [ ] L-0181 Bet, call, raise, and all-in deduct chips from the stack, accumulate current bet, and mark all-in when committing remaining chips. (PlayerTest#testBetCallRaiseAndAllInActions)
- [ ] L-0182 Betting a player's entire remaining chip stack marks the player all-in. (PlayerTest#testBetMarksAllInWhenStackReachesZero)
- [ ] L-0183 Player wagering rejects negative amounts, amounts exceeding chips, and null actions. (PlayerTest#testDoActionRejectsNegativeAndInsufficientAmounts)
- ~~L-0184 Resetting a player's current bet clears the street bet to zero without altering chips. (PlayerTest#testResetCurrentBet)~~ plumbing
- [ ] L-0185 Only non-folded non-out players remain in the hand and only non-all-in players in the hand can act. (PlayerTest#testIsInHandAndCanActFlagCombinations)
- [ ] L-0186 Bet and raise requests require a strictly positive chip amount and reject null, zero, or negative amounts. (PlayerActionRequestTest#wageringActionsRequirePositiveAmount)
- [ ] L-0187 Fold, check, call, and all-in requests require a zero amount and reject null, positive, or negative amounts. (PlayerActionRequestTest#nonWageringActionsRejectNonZeroAmount)
- [ ] L-0188 Player action requests reject a missing action type. (PlayerActionRequestTest#beanValidationRejectsNullAction)
- [ ] L-0189 Player action requests allow wagers up to ten million chips and reject amounts above that cap. (PlayerActionRequestTest#beanValidationEnforcesMaxAmount)
- [ ] L-0190 Delivers structured private ACTION_ERROR feedback preserving error code, rejected action, and concise message for every PlayerAction. (WebSocketExceptionHandlerTest#eachRejectedActionCarriesCodeActionAndConciseMessage)
- [ ] L-0191 Delivers ActionFeedbackException rule copy over 80 characters on action frames without truncation. (WebSocketExceptionHandlerTest#minimumRaiseCopyIsDeliveredWithoutTruncation)
- ~~L-0192 Extracts a nested ActionFeedbackException cause over an outer MessageConversionException when formatting private action errors. (WebSocketExceptionHandlerTest#nestedActionFeedbackExceptionIsPreferredOverMessageConversion)~~ plumbing
- ~~L-0193 Preserves nested AMOUNT_REQUIRED action feedback codes when wrapped in a RuntimeException. (WebSocketExceptionHandlerTest#nestedAmountRequiredInCauseChainIsPreserved)~~ plumbing
- ~~L-0194 Preserves nested UNEXPECTED_AMOUNT action feedback codes when wrapped in a RuntimeException. (WebSocketExceptionHandlerTest#nestedUnexpectedAmountInCauseChainIsPreserved)~~ plumbing
- ~~L-0195 Recovers the rejected PlayerAction from an already-deserialized PlayerActionRequest frame payload. (WebSocketExceptionHandlerTest#typedRequestPayloadRecoversAction)~~ plumbing
- ~~L-0196 Maps messaging MethodArgumentNotValidException with a field error to INVALID_ACTION_FORMAT using that field message. (WebSocketExceptionHandlerTest#messagingValidationFailureWithFieldErrorReportsFieldMessage)~~ plumbing
- ~~L-0197 Falls back to the generic invalid-amount copy when a messaging validation failure has no binding result. (WebSocketExceptionHandlerTest#messagingValidationFailureWithoutBindingResultFallsBack)~~ plumbing
- ~~L-0198 Falls back to the generic invalid-amount copy when a messaging validation failure has an empty binding result. (WebSocketExceptionHandlerTest#messagingValidationFailureWithEmptyBindingResultFallsBack)~~ plumbing
- ~~L-0199 Maps web MethodArgumentNotValidException with a field error to INVALID_ACTION_FORMAT using that field message. (WebSocketExceptionHandlerTest#webValidationFailureWithFieldErrorReportsFieldMessage)~~ plumbing
- ~~L-0200 Falls back to the generic invalid-amount copy when a web validation failure has an empty binding result. (WebSocketExceptionHandlerTest#webValidationFailureWithEmptyBindingResultFallsBack)~~ plumbing
- ~~L-0201 Maps BindException with a field error to INVALID_ACTION_FORMAT using that field message. (WebSocketExceptionHandlerTest#bindFailureWithFieldErrorReportsFieldMessage)~~ plumbing
- ~~L-0202 Falls back to the generic invalid-amount copy when BindException has no field errors. (WebSocketExceptionHandlerTest#bindFailureWithoutFieldErrorsFallsBack)~~ plumbing
- ~~L-0203 Treats blank field error messages as missing and falls back to the generic invalid-amount copy. (WebSocketExceptionHandlerTest#blankFieldMessageFallsBack)~~ plumbing
- ~~L-0204 Maps ConstraintViolationException with a violation to INVALID_ACTION_FORMAT using the violation message. (WebSocketExceptionHandlerTest#constraintViolationReportsViolationMessage)~~ plumbing
- ~~L-0205 Falls back to the generic invalid-amount copy when ConstraintViolationException has an empty violation set. (WebSocketExceptionHandlerTest#constraintViolationExceptionWithoutViolationsFallsBack)~~ plumbing
- ~~L-0206 Falls back to the generic invalid-amount copy when ConstraintViolationException has null violations. (WebSocketExceptionHandlerTest#constraintViolationExceptionWithNullViolationsFallsBack)~~ plumbing
- ~~L-0207 Maps MethodValidationException to INVALID_ACTION_FORMAT using the first resolvable error message. (WebSocketExceptionHandlerTest#methodValidationFailureReportsFirstErrorMessage)~~ plumbing
- ~~L-0208 Falls back to the generic invalid-amount copy when MethodValidationException has no errors. (WebSocketExceptionHandlerTest#methodValidationFailureWithoutErrorsFallsBack)~~ plumbing
- ~~L-0209 Maps MessageConversionException and ValidationException without extractable messages to INVALID_ACTION_FORMAT with the generic copy. (WebSocketExceptionHandlerTest#conversionStyleFailuresWithoutMessageFallBack)~~ plumbing
- ~~L-0210 Extracts a nested ConstraintViolationException message when wrapped inside a MessageConversionException. (WebSocketExceptionHandlerTest#nestedValidationMessageIsReported)~~ plumbing
- ~~L-0211 Classifies a nested Jackson decoding failure inside a RuntimeException as INVALID_ACTION_FORMAT. (WebSocketExceptionHandlerTest#jacksonFailureDeepInCauseChainIsInvalidActionFormat)~~ plumbing
- ~~L-0212 Terminates cleanly on cyclic exception cause chains and still classifies recognised conversion failures. (WebSocketExceptionHandlerTest#cyclicCauseChainTerminates)~~ plumbing
- ~~L-0213 Terminates cleanly on cyclic exception cause chains without recognised causes and returns generic ACTION_REJECTED feedback. (WebSocketExceptionHandlerTest#cyclicCauseChainWithoutRecognisedFailureKeepsGenericRejection)~~ plumbing
- ~~L-0214 Maps a deeply nested ResourceNotFoundException on an action frame to GAME_NOT_FOUND. (WebSocketExceptionHandlerTest#deeplyNestedResourceNotFoundGivesGameNotFound)~~ plumbing
- ~~L-0215 Prioritizes a nested ResourceNotFoundException over an outer MessageConversionException to report GAME_NOT_FOUND. (WebSocketExceptionHandlerTest#resourceNotFoundOutranksValidationFailure)~~ plumbing
- ~~L-0216 Prefers the outermost ActionFeedbackException when multiple action-feedback exceptions appear in a cause chain. (WebSocketExceptionHandlerTest#outermostActionFeedbackWins)~~ plumbing
- ~~L-0217 Falls back to the exception message when ActionFeedbackException has a code but null client message. (WebSocketExceptionHandlerTest#actionFeedbackWithoutClientMessageUsesExceptionMessage)~~ plumbing
- ~~L-0218 Ignores an ActionFeedbackException without an error code in favour of downstream cause classification. (WebSocketExceptionHandlerTest#actionFeedbackWithoutCodeIsIgnored)~~ plumbing
- ~~L-0219 Recovers the rejected PlayerAction from raw JSON string or UTF-8 byte array payloads. (WebSocketExceptionHandlerTest#rejectedActionIsRecoveredFromRawPayloads)~~ plumbing
- ~~L-0220 Reports failures on action frames with unrecoverable payloads as a generic private notice. (WebSocketExceptionHandlerTest#unrecoverableActionPayloadIsReportedAsNotification)~~ plumbing
- ~~L-0221 Replaces raw conversion and deserialization messages on non-action frames with friendly invalid-format notice copy. (WebSocketExceptionHandlerTest#conversionFailuresUseFriendlyCopyOnNonActionFrames)~~ plumbing
- ~~L-0222 Preserves friendly domain exception messages as private notices when the action frame payload is unrecoverable. (WebSocketExceptionHandlerTest#domainErrorOnUnrecoverableActionFramePreservesFriendlyMessage)~~ plumbing
- ~~L-0223 STOMP performAction validates membership and delegates player action processing under the room lock. (GameControllerIT#performAction_ValidMember_DelegatesUnderRoomLock)~~ plumbing
- [ ] L-0224 Sending a valid FOLD action over WebSocket increments state revision, transitions to SHOWDOWN with the opponent as winner, and omits hole cards in the broadcast. (GameplayLifecycleE2E#givenValidAction_whenSendOverWebSocket_thenBroadcastUpdatedGameState)
- [ ] L-0225 Submitting a stray CHECK action at showdown is rejected with HAND_COMPLETE on the private queue without mutating state revision or total chips. (GameplayLifecycleE2E#givenShowdown_whenStrayActionSubmitted_thenRejectAndConserveChips)
- [ ] L-0226 Invalid STOMP action amounts publish structured ACTION_ERROR feedback to the sender private queue without mutating table state. (WebSocketAdviceAndBoundaryIT#invalidActionFramePublishesClientErrorAndPreservesGame)
- [ ] L-0227 Non-numeric action amounts over STOMP publish INVALID_ACTION_FORMAT on the private queue without mutating table state. (WebSocketAdviceAndBoundaryIT#wrongTypedAmountYieldsInvalidActionFormatOnPrivateQueue)
- [ ] L-0228 Malformed STOMP action JSON publishes a generic PLAYER_NOTIFICATION on the private queue without mutating table state. (WebSocketAdviceAndBoundaryIT#malformedActionJsonYieldsPlayerNotification)
- [ ] L-0229 Any poker action sent out of turn over STOMP publishes NOT_YOUR_TURN on the private queue without mutating table state. (WebSocketAdviceAndBoundaryIT#outOfTurnActionPublishesStructuredFeedback)
- [ ] L-0230 A STOMP raise exceeding available chips publishes INSUFFICIENT_CHIPS on the private queue without mutating table state. (WebSocketAdviceAndBoundaryIT#insufficientChipsPublishesPrivateError)
- [ ] L-0231 STOMP action amounts above 10,000,000 publish INVALID_ACTION_FORMAT on the private queue without mutating table state. (WebSocketAdviceAndBoundaryIT#oversizedActionAmountPublishesInvalidFormatWithoutMutatingGame)
- [ ] L-0232 Reconciles forced blinds at hand start by triggering an all-in auto-advance runout when no player can act or prompting the player who still owes a call. (GameLifecycleServiceTest#startNewHand_ReconcilesForcedBlindsAsRunoutOrGenuineOwedCall)
- [ ] L-0233 Rejects an action for a missing game with a not-found error without interacting with progression or broadcasts. (PlayerActionServiceTest#processPlayerAction_WhenGameNotFound_ShouldThrowException)
- [ ] L-0234 Rejects an action in a finished game with GAME_FINISHED while leaving chips and player state unchanged. (PlayerActionServiceTest#processPlayerAction_WhenGameOver_ShouldThrowBadRequestException)
- [ ] L-0235 Rejects an action during the SHOWDOWN phase with HAND_COMPLETE while leaving chips unchanged. (PlayerActionServiceTest#rejectsActionDuringShowdownPhase)
- [ ] L-0236 Rejects an out-of-turn action with NOT_YOUR_TURN naming the current actor and leaving the pot unchanged. (PlayerActionServiceTest#processPlayerAction_WhenNotPlayerTurn_ShouldThrowSecurityException)
- [ ] L-0237 Rejects an action while the game is auto-advancing with HAND_ADVANCING and leaves chips unchanged. (PlayerActionServiceTest#processPlayerAction_WhenAutoAdvancing_ShouldThrowBadRequestException)
- [ ] L-0238 Rejects an action request with a null action type without mutating chips or current actor. (PlayerActionServiceTest#processPlayerAction_WithNullAction_ShouldThrowBadRequestException)
- ~~L-0239 Rejects a null action request object with a NullPointerException before touching collaborators. (PlayerActionServiceTest#processPlayerAction_WithNullRequest_ShouldThrowNullPointerException)~~ implied
- [ ] L-0240 Rejects a bet or raise exceeding the player's available chips with INSUFFICIENT_CHIPS and available chip details. (PlayerActionServiceTest#processPlayerAction_WithBetOrRaiseAboveChips_ShouldThrowBadRequestException)
- [ ] L-0241 Rejects a raise below the minimum raise increment with MIN_RAISE and leaves chips unchanged. (PlayerActionServiceTest#processPlayerAction_WithInvalidRaiseAmount_ShouldThrowException)
- [ ] L-0242 Rejects an ALL_IN action that no opponent can contest with RAISE_NOT_AVAILABLE. (PlayerActionServiceTest#processPlayerAction_AggressiveAllInCannotBeContested_ShouldReject)
- [ ] L-0243 Marks a folding player as folded without changing chips or pot and advances to the next player. (PlayerActionServiceTest#processPlayerAction_WithValidFold_ShouldProcess)
- [ ] L-0244 Deducts the exact owed call amount from the caller, matches the highest bet, adds it to the pot, and advances turn. (PlayerActionServiceTest#processPlayerAction_Call_ShouldUpdatePot)
- [ ] L-0245 Accepts a big blind check when nothing is owed without moving chips and advances the round to the flop. (PlayerActionServiceTest#processPlayerAction_WithValidCheck_WhenAllowed_ShouldProcess)
- [ ] L-0246 Deducts a valid raise amount from the actor, updates the highest bet and pot, and advances to the next player. (PlayerActionServiceTest#processPlayerAction_WithValidRaise_ShouldProcess)
- [ ] L-0247 Deducts a valid flop bet from the actor, sets the table bet and pot, and advances to the next player. (PlayerActionServiceTest#processPlayerAction_WithValidBet_ShouldProcess)
- [ ] L-0248 Commits a player's entire remaining stack on ALL_IN, flags them all-in, adds to the pot, and advances turn. (PlayerActionServiceTest#processPlayerAction_WithAllIn_ShouldProcess)
- [ ] L-0249 Converts a call larger than the player's remaining stack into an all-in and sends a private conversion notice. (PlayerActionServiceTest#processPlayerAction_WithCallLargerThanStack_ShouldConvertToAllIn)
- [ ] L-0250 Keeps a raise above an all-in wager as a full raise without sending a call-conversion notice. (PlayerActionServiceTest#processPlayerAction_RaiseWithAllInPlayers_ShouldRemainRaise)
- [ ] L-0251 Returns pre-flop action to the big blind after all other players call. (PlayerActionServiceTest#processPlayerAction_PreFlop_AllCalls_ShouldReturnActionToBigBlind)
- [ ] L-0252 Allows the big blind to raise pre-flop after all other players limp in. (PlayerActionServiceTest#processPlayerAction_PreFlop_BigBlindShouldBeAbleToRaiseAfterCalls)
- [ ] L-0253 Gives the big blind their pre-flop option after the small blind calls in heads-up play. (PlayerActionServiceTest#processPlayerAction_PreFlop_HeadsUp_CallShouldStillGiveBigBlindOption)
- [ ] L-0254 Processes a fold followed by a call in sequence so the folder stays out and the caller matches the bet. (PlayerActionServiceTest#processPlayerAction_MultipleActionsInSequence_ShouldWork)
- [ ] L-0255 Accepts a post-flop check with zero amount without changing bets and advances to the next player. (PlayerActionServiceTest#processPlayerAction_CheckWithZeroAmount_KeepsBetFlatAndAdvancesTurn)
- [ ] L-0256 Serializes concurrent identical call requests from the same actor so only the first is charged and accepted. (PlayerActionServiceTest#concurrentDuplicateCallsChargeAndAdvanceTheCurrentPlayerOnlyOnce)
- [ ] L-0257 Blocks concurrent actions within the same room until the active action finishes without blocking an independent room. (PlayerActionServiceTest#actionsWaitForTheirOwnGameButDoNotBlockAnIndependentGame)
- [ ] L-0258 Serializes concurrent all-in requests so only the current actor succeeds while out-of-turn requests are rejected and chips are conserved. (PlayerActionServiceTest#concurrentAllInsCommitChipsOnlyForPlayersWhoReachTheirTurn)

## Pots and showdown

- [ ] L-0259 Poker hand ranks are ordered in ascending strength from no hand and high card through royal flush. (HandRankTest#valuesAreDeclaredInExactAscendingPokerOrder)
- [ ] L-0260 Pairwise hand-rank comparisons are consistent and strictly follow the ascending rank hierarchy. (HandRankTest#beatsAndNaturalCompareToAgreeAcrossAllPairs)
- ~~L-0261 Constructing a card rejects a null rank or suit. (CardTest#rejectsNullRankOrSuit)~~ plumbing
- ~~L-0262 Card value delegates directly to its rank numeric value. (CardTest#getValueDelegatesToRank)~~ plumbing
- [ ] L-0263 When all other players fold, the hand immediately moves to showdown and awards the pot to the remaining contender. (GameTest#testFoldEndingHandSettlesSingleContender)
- [ ] L-0264 Pot breakdown excludes single-player over-contributions as uncalled amount and splits matched upper contributions into side pots. (GameTest#challenge_GameShowdown_OddChipCarryOver_LifecycleContinuity)
- [ ] L-0265 Distinct folded contributions merge into the same contested pot without creating spurious side pots or odd chips. (GameTest#foldedContributionBoundariesDoNotCreateOddChipsAcrossSameEligiblePot)
- [ ] L-0266 Folded players' contributions above the highest all-in level roll down into the nearest eligible lower pot. (GameTest#deadUpperLayersJoinNearestEligibleLowerAllocation)
- [ ] L-0267 Chips contributed by a departed player remain in the contested pot and define side-pot layers rather than being refunded. (GameTest#departedContributionStillDefinesSidePotAndCannotReceiveRefund)
- [ ] L-0268 When all blind posters fold, a retained contender who contributed zero chips wins the dead blind pot. (GameTest#deadBlindLayersPayRetainedZeroContributionContender)
- [ ] L-0269 Live pot breakdown projects contested main and side pots including folded blinds and carry-over while reporting zero uncalled while action is open. (GameTest#livePotBreakdownsAndUncalledAmounts)
- [ ] L-0270 A four-way all-in forms three contested pots, excludes uncalled top excess, and pays each pot to its strongest eligible hand plus uncalled refund. (GameTest#fourWayAllInShowsThreeContestedPotsAndPaysEachToItsBestEligibleHand)
- [ ] L-0271 An uncalled all-in shove is excluded from the pot breakdown and refunded to the shover at showdown while contested layers pay their winners. (GameTest#uncalledShoveIsExcludedFromBreakdownAndRefundedToTheShover)
- [ ] L-0272 Folded players' dead money stays in the contested main pot while only the uncalled excess above the second-highest contender is refunded. (GameTest#foldedContributorsDeadMoneyJoinsTheContestedPotAndOnlyTheCoveringExcessIsRefunded)
- [ ] L-0273 Across randomized hands with all-ins, folds, departures, and carry-over, pot breakdown plus uncalled equals total pot and showdown conserves all chips. (GameTest#randomizedHandsBreakdownPlusUncalledEqualsPotAndShowdownConservesChips)
- [ ] L-0274 Showdown with one remaining player refunds uncalled chips with no evaluated winners, while multi-player showdown evaluates hands and pays the winner. (GameTest#testConductShowdownWithOnePlayerRefundOnlyAndMultiplePlayers)
- [ ] L-0275 Heads-up showdown evaluates seven-card hands accurately and awards the pot to the higher pair. (GameTest#testConductShowdownRegressionJoshVsBenjaminWithRealEvaluation)
- [ ] L-0276 Odd chips from tied pots are awarded immediately clockwise from the current dealer with zero carry-over across rotating hands. (GameTest#testOddChipsAwardedClockwiseAcrossRotatedDealerHands)
- [ ] L-0277 Showdown settles main and side pots, split side pots, multi-tier all-ins, folded contributors, split odd-chip remainders, and uncalled refunds. (GameTest#testConductShowdown_SidePotsSplitRemainderAndRefunds)
- [ ] L-0278 Showdown evaluates seven-card high-card hands accurately and distributes carry-over pot chips to tied winners with clockwise odd-chip settlement. (GameTest#realEvaluatorAndCarryOverAtShowdown)
- [ ] L-0279 Calling showdown again on an already settled hand does not re-award chips or alter the payout. (GameTest#conductShowdownIsIdempotent)
- [ ] L-0280 A void showdown with zero contenders preserves the pot as carry-over, and resetting an already finished game preserves the pot and contributions. (GameTest#conductShowdownWithZeroContendersPreservesCarryOverAndGameOverResetPreservesPot)
- ~~L-0281 Repeated showdown calls on a settled hand strictly conserve total table chips. (GameTest#conductShowdownConservesTotalChipsAcrossRepeatedCalls)~~ implied
- [ ] L-0282 Odd chips in three-way, heads-up, side-pot, and departed-dealer split pots are awarded clockwise from the anchored dealer with zero carry-over. (GameTest#oddChipsGoClockwiseFromDealerWithZeroCarryOver)
- [ ] L-0283 Contested-showdown status is true only for settled hands with evaluated winners and persists through game-end settlement. (GameTest#wasContestedShowdownReflectsSettledEvaluatedWinnersOnly)
- ~~L-0284 Hand evaluation result rejects a null best hand or null hand rank. (HandEvaluationResultTest#rejectsNullBestHandOrHandRank)~~ plumbing
- ~~L-0285 Hand evaluation result defensively copies its card list and exposes an unmodifiable list. (HandEvaluationResultTest#bestHandIsDefensivelyCopiedAndImmutable)~~ plumbing
- [ ] L-0286 Hand evaluation rejects null card lists or fewer than five combined cards. (HandEvaluatorTest#getBestHandRejectsNullOrFewerThanFiveCards)
- [ ] L-0287 Same-rank hand comparison rejects non-five-card hands or mismatched ranks and treats no-hand comparisons as tied. (HandEvaluatorTest#compareSameRankRejectsInvalidHandSizeMismatchedRankAndReturnsZeroForNoHand)
- [ ] L-0288 Evaluating exactly five cards assesses the single combination directly. (HandEvaluatorTest#getBestHandWithExactlyFiveCardsEvaluatesOnlyCombination)
- [ ] L-0289 Seven-card high-card evaluation selects the strongest five cards without mutating inputs and ranks higher hands above lower ones. (HandEvaluatorTest#highCardComparisonUsesLowToHighBestHandsWithoutMutatingInputs)
- [ ] L-0290 High-card comparison breaks ties by kickers regardless of suit or card order and ties on identical five-card ranks. (HandEvaluatorTest#highCardComparisonHandlesTiesAndKickersInEitherInputOrder)
- [ ] L-0291 Seven-card high-card hands select the highest five cards, break ties by kickers, and tie when both players have the same best five ranks. (HandEvaluatorTest#highCardBestHandsCompareTiesAndKickersFromSevenCards)
- [ ] L-0292 Royal flushes of different suits or played from a shared board evaluate as royal flush and tie. (HandEvaluatorTest#royalFlushesTieAcrossSuitsAndSharedBoard)
- [ ] L-0293 Recognizes an ace-to-five wheel straight from seven cards while preferring a six-high straight when both exist. (HandEvaluatorTest#wheelAndSixHighStraightSelectionFromSevenCards)
- [ ] L-0294 Ranks straights and straight flushes by top card with ace low only in the wheel, ties matching ranks across suits, and rejects wrap-around sequences. (HandEvaluatorTest#straightsAndStraightFlushesRankedByTopCard)
- [ ] L-0295 Compares two-pair hands by higher pair, then lower pair, then kicker, tying when all three match. (HandEvaluatorTest#twoPairComparisonChecksTopPairBottomPairAndKicker)
- [ ] L-0296 With three pairs in seven cards, selects the two highest pairs and the highest remaining single card as kicker. (HandEvaluatorTest#threePairsUseHighestRemainingCardAsKicker)
- [ ] L-0297 Compares flushes from highest card to lowest by the first differing rank and ties when all five ranks match. (HandEvaluatorTest#flushesAreDecidedByFirstDifferingCardAndTieOnIdenticalRanks)
- [ ] L-0298 With six or more suited cards, forms the flush from the five highest suited cards. (HandEvaluatorTest#bestFlushUsesTheFiveHighestSuitedCards)
- [ ] L-0299 Compares four-of-a-kind hands by quad rank first and then kicker when quads are shared on the board. (HandEvaluatorTest#fourOfAKindComparesQuadRankAndSharedBoardKicker)
- [ ] L-0300 Compares full houses by triplet rank first and pair rank second, selecting the higher triplet when two triplets exist. (HandEvaluatorTest#fullHousesCompareTripletThenPairAndSelectHigherTriplet)
- [ ] L-0301 Compares one-pair hands by pair rank first and kickers from highest to lowest, tying when all match. (HandEvaluatorTest#onePairComparesPairRankThenKickersAndTiesWhenEqual)
- [ ] L-0302 Compares three-of-a-kind hands by triplet rank first and kickers from highest to lowest, tying when all match. (HandEvaluatorTest#threeOfAKindComparesTripletThenKickersAndTiesWhenEqual)
- [ ] L-0303 Recognizes every poker hand rank from seven cards and verifies each rank beats every rank below it. (HandEvaluatorTest#everyHandRankIsRecognisedAndOutranksTheRanksBelowIt)
- [ ] L-0304 When the five community cards form both players' best hand across straight, flush, full-house, and high-card boards, they tie. (HandEvaluatorTest#playersWhoBothPlayTheBoardTie)
- ~~L-0305 Adding chips increases a player's chip stack by positive amounts and leaves it unchanged for zero. (PlayerTest#testAddChips)~~ plumbing
- ~~L-0306 Player hole cards and best hand lists are unmodifiable. (PlayerTest#testGetHoleCardsAndGetBestHandReturnUnmodifiableLists)~~ plumbing
- ~~L-0307 Setting a player's best hand defensively copies the card list and treats null as empty. (PlayerTest#testSetBestHandDefensivelyCopiesInputAndHandlesNull)~~ plumbing
- ~~L-0308 Adding a player's chip contribution accumulates onto their existing total for the hand. (PotCalculatorTest#trackContribution_AddsToExistingLedger)~~ plumbing
- ~~L-0309 Recording a first chip contribution initializes the player's hand contribution total. (PotCalculatorTest#trackContribution_InitializesNewEntry)~~ plumbing
- ~~L-0310 Zero or negative chip amounts are ignored when tracking hand contributions. (PotCalculatorTest#trackContribution_IgnoresZeroOrNegativeAmount)~~ plumbing
- ~~L-0311 Contributions without a player reference are ignored without altering existing totals. (PotCalculatorTest#trackContribution_IgnoresNullPlayer)~~ plumbing
- [ ] L-0312 Equal heads-up contributions form a single contested pot with no uncalled refund. (PotCalculatorTest#computePotAllocations_SimpleHeadsUp_ReturnsSingleAllocationNoUncalled)
- [ ] L-0313 A short-stack all-in splits chips into a main pot for all contenders and a side pot for deeper stacks. (PotCalculatorTest#computePotAllocations_ShortStackAllIn_CreatesMainAndSidePots)
- [ ] L-0314 Multiple all-in stacks at distinct sizes create layered side pots with shrinking eligibility. (PotCalculatorTest#computePotAllocations_MultipleAllInStacks_CreatesMultipleSidePots)
- [ ] L-0315 Chips wagered above every contender's contribution are separated as an uncalled refund for the shover. (PotCalculatorTest#computePotAllocations_UncalledShove_CalculatesRefundForOwner)
- [ ] L-0316 Excess chips from folded players above all contenders' caps roll into the highest eligible pot. (PotCalculatorTest#computePotAllocations_DeadUpperLayers_RoutedToNearestLowerEligibleAllocation)
- [ ] L-0317 Dead blind money from folded players goes to a sole remaining contender who contributed nothing. (PotCalculatorTest#computePotAllocations_DeadLayersWithZeroContributionContender_RoutedToContender)
- [ ] L-0318 Chips contributed by a departed player stay in the contested side pot and are never refunded to them. (PotCalculatorTest#computePotAllocations_DepartedContributor_RetainsSidePotWithoutRefund)
- [ ] L-0319 Folded players' smaller contributions merge into a single pot when contender eligibility does not change. (PotCalculatorTest#computePotAllocations_FoldedContributionBoundaries_CoalesceSameEligibility)
- [ ] L-0320 Unclaimed odd chips carried over from a prior hand are added to the main pot. (PotCalculatorTest#computePotAllocations_PreHandCarryOver_AddedToMainAllocation)
- [ ] L-0321 Carried-over chips form a playable main pot even when no player has contributed in the current hand. (PotCalculatorTest#computePotAllocations_PreHandCarryOverWithZeroContributions_CreatesAllocation)
- ~~L-0322 Pot allocation fails fast when the pot total does not match recorded contributions and carry-over. (PotCalculatorTest#computePotAllocations_LedgerMismatch_ThrowsIllegalStateException)~~ plumbing
- ~~L-0323 Pot allocation fails fast when contributed chips have no eligible contender to claim them. (PotCalculatorTest#computePotAllocations_ContestedLayerWithNoEligibleClaimant_ThrowsIllegalStateException)~~ plumbing
- ~~L-0324 Pot allocation fails fast when carried-over chips exist with no eligible contender. (PotCalculatorTest#computePotAllocations_CarryOverWithNoEligibleClaimant_ThrowsIllegalStateException)~~ plumbing
- [ ] L-0325 An empty pot produces an empty pot breakdown. (PotCalculatorTest#getPotBreakdown_EmptyPot_ReturnsEmptyList)
- [ ] L-0326 A settled hand reports the total pot as a single breakdown entry. (PotCalculatorTest#getPotBreakdown_SettledGame_ReturnsTotalPot)
- [ ] L-0327 A live hand with no all-in players reports the entire pot as one main pot. (PotCalculatorTest#getPotBreakdown_LiveNoAllIn_ReturnsTotalPot)
- [ ] L-0328 While a live call is still pending, the pot breakdown projects main and side pots using current caps. (PotCalculatorTest#getPotBreakdown_LiveWithAllInPendingCall_ProjectsLiveCaps)
- [ ] L-0329 When an active player still owes chips to a lone all-in bettor, the pot stays unsplit and nothing is marked uncalled. (PotCalculatorTest#getPotBreakdown_LiveWithOwingBelowCap_ReturnsTotalPot)
- [ ] L-0330 Folded blind contributions and prior-hand carry-over are included in the main pot breakdown. (PotCalculatorTest#getPotBreakdown_LiveWithFoldedBlindAndCarryOver_IncludesInMainAllocation)
- [ ] L-0331 Live side-pot caps on later streets account for cumulative hand contributions across all streets. (PotCalculatorTest#getPotBreakdown_PendingCallOnLaterStreet_CapComesFromWholeHandContributions)
- [ ] L-0332 Once betting is complete with an all-in player, the breakdown splits into main and side pots. (PotCalculatorTest#getPotBreakdown_ActionCompleteWithAllIn_ReturnsContestedAllocations)
- [ ] L-0333 Once betting is complete, uncalled excess chips from an unmatched shove are excluded from the pot breakdown. (PotCalculatorTest#getPotBreakdown_ActionCompleteWithUncalledShove_ExcludesUncalledLayer)
- [ ] L-0334 A busted or out player still flagged all-in does not cause a single contested pot to split. (PotCalculatorTest#getPotBreakdown_OutPlayerMarkedAllIn_DoesNotSplitSinglePot)
- [ ] L-0335 Uncalled amount is zero when the pot is empty, settled, or betting action is still pending. (PotCalculatorTest#getUncalledAmount_EmptySettledOrLivePending_ReturnsZero)
- [ ] L-0336 Once betting is complete, the unmatched excess above all callers is reported as the uncalled amount. (PotCalculatorTest#getUncalledAmount_ActionCompleteWithUncalledShove_ReturnsUncalledTotal)
- [ ] L-0337 Folded players at multiple escalating bet levels all collapse into the remaining contenders' pot. (PotCalculatorTest#challenge_DeadLayerRouting_CascadingMultiLevelFoldsRollsDown)
- [ ] L-0338 Folded money above and between all-in tiers preserves the side pot while routing dead excess downward. (PotCalculatorTest#challenge_DeadLayerRouting_IntermediateFoldedGapPreservesSidePot)
- [ ] L-0339 A sole folded player's unmatched top bet stays in the contested pot rather than being refunded. (PotCalculatorTest#challenge_DeadLayerRouting_SoleFoldedPlayerTopLayerNotRefunded)
- [ ] L-0340 Folded contributions merge into the lowest eligible pot regardless of player seat order. (PotCalculatorTest#challenge_LayerCoalescing_OrderIndependenceAndSubsets)
- [ ] L-0341 With multiple all-in caps and a player still owing a call, live breakdown projects all pots with zero uncalled. (PotCalculatorTest#challenge_LiveWagerProjection_ActionablePlayerOwingCall_MultipleAllInCaps)
- [ ] L-0342 Unmatched top contributions from a departed or out player roll into lower pots with no refund. (PotCalculatorTest#challenge_DepartedPlayer_SoleTopLayerAndOutPlayerRoutedDownWithoutRefund)
- [ ] L-0343 Ten all-in players at distinct stack sizes produce nine nested pots and refund the lone surplus. (PotCalculatorTest#challenge_TenPlayerAllIn_DistinctTiers_DecomposesExactNinePotsAndOneRefund)
- [ ] L-0344 Across ten players with alternating folds, an active top contributor receives their uncalled surplus while folded chips go only to active contenders. (PotCalculatorTest#challenge_TenPlayers_AlternatingFolds_ActiveTopPlayer_GetsRefundAndRoutesDeadChips)
- [ ] L-0345 Across ten players when the largest contributor folded, no chips are refunded and all dead money routes to active contenders. (PotCalculatorTest#challenge_TenPlayers_TopPlayerFolded_DeadExcessRoutedToSurvivorsWithoutRefund)
- [ ] L-0346 Large carry-over and billion-chip pots allocate without integer overflow. (PotCalculatorTest#challenge_LargeCarryOverAndHugePot_NoSilentNegativeWrap)
- [ ] L-0347 A one-chip all-in and tied all-in stack tiers allocate exact main pots, side pots, and refunds. (PotCalculatorTest#challenge_Boundary_AllInForOneChipAndTierCollisions)
- [ ] L-0348 Randomized multi-player all-in, fold, out, and departure scenarios always conserve chips and maintain nested pot eligibility. (PotCalculatorTest#challenge_PropertyBasedFuzzing_RandomizedScenarios_AllInvariantsHold)
- ~~L-0349 Determining winners among no eligible players returns an empty list. (ShowdownResolverTest#determineWinners_EmptyList_ReturnsEmpty)~~ plumbing
- [ ] L-0350 A higher poker hand rank beats a lower hand rank at showdown. (ShowdownResolverTest#determineWinners_HigherRankWins)
- [ ] L-0351 Tied hands of identical rank and cards share the win. (ShowdownResolverTest#determineWinners_SameRankTie_ReturnsBoth)
- [ ] L-0352 Among hands of the same rank, the higher kicker or pair rank wins. (ShowdownResolverTest#determineWinners_SameRankKicker_BetterHandWins)
- [ ] L-0353 When multiple players share the same rank, only the tied strongest hands share the win in seat order. (ShowdownResolverTest#determineWinners_ThreePlayersOfSameRank_BestKeptAndEqualHandsShareInSeatOrder)
- [ ] L-0354 A sole winner receives the entire pot and records whether the hand reached showdown or won uncontested. (ShowdownResolverTest#distribute_SingleWinner_TakesWholePotAndRecordsWentToShowdownFlag)
- [ ] L-0355 When a split pot has an odd chip, the extra chip goes to the first tied winner clockwise from the dealer. (ShowdownResolverTest#distribute_OddChipSplit_AwardsOddChipsClockwiseFromDealer)
- [ ] L-0356 When the dealer is missing from hand seat order, odd-chip distribution falls back to current seat order. (ShowdownResolverTest#distribute_OddChipSplitWithDepartedDealerAbsentFromHandSeatOrder_FallsBackToSeatOrder)
- [ ] L-0357 When a three-way split leaves two odd chips, one extra chip goes to each of the first two winners clockwise from the dealer. (ShowdownResolverTest#distribute_ThreeWaySplitWithTwoOddChips_AwardsFirstTwoClockwiseFromDealer)
- ~~L-0358 Odd-chip distribution falls back to the provided player list order when hand seat order is empty. (ShowdownResolverTest#distribute_EmptyHandSeatOrder_FallsBackToPlayersOrder)~~ plumbing
- [ ] L-0359 Uncalled excess chips are refunded only to active non-folded, non-out players present at the table. (ShowdownResolverTest#distribute_RefundsUncalledToActivePlayerOnly)
- ~~L-0360 A pot allocation with no eligible players becomes undistributed remainder. (ShowdownResolverTest#distribute_AllocationWithNoEligiblePlayers_GoesToRemainder)~~ plumbing
- [ ] L-0361 Showdown evaluation computes and records each player's own best five-card hand and rank from their hole cards and the board. (ShowdownResolverTest#evaluateHandsStoresEachPlayersOwnEvaluation)
- [ ] L-0362 Main pot splits, side pot splits, and uncalled refunds combine accurately into each winner's total payout. (ShowdownResolverTest#distributesThreeWayMainPotAndTwoWaySidePotWithAnUncalledRefund)

## Hand progression and the ready gate

- [ ] L-0363 Hand progression chooses showdown when the hand is decided, auto-advance when at most one player can act with no call owed, and next player when multiple can act. (BettingRoundTest#preFlopProgressionPrefersShowdownOverAutoAdvance)
- [ ] L-0364 Completing a betting round advances to the next street before the river, moves to showdown on the river or when the hand is over, and continues turns while action is open. (BettingRoundTest#roundProgressionDistinguishesRiverCompletionAndOpenAction)
- [ ] L-0365 A betting round is considered complete only after every player who can act has taken a turn and bets are matched. (BettingRoundTest#initialTurnIsMarkedByAnExplicitStepAndProgressionOnlyReports)
- [ ] L-0366 Folded players are excluded when checking whether every remaining actor has acted to complete the betting round. (BettingRoundTest#foldedPlayersDoNotPreventRemainingActorsFromCompletingAction)
- [ ] L-0367 A fresh deck contains all 52 unique standard playing cards across every rank and suit. (DeckTest#testDeckContainsAllCards)
- [ ] L-0368 Dealing a card from an exhausted 52-card deck fails with an empty-deck error. (DeckTest#testDealCardThrowsExceptionWhenEmpty)
- [ ] L-0369 Dealing multiple cards removes unique cards from the deck and leaves only the remaining cards to be drawn. (DeckTest#testDealMultipleCardsRemovesFromDeck)
- [ ] L-0370 Dealing zero or negative cards from a deck is rejected. (DeckTest#testDealMultipleCardsWithInvalidNumber)
- [ ] L-0371 Requesting more cards than remain in a deck is rejected with requested and available counts. (DeckTest#testDealMultipleCardsNotEnoughInDeck)
- [ ] L-0372 Dealing the exact remaining cards from a partially dealt deck succeeds and exhausts the deck. (DeckTest#testDealMultipleCardsPartiallyEmptyDeck)
- ~~L-0373 Creating a new game initializes pre-flop phase, zero pot, active players, and the first player as dealer. (GameTest#testGameCreation)~~ plumbing
- [ ] L-0374 Dealing hole cards gives every active player two private hole cards. (GameTest#testDealHoleCards)
- [ ] L-0375 Posting blinds fails when fewer than two active players remain in the hand. (GameTest#postBlindsThrowsWhenFewerThanTwoActivePlayers)
- [ ] L-0376 Dealing flop, turn, and river deals 3, 4, and 5 community cards, clears per-street bets, and showdown enters showdown phase. (GameTest#testDealStreetsAndResetBetsAcrossRounds)
- [ ] L-0377 Starting a new hand clears board and player hand state, preserves chip stacks, rotates the dealer clockwise, and returns to pre-flop. (GameTest#testResetForNewHandClearsHandStateAndAdvancesDealer)
- [ ] L-0378 Starting a new hand clears the record of players who acted in the previous betting round. (GameTest#resetForNewHand_ClearsActedPlayersInRound)
- [ ] L-0379 Starting a new hand eliminates zero-chip players and clears their per-hand cards, bets, and all-in status. (GameTest#resetForNewHand_ClearsPerHandAttributesOnBustedPlayers)
- [ ] L-0380 Advancing after blinds auto-advances when an all-in leaves no call owed, but grants a turn when the remaining player still owes chips. (GameTest#forcedAllInRunoutDistinguishesMatchedStateFromGenuineOwedCall)
- [ ] L-0381 Advancing after blinds skips a blind poster who went all-in posting and moves the turn to the next actionable player. (GameTest#advanceAfterBlindsSkipsCurrentPlayerWhoWentAllInPostingBlinds)
- [ ] L-0382 A river call that completes betting immediately settles showdown and transitions to the showdown phase. (GameTest#riverCallThatCompletesBettingReturnsShowdownImmediately)
- [ ] L-0383 Heads-up play assigns dealer and small blind to the same seat and rotates each hand while preserving turn and valid blind references on non-current removal. (GameTest#headsUpBlindsRotationTurnProgressionAndBlindIdSafety)
- [ ] L-0384 Starting a new hand increments the hand number and resets state revision to 1 while revisions advance monotonically within a hand and survive restore. (GameTest#stateRevisionIncrementsAndResetsAcrossBeginHandAndRestore)
- [ ] L-0385 Ready gate opens countdown with a scheduled timeout, forces ready on expiry, closes cleanly, manages timer tasks, and stores game-end state. (GameTest#readyGateAndSchedulingDelegationOnGameAggregateRoot)
- [ ] L-0386 Ready gate excludes zero-chip players, waits when fewer than two connected contenders remain, and repairs a restored countdown missing its deadline. (GameTest#readyGateExcludesZeroChipPlayersAndHandlesRepairAndTransitions)
- [ ] L-0387 Opening the ready gate is ignored when paused for a disconnected survivor, game over, or outside showdown, and stops as decided when one chip holder remains. (GameTest#openOrWaitReadyGate_IgnoresPausedForDisconnectedSurvivorGameOverNonShowdownAndStopsWhenDecided)
- ~~L-0388 State revision increments sequentially by one across consecutive updates up to the maximum long value. (GameTest#incrementStateRevision_MonotonicAcrossSequence)~~ plumbing
- ~~L-0389 Resetting state revision for a new hand sets the revision back to 1. (GameTest#resetStateRevisionForNewHand_ResetsToInitialHandRevision)~~ plumbing
- [ ] L-0390 Resetting a player for a new hand clears per-hand cards, bets, fold, all-in, and ready flags while keeping chips, out status, and disconnect state. (PlayerTest#testResetAttributesClearsPerHandStateAndPreservesMatchAndConnectionState)
- ~~L-0391 Setting a player's hole cards defensively copies the card list and rejects null. (PlayerTest#testSetHoleCardsDefensivelyCopiesInputAndRejectsNull)~~ plumbing
- [ ] L-0392 Active connected players with chips are all counted as eligible to ready up for the next hand. (ReadyGateTest#getReadyEligibleCount_AllActiveWithChips_ReturnsAll)
- [ ] L-0393 Out, zero-chip, and disconnected players are excluded from ready eligibility counts and readiness checks. (ReadyGateTest#getReadyEligibleCount_FiltersOutDisqualifiedPlayers)
- [ ] L-0394 Readiness is never considered complete when fewer than two players are eligible to play the next hand. (ReadyGateTest#areAllEligiblePlayersReady_FewerThanTwoEligible_ReturnsFalse)
- [ ] L-0395 All eligible players must be marked ready before the ready gate allows advancing. (ReadyGateTest#areAllEligiblePlayersReady_ThreeEligibleChecksAllReadyFlags)
- [ ] L-0396 Player disconnects, chip exhaustion, rebuys, and elimination immediately affect ready-gate completion. (ReadyGateTest#dynamicEligibilityMutationsUpdateReadinessImmediately)
- [ ] L-0397 Waiting for players clears all ready flags and deadline while closing the countdown preserves ready flags. (ReadyGateTest#closeCountdownAndWaitForPlayersResetStateProperly)
- ~~L-0398 Moving an empty table into waiting-for-players state succeeds without error. (ReadyGateTest#waitForPlayersHandlesEmptyRosterGracefully)~~ plumbing
- [ ] L-0399 An eligible player can mark themselves ready and unready while the ready countdown is active. (ReadyGateTest#setPlayerReady_TogglesEligiblePlayerWhenCountingDown)
- [ ] L-0400 Ineligible players, unknown players, and closed or waiting gates reject ready changes with specific player-facing messages. (ReadyGateTest#setPlayerReady_PinsExactExceptionTypeAndMessageForAllRuleErrors)
- [ ] L-0401 Opening the ready gate with fewer than two eligible players enters waiting state, clears flags, and cancels any ready timer. (ReadyGateTest#openOrWait_FewerThanTwoEligible_TransitionsToWaitingAndClearsTimer)
- [ ] L-0402 Opening the ready gate with at least two eligible players starts the countdown, resets prior ready flags, and schedules the timeout. (ReadyGateTest#openOrWait_TwoEligible_OpensCountdownResetsFlagsAndSchedulesTimeout)
- [ ] L-0403 Stale or inactive ready-countdown expiry callbacks are ignored without mutating state. (ReadyGateTest#expireCountdown_StaleOrInactiveScenarios_ReturnIgnoreStale)
- [ ] L-0404 When the ready countdown expires with fewer than two eligible players, the gate moves to waiting and clears the timer. (ReadyGateTest#expireCountdown_FewerThanTwoEligible_TransitionsToWaitingAndClearsTimer)
- [ ] L-0405 When a valid ready countdown expires, all eligible players are forced ready while ineligible players remain untouched. (ReadyGateTest#expireCountdown_ValidTimeout_ForcesReadyOnlyForEligiblePlayers)
- [ ] L-0406 Large tables and tables of all-ineligible players evaluate ready eligibility and forced-ready timeouts accurately. (ReadyGateTest#massiveTable20PlayersAndEmptyIneligibleTablesWorkCleanly)
- [ ] L-0407 Randomized ready-gate timeouts preserve ineligible players' prior ready flags when forcing ready and clear all flags when moving to waiting. (ReadyGateTest#forceReadyOnTimeoutPreservesIneligibleReadyInForcedReadyAndClearsAllInWaitingForPlayers)
- [ ] L-0408 In a two-player heads-up hand, the dealer is small blind and acts first pre-flop while the other player is big blind. (TableSeatingTest#initialHeadsUp_DealerAtSeatZero_DealerIsSmallBlindAndActsFirst)
- [ ] L-0409 Advancing to the next hand in heads-up alternates the dealer, small blind, big blind, and first actor between the two seats. (TableSeatingTest#advancePositions_HeadsUp_AlternatesDealerSmallBlindAndFirstActor)
- [ ] L-0410 Reducing from three players to two switches blind and first-actor assignment to heads-up rules. (TableSeatingTest#advancePositions_TransitionFromThreePlayersToHeadsUp_AppliesHeadsUpRules)
- [ ] L-0411 When the dealer is eliminated leaving two players, the next clockwise survivor becomes dealer, small blind, and first actor. (TableSeatingTest#advancePositions_ThreeToHeadsUpWhenDealerEliminated_AssignsNextClockwiseAsDealerAndSmallBlind)
- [ ] L-0412 Rotating the dealer across heads-up and multi-way tables places small blind, big blind, and under-the-gun first actor in clockwise order. (TableSeatingTest#advancePositions_MultiWayAndHeadsUp_SetsExpectedBlindsAndFirstActor)
- ~~L-0413 Assigning blinds for a hand recomputes small and big blind seats from the dealer anchor and overwrites stale values. (TableSeatingTest#assignBlindsForHand_OverwritesStaleBlindsFromDealerAnchor)~~ plumbing
- ~~L-0414 Missing or unresolvable dealer anchors return null blind seats rather than defaulting to seat zero. (TableSeatingTest#deriveBlinds_UnresolvableDealer_ReturnsNullInsteadOfSeatZero)~~ plumbing
- [ ] L-0415 Dealer rotation skips eliminated players and wraps cleanly around the table. (TableSeatingTest#advancePositions_SkipsEliminatedPlayersAndWrapsAcrossSeatOrder)
- [ ] L-0416 Dealer rotation advances clockwise past a departed dealer using original seat order and handles unknown anchors or empty tables safely. (TableSeatingTest#advancePositions_DepartedDealerAnchorAndFallbacks)
- [ ] L-0417 Post-flop action starts at the first actionable player clockwise from the dealer even if the dealer or blinds departed, folded, or went all-in. (TableSeatingTest#moveToFirstPostFlopPlayer_SelectsClockwiseAfterDealerAnchorEvenIfDealerOrSbDeparted)
- ~~L-0418 When seat order cannot resolve the dealer, post-flop turn selection falls back to the first actionable player rather than a folded seat zero. (TableSeatingTest#moveToFirstPostFlopPlayer_FallbackPrefersFirstActionableOverGetFirst)~~ plumbing
- [ ] L-0419 Turn advancement skips folded and all-in players, wraps around the table, and stops safely when no one can act. (TableSeatingTest#nextPlayer_SkipsFoldedAllInWrapsAndHandlesAllNonActionable)
- ~~L-0420 Turn advancement handles unknown or null current actor IDs and empty active rosters safely. (TableSeatingTest#nextPlayer_UnknownCurrentIdAndEmptyListsHandledSafely)~~ plumbing
- ~~L-0421 Reading current actor, dealer, or blind seats does not mutate stored seating state. (TableSeatingTest#getters_DoNotMutateStoredIds)~~ plumbing
- [ ] L-0422 Across all table sizes 2 through 10 and every starting dealer seat, dealer, blind, and first-actor positions obey poker rules. (TableSeatingTest#exhaustiveTableSizes2To10_AllDealerPositions_InvariantsHold)
- [ ] L-0423 Over a full orbit of N hands at an N-player table, every player receives the dealer button exactly once. (TableSeatingTest#cyclicAdvancement_EveryPlayerReceivesButtonOncePerCycle)
- [ ] L-0424 Successive eliminations from ten players down to one preserve valid dealer, blind, and first-actor invariants at every step. (TableSeatingTest#successiveEliminations_From10DownTo1_InvariantsPreservedAtEveryStep)
- [ ] L-0425 Across all combinations of folded and all-in players for 2 to 6 seats, advancing the turn always terminates and picks the next actionable seat. (TableSeatingTest#nextPlayer_ExhaustiveFoldedAllInBitmasks_NeverHangsAndFindsNextActionable)
- [ ] L-0426 Randomized multi-hand tournaments with ongoing eliminations maintain valid dealer, blind, and first-actor positions on every hand. (TableSeatingTest#monteCarloRandomizedTournaments_AllInvariantsHoldThroughEveryHand)
- [ ] L-0427 Formats readiness rejections on /ready frames as private ACTION_ERROR feedback for READY preserving the concise message. (WebSocketExceptionHandlerTest#readinessRejectionKeepsTheRequestedActionAndMessage)
- ~~L-0428 Prefers actionErrorMessage over the exception detail message on /ready and /unready errors while using ACTION_REJECTED. (WebSocketExceptionHandlerTest#readinessRejectionPrefersActionErrorMessageOverExceptionMessage)~~ plumbing
- ~~L-0429 Truncates long domain error messages on /ready and /unready frames while preserving the READY or UNREADY action. (WebSocketExceptionHandlerTest#readinessRejectionTruncatesLongMessages)~~ plumbing
- [ ] L-0430 Replaces unexpected internal errors on /ready and /unready frames with friendly readiness fallback copy without leaking internal details. (WebSocketExceptionHandlerTest#unexpectedReadinessFailureUsesFriendlyFallbackMessage)
- ~~L-0431 Extracts and preserves friendly nested domain exception messages on readiness frames. (WebSocketExceptionHandlerTest#nestedDomainErrorOnReadinessFramePreservesFriendlyMessage)~~ plumbing
- ~~L-0432 STOMP markReady validates membership and delegates marking ready under the room lock. (GameControllerIT#markReady_ValidMember_DelegatesUnderRoomLock)~~ plumbing
- ~~L-0433 STOMP unmarkReady validates membership and delegates unmarking ready under the room lock. (GameControllerIT#unmarkReady_ValidMember_DelegatesUnderRoomLock)~~ plumbing
- [ ] L-0434 Calling pre-flop and checking through the flop advances a heads-up game to the turn with four community cards and conserved chips. (GameplayLifecycleE2E#givenTwoPlayerGame_whenPlayersActAcrossRounds_thenGameAdvancesToTheTurn)
- [ ] L-0435 Marking all eligible players ready at the ready gate starts the next hand immediately before the countdown deadline. (GameplayLifecycleE2E#givenReadyGate_whenAllEligiblePlayersReady_thenAdvanceWithoutWaitingForTimeout)
- [ ] L-0436 Leaving one player unready at the ready gate automatically advances to the next hand once the countdown deadline expires. (GameplayLifecycleE2E#givenReadyGate_whenOnePlayerStaysUnready_thenTimeoutForcesAdvance)
- [ ] L-0437 A rejected STOMP ready command publishes ACTION_REJECTED for READY on the sender private queue. (WebSocketAdviceAndBoundaryIT#readinessRejectionYieldsActionRejectedOnPrivateQueue)
- [ ] L-0438 STOMP ready and unready commands toggle readiness only for the authenticated sender without affecting other players. (WebSocketSecurityAndRateLimitIT#readyAndUnreadyCommandsChangeOnlyActingPlayer)
- [ ] L-0439 Starts the first pre-flop hand when creating a game from a valid lobby, deals hole cards, posts blinds, cancels lobby inactivity, and broadcasts the initial state. (GameLifecycleServiceTest#createGameFromRoom_ValidRoom_StartsHandAndEmitsEvents)
- [ ] L-0440 Preserves showdown settlement and the ready countdown when a player departs mid-window, then starts the next hand once all remaining eligible players ready up. (GameLifecycleServiceTest#departureDuringReadyWindowPreservesSettlementUntilRemainingPlayersReadyOnce)
- [ ] L-0441 Ignores stale ready timeouts, pauses in WAITING_FOR_PLAYERS when fewer than two connected eligible players remain, and starts the next hand on timeout after reconnect. (GameLifecycleServiceTest#readyTimeout_StaleDeadlineAndWaitingTransitionAndExpiry)
- ~~L-0442 Delegates mark-ready and unmark-ready calls through GameLifecycleService to the readiness coordinator. (GameLifecycleServiceTest#markAndUnmarkPlayerReady_DelegateToTheReadinessCoordinatorThroughTheServiceBoundary)~~ plumbing
- [ ] L-0443 Ignores an auto-advance timer firing when the hand is already in showdown without redistributing chips or rebroadcasting. (GameLifecycleServiceTest#executeScheduledTask_AutoAdvanceInShowdown_DoesNotRedistribute)
- [ ] L-0444 Opens the ready gate immediately after an auto-advance showdown when display delay is zero, or schedules a delayed ready-open timer when positive. (GameLifecycleServiceTest#executeScheduledTask_AutoAdvanceFinishingHand_OpensReadyGateInSameCallOnlyWithoutDelay)
- [ ] L-0445 Starts a new hand, clears cleanup tasks, deals hole cards, posts blinds, schedules the turn timeout, and broadcasts state. (HandProgressionServiceTest#startNewHand_NormalStart_DealsAndSchedulesTurnTimeout)
- [ ] L-0446 Ignores starting a new hand when the game is missing, mid-hand, or paused for a disconnected survivor, and settles final pot if game over without settlement. (HandProgressionServiceTest#startNewHand_GuardsNonStartableStates)
- [ ] L-0447 Ends the game when eliminating zero-chip players on hand reset leaves only a single contender. (HandProgressionServiceTest#startNewHand_SingleContenderAfterReset_TriggersGameEnd)
- [ ] L-0448 Cancels any pending auto-advance timer, schedules the next player's turn timeout, and broadcasts state on NEXT_PLAYER outcome. (HandProgressionServiceTest#applyTurnOutcome_NextPlayer_SchedulesTurnAndCancelsAutoAdvance)
- [ ] L-0449 Cancels both the recorded deadline and runtime future of any scheduled auto-advance timer when reaching SHOWDOWN. (HandProgressionServiceTest#applyTurnOutcome_Showdown_CancelsScheduledAutoAdvanceTimer)
- [ ] L-0450 Clears the turn timeout, schedules auto-advance, and broadcasts either a compact notification or full auto-advance state. (HandProgressionServiceTest#applyTurnOutcome_AutoAdvancing_SchedulesAndBroadcastsNotification)
- [ ] L-0451 Broadcasts showdown results and opens the ready countdown immediately when the round-end display delay is zero. (HandProgressionServiceTest#applyTurnOutcome_ShowdownZeroDelay_OpensReadyGateImmediately)
- [ ] L-0452 Broadcasts showdown results and schedules READY_OPEN instead of opening the ready gate immediately when display delay is positive. (HandProgressionServiceTest#applyTurnOutcome_ShowdownWithDelay_SchedulesReadyOpen)
- [ ] L-0453 Schedules GAME_END instead of the ready gate when a showdown decides the tournament winner. (HandProgressionServiceTest#applyTurnOutcome_FinalShowdown_SchedulesGameEnd)
- [ ] L-0454 Deals flop, turn, and river sequentially on auto-advance timeouts and then resolves showdown. (HandProgressionServiceTest#applyAutoAdvanceTimeout_WalksAllStreetsThenShowdown)
- [ ] L-0455 Advances through streets and branches from river showdown to READY_OPEN, immediate ready gate, or GAME_END based on delay and game decision. (HandProgressionServiceTest#applyAutoAdvanceTimeout_BranchesCleanly)
- [ ] L-0456 No-ops without re-settling, scheduling, or broadcasting when auto-advance fires after the hand is already at SHOWDOWN. (HandProgressionServiceTest#applyAutoAdvanceTimeout_InShowdown_NoOpsWithoutDealingOrBroadcasting)
- [ ] L-0457 Opens the ready countdown, schedules READY_TIMEOUT, and broadcasts state when at least two connected eligible players remain. (HandProgressionServiceTest#openReadyGate_OpensCountdownAndSchedulesTimeout)
- [ ] L-0458 Transitions the ready gate to WAITING_FOR_PLAYERS without starting the next hand when fewer than two connected eligible players remain. (HandProgressionServiceTest#openReadyGate_OnlyOneConnectedEligiblePlayer_Waits)
- [ ] L-0459 Ends the game immediately instead of opening the ready gate when the game is already decided. (HandProgressionServiceTest#openReadyGate_WhenGameDecided_EndsGame)
- [ ] L-0460 Throws ResourceNotFoundException when marking or unmarking ready on a missing game. (HandProgressionServiceTest#missingGame_ThrowsResourceNotFound)
- [ ] L-0461 Rejects ready and unready requests with exact messages when the gate is closed or the player is unknown, zero-chip, out, or disconnected without mutating state. (HandProgressionServiceTest#validationRejectsIneligibleRequestsWithoutMutatingState)
- [ ] L-0462 Resets game inactivity only when readiness changes, ignores idempotent re-marks, and starts the next hand once all eligible players are ready. (HandProgressionServiceTest#markAndUnmarkReady_ResetsInactivityOnChangeAndStartsWhenAllReady)
- [ ] L-0463 Ignores a ready-timeout callback whose deadline does not match the active countdown deadline. (HandProgressionServiceTest#handleReadyTimeout_StaleDeadline)
- [ ] L-0464 Forces the next hand on a matching ready timeout when enough connected eligible players exist or transitions to WAITING_FOR_PLAYERS if a player disconnected. (HandProgressionServiceTest#handleReadyTimeout_ForcedReadyVsWaitingForPlayers)
- [ ] L-0465 Advances to the next hand only when the ready countdown is active and every eligible player is marked ready. (HandProgressionServiceTest#completesCountdownOnlyWhenCountdownOpenAndEveryoneReady)
- [ ] L-0466 Linearizes the final player's ready confirmation racing with the ready timeout so the next hand starts exactly once with conserved chips. (LifecycleCoordinationIT#lastReadyRacingTimeoutStartsExactlyOneHand)
- [ ] L-0467 Triggers auto-advance when heads-up all-ins leave no one able to act. (PlayerActionServiceTest#processPlayerAction_AllInLeavesNobodyToAct_ShouldReportAutoAdvancing)
- [ ] L-0468 Advances the game from pre-flop to the flop when all contenders match the big blind. (PlayerActionServiceTest#processPlayerAction_RealBettingRoundCompletes_AdvancesPhase)
- [ ] L-0469 Advances through every street from pre-flop to river and triggers showdown when river betting completes. (PlayerActionServiceTest#processPlayerAction_RealRiverShowdown_ReportsShowdownOutcome)
- ~~L-0470 Propagates an exception from post-action hand progression without triggering a fallback state broadcast. (PlayerActionServiceTest#processPlayerAction_RealDecisionPostProcessingFails_ShouldPropagateWithoutFallbackBroadcast)~~ plumbing
- [ ] L-0471 Immediately starts the next hand when the only non-ready player leaves during an active ready countdown. (PlayerDepartureHandlerTest#removePlayers_NonReadyPlayerLeavesDuringReadyCountdown_StartsNextHandForReadyPlayers)
- [ ] L-0472 Immediately starts the next hand when the only non-ready player disconnects during an active ready countdown. (PlayerDepartureHandlerTest#markPlayerDisconnected_NonReadyPlayerDisconnectsDuringReadyCountdown_StartsNextHandForReadyPlayers)
- [ ] L-0473 Starting the next hand when all eligible players ready up or when the ready countdown expires does not broadcast an intermediate SHOWDOWN state first. (fix ef04b2b)

## Timers

- ~~L-0474 Scheduling a new timer task records its deadline and initializes its timer version. (GameSchedulingTest#scheduleTask_NewTask_SetsDeadlineAndInitializesTimerVersion)~~ implied
- ~~L-0475 Rescheduling an existing timer task updates its deadline and increments its timer version. (GameSchedulingTest#scheduleTask_ExistingTaskRescheduled_UpdatesDeadlineAndIncrementsTimerVersion)~~ implied
- [ ] L-0476 Scheduling or rescheduling one timer task tracks its deadline and version independently of other timer tasks. (GameSchedulingTest#scheduleTask_MultipleTasks_TrackIndependently)
- [ ] L-0477 Clearing a scheduled timer task removes its deadline and advances its version to invalidate prior callbacks. (GameSchedulingTest#clearTask_ScheduledTask_RemovesDeadlineAndIncrementsTimerVersion)
- ~~L-0478 Clearing an unscheduled timer task still increments its internal timer version counter. (GameSchedulingTest#clearTask_UnscheduledTask_IncrementsTimerVersion)~~ plumbing
- [ ] L-0479 Clearing one timer task leaves other scheduled timers and their versions untouched. (GameSchedulingTest#clearTask_DoesNotAffectOtherTasks)
- [ ] L-0480 Invalidating hand-progression timers clears and supersedes all progression tasks while preserving the cleanup timer. (GameSchedulingTest#invalidateProgressionTasks_PreservesCleanup_ClearsAllOthers)
- ~~L-0481 Invalidating hand-progression timers when only cleanup is scheduled leaves cleanup intact. (GameSchedulingTest#invalidateProgressionTasks_OnlyCleanupScheduled_LeavesIntact)~~ implied
- ~~L-0482 Invalidating hand-progression timers when no cleanup timer exists clears all scheduled tasks. (GameSchedulingTest#invalidateProgressionTasks_NoCleanupScheduled_ClearsAll)~~ implied
- ~~L-0483 Invalidating hand-progression timers when no timers are scheduled completes safely as a no-op. (GameSchedulingTest#invalidateProgressionTasks_EmptyMaps_DoesNotThrow)~~ plumbing
- [ ] L-0484 Clearing all timers removes every scheduled deadline including cleanup and supersedes every timer version. (GameSchedulingTest#clearAllTasks_ClearsEveryTaskIncludingCleanupAndBumpsTimerVersions)
- ~~L-0485 Timer version counters strictly increase monotonically across schedule, reschedule, clear, and invalidate calls. (GameSchedulingTest#timerVersionToken_StrictlyIncreasesAcrossLifecycle)~~ plumbing
- ~~L-0486 Querying the timer version of any unscheduled task returns zero. (GameSchedulingTest#getTimerVersion_UnscheduledTask_ReturnsZero)~~ plumbing
- ~~L-0487 Timer deadline and version snapshots are unmodifiable and isolated from subsequent scheduling changes. (GameSchedulingTest#scheduledTimesAndTimerVersionsSnapshots_AreImmutableAndIsolatedFromMutations)~~ plumbing
- ~~L-0488 Repeatedly scheduling and clearing every timer task preserves independent monotonic version counters per task. (GameSchedulingTest#interleavedOperationsAcrossAllTasksPreserveIndependentMonotonicCounters)~~ plumbing
- ~~L-0489 Rescheduling a timer task with the exact same deadline still increments its internal version counter. (GameSchedulingTest#scheduleTask_SameDeadline_IncrementsTimerVersion)~~ plumbing
- ~~L-0490 Scheduling a timer task stores extreme long epoch millisecond boundaries without truncation. (GameSchedulingTest#scheduleTask_PreservesExtremeDeadlinesWithoutTruncation)~~ plumbing
- [ ] L-0491 Non-cleanup scheduled tasks are blocked from firing without being cleared while the game is paused for a disconnected survivor. (GameSchedulingTest#startScheduledTaskIfCurrent_WhenPausedForDisconnectedSurvivor_ReturnsFalseWithoutClearing)
- [ ] L-0492 Non-cleanup timer callbacks from an earlier hand are rejected as stale without clearing the current timer. (GameSchedulingTest#startScheduledTaskIfCurrent_WhenHandNumberStale_ReturnsFalseForNonCleanupTask)
- [ ] L-0493 Timer callbacks carrying a superseded timer version are rejected as stale without clearing the current timer. (GameSchedulingTest#startScheduledTaskIfCurrent_WhenTimerVersionStale_ReturnsFalse)
- [ ] L-0494 Cleanup timer callbacks remain valid across hand transitions and retain their deadline when claimed. (GameSchedulingTest#startScheduledTaskIfCurrent_WhenCleanupTask_ReturnsTrueAndRetainsDeadlineAcrossHands)
- [ ] L-0495 Timer callbacks with a mismatched deadline or for an unscheduled task are rejected. (GameSchedulingTest#startScheduledTaskIfCurrent_WhenDeadlineMismatchedOrUnscheduled_ReturnsFalse)
- [ ] L-0496 Claiming a current non-cleanup timer callback clears its deadline and supersedes its version so duplicate fires are rejected. (GameSchedulingTest#startScheduledTaskIfCurrent_Success_ClearsNonCleanupTaskAndIncrementsTimerVersion)
- [ ] L-0497 Cleanup expiration reports false when unscheduled or before the deadline and true at or after the deadline. (GameSchedulingTest#isCleanupExpired_EvaluatesCleanupDeadlineCorrectly)
- [ ] L-0498 Abandoning a game due to inactivity marks the game over and match concluded, closes the ready gate, and clears all scheduled timers. (GameTest#abandonDueToInactivity_MarksGameOverClosesReadyGateAndClearsScheduledTasks)
- [ ] L-0499 Room inactivity deadline expires at or after the exact deadline timestamp and is inactive when unset. (RoomTest#inactivityDeadline_EvaluatesBoundariesAndNullState)
- [ ] L-0500 Joining an expired lobby closes the room first and returns HTTP 400 without issuing a token. (RoomControllerIT#joinRoom_ExpiredLobby_ClosesBeforeJoinAndReturnsBadRequest)
- [ ] L-0501 Leaving an expired lobby closes the room and returns HTTP 404 without removing players. (RoomControllerIT#leaveRoom_ExpiredLobby_ClosesAndReturnsNotFound)
- [ ] L-0502 Fetching room info for an expired lobby closes the room and returns HTTP 404. (RoomControllerIT#getRoomInfo_ExpiredLobby_ClosesAndReturnsNotFound)
- [ ] L-0503 Starting a game in an expired lobby closes the room and returns HTTP 404. (RoomControllerIT#startGame_ExpiredLobby_ClosesAndReturnsNotFound)
- ~~L-0504 Default game and room timing properties bind identically to the shared test timing defaults. (ConfigContractIT#givenNoTimingProperties_whenBound_thenTestTimingsMatchProductionDefaults)~~ plumbing
- ~~L-0505 Activating frontend-e2e over test overrides timings, port, and CORS origins while keeping test secrets. (ConfigContractIT#givenTestAndFrontendE2eProfiles_whenResolved_thenFrontendValuesWin)~~ plumbing
- ~~L-0506 Activating only the test profile keeps standard 60-second ready and game-end timings. (ConfigContractIT#givenTestProfileOnly_whenResolved_thenFrontendTimingsAreNotApplied)~~ plumbing
- ~~L-0507 Frontend E2E properties file explicitly pins rate limiting, persistence, CORS, and short display delays. (ConfigContractIT#givenFrontendE2eProperties_whenLoaded_thenTogglesAreExplicitlyPinned)~~ plumbing
- [ ] L-0508 Room creation publishes a 30-minute lobby inactivity deadline and current server timestamp. (TimingAndInactivityIT#creationPublishesThirtyMinuteDeadlineAndServerTime)
- [ ] L-0509 An accepted room join resets the 30-minute lobby inactivity deadline. (TimingAndInactivityIT#acceptedJoinResetsDeadline)
- [ ] L-0510 An accepted non-host player leave resets the 30-minute lobby inactivity deadline. (TimingAndInactivityIT#acceptedPlayerLeaveResetsDeadline)
- [ ] L-0511 A rejected room join does not reset the lobby inactivity deadline. (TimingAndInactivityIT#failedJoinDoesNotResetDeadline)
- [ ] L-0512 Lobby inactivity closes the room at the exact 30-minute deadline and not one millisecond earlier. (TimingAndInactivityIT#exactExpiryClosesLobbyAndReturnsNotFound)
- [ ] L-0513 A join attempt after the lobby inactivity deadline closes the expired lobby instead of reviving it. (TimingAndInactivityIT#delayedSchedulerDoesNotReviveExpiredLobbyOnJoin)
- [ ] L-0514 A start-game attempt after the lobby inactivity deadline closes the expired lobby instead of reviving it. (TimingAndInactivityIT#delayedSchedulerDoesNotReviveExpiredLobbyOnStart)
- [ ] L-0515 A leave attempt after the lobby inactivity deadline closes the expired lobby instead of reviving it. (TimingAndInactivityIT#delayedSchedulerDoesNotReviveExpiredLobbyOnLeave)
- [ ] L-0516 Starting a game retires the 30-minute lobby inactivity timer so its deadline cannot close the running game. (TimingAndInactivityIT#gameStartRetiresLobbyInactivityDeadline)
- [ ] L-0517 Starting a game replaces the lobby deadline with a 15-minute game inactivity deadline. (TimingAndInactivityIT#startingGameReplacesLobbyDeadlineWithFifteenMinuteGameDeadline)
- [ ] L-0518 A deliberate poker action resets the 15-minute game inactivity deadline. (TimingAndInactivityIT#deliberatePokerActionResetsInactivityDeadline)
- [ ] L-0519 Marking ready or unready by an eligible player resets the 15-minute game inactivity deadline. (TimingAndInactivityIT#readinessChangeByEligiblePlayerResetsInactivityDeadline)
- [ ] L-0520 A duplicate readiness command that does not change state does not reset the game inactivity deadline. (TimingAndInactivityIT#duplicateReadinessCommandDoesNotResetDeadline)
- [ ] L-0521 Actions at or after the game inactivity deadline are rejected and due timer execution abandons the game with reason INACTIVITY. (TimingAndInactivityIT#lateActivityAtOrAfterInactivityDeadlineIsRejectedAndAbandonsGame)
- [ ] L-0522 Game inactivity abandonment takes precedence over a delayed turn-timeout callback. (TimingAndInactivityIT#inactivityAbandonmentTakesPrecedenceOverTurnTimeout)
- [ ] L-0523 Claiming a win after the game inactivity deadline is rejected and due timer execution abandons the game. (TimingAndInactivityIT#claimWinRejectedWhenInactivityExpired)
- [ ] L-0524 Starting a hand publishes a 60-second turn deadline for the current decision. (TimingAndInactivityIT#startingAHandPublishesOneMinuteForCurrentDecision)
- [ ] L-0525 Turn timeout removes the timed-out actor from the room and awards heads-up victory to the remaining player. (TimingAndInactivityIT#expiryRemovesActorAndAwardsHeadsUpVictory)
- [ ] L-0526 A poker action 1 millisecond before the turn deadline succeeds and grants 60 seconds to the next actor. (TimingAndInactivityIT#actionJustBeforeExpiryIsAcceptedAndResetsDeadline)
- [ ] L-0527 A poker action submitted at or after the turn deadline is rejected as expired. (TimingAndInactivityIT#actionAtOrAfterExpiryIsRejected)
- [ ] L-0528 Turn timeout in a multi-contender game removes the actor, preserves the pot, and sets a fresh 60-second deadline. (TimingAndInactivityIT#multiContenderTimeoutRemovesActorAndContinuesPlay)
- [ ] L-0529 Stale or duplicate turn-timeout callbacks from prior turns are ignored without removing the active player. (TimingAndInactivityIT#staleOrDuplicateCallbacksAreIgnored)
- [ ] L-0530 When a raise returns action to an earlier player, that player receives a fresh 60-second turn deadline. (TimingAndInactivityIT#raiseReturningToPlayerReceivesFreshSixtySeconds)
- [ ] L-0531 Public game state omits the turn deadline during showdown. (TimingAndInactivityIT#noTurnDeadlineDuringShowdown)
- [ ] L-0532 An invalid check when a call is owed rejects the action without cancelling the scheduled turn timeout. (TimingAndInactivityIT#invalidCheckKeepsTurnTimerScheduledAndTimesOutActor)
- [ ] L-0533 Cancels active turn and progression timers on game end while scheduling the post-game cleanup timer. (GameCompletionHandlerTest#handleGameEnd_CancelsProgressionTimersWhileRetainingCleanupSlot)
- [ ] L-0534 Ignores stale or early inactivity callbacks and abandons the game, marks the room finished, schedules cleanup, and broadcasts once the matching deadline arrives. (GameCompletionHandlerTest#abandonGameIfInactive_GuardsStaleAndEarlyCallbacks)
- [ ] L-0535 Rejects player activity with GAME_EXPIRED once the room inactivity deadline is reached without immediately abandoning the game. (GameCompletionHandlerTest#rejectExpiredActivity_WhenExpired_ThrowsWithoutAbandoning)
- [ ] L-0536 Schedules the initial game inactivity callback at game creation so it ignores early checks and abandons the game once the deadline is reached. (GameLifecycleServiceTest#firstHandKeepsOriginalInactivityCallbackExecutable)
- [ ] L-0537 Supersedes the prior inactivity callback when readiness activity extends the deadline and preserves the replacement deadline into the next hand. (GameLifecycleServiceTest#readinessActivitySupersedesOldInactivityCallbackAndNextHandKeepsReplacement)
- [ ] L-0538 Rejects a stale ready-timeout callback whose timer version was superseded even when the replacement countdown has the same deadline. (GameLifecycleServiceTest#startedReadyCallbackCannotExpireReplacementWithSameDeadline)
- [ ] L-0539 Ignores a previously captured auto-advance callback after a departure invalidates the scheduled task. (GameLifecycleServiceTest#departedAllInDuringAutoAdvanceMakesCapturedCallbackStale)
- [ ] L-0540 Serializes concurrent auto-advance outcome updates under the room lock so only one timer registration occurs. (GameLifecycleServiceTest#concurrentAutoAdvanceSchedulingSerializesUpdatesOnRoomLock)
- ~~L-0541 Lists active scheduled timer descriptors from a game with matching deadlines, hand number, and timer versions. (GameTaskSchedulerTest#listActiveTimers_CapturesAllScheduledTasks)~~ plumbing
- [ ] L-0542 Ignores timer registration when the game is missing or the hand number, timer version, or deadline is stale. (GameTaskSchedulerTest#registerTimer_IgnoresNullGameAndMismatchedTokens)
- ~~L-0543 Schedules a valid timer token with Spring TaskScheduler and forwards exact tokens to GameLifecycleService when fired. (GameTaskSchedulerTest#registerTimer_ValidTokens_SchedulesAndInvokesLifecycle)~~ plumbing
- [ ] L-0544 Opens the ready countdown immediately when display delay is zero, schedules READY_OPEN when positive, and rejects negative scheduling delays. (GameTaskSchedulerTest#scheduleReadyCountdownOpen_DelaySemantics)
- [ ] L-0545 Records and schedules turn, auto-advance, and cleanup timers while skipping missing games or games paused for a disconnected survivor. (GameTaskSchedulerTest#schedulingHelpers_RespectPausedForDisconnectedSurvivorAndMissingGames)
- [ ] L-0546 Extends the room inactivity deadline and schedules the abandonment callback when the game is active, and no-ops once the game is over. (GameTaskSchedulerTest#resetGameInactivity_ExtendsDeadlineAndRegistersCallback)
- [ ] L-0547 Clears the recorded task deadline on the game and cancels the runtime scheduled future. (GameTaskSchedulerTest#cancelTask_ClearsDeadlineAndCancelsRuntimeTimer)
- [ ] L-0548 Claims a matching timer token once, rejects null or stale tokens, and cancels non-cleanup timers on game over while allowing cleanup timers to be claimed. (GameTaskSchedulerTest#claimTimer_ValidatesTokensAndCancelsOnGameOver)
- ~~L-0549 Registers a runtime timer at the target instant, executes the callback, and clears registration afterward. (GameTimerRegistryTest#schedule_Success_RegistersAndExecutes)~~ plumbing
- [ ] L-0550 Clamps a past-due timer deadline to the current clock instant when scheduling. (GameTimerRegistryTest#schedule_PastDeadline_ClampsDelayToZero)
- [ ] L-0551 Cancels the previous future when replacing a scheduled task in the same slot and ignores the superseded callback. (GameTimerRegistryTest#schedule_ReplacesAndCancelsPreviousTask)
- [ ] L-0552 Catches exceptions thrown by a scheduled callback and removes the timer registration safely. (GameTimerRegistryTest#schedule_CallbackThrows_CleansRegistration)
- [ ] L-0553 Preserves a newly scheduled replacement inactivity timer when the prior callback completes synchronously inside schedule. (GameTimerRegistryTest#immediateInactivityCompletionDoesNotRemoveReplacement)
- [ ] L-0554 Cancels the returned inactivity future immediately if cancellation raced before future attachment completed. (GameTimerRegistryTest#cancellingInactivityBeforeFutureAttachmentCancelsReturnedFuture)
- [ ] L-0555 Leaves no active inactivity registration if the underlying scheduler returns null or throws. (GameTimerRegistryTest#failedInactivitySchedulingLeavesNoRunnableRegistration)
- ~~L-0556 Ignores inactivity scheduling and cancellation requests with a null game ID or null deadline. (GameTimerRegistryTest#missingGameIdOrDeadlineDoesNotScheduleInactivity)~~ plumbing
- ~~L-0557 Cancels a single registered timer future once and removes it from tracking. (GameTimerRegistryTest#cancelTask_CancelsAndRemoves)~~ plumbing
- [ ] L-0558 Cancels only hand-progression timers while preserving inactivity, game-end, and cleanup timers. (GameTimerRegistryTest#cancellingProgressionPreservesInactivityAndGameEndRegistrations)
- [ ] L-0559 Retains or cancels the cleanup timer according to the keepCleanup flag when cancelling all timers for a game. (GameTimerRegistryTest#cancelAllForGame_CancelsCorrectTasks)
- [ ] L-0560 Rejects marking ready with GAME_EXPIRED once the room inactivity deadline has elapsed without abandoning the game. (HandProgressionServiceTest#markPlayerReady_ExpiredInactivity_ThrowsWithoutAbandoning)
- [ ] L-0561 Ignores a stale turn-timeout callback firing during a later turn or later hand without affecting the game. (LifecycleCoordinationIT#staleTurnCallbackDuringNewTurnOrHandIsNoOp)
- [ ] L-0562 Linearizes a turn timeout racing with a player action and state reads under the room lock while preserving monotonic revision and chip conservation. (LifecycleCoordinationIT#timerRacesWithActionsAndReadsPreserveInvariants)
- [ ] L-0563 Ignores stale inactivity callbacks after player activity renews the deadline and abandons the game only when the matching deadline expires. (LifecycleCoordinationIT#staleInactivityCallbackIsNoOpUntilMatchingDeadlineExpires)
- [ ] L-0564 Acquires the room lock when the lobby inactivity callback fires past the deadline and closes the expired lobby. (LobbyInactivitySchedulerTest#givenExpiredLobbyAndNoRoomLock_whenCallbackRuns_thenLocksAndClosesLobby)
- [ ] L-0565 Leaves the lobby open and releases the room lock when the lobby inactivity callback fires before the deadline. (LobbyInactivitySchedulerTest#givenActiveLobby_whenCallbackRunsEarly_thenNothingIsClosed)
- [ ] L-0566 Completes safely without closing anything when the lobby inactivity callback runs for an already destroyed room. (LobbyInactivitySchedulerTest#givenDestroyedRoom_whenCallbackRuns_thenNoCloseAndNoError)
- [ ] L-0567 Rejects an action attempted after game inactivity expiry with GAME_EXPIRED without abandoning the game or mutating chips. (PlayerActionServiceTest#processPlayerAction_WhenGameInactivityExpired_ThrowsGameExpiredWithoutAbandoning)
- [ ] L-0568 Rejects an action attempted at or after the turn timeout deadline with TURN_EXPIRED. (PlayerActionServiceTest#processPlayerAction_WhenTurnDeadlineExpired_ThrowsTurnExpired)
- [ ] L-0569 Refuses an invalid CHECK when a call is owed with CHECK_NOT_AVAILABLE while keeping the turn timeout scheduled. (PlayerActionServiceTest#processPlayerAction_InvalidCheckWhenCallOwed_ShouldKeepTurnTimeoutScheduled)
- [ ] L-0570 Cancels the turn timeout timer and resets the game inactivity timer when a valid player action succeeds. (PlayerActionServiceTest#processPlayerAction_ValidAction_CancelsTurnTimeoutAndResetsInactivity)
- [ ] L-0571 Removes the current actor on turn timeout or abandons the game if the room inactivity deadline has already expired. (PlayerDepartureHandlerTest#handleTurnTimeout_RemovesCurrentPlayerOrAbandonsIfInactivityExpired)
- [ ] L-0572 Rejects getRoomData on an expired lobby with ResourceNotFoundException without closing or evicting the room. (RoomServiceTest#givenExpiredLobby_whenGetRoomData_thenThrowNotFoundWithoutSideEffects)
- [ ] L-0573 Rejects joining an expired lobby without evicting the room during pure lookup or join checks. (RoomServiceTest#pureLookupDoesNotCloseExpiredRoomWithoutExplicitExpirationCoordination)
- [ ] L-0574 Closes an expired lobby and removes its room and name index entries when explicit expiration runs while leaving unexpired lobbies open. (RoomServiceTest#explicitExpirationCoordinatesUnderRoomCoordinatorAndClosesExpiredLobby)
- [ ] L-0575 Closes the lobby, announces INACTIVITY closure on the room topic, and destroys the room when the lobby inactivity timer fires after the deadline. (RoomServiceTest#givenExpiredLobby_whenTimerFires_thenRoomIsClosedAndAnnounced)
- [ ] L-0576 Extends the lobby inactivity deadline on join so an earlier timer firing at the old deadline leaves the lobby open until the new deadline passes. (RoomServiceTest#givenJoinAfterScheduling_whenOriginalTimerFiresAtOldDeadline_thenLobbyStaysOpen)

## Disconnect and reconnect

- [ ] L-0577 Pausing for a sole disconnected survivor marks leavers out, holds the ready gate waiting without ending the game, keeps cleanup, and concludes when cleared. (GameTest#pauseForDisconnectedSurvivor_MarksLeaversOutHoldsGameAndKeepsCleanup)
- [ ] L-0578 Room tracks each player's connected status and absence deadline, clearing the deadline on connect and clearing both on removal. (RoomTest#connectionState_TracksAbsenceDeadlineAndConnectedState)
- [ ] L-0579 Disconnecting sets a player to DISCONNECTED and reconnecting restores ACTIVE status, clears the disconnect deadline, resumes broadcasts, and allows acting to reach the flop. (PlayerReconnectE2E#givenActiveGame_whenPlayerDisconnectsAndReconnects_thenBroadcastsResumeAndPlayerCanAct)
- [ ] L-0580 An eliminated spectator who disconnects via WebSocket is removed from the room and game after the disconnect grace period expires. (TimingAndInactivityIT#eliminatedSpectatorDisconnectedViaWebSocketIsRemovedAfterGracePeriod)
- ~~L-0581 Concurrent session reconnect and room destruction cleanup complete without lock-order deadlock. (WebSocketEventListenerTest#reconnectAndRoomDestructionCompleteWithoutOppositeLockAcquisition)~~ plumbing
- [ ] L-0582 WebSocket connect marks a player reconnected even when no pending runtime disconnect grace timer exists. (WebSocketEventListenerTest#connectReconcilesRecoveredDisconnectedPlayerEvenWithoutPendingRuntimeFuture)
- ~~L-0583 WebSocket disconnect for an unregistered session ID is ignored without scheduling a grace timer. (WebSocketEventListenerTest#disconnectWithoutPrecedingRegisteredSessionIsIgnored)~~ plumbing
- [ ] L-0584 Disconnecting one of a player's multiple WebSocket sessions does not mark them disconnected or start the grace timer. (WebSocketEventListenerTest#disconnectOneOfMultipleSessionsDoesNotScheduleGraceTimer)
- [ ] L-0585 Disconnecting a player's last WebSocket session marks them disconnected and schedules grace eviction at the exact deadline. (WebSocketEventListenerTest#disconnectLastSocketSchedulesGraceTimerWithExactInstant)
- ~~L-0586 Duplicate connect events for the same session ID are idempotent and tracked as a single active session. (WebSocketEventListenerTest#duplicateConnectIsIdempotent)~~ plumbing
- ~~L-0587 WebSocket disconnect carrying a mismatched principal for an active session is ignored. (WebSocketEventListenerTest#disconnectWithSessionOwnershipMismatchIsIgnored)~~ plumbing
- [ ] L-0588 Reconnecting cancels any pending disconnect grace timer and prevents an obsolete grace callback from removing the player. (WebSocketEventListenerTest#obsoleteGraceCallbackCannotRemoveReconnectedPlayer)
- [ ] L-0589 If reconnect state persistence fails during connect, the session stays unregistered and the pending grace eviction still runs. (WebSocketEventListenerTest#connectFailureInMarkPlayerReconnectedDoesNotRegisterActiveSessionAndAllowsGraceEviction)
- ~~L-0590 If disconnect state persistence fails, the disconnect grace eviction timer is still scheduled and runs at expiry. (WebSocketEventListenerTest#disconnectSchedulesCleanupEvenIfMarkPlayerDisconnectedThrows)~~ plumbing
- [ ] L-0591 Registering a new room member schedules an initial connection grace timer that removes them if they never connect. (WebSocketEventListenerTest#registerInitialConnection_SchedulesGraceTimerWithAcceptanceDeadline)
- ~~L-0592 Initial connection grace registration does not schedule a timer if the player is already connected. (WebSocketEventListenerTest#registerInitialConnection_PlayerAlreadyConnected_DoesNotScheduleTimer)~~ implied
- ~~L-0593 Initial connection registration ignores stale membership IDs and preserves an already-pending disconnect timer. (WebSocketEventListenerTest#registerInitialConnection_StaleMembershipOrExistingPendingDisconnect_IsNoOp)~~ implied
- [ ] L-0594 WebSocket disconnect updates the room presence flag to false and records the absence deadline under the room lock. (WebSocketEventListenerTest#disconnectSetsRoomPlayerConnectedFalseAndAbsenceDeadlineUnderRoomLock)
- ~~L-0595 Disconnect grace cleanup cleans up WebSocket rate-limit state and skips player removal when the room and game no longer exist. (WebSocketEventListenerTest#cleanupDisconnectedUser_WhenPlayerNotInRoomNorGame_SkipsRemoval)~~ plumbing
- [ ] L-0596 When a replacement session connects before the old socket disconnects, closing the old socket preserves presence without a grace timer. (WebSocketEventListenerTest#reconnectWinsLockDisconnectSkipsGraceTimerAndPreservesPresence)
- ~~L-0597 When a replacement session connects after disconnect scheduled a grace timer, the timer is cancelled and eviction is prevented. (WebSocketEventListenerTest#disconnectWinsLockReconnectCancelsTimerAndPreventsEviction)~~ duplicate
- ~~L-0598 Concurrent disconnect of an old session and connect of a replacement session preserve presence without deadlock. (WebSocketEventListenerTest#concurrentReconnectAndDisconnectPreservesPresenceWithoutDeadlock)~~ plumbing
- ~~L-0599 Session registration permits reentrant same-room lock coordination while rejecting nested cross-room operations. (WebSocketEventListenerTest#roomCoordinatorReentrancyAndCrossRoomRejectionWithinSessionOperations)~~ plumbing
- ~~L-0600 Cancelling pending room disconnects requires holding the room lock and cancels timers only for the matching room. (WebSocketEventListenerTest#cancelRoomPendingDisconnectsRequiresRoomLockAndCancelsOnlyMatchingRoom)~~ plumbing
- ~~L-0601 STOMP subscribe and unsubscribe event listeners handle both authenticated and anonymous principals without error. (WebSocketEventListenerTest#subscribeAndUnsubscribeEventsHandleAuthenticatedAndAnonymousPrincipals)~~ plumbing
- ~~L-0602 RoomMemberRegistered event listener schedules the initial connection grace timer for the registered member. (WebSocketEventListenerTest#onRoomMemberRegisteredAdapterStartsInitialGraceTimer)~~ plumbing
- ~~L-0603 Cleanup scheduling drops tasks without throwing if the task scheduler rejects execution during shutdown. (WebSocketEventListenerTest#scheduleCleanupDropsTaskWhenSchedulerRejects)~~ plumbing
- ~~L-0604 A reconnect racing with grace timer scheduling cancels the returned future immediately upon attachment and prevents eviction. (WebSocketEventListenerTest#lateCancelRaceBeforeFutureAttachCancelsReturnedFutureAndPreventsEviction)~~ plumbing
- [ ] L-0605 Disconnect grace expiry waits until the exact deadline millisecond before cleaning up rate-limit state and removing the disconnected player. (WebSocketEventListenerTest#graceExpiryRemovesDisconnectedPlayerWithMembershipAndDeadline)
- [ ] L-0606 Carries over lobby disconnect state and absence deadlines into the started game and marks the room started before broadcasting. (GameLifecycleServiceTest#createGameFromRoom_ReconcilesAbsentSeatAndMarksStartedBeforeBroadcast)
- [ ] L-0607 Ignores a stale disconnect grace callback after the player reconnects or disconnects again with a renewed deadline, and removes them only on the matching deadline. (LifecycleCoordinationIT#staleDisconnectGraceExpiryAfterReconnectOrRenewalIsNoOp)
- [ ] L-0608 Rejects an action by a disconnected current player with DISCONNECTED and leaves the pot unchanged. (PlayerActionServiceTest#processPlayerAction_WhenCurrentPlayerDisconnected_ShouldThrowSecurityException)
- [ ] L-0609 Cleans up the settled showdown game, room, and all scheduled tasks when the paused disconnected survivor's grace period expires. (PlayerDepartureHandlerTest#pausedForDisconnectedSurvivorExpiryCleansSettledShowdownRoomGameAndTasks)
- [ ] L-0610 Preserves out-player rows across repeated departures and prevents spectator departure from advancing a paused game until grace expires. (PlayerDepartureHandlerTest#pausedForDisconnectedSurvivorRetriesPreserveOutRowsAndSpectatorDepartureDoesNotAdvanceGame)
- [ ] L-0611 Ignores stale progression callbacks while paused for a disconnected survivor and settles the forfeit victory once on reconnect. (PlayerDepartureHandlerTest#pausedForDisconnectedSurvivorInvalidatesCapturedProgressionCallbacksAndReconnectSettlesOnce)
- [ ] L-0612 Updates disconnect flags, deadline, and public broadcast on disconnect and reconnect, and suppresses broadcasts on reconnect after game over. (PlayerDepartureHandlerTest#markPlayerDisconnected_AndReconnected_UpdateFlagsAndBroadcast)
- [ ] L-0613 Preserves the TURN_TIMEOUT forfeit reason and forfeiting player when a paused game settles upon the disconnected survivor's reconnect. (PlayerDepartureHandlerTest#pausedForDisconnectedSurvivorPreservesTurnTimeoutForfeitReasonAndPlayersOnReconnect)
- [ ] L-0614 Evicts expired disconnected players across active games, lobby hosts, lobby guests, busted players, and room-only spectators. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_ValidExpiryPaths_DepartAsExpected)
- [ ] L-0615 Ignores premature or reconnected grace callbacks and removes a busted spectator from both room and game only when room grace expires. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_OutPlayerDisconnectedOnRoomOnly_RespectsRoomGraceAndRemovesOnExpiry)
- [ ] L-0616 Ignores disconnect-grace expiry calls in lobbies or with null arguments, missing entities, obsolete memberships, reconnected players, or mismatched/future deadlines. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_NullAndLobbyNoOpGuards)
- [ ] L-0617 Preserves full room and game state when disconnect-grace callbacks arrive with obsolete memberships, mismatched/null/future deadlines, or reconnected players. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_ActiveGameNoOpGuardsPreserveFullSnapshot)
- [ ] L-0618 Preserves all room members and frozen game rosters against disconnect-grace callbacks once the game is finished. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_FinishedGameNoOpsAndExpirations)
- [ ] L-0619 Finalizes a settled game where only one contender remains with chips when a disconnected busted player's grace expires. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_SettledGameDecided_FinalizesGame)
- [ ] L-0620 Ignores disconnect-grace expiry for an abandoned pre-flop game during its cleanup window without settling or removing room members. (PlayerDepartureHandlerTest#removeDisconnectedPlayer_PreFlopAbandonedDuringCleanupWindow_NoOpsAndKeepsRoomMembers)

## Departure, host transfer, forfeit and claim-win

- [ ] L-0621 When a departure leaves only one non-folded contender, advancing immediately settles the hand and awards the pot to that survivor. (GameTest#departureLeavingOneContenderSettlesHandWithoutAnotherAction)
- [ ] L-0622 Removing the dealer, blinds, or current player updates active players, preserves or advances turn appropriately, and rotates the next dealer. (GameTest#keyPositionRemovalsPreserveOrAdvanceTurnAccurately)
- [ ] L-0623 Removing a blind mid-hand preserves blind anchor IDs and current actor, and removing a tail-seat actor wraps past eliminated players. (GameTest#midHandBlindDeparturesPreserveBlindIdsAndTailDepartureSkipsWrappedOutPlayer)
- [ ] L-0624 Removing the current player skips folded, all-in, and out successors, wraps from the tail seat, and keeps a valid player when none can act. (GameTest#removalWhenSuccessorFoldedAllInAtTailOrNonActionable)
- [ ] L-0625 Repeatedly removing players from front, back, or current turn preserves valid dealer and current-player invariants until empty. (GameTest#rapidSequentialRemovalsForwardReverseAndCurrentMaintainBounds)
- [ ] L-0626 Removing all players in arbitrary random orders maintains valid dealer anchors and active current-player references after every removal. (GameTest#rapidRemoval_FuzzRandomPermutations)
- [ ] L-0627 Dropping from three players to two moves to heads-up dealer/blind rules next hand, and dropping to one ends the game on reset. (GameTest#threeToTwoTransitionAndSingleSurvivorResetToGameOver)
- [ ] L-0628 Departed dealer and blind anchors stay intact for street progression and clockwise button rotation, and removal advances turn or street when complete. (GameTest#departedAnchorsAndRemovalProgressionThroughStreets)
- [ ] L-0629 Turn rotation skips any seated opponent marked out mid-hand. (GameTest#turnRotationSkipsOpponentMarkedOutMidHand)
- [ ] L-0630 Advancing turns after all active players have been removed fails with an error. (GameTest#advanceAfterPlayerRemovalThrowsWhenNoActivePlayersRemain)
- [ ] L-0631 Claiming a disconnect win is permitted only for the sole connected contender when at least one disconnected contender remains. (GameTest#disconnectClaimRequiresSoleConnectedContenderWithDisconnectedOpponent)
- [ ] L-0632 Claim-win eligibility stops once the game is over or settled with one chip holder, while remaining open during an unsettled showdown. (GameTest#findClaimWinPlayerStopsWhenGameOverOrSettledAndDecided)
- ~~L-0633 Marking a player out sets their out status to true. (PlayerTest#testSetIsOut)~~ plumbing
- [ ] L-0634 Updating the room host succeeds for valid names and rejects null or blank names. (RoomTest#setHostName_UpdatesHostAndRejectsNullOrBlank)
- [ ] L-0635 When the dealer departs mid-hand, small and big blinds resolve clockwise from the dealer's original seat among remaining active players. (TableSeatingTest#deriveBlinds_DepartedDealerInHandSeatOrder_AssignsClockwiseActiveSeats)
- [ ] L-0636 When the current actor departed or is unresolvable, turn advancement advances to the next actionable seat without skipping seat zero. (TableSeatingTest#nextPlayer_DepartedOrUnresolvableCurrentId_DoesNotSkipActionableSeatZero)
- [ ] L-0637 Removing a player updates the current turn to the next actionable player while keeping dealer and blind anchors intact until hand end. (TableSeatingTest#removePlayer_ReconcilesCurrentActorDealerAnchorAndBlindIdsWithoutMutatingLists)
- [ ] L-0638 Turn advancement and departure turn reconciliation both skip players already marked out. (TableSeatingTest#nextPlayer_AndRemovePlayer_SkipOutPlayers)
- [ ] L-0639 Removing a player down to two remaining players without stored blind IDs derives heads-up blinds accurately. (TableSeatingTest#removePlayer_WithNullBlindIds_DerivesExactHeadsUpBlindsWithinActivePlayers)
- [ ] L-0640 Mid-hand departures of the dealer, small blind, or big blind preserve seat anchors and keep the turn on the active player. (TableSeatingTest#removePlayer_MidHandDealerAndBlindDepartures_PreserveIdsAndCurrentActor)
- [ ] L-0641 When the last-seat current actor departs and seat zero is out, the turn wraps to the first actionable seat. (TableSeatingTest#removePlayer_CurrentActorAtTailDepartsWhenSeatZeroIsOut_WrapsToFirstActionable)
- ~~L-0642 Validates membership, delegates claim-win under the room lock, and returns the forfeit final game state. (GameControllerIT#claimWin_RemainingPlayer_ReturnsFinalGameStateWithWinner)~~ plumbing
- ~~L-0643 Leaving a room validates membership, removes the player under the room lock, and returns HTTP 204. (RoomControllerIT#leaveRoom_ValidMember_RemovesPlayerAndReturnsNoContent)~~ plumbing
- [ ] L-0644 When a non-current player leaves a three-player game, they are removed and the remaining two players can keep acting to finish the hand. (GameplayLifecycleE2E#givenThreePlayerGame_whenNonCurrentPlayerLeaves_thenRemainingPlayersCanStillAct)
- [ ] L-0645 When all opponents are disconnected, the remaining player can claim a forfeit win, read the game review, and the room is then destroyed. (GameplayLifecycleE2E#givenDisconnectedOpponents_whenClaimWin_thenReturnFinalResultAndCleanupRoom)
- [ ] L-0646 Claiming a win is rejected with 403 Forbidden and the game stays active after a disconnected opponent reconnects. (GameplayLifecycleE2E#givenReconnectedOpponent_whenClaimWin_thenReturnForbiddenAndKeepGameRunning)
- [ ] L-0647 When a non-host player leaves a lobby, the room stays open and pushes an updated single-host player list. (RoomLobbyE2E#givenNonHostLeaves_whenLeaveRoom_thenRoomRemainsAvailable)
- [ ] L-0648 When the host leaves a lobby, the room closes with closedReason HOST_LEFT and subsequent room lookups return 404 Not Found. (RoomLobbyE2E#givenHostLeaves_whenLeaveRoom_thenRoomIsClosed)
- [ ] L-0649 Host departure closes a lobby immediately so subsequent room lookups return 404. (TimingAndInactivityIT#hostLeaveClosesLobbyImmediately)
- [ ] L-0650 Marks forfeited players out, records and broadcasts the forfeit win with reason and player list, marks the room finished, and schedules cleanup. (GameCompletionHandlerTest#handleGameEndWithForfeits_MarksForfeitedPlayersAndBroadcastsForfeit)
- [ ] L-0651 Settles a forfeit victory via claim-win when all opponents are disconnected and destroys the game and room when the cleanup timer executes. (GameLifecycleServiceTest#claimWin_AndCleanupExecution_WorkThroughServiceBoundary)
- [ ] L-0652 Preserves total chip conservation and monotonic stateRevision when a player departure races with state reads and ready commands. (LifecycleCoordinationIT#commandsRacingWithDeparturePreserveChipsAndStateRevision)
- [ ] L-0653 Linearizes a heads-up departure with concurrent state reads so game review reports the forfeit win with conserved chips and live reads either succeed consistently or return 404. (LifecycleCoordinationIT#commandsRacingWithGameCompletionPreserveSettlementAndChips)
- [ ] L-0654 Ignores player removal calls for missing rooms, nonexistent players, null lists, or empty lists without modifying room membership. (PlayerDepartureHandlerTest#removePlayers_IdempotentOnMissingOrNullArguments)
- [ ] L-0655 Ends the game as a forfeit victory and broadcasts the final result when departure leaves only one contender. (PlayerDepartureHandlerTest#removePlayers_OneContenderRemains_EndsGame)
- [ ] L-0656 Preserves the game and disconnected survivor's grace window without ending or destroying the room when the last connected player leaves. (PlayerDepartureHandlerTest#removePlayers_WhenLastConnectedPlayerLeaves_PreservesDisconnectedPlayerGrace)
- [ ] L-0657 Continues an active multi-player game with a valid current actor and broadcasts the updated roster when a player leaves. (PlayerDepartureHandlerTest#removePlayers_WithMultiplePlayers_ShouldContinueGameAndKeepTurnIndexSafe)
- [ ] L-0658 Settles the showdown and opens the ready countdown gate in the same call when departure closes river betting. (PlayerDepartureHandlerTest#removePlayers_DepartureEndsRiverBetting_OpensReadyGateInSameCallWithoutRoundEndDelay)
- [ ] L-0659 Cleans up the active game without broadcasting when the room is missing or disappears mid-departure. (PlayerDepartureHandlerTest#removePlayers_WhenRoomMissingOrDestroyedMidFlow_CleansUpWithoutBroadcast)
- [ ] L-0660 Awards tournament victory to a connected zero-chip unsettled contender when their last opponent leaves. (PlayerDepartureHandlerTest#removePlayers_ConnectedZeroChipUnsettledContenderCanRemainTournamentWinner)
- [ ] L-0661 Destroys a lobby on host departure, supports batch departures, transfers host in active games, and freezes finished game rosters on removal. (PlayerDepartureHandlerTest#removePlayers_LobbyAndActiveHostTransferAndBatchAndFinishedGameFreeze)
- [ ] L-0662 Removes a member from an already-abandoned pre-flop game during cleanup without settling the pot or evaluating hands. (PlayerDepartureHandlerTest#removePlayers_PreFlopAbandonedDuringCleanupWindow_DetachesWithoutSettling)
- [ ] L-0663 Transfers host on departure by priority of connected contender, zero-chip unsettled contender, disconnected contender, and join-order fallback. (PlayerDepartureHandlerTest#removePlayers_HostSuccessionPriorityOrder)
- [ ] L-0664 Allows the sole connected player to claim a forfeit win idempotently while rejecting non-members. (PlayerDepartureHandlerTest#claimWin_DisconnectedOpponents_EndsGameAndIsIdempotent)
- [ ] L-0665 Rejects claim-win when another opponent is connected or when the game was abandoned due to inactivity. (PlayerDepartureHandlerTest#claimWin_ConnectedOpponentOrAbandonedGame_ThrowsExpectedException)
- [ ] L-0666 Settles the committed pot once to the surviving winner across leave, claim-win, and grace-expiry forfeit endings. (PlayerDepartureHandlerTest#leaveClaimAndGraceExpirySettleCommittedLargePotOnceThroughFinalSummary)
- [ ] L-0667 Records the exact forfeit reason and forfeiting player in the game-end result and review across leave, claim-win, grace expiry, and turn timeout. (PlayerDepartureHandlerTest#headsUpForfeitsNameTheReasonAndThePlayerWhoForfeited)
- [ ] L-0668 Linearizes concurrent non-current departure and current-player fold under the room lock while keeping player count and turn pointer valid. (PlayerDepartureHandlerTest#removePlayers_ConcurrentWithPlayerAction_NonCurrentDisconnect_PreservesTurnIndex)
- [ ] L-0669 Serializes concurrent departures of two non-acting players so both are cleanly removed. (PlayerDepartureHandlerTest#concurrentDeparturesRemoveBothNonActingPlayers)
- [ ] L-0670 Linearizes concurrent departures down to one survivor so the game ends once with a single game-end broadcast and scheduled cleanup. (PlayerDepartureHandlerTest#removePlayers_DuringGameEnd_LinearizesSingleSurvivorAndPublishesOnce)
- [ ] L-0671 Completes concurrent game-end settlement and player departure without deadlocking and leaves both game and room marked finished. (PlayerDepartureHandlerTest#gameCompletion_ConcurrentWithPlayerLeave_DoesNotDeadlock)
- [ ] L-0672 Serializes game start racing with guest or host leave and concurrent host/successor departures while preserving host and membership invariants. (PlayerDepartureHandlerTest#raceStartWithGuestOrHostLeave_AndConcurrentHostSuccessorDepartures)
- [ ] L-0673 Destroys the lobby room and broadcasts closure when the host leaves. (RoomServiceTest#givenHostLeavesLobby_whenLeaveRoom_thenRoomIsDestroyed)
- [ ] L-0674 Transfers host status to the designated successor in room state and RoomDataResponse when the host leaves an active room. (RoomServiceTest#givenHostLeavesActiveRoom_whenRemoveMembers_thenHostTransfersToSuccessor)
- [ ] L-0675 Keeps a finished room registered while clearing its player list and broadcasting HOST_LEFT closure when the last members leave. (RoomServiceTest#givenFinishedRoom_whenLastMembersRemoved_thenRoomContainerIsPreserved)
- [ ] L-0676 Destroys an unfinished room and broadcasts HOST_LEFT closure when the last members leave. (RoomServiceTest#givenUnfinishedRoom_whenLastMembersRemoved_thenRoomIsDestroyed)
- [ ] L-0677 Rejects leave requests for a missing room with a not-found error. (RoomServiceTest#givenMissingRoom_whenLeaveRoom_thenThrowResourceNotFoundException)
- ~~L-0678 Publishes RoomMembershipEnded with the leaving member's exact membership ID when removeMembers removes a player. (RoomServiceTest#removeMembers_PublishesMembershipEnded)~~ plumbing

## Game end and review

- [ ] L-0679 Starting a new hand eliminates zero-chip players from active play and ends the game when only one player remains. (GameTest#testResetForNewHandEliminatesZeroChipPlayersAndEndsGameWhenOneRemains)
- ~~L-0680 Marking a game over ends play and winner resolution picks the highest-chip non-eliminated player. (GameTest#testMarkGameOverAndResolveWinnerByChipCountAndIndexTiebreak)~~ implied
- [ ] L-0681 Settling game end awards any unsettled pot or carry-over remainder to the resolved winner once and stays idempotent. (GameTest#settleGameEndAwardsUnsettledPotAndCarryOverIdempotently)
- [ ] L-0682 Contender eligibility excludes eliminated players at all times and excludes zero-chip players once showdown has settled. (GameTest#isContenderRespectsOutStatusAndSettledZeroChipExclusion)
- [ ] L-0683 A game is decided when zero or one non-eliminated player holds chips and undecided when two or more hold chips. (GameTest#isGameDecidedEvaluatesRemainingChipHolders)
- [ ] L-0684 Winner resolution selects an eligible preferred winner if specified, otherwise the non-eliminated chip leader breaking ties by earliest seat. (GameTest#resolveWinnerSelectsEligiblePreferredWinnerOrChipLeader)
- [ ] L-0685 Winner resolution fails when the roster is empty or every player is eliminated. (GameTest#resolveWinnerThrowsWhenAllOutOrEmptyRoster)
- [ ] L-0686 Winner resolution fails when the preferred winner is eliminated, off-roster, or the roster is empty. (GameTest#resolveWinnerThrowsWhenPreferredWinnerIsOutOrOffRoster)
- ~~L-0687 Maps ConflictException to HTTP 409 ProblemDetail with its detail message. (ControllerExceptionHandlerTest#conflict_Returns409)~~ plumbing
- ~~L-0688 Validates membership, delegates finished game review under the room lock, and returns the final game state. (GameControllerIT#getGameReview_FinishedGame_ReturnsFinalGameStateWithWinner)~~ plumbing
- [ ] L-0689 Returns HTTP 409 Conflict when requesting a game review before the game has finished. (GameControllerIT#getGameReview_GameNotFinished_ReturnsConflict)
- [ ] L-0690 Returns HTTP 404 Not Found when requesting a game review for an absent or expired game. (GameControllerIT#getGameReview_AbsentOrExpiredGame_ReturnsNotFound)
- [ ] L-0691 Returns HTTP 403 Forbidden when requesting a game review for a player not in the finished roster. (GameControllerIT#getGameReview_PlayerNotInFinishedGameRoster_ReturnsForbidden)
- [ ] L-0692 When one player leaves a two-player game leaving a single survivor, the game ends and the room is destroyed. (GameplayLifecycleE2E#givenOnePlayerRemaining_whenGameEnds_thenRoomIsDestroyed)
- [ ] L-0693 Inactivity abandonment preserves prior hand payouts, leaves the active pot unawarded, hides hole cards, and schedules cleanup. (TimingAndInactivityIT#abandonmentPreservesCompletedPayoutsLeavesPotUnawardedHidesCards)
- [ ] L-0694 A player disconnected before game over remains a room member after grace expiry post-game-over and can still fetch game review. (TimingAndInactivityIT#disconnectedPlayerRemainsRoomMemberAfterGraceExpiresPostGameOverAndGetsReview)
- [ ] L-0695 Handles a missing game as a no-op and rejects an empty player roster when ending a game without broadcasting or scheduling cleanup. (GameCompletionHandlerTest#handleGameEnd_MissingNoOpsAndEmptyRosterThrows)
- [ ] L-0696 Skips game end settlement while paused for a disconnected survivor or already finally settled, and settles once when unpaused. (GameCompletionHandlerTest#handleGameEnd_PausedForDisconnectedSurvivorOrAlreadySettled_NoOps)
- [ ] L-0697 Selects the player holding chips as the winner at game end, broadcasts the final result, marks the room finished, and schedules cleanup. (GameCompletionHandlerTest#handleGameEnd_HeadsUpAllIn_ShouldPickWinnerWithChips)
- [ ] L-0698 Awards any remaining carry-over pot to the game winner once in the final game-end broadcast and ignores repeated game-end calls. (GameCompletionHandlerTest#finalCarryOver_FlowsIntoFrozenGameEndDtoOnce)
- [ ] L-0699 Clears progression tasks when abandoning a game for inactivity, marks the game over, broadcasts the abandonment result once, and is idempotent. (GameCompletionHandlerTest#abandonGameDueToInactivity_ClearsProgressionAndIsIdempotent)
- [ ] L-0700 Skips final showdown and pot settlement if a pre-flop game has already been abandoned due to inactivity. (GameCompletionHandlerTest#handleGameEnd_WhenPreFlopGameAlreadyAbandoned_NoOpsWithoutShowdown)
- [ ] L-0701 Enforces game review access by returning 409 before completion, 200 to current and departed game roster members, 403 to outsiders, and 404 when expired or missing. (GameCompletionHandlerTest#getGameReview_AuthorizationAndStatusRules)
- [ ] L-0702 Rejects a game review request with an internal error if the game is marked over without a recorded final result. (GameCompletionHandlerTest#getGameReview_WhenGameOverAndResultNull_ThrowsIllegalStateException)
- ~~L-0703 Cancels timers, removes the active game from the registry, and destroys the room when deleting a game and room. (GameCompletionHandlerTest#deleteGameAndRoom_CleansRegistryAndDestroysRoom)~~ plumbing
- [ ] L-0704 Cleans up an abandoned game and cancels its cleanup timer only once both contenders and room members are empty. (GameCompletionHandlerTest#cleanupAbandonedGameIfRoomEmpty_RespectsContendersAndRoomMembership)
- [ ] L-0705 Increments state revision when building the game-end response and publishes the winner and chip count to the public channel. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_AndSendGameEnd_ShouldPublishWinnerInfo)
- [ ] L-0706 Includes the winner's name and win phrasing in the game-end summary message. (GameStateServiceTest#buildGameEndResponse_MessageShouldContainWinnerName)
- ~~L-0707 Rejects null game or winner when building game-end responses and ignores sending a null game-end payload. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_WithNullGameOrWinner_ThrowsNullPointerException)~~ plumbing
- [ ] L-0708 Transfers carry-over pot into the winner's final stack once with a zeroed pot in the game-end view even across repeated settlement calls. (GameStateServiceTest#finalDtoCapturesCarryOverOnceWithWinnerStack1010AndEmptyPot)
- [ ] L-0709 Preserves the game's configured maxPlayers capacity and server timestamp in game-end responses. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_PreservesMaxPlayersFromGame)
- [ ] L-0710 Keeps stateRevision unchanged during read-only game-end projection while advancing it when recording game end. (GameStateServiceTest#buildGameEndResponse_DoesNotIncrementStateRevision_WhileRecordGameEndDoes)
- [ ] L-0711 Builds INACTIVITY abandonment responses with no winner and increments stateRevision only when recording abandonment. (GameStateServiceTest#advanceRevisionAndBuildAbandonment_AndBuildAbandonmentResponse_IncrementRevisionOnlyOnRecord)
- [ ] L-0712 Builds a contested game-end response with revealed in-hand cards, closed ready gate, and winner summary. (GameStateServiceTest#buildGameEndResponse_ContestedWin_RevealsInHandCardsAndClosesReadyGate)
- [ ] L-0713 Builds an abandonment response with no winner, hidden cards, closed ready gate, and INACTIVITY reason. (GameStateServiceTest#buildAbandonmentResponse_HasNoWinnerClosedGateAndInactivityReason)
- [ ] L-0714 Ignores a cleanup timer on an active game and removes both the game and room when cleanup fires after abandonment. (LifecycleCoordinationIT#cleanupTimerOnActiveGameIsNoOpAndRemovesAfterAbandonment)
- [ ] L-0715 Cleans up WebSocket rate-limit buckets on departure, ignores stale disconnect events for departed sessions, and leaves no game, room, or lock reservations after post-game cleanup. (LifecycleCoordinationIT#departuresAndCleanupLeaveNoBucketsGameRoomOrLocks)

## Views and privacy

- [ ] L-0716 Cards serialize to compact rank-and-suit codes such as 2C, 10D, JH, QS, KH, and AS. (CardTest#toJsonStringUsesCompactRankAndSuitCode)
- ~~L-0717 Card string formatting renders readable rank-of-suit labels. (CardTest#rendersReadableLabel)~~ plumbing
- [ ] L-0718 Room string formatting masks password presence and never exposes plaintext passwords or password hashes. (RoomTest#toString_ProtectsPasswordAndNeverExposesPlaintextOrHash)
- [ ] L-0719 Room creation request string formatting masks the raw password while indicating password presence. (CreateRoomRequestTest#toStringMasksRawPassword)
- [ ] L-0720 Join request string formatting masks the raw password while indicating password presence. (JoinRoomRequestTest#toStringMasksRawPassword)
- ~~L-0721 Truncates plain domain notice messages over 80 characters to 77 characters plus an ellipsis. (WebSocketExceptionHandlerTest#messageLongerThanEightyCharactersIsTruncated)~~ plumbing
- ~~L-0722 Delivers plain domain notice messages of exactly 80 characters without truncation. (WebSocketExceptionHandlerTest#messageOfExactlyEightyCharactersIsNotTruncated)~~ plumbing
- ~~L-0723 Validates membership and delegates fetching the live public game snapshot under the room lock. (GameControllerIT#getGameState_PlayerInLiveGame_ReturnsPublicSnapshot)~~ plumbing
- ~~L-0724 Validates membership and delegates fetching the live private player snapshot under the room lock. (GameControllerIT#getPrivateState_PlayerInLiveGame_ReturnsPrivateSnapshot)~~ plumbing
- [ ] L-0725 Returns HTTP 404 ProblemDetail when either live game state endpoint cannot find the game. (GameControllerIT#liveGameEndpoint_NotFound_ReturnsNotFound)
- [ ] L-0726 Public game state hides the deck and all hole cards while each player's private state exposes only their own two distinct hole cards and outsiders receive 403. (GameplayLifecycleE2E#givenStartedGame_whenPlayersAndOutsiderReadState_thenOnlyOwnHoleCardsAreVisible)
- [ ] L-0727 Subscribing to another player's private topic closes the STOMP session with an error and registers no subscription. (WebSocketSecurityAndRateLimitIT#forbiddenPrivateTopicSubscriptionClosesSession)
- [ ] L-0728 Live WebSocket private subscriptions deliver only the authenticated player's own hole cards and player identity. (WebSocketSecurityAndRateLimitIT#livePrivateSubscriptionsReceiveOnlyAuthenticatedProjection)
- ~~L-0729 Rejects broadcasting game state when the game argument is null without sending any messages. (GameStateServiceTest#broadcastGameState_WithNullGame_ThrowsNullPointerException)~~ plumbing
- [ ] L-0730 Broadcasts a PublicGameStateResponse with the current state revision to the game channel while masking all players' hole cards. (GameStateServiceTest#broadcastGameState_WithValidGame_ShouldBroadcastToGameChannel)
- [ ] L-0731 Sends each player's own PrivatePlayerState containing only their hole cards to their membership-scoped private queue. (GameStateServiceTest#broadcastGameState_ShouldSendPrivateStateToEachPlayer)
- ~~L-0732 Broadcasts one public message and three private player messages in a three-player game. (GameStateServiceTest#broadcastGameState_WithThreePlayers_ShouldSendThreePrivateMessages)~~ duplicate
- [ ] L-0733 Broadcasts public state safely with accurate player list and current actor after a non-current player leaves mid-hand. (GameStateServiceTest#broadcastGameState_AfterNonCurrentLeaveWithStaleBlindIndex_ShouldNotThrow)
- [ ] L-0734 Exposes DISCONNECTED status and disconnect grace deadline in the public broadcast when a player is disconnected. (GameStateServiceTest#broadcastGameState_WhenPlayerDisconnected_ShouldExposeDisconnectedStatus)
- [ ] L-0735 Exposes claim-win availability and the eligible player's name in the public broadcast when all other contenders are disconnected. (GameStateServiceTest#broadcastGameState_WhenOnlyOneConnectedPlayerRemains_ShouldExposeClaimWinEligibility)
- ~~L-0736 Rejects broadcasting showdown results when the game argument is null without sending any messages. (GameStateServiceTest#broadcastShowdownResults_WithNullGame_ThrowsNullPointerException)~~ plumbing
- [ ] L-0737 Rejects broadcasting showdown results when the current hand has not been settled. (GameStateServiceTest#broadcastShowdownResults_WhenUnsettled_ThrowsIllegalStateException)
- [ ] L-0738 Broadcasts showdown results with the winner list and current state revision to the public game channel. (GameStateServiceTest#broadcastShowdownResults_WithValidData_ShouldBroadcast)
- [ ] L-0739 Broadcasts settled showdown results without consulting the room registry. (GameStateServiceTest#broadcastShowdownResults_WithNoRoom_ShouldStillBroadcast)
- [ ] L-0740 Includes all tied winners and their equal per-player winnings in the showdown broadcast. (GameStateServiceTest#broadcastShowdownResults_WithMultipleWinners_ShouldIncludeAllWinners)
- [ ] L-0741 Clears currentPlayerId, currentPlayerName, and per-player current-turn flags during a showdown broadcast. (GameStateServiceTest#broadcastShowdownResults_ShouldNotReportACurrentPlayer)
- ~~L-0742 Rejects broadcasting an auto-advance state when the game argument is null without sending any messages. (GameStateServiceTest#broadcastGameStateWithAutoAdvance_WithNullGame_ThrowsNullPointerException)~~ plumbing
- [ ] L-0743 Broadcasts an auto-advancing public state with the banner message, incremented revision, no current actor, and empty legal actions. (GameStateServiceTest#broadcastGameStateWithAutoAdvance_WithValidData_ShouldBroadcast)
- ~~L-0744 Rejects broadcasting an auto-advance notification when the game argument is null without sending any messages. (GameStateServiceTest#broadcastAutoAdvanceNotification_WithNullGame_ThrowsNullPointerException)~~ plumbing
- [ ] L-0745 Broadcasts an auto-advance notification with pot, auto-advancing flag, no current actor, and empty legal actions. (GameStateServiceTest#broadcastAutoAdvanceNotification_WithValidGame_ShouldBroadcast)
- [ ] L-0746 Routes a private player notification by player name to the active room membership's private queue. (GameStateServiceTest#sendPrivatePlayerNotification_ShouldSendToPlayerPrivateQueue)
- [ ] L-0747 Routes principal-targeted notifications and structured action errors directly to the originating membership session's private queue. (GameStateServiceTest#sendPrivatePlayerNotificationAndActionError_WithOriginPrincipal_ShouldTargetOriginSession)
- [ ] L-0748 Keeps hole cards hidden in the game-end view when the game ends via an uncontested fold win. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_FoldWinKeepsHoleCardsPrivate)
- [ ] L-0749 Reveals the winner's hole cards in the game-end view when the game ends on a contested showdown. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_ContestedShowdownRevealsWinnerCards)
- [ ] L-0750 Reveals the contested showdown winner's hole cards while keeping the forfeiting loser's cards hidden when a forfeit occurs during the post-showdown ready countdown. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_ForfeitDuringReadyCountdownAfterContestedShowdown_RevealsShowdownWinnerHoleCards)
- [ ] L-0751 Never reveals hole cards across showdown broadcasts, live broadcasts, live snapshots, or game-end views after a fold win. (GameStateServiceTest#foldWin_NeverRevealsHoleCardsAcrossShowdownLiveOrFinalViews)
- [ ] L-0752 Reports per-player chipsWon and omits winningsPerPlayer when contested main and side pots yield unequal awards. (GameStateServiceTest#showdownDtoUsesPerPlayerContestedAwardsInsteadOfEqualShareGuess)
- [ ] L-0753 Preserves unequal per-player showdown awards, revealed cards, hand ranks, and suppressed turn pointers in REST public snapshots. (GameStateServiceTest#genericRestSnapshotRetainsActualUnequalSettlementAndSuppressesActor)
- [ ] L-0754 Exposes claim-win availability and ready countdown deadline in the settled REST snapshot when the other contender disconnects. (GameStateServiceTest#settledReadySnapshotStillExposesGameLevelClaimWinWhenPeerDisconnects)
- [ ] L-0755 Reports carry-over remainder and zero winners without revealing stale hole cards or hand ranks in a settled void-hand snapshot. (GameStateServiceTest#genericSettledVoidSnapshotCarriesRemainderWithoutRevealingStaleCards)
- [ ] L-0756 Hides both the uncontested winner's hole cards and prior eliminated spectators' cards during the post-hand ready window. (GameStateServiceTest#uncontestedReadyProjectionDoesNotRevealPriorOutSpectatorsCards)
- [ ] L-0757 Nullifies currentPlayerName, currentPlayerId, per-player turn flags, and legalActions during SHOWDOWN in public snapshots. (GameStateServiceTest#getPublicGameStateSnapshot_DuringShowdownPhase_NullifiesCurrentPlayerAndTurnPointers)
- [ ] L-0758 Nullifies currentPlayerName, currentPlayerId, per-player turn flags, and legalActions while the ready countdown is active. (GameStateServiceTest#getPublicGameStateSnapshot_DuringReadyCountdownActive_NullifiesCurrentPlayerAndTurnPointers)
- [ ] L-0759 Nullifies currentPlayerName, currentPlayerId, per-player turn flags, and legalActions in broadcasts during showdown with an active ready countdown. (GameStateServiceTest#broadcastGameState_DuringShowdownWithReadyCountdown_NullifiesCurrentPlayerAndTurnPointers)
- [ ] L-0760 Preserves showdown winners, chipsWon, hand ranks, and revealed cards across ready and unready toggles during the ready countdown. (GameStateServiceTest#broadcastGameState_DuringShowdownReadyCountdown_PreservesWinnersChipsWonAndCardsOnReadyToggle)
- [ ] L-0761 Retains showdown winners, chipsWon, hand ranks, and revealed cards in REST snapshots during the ready countdown. (GameStateServiceTest#getPublicGameStateSnapshot_DuringShowdownReadyCountdown_RetainsShowdownSettlementResults)
- [ ] L-0762 Keeps all players' hole cards hidden in a forfeit game-end response. (GameStateServiceTest#advanceRevisionAndBuildGameEnd_ForfeitPath_ShouldNotRevealHoleCards)
- [ ] L-0763 Reports FOLDED status for folded players in showdown broadcasts. (GameStateServiceTest#broadcastShowdownResults_WithFoldedPlayer_ShouldMarkAsFolded)
- [ ] L-0764 Reports ALL_IN status for all-in players in showdown broadcasts. (GameStateServiceTest#broadcastShowdownResults_WithAllInPlayer_ShouldMarkAsAllIn)
- [ ] L-0765 Broadcasts the PRE_FLOP phase in the public game state response. (GameStateServiceTest#broadcastGameState_DuringPreflop_ShouldBroadcast)
- [ ] L-0766 Marks exactly one small blind and one big blind player in the public game state broadcast. (GameStateServiceTest#broadcastGameState_ShouldIncludeSingleSmallBlindAndBigBlindFlags)
- [ ] L-0767 Marks the small blind player as the sole dealer in heads-up public game state broadcasts. (GameStateServiceTest#broadcastGameState_HeadsUp_ShouldMarkTheSmallBlindAsTheOnlyDealer)
- [ ] L-0768 Marks the seat immediately before the small blind as the sole dealer in three-or-more player broadcasts. (GameStateServiceTest#broadcastGameState_ThreeHanded_ShouldMarkTheSeatBeforeTheSmallBlindAsDealer)
- [ ] L-0769 Includes the dealt community cards and preserves single blind flags in post-flop broadcasts. (GameStateServiceTest#broadcastGameState_AfterDealingFlop_ShouldCarryCommunityCardsAndKeepBlindFlags)
- [ ] L-0770 Increments stateRevision monotonically on each public game state broadcast alongside private player updates. (GameStateServiceTest#broadcastGameState_IncrementsStateRevisionMonotonically)
- [ ] L-0771 Broadcasts public state without throwing when no active current player exists. (GameStateServiceTest#broadcastGameState_WhenCurrentPlayerMissing_ShouldNotThrow)
- [ ] L-0772 Prioritizes FOLDED over DISCONNECTED when resolving public player status. (GameStateServiceTest#resolvePlayerStatus_FoldedAndDisconnected_ReturnsFolded)
- [ ] L-0773 Prioritizes OUT over DISCONNECTED when resolving public player status. (GameStateServiceTest#resolvePlayerStatus_OutAndDisconnected_ReturnsOut)
- [ ] L-0774 Prioritizes OUT over FOLDED when resolving public player status. (GameStateServiceTest#resolvePlayerStatus_OutAndFolded_ReturnsOut)
- [ ] L-0775 Prioritizes DISCONNECTED over ALL_IN when resolving public player status. (GameStateServiceTest#resolvePlayerStatus_DisconnectedAndAllIn_ReturnsDisconnected)
- [ ] L-0776 Reports ALL_IN status for an active all-in player. (GameStateServiceTest#resolvePlayerStatus_AllIn_ReturnsAllIn)
- [ ] L-0777 Reports ACTIVE status for an active connected player. (GameStateServiceTest#resolvePlayerStatus_Active_ReturnsActive)
- [ ] L-0778 Includes the current hand number and defensively copies hole cards in private player state snapshots. (GameStateServiceTest#getPrivatePlayerStateSnapshot_ShouldIncludeHandNumberAndDefensivelyCopyCards)
- [ ] L-0779 Returns an empty hole cards list in private state snapshots when the player's cards are null. (GameStateServiceTest#getPrivatePlayerStateSnapshot_WithNullCards_ReturnsEmptyList)
- [ ] L-0780 Includes the current hand number in private state broadcasts sent to each player. (GameStateServiceTest#broadcastGameState_ShouldSendPrivateStateWithHandNumber)
- [ ] L-0781 Preserves settled showdown winners, awards, and card visibility rules regardless of players' ready-for-next-hand flags. (GameStateServiceTest#showdownSnapshot_isUnaffectedByReadyFlags)
- [ ] L-0782 Returns unmodifiable winners and per-player best-hand lists in settled showdown snapshots. (GameStateServiceTest#showdownSnapshot_returnsImmutableWinnersAndBestHands)
- [ ] L-0783 Isolates showdown settlement state between rooms so one room's showdown never leaks into another room's live snapshot. (GameStateServiceTest#multiRoomIsolation_noSettlementLeak)
- [ ] L-0784 Publishes the room inactivity deadline and server timestamp in public broadcasts and routes private hole cards by active room membership. (GameStateServiceTest#broadcastGameStatePublishesRoomInactivityDeadlineAndActiveMemberPrivateState)
- [ ] L-0785 Projects a live betting snapshot with actor identity, legal actions, minimum raise, turn deadline, inactivity deadline, and hidden hole cards. (GameStateServiceTest#getPublicGameStateSnapshot_LiveBettingHand_NamesActorLegalActionsAndHidesHoleCards)
- [ ] L-0786 Projects an auto-advancing snapshot with no actor, empty legal actions, hidden hole cards, and the auto-advance banner. (GameStateServiceTest#getPublicGameStateSnapshot_DuringAutoAdvance_HasNoActorAndCarriesBanner)
- [ ] L-0787 Projects a settled ready-gate snapshot with winners, awards, ready countdown deadline, and revealed contested hole cards. (GameStateServiceTest#getPublicGameStateSnapshot_SettledHandAtReadyGate_ShowsResultsAndRevealsContestedCards)
- [ ] L-0788 Projects an uncontested settled snapshot with winners and awards while keeping all hole cards hidden. (GameStateServiceTest#getPublicGameStateSnapshot_UncontestedSettledHand_DoesNotRevealHoleCards)
- [ ] L-0789 Broadcasts a contested showdown with folded players marked FOLDED without cards and contenders' cards and hand ranks revealed. (GameStateServiceTest#broadcastShowdownResults_ContestedHandWithFoldedPlayer_ClearsActorFlagsSettlementAndRevealsContestedCards)
- [ ] L-0790 Broadcasts an auto-advance state with incremented revision, no actor, hidden hole cards, empty legal actions, and the banner message. (GameStateServiceTest#broadcastGameStateWithAutoAdvance_ShouldHaveNoActorHideCardsAndCarryBanner)
- [ ] L-0791 Returns own hole cards for seated and eliminated players in private snapshots and throws 404 for unknown players. (GameStateServiceTest#getPrivatePlayerStateSnapshot_ReturnsOwnCardsAndRejectsUnknownPlayer)
- [ ] L-0792 Enforces room lock, active game existence, non-expired and non-game-over guards, and allows eliminated spectators while rejecting non-roster callers with 403. (GameStateServiceTest#getLiveGameStates_EnforceLockExistenceExpiryRosterIncludingOutSpectatorsAndNotGameOver)
- [ ] L-0793 Returns unmodifiable collections on public game state, private player state, and room info responses. (LifecycleCoordinationIT#projectionsReturnDeeplyImmutableCollections)
- [ ] L-0794 Allows an eliminated seated spectator to read public and private snapshots with empty hole cards while rejecting reads from an explicitly departed player. (LifecycleCoordinationIT#bustedPlayerCanReadGameSnapshotsWhileDepartedPlayerIsRejected)
- [ ] L-0795 Reflects the room's finished status in the projected RoomDataResponse. (RoomServiceTest#getRoomData_ReflectsFinishedFlag)
- [ ] L-0796 Projects room ID, room name, player host flags, and start eligibility in RoomDataResponse. (RoomServiceTest#givenRoomDataRequest_whenGetRoomData_thenReturnProjectedLobbyState)
- [ ] L-0797 Reports canStartGame as false in RoomDataResponse once the game has started even with two or more players. (RoomServiceTest#givenGameStarted_whenGetRoomData_thenCanStartGameIsFalse)

## Tokens and security

- [ ] L-0798 Adding a player assigns a unique membership ID that is cleared on removal and replaced with a new ID upon rejoining. (RoomTest#playerMembershipId_GeneratedPerAddAndDistinctOnRejoin)
- ~~L-0799 Setting a membership ID requires an active room member and a non-blank membership ID. (RoomTest#setMembershipId_RejectsNonMembersAndBlankIds)~~ plumbing
- [ ] L-0800 Membership verification succeeds only for a currently present player with a matching non-blank membership ID. (RoomTest#isActiveMembership_MatchesOnlyActiveMemberWithMatchingId)
- [ ] L-0801 Extracting the authenticated player succeeds when the principal is already a PlayerPrincipal. (SecurityUtilsTest#getPlayer_DirectPrincipal)
- [ ] L-0802 Extracting the authenticated player unwraps a PlayerPrincipal from a Spring Security Authentication token. (SecurityUtilsTest#getPlayer_AuthenticationWrapper)
- [ ] L-0803 Extracting the authenticated player rejects a non-player principal as unauthorized. (SecurityUtilsTest#getPlayer_InvalidPrincipal)
- [ ] L-0804 Extracting the authenticated player rejects an Authentication token wrapping a non-player principal such as anonymousUser. (SecurityUtilsTest#getPlayer_AuthenticationWithNonPlayerPrincipal)
- [ ] L-0805 Extracting the authenticated player rejects a null principal as unauthorized. (SecurityUtilsTest#getPlayer_NullPrincipal)
- ~~L-0806 Optional player extraction returns the PlayerPrincipal directly when present. (SecurityUtilsTest#getPlayerOrNull_DirectPrincipal)~~ plumbing
- ~~L-0807 Optional player extraction unwraps a PlayerPrincipal from an Authentication token. (SecurityUtilsTest#getPlayerOrNull_AuthenticationWrapper)~~ plumbing
- ~~L-0808 Optional player extraction returns null for a non-player principal. (SecurityUtilsTest#getPlayerOrNull_InvalidPrincipal)~~ plumbing
- ~~L-0809 Optional player extraction returns null for an Authentication token wrapping a non-player principal. (SecurityUtilsTest#getPlayerOrNull_AuthenticationWithNonPlayerPrincipal)~~ plumbing
- ~~L-0810 Optional player extraction returns null when the principal is null. (SecurityUtilsTest#getPlayerOrNull_NullPrincipal)~~ plumbing
- ~~L-0811 Maps AccessDeniedException to HTTP 401 ProblemDetail with its detail message. (ControllerExceptionHandlerTest#accessDenied_Returns401)~~ plumbing
- ~~L-0812 Maps UnauthorisedActionException to HTTP 403 ProblemDetail with its detail message. (ControllerExceptionHandlerTest#unauthorisedAction_Returns403)~~ plumbing
- [ ] L-0813 Maps SecurityException to HTTP 403 ProblemDetail with a generic message while hiding internal policy details. (ControllerExceptionHandlerTest#securityException_Returns403)
- [ ] L-0814 Maps IllegalArgumentException to HTTP 400 ProblemDetail with a generic message while hiding internal argument details. (ControllerExceptionHandlerTest#illegalArgument_Returns400)
- [ ] L-0815 Maps unsupported HTTP methods to HTTP 405 ProblemDetail with a stable message. (ControllerExceptionHandlerTest#wrongHttpMethod_Returns405)
- [ ] L-0816 Maps unsupported Content-Type requests to HTTP 415 ProblemDetail with a stable message. (ControllerExceptionHandlerTest#unsupportedMediaType_Returns415)
- [ ] L-0817 Maps unacceptable Accept headers to HTTP 406 with an empty body. (ControllerExceptionHandlerTest#notAcceptableMediaType_Returns406WithEmptyBody)
- [ ] L-0818 Maps missing routes to HTTP 404 with an empty body. (ControllerExceptionHandlerTest#noResourceFound_Returns404WithEmptyBody)
- [ ] L-0819 Maps unexpected RuntimeExceptions to HTTP 500 ProblemDetail with a generic message without leaking secrets. (ControllerExceptionHandlerTest#unexpectedException_Returns500WithoutLeakingDetail)
- [ ] L-0820 Maps IllegalStateException to HTTP 500 ProblemDetail with a generic message without leaking internal invariant details. (ControllerExceptionHandlerTest#illegalStateException_Returns500WithoutLeakingDetail)
- [ ] L-0821 Routes delayed failures from a retired membership only to the original membership's principal and never notifies a replacement player with the same name. (WebSocketExceptionHandlerTest#delayedRetiredFrameCannotNotifyReplacementMembership)
- [ ] L-0822 Rejects non-PlayerPrincipal callers with UnauthorisedActionException and sends no private WebSocket message. (WebSocketExceptionHandlerTest#invalidPrincipalIsRejected)
- [ ] L-0823 Routes private action-error feedback using the authenticated principal identity rather than a spoofed destination header. (WebSocketExceptionHandlerTest#routingUsesPrincipalRoomIdNotDestinationHeader)
- [ ] L-0824 Routes non-action failure notices to the authenticated principal identity even when the destination header is spoofed. (WebSocketExceptionHandlerTest#nonActionFrameWithSpoofedDestinationRoutesToPrincipalIdentity)
- ~~L-0825 Replaces blank domain exception messages on non-action frames with a default request-failed notice. (WebSocketExceptionHandlerTest#blankExceptionMessageIsReplacedWithDefault)~~ plumbing
- ~~L-0826 Replaces null domain exception messages on non-action frames with a default request-failed notice. (WebSocketExceptionHandlerTest#nullExceptionMessageIsReplacedWithDefault)~~ plumbing
- ~~L-0827 Treats frames without a destination header as non-action frames and sends a generic private notice. (WebSocketExceptionHandlerTest#frameWithoutDestinationIsReportedAsNotification)~~ plumbing
- [ ] L-0828 Replaces unexpected internal errors on non-action frames with a generic notice without leaking internal details. (WebSocketExceptionHandlerTest#unexpectedNonActionFailureUsesFriendlyFallbackMessage)
- [ ] L-0829 Returns HTTP 403 ProblemDetail on live game state endpoints when the caller is no longer in the game. (GameControllerIT#liveGameEndpoint_PlayerNoLongerInGame_ReturnsForbidden)
- [ ] L-0830 Ignores a spoofed playerName query parameter on the game review endpoint and uses the authenticated principal. (GameControllerIT#getGameReview_SpoofedQueryPlayerName_UsesAuthenticatedPrincipal)
- [ ] L-0831 Rejects tokens bound to another game with HTTP 403 across all secured game HTTP endpoints before invoking any service. (GameControllerIT#securedEndpoint_TokenForAnotherGame_ReturnsForbiddenBeforeAnyServiceCall)
- [ ] L-0832 Rejects stale membership tokens with HTTP 401 across all secured game HTTP endpoints before reading game state. (GameControllerIT#securedEndpoint_StaleMembershipToken_ReturnsUnauthorizedBeforeAnyGameRead)
- [ ] L-0833 Rejects STOMP action and readiness calls with a token for another game before invoking any service. (GameControllerIT#handler_TokenForAnotherGame_ThrowsForbiddenBeforeAnyServiceCall)
- [ ] L-0834 Rejects STOMP action and readiness calls with a stale membership token before performing any game work. (GameControllerIT#handler_StaleMembershipToken_ThrowsAccessDeniedBeforeAnyGameWork)
- [ ] L-0835 Secured room endpoints reject a token issued for another room with HTTP 403 before invoking any service. (RoomControllerIT#securedEndpoint_TokenForAnotherRoom_ReturnsForbiddenBeforeAnyServiceCall)
- [ ] L-0836 Secured room endpoints reject a stale membership token with HTTP 401 after expiry check and stop before any room work. (RoomControllerIT#securedEndpoint_StaleMembershipToken_ReturnsUnauthorizedAndStopsBeforeWork)
- [ ] L-0837 Subscribing with a STOMP receipt header to room, game, and private destinations delivers one RECEIPT each only after subscription registration so immediate broadcasts arrive. (SubscribeReceiptE2E#subscribeWithReceiptReceivesExactlyOneReceiptPerDestinationKind)
- [ ] L-0838 Subscribing to another room's room or game topic with a receipt header returns a STOMP ERROR frame, closes the session, and sends no RECEIPT. (SubscribeReceiptE2E#refusedSubscribeToAnotherRoomGetsErrorAndNoReceipt)
- [ ] L-0839 Subscribing to room, game, and private destinations without a receipt header delivers broadcasts and private action errors normally with no RECEIPT or ERROR frames. (SubscribeReceiptE2E#subscribeWithoutReceiptBehavesAsBefore)
- ~~L-0840 Production configuration requires JWT signing secret from the JWT_SECRET environment variable. (ConfigContractIT#productionSigningSecretRequiresEnvironmentVariable)~~ plumbing
- ~~L-0841 Startup accepts a valid 512-bit Base64 JWT signing secret. (ConfigContractIT#givenValidSecret_whenContextStarts_thenJwtServiceIsCreated)~~ plumbing
- ~~L-0842 Startup fails fast with a missing-secret error when the JWT secret is blank. (ConfigContractIT#givenBlankSecret_whenContextStarts_thenReportsMissingSecret)~~ plumbing
- ~~L-0843 Startup fails fast with a parsing error when the JWT secret is not valid Base64. (ConfigContractIT#givenInvalidBase64Secret_whenContextStarts_thenReportsParsingFailure)~~ plumbing
- ~~L-0844 Startup fails fast when the JWT signing secret is shorter than 512 bits. (ConfigContractIT#givenWeakSecret_whenContextStarts_thenThrowException)~~ plumbing
- ~~L-0845 Required production configuration placeholders in application properties have no fallback defaults. (ConfigContractIT#givenApplicationProperties_whenChecked_thenAllPlaceholdersHaveNoDefaults)~~ plumbing
- ~~L-0846 Context startup fails fast when a required configuration placeholder cannot be resolved. (ConfigContractIT#givenMissingPlaceholder_whenContextStarts_thenFailFast)~~ plumbing
- [ ] L-0847 Anonymous room creation and join issue signed JWTs bound to the player name, room ID, and distinct membership IDs. (HttpSecurityIT#anonymousCreateAndJoinIssueJwt)
- [ ] L-0848 Requests with missing or invalid bearer tokens receive HTTP 401 ProblemDetail responses. (HttpSecurityIT#missingAndInvalidTokensReturn401ProblemDetail)
- [ ] L-0849 Non-Bearer Authorization headers are rejected with HTTP 401 even when carrying a valid token string. (HttpSecurityIT#nonBearerAuthorizationIsRejected)
- [ ] L-0850 All protected room and game HTTP endpoints reject unauthenticated requests with HTTP 401. (HttpSecurityIT#missingTokensOnProtectedEndpointsReturn401)
- [ ] L-0851 Only the actuator health endpoint is publicly accessible while other actuator endpoints require authentication. (HttpSecurityIT#onlyActuatorHealthIsPublic)
- [ ] L-0852 Leaving a room rejects invalid JWTs without removing the player and succeeds with 204 for a valid membership JWT. (HttpSecurityIT#validAndInvalidTokensOnLeaveRoom)
- [ ] L-0853 A token issued for a player in one room cannot access another room even with the same player name. (HttpSecurityIT#playerInRoomACannotAccessRoomB)
- [ ] L-0854 Leaving and rejoining retires the prior membership token across room and game endpoints with HTTP 401. (HttpSecurityIT#leaveAndRejoinRetiresStaleTokenAcrossRoomAndGameEndpoints)
- [ ] L-0855 CORS preflight requests from an allowed origin succeed without a token and advertise permitted methods and headers. (HttpSecurityIT#allowedOriginPreflightIsAccepted)
- [ ] L-0856 CORS preflight requests from a disallowed origin are rejected with HTTP 403 and no CORS allow headers. (HttpSecurityIT#disallowedOriginPreflightIsRejected)
- [ ] L-0857 CORS preflight requests for disallowed HTTP methods are rejected with HTTP 403. (HttpSecurityIT#disallowedMethodPreflightIsRejected)
- [ ] L-0858 Cross-origin requests from an allowed origin succeed and expose the Authorization header. (HttpSecurityIT#allowedOriginActualRequestExposesAuthorizationHeader)
- [ ] L-0859 Cross-origin requests from a disallowed origin are rejected with HTTP 403 without creating a room. (HttpSecurityIT#disallowedOriginActualRequestIsRejected)
- ~~L-0860 STOMP CONNECT with a valid Bearer JWT attaches PlayerPrincipal and populates then clears MDC logging keys. (WebSocketAuthInterceptorTest#givenValidToken_whenConnect_thenPrincipalAndMdcAreSetAndClearedAfterCompletion)~~ plumbing
- [ ] L-0861 STOMP CONNECT without an Authorization header is rejected. (WebSocketAuthInterceptorTest#givenMissingToken_whenConnect_thenThrowException)
- [ ] L-0862 STOMP CONNECT with a non-Bearer Authorization scheme is rejected. (WebSocketAuthInterceptorTest#givenNonBearerHeader_whenConnect_thenThrowException)
- [ ] L-0863 STOMP CONNECT with an invalid JWT is rejected. (WebSocketAuthInterceptorTest#givenInvalidToken_whenConnect_thenThrowException)
- ~~L-0864 Authenticated STOMP SUBSCRIBE to own room, own game, and user private queue is allowed. (WebSocketAuthInterceptorTest#givenAuthenticated_whenSubscribeToAuthorizedDestinations_thenAllow)~~ duplicate
- [ ] L-0865 Unauthenticated STOMP SUBSCRIBE without a principal is rejected. (WebSocketAuthInterceptorTest#givenUnauthenticated_whenSubscribe_thenThrowMessagingException)
- ~~L-0866 STOMP SUBSCRIBE to another room topic is rejected. (WebSocketAuthInterceptorTest#givenAuthenticated_whenSubscribeToOtherRoom_thenThrowException)~~ duplicate
- ~~L-0867 STOMP SUBSCRIBE to another game topic is rejected. (WebSocketAuthInterceptorTest#givenAuthenticated_whenSubscribeToOtherGame_thenThrowException)~~ duplicate
- ~~L-0868 STOMP SEND frames outside /app/ or to blank /app/ destinations are rejected. (WebSocketAuthInterceptorTest#givenInvalidPrefixOrBlankAppDestination_whenSend_thenThrowAccessDeniedException)~~ duplicate
- ~~L-0869 STOMP SEND frame with a null destination is rejected. (WebSocketAuthInterceptorTest#givenNullDestination_whenSend_thenThrowAccessDeniedException)~~ implied
- [ ] L-0870 STOMP SEND frames targeting another room or malformed URL-encoded room IDs are rejected. (WebSocketAuthInterceptorTest#givenMismatchedOrMalformedEncodedRoom_whenSend_thenThrowAccessDeniedException)
- [ ] L-0871 Unauthenticated STOMP SEND frames without a principal are rejected. (WebSocketAuthInterceptorTest#givenUnauthenticated_whenSend_thenThrowAccessDeniedException)
- [ ] L-0872 Authenticated STOMP SEND frames to own room, URL-encoded own room, or non-room /app/ destinations are allowed. (WebSocketAuthInterceptorTest#givenAuthorizedDestination_whenSend_thenAllow)
- ~~L-0873 STOMP SEND resolves PlayerPrincipal from WebSocket session attributes when frame user header is absent. (WebSocketAuthInterceptorTest#givenSessionAttributesPrincipal_whenSendWithMatchingRoom_thenAllow)~~ plumbing
- ~~L-0874 STOMP CONNECT with a stale membership ID is rejected. (WebSocketAuthInterceptorTest#givenStaleMembershipId_whenConnect_thenThrowAccessDeniedException)~~ duplicate
- [ ] L-0875 STOMP SUBSCRIBE with a stale membership ID is rejected. (WebSocketAuthInterceptorTest#givenStaleMembershipId_whenSubscribe_thenThrowAccessDeniedException)
- [ ] L-0876 STOMP SEND is rejected when the membership ID is stale or the player was removed from the room. (WebSocketAuthInterceptorTest#givenStaleMembershipOrRemovedPlayer_whenSend_thenThrowAccessDeniedException)
- [ ] L-0877 STOMP SUBSCRIBE to the private user queue is rejected when the principal has no membership ID. (WebSocketAuthInterceptorTest#signedIdentityWithoutMembershipCannotSubscribeToPrivateQueue)
- [ ] L-0878 WebSocket handshake upgrade requests from an allowed origin succeed with HTTP 101. (WebSocketSecurityAndRateLimitIT#allowedOriginHandshakeIsUpgraded)
- [ ] L-0879 WebSocket handshake upgrade requests from a disallowed origin are rejected with HTTP 403. (WebSocketSecurityAndRateLimitIT#disallowedOriginHandshakeRejected)
- [ ] L-0880 Direct STOMP SEND to a /game/{roomId} broker topic closes the sender session without fanning out to subscribers. (WebSocketSecurityAndRateLimitIT#directSendToGameBrokerRejectedAndIsolated)
- [ ] L-0881 Direct STOMP SENDs to broker destinations or blank /app/ destinations close the sender session. (WebSocketSecurityAndRateLimitIT#directBrokerAndBlankAppDestinationsCloseSession)
- [ ] L-0882 Cross-room STOMP SEND frames targeting another room close the sender session. (WebSocketSecurityAndRateLimitIT#crossRoomAppSendsCloseSession)
- [ ] L-0883 Cross-room STOMP SUBSCRIBE frames to another room or game topic close the session without registering a subscription. (WebSocketSecurityAndRateLimitIT#crossRoomSubscribesCloseSession)
- [ ] L-0884 STOMP SUBSCRIBE frames to the authenticated player's own room and game topics are accepted. (WebSocketSecurityAndRateLimitIT#ownRoomSubscribesAreAccepted)
- [ ] L-0885 STOMP CONNECT rejects a stale membership token while the active member token connects and advances play. (WebSocketSecurityAndRateLimitIT#staleMembershipTokenRejectedOnConnectWhileActiveActs)
- [ ] L-0886 HTTP requests without an Authorization header pass through anonymously without invoking JWT validation. (JwtAuthenticationFilterTest#givenMissingToken_whenDoFilter_thenPassesThroughWithoutTouchingSecurityContext)
- ~~L-0887 Non-Bearer or incomplete Authorization headers pass through without invoking JWT validation or setting authentication. (JwtAuthenticationFilterTest#givenNonBearerHeader_whenDoFilter_thenPassesThroughWithoutTouchingJwtService)~~ duplicate
- ~~L-0888 Valid Bearer JWT populates SecurityContext and MDC room and player keys during the filter chain and clears MDC afterwards. (JwtAuthenticationFilterTest#givenValidToken_whenDoFilter_thenPopulatesSecurityContextAndMdcDuringChainAndClearsMdcAfter)~~ plumbing
- ~~L-0889 JWT authentication filter clears MDC keys in a finally block even when the downstream filter chain throws. (JwtAuthenticationFilterTest#givenDownstreamException_whenDoFilter_thenClearsMdcInFinally)~~ plumbing
- ~~L-0890 Invalid or empty Bearer tokens return HTTP 401 ProblemDetail and halt the filter chain. (JwtAuthenticationFilterTest#givenInvalidOrEmptyBearerToken_whenDoFilter_thenSets401AndHaltsChain)~~ duplicate
- [ ] L-0891 Token generation produces a signed JWT that parses back to the matching player, room, and membership principal. (JwtServiceTest#givenValidPlayerName_whenGenerateToken_thenReturnSignedToken)
- ~~L-0892 Token generation produces distinct tokens for different player names. (JwtServiceTest#givenDifferentPlayers_whenGenerateToken_thenReturnDifferentTokens)~~ implied
- [ ] L-0893 Special characters, spaces, and long player names are preserved intact across JWT generation and parsing. (JwtServiceTest#givenSpecialOrLongPlayerNames_whenGenerateToken_thenPlayerNameCanBeExtracted)
- [ ] L-0894 JWT validation rejects tokens with a missing, empty, or blank subject claim. (JwtServiceTest#givenMissingOrBlankSubject_whenValidateAndExtract_thenReject)
- [ ] L-0895 JWT validation rejects tokens missing the roomId claim. (JwtServiceTest#givenMissingRoomId_whenValidate_thenReturnEmpty)
- ~~L-0896 JWT validation rejects tokens with a blank roomId claim. (JwtServiceTest#givenBlankRoomId_whenValidate_thenReturnEmpty)~~ implied
- ~~L-0897 Token generation includes the membershipId claim in the signed JWT payload. (JwtServiceTest#givenMembershipId_whenGenerateToken_thenTokenIncludesMembershipIdClaim)~~ implied
- ~~L-0898 Token generation produces distinct JWT strings for different membership IDs. (JwtServiceTest#givenDifferentMembershipIds_whenGenerateToken_thenReturnDifferentTokens)~~ implied
- ~~L-0899 Token generation omits the membershipId claim when the supplied membership ID is null, empty, or blank. (JwtServiceTest#givenBlankOrNullMembershipId_whenGenerateToken_thenOmitMembershipClaim)~~ plumbing
- ~~L-0900 Parsing a freshly generated valid JWT returns the expected PlayerPrincipal. (JwtServiceTest#givenFreshToken_whenParseValidPrincipal_thenReturnPrincipal)~~ duplicate
- [ ] L-0901 JWT validation rejects null, blank, and structurally malformed token strings. (JwtServiceTest#givenMalformedToken_whenParseValidPrincipal_thenReturnEmpty)
- [ ] L-0902 JWT validation rejects tokens whose signature or contents have been tampered with. (JwtServiceTest#givenTamperedToken_whenParseValidPrincipal_thenReturnEmpty)
- [ ] L-0903 JWT validation rejects tokens signed with a different secret key. (JwtServiceTest#givenTokenSignedWithDifferentSecret_whenParseValidPrincipal_thenReturnEmpty)
- [ ] L-0904 JWT validation accepts tokens before expiration and rejects them once the injected clock passes expiry. (JwtServiceTest#givenExpiredToken_whenParseValidPrincipal_thenReturnEmpty)
- ~~L-0905 Parsing a valid JWT extracts the matching player name. (JwtServiceTest#givenValidToken_whenParseValidPrincipal_thenReturnMatchingPlayerName)~~ duplicate
- ~~L-0906 Parsing a valid JWT returns a PlayerPrincipal with expected playerName, roomId, membershipId, and composite getName. (JwtServiceTest#givenValidToken_whenParseValidPrincipal_thenReturnPlayerPrincipal)~~ duplicate
- ~~L-0907 Parsing a JWT with a membershipId claim recovers the exact membershipId on PlayerPrincipal. (JwtServiceTest#givenTokenWithMembershipId_whenParseValidPrincipal_thenReturnPrincipalWithMembershipId)~~ duplicate
- ~~L-0908 Parsing tokens with distinct membership IDs produces unequal PlayerPrincipal objects. (JwtServiceTest#givenDifferentMembershipIds_whenParseValidPrincipal_thenReturnDistinctPrincipals)~~ implied
- [ ] L-0909 JWT validation rejects tokens that lack a membership claim. (JwtServiceTest#givenTokenWithoutMembershipId_whenParseValidPrincipal_thenReturnEmpty)
- ~~L-0910 JWT validation rejects tokens with a blank membershipId claim. (JwtServiceTest#givenTokenWithBlankMembershipId_whenParseValidPrincipal_thenReturnEmpty)~~ implied
- [ ] L-0911 JWT validation falls back to the legacy mid claim as membershipId when membershipId is absent. (JwtServiceTest#givenTokenWithMidClaim_whenParseValidPrincipal_thenExtractMidAsMembershipId)
- [ ] L-0912 JWT validation prefers membershipId over the legacy mid claim when both are present. (JwtServiceTest#givenTokenWithBothMembershipIdAndMid_whenParseValidPrincipal_thenPreferMembershipId)
- ~~L-0913 JwtService initialization accepts valid 512-bit Base64 secret keys. (JwtServiceTest#givenValidSecret_whenInitialise_thenDoNotThrow)~~ duplicate
- ~~L-0914 JwtService initialization rejects weak secret keys shorter than 512 bits. (JwtServiceTest#givenShortSecret_whenInitialise_thenThrowIllegalStateException)~~ duplicate
- ~~L-0915 JwtService initialization rejects malformed non-Base64 secret keys. (JwtServiceTest#givenMalformedNonBase64Secret_whenInitialise_thenThrowIllegalStateException)~~ duplicate
- ~~L-0916 JwtService initialization rejects null, empty, or whitespace-only secret keys. (JwtServiceTest#givenMissingSecret_whenInitialise_thenThrowIllegalStateException)~~ duplicate
- ~~L-0917 PlayerPrincipal constructors initialize membershipId and format getName as playerName:roomId:membershipId. (PlayerPrincipalTest#constructorsAndGetNameFormat)~~ implied
- [ ] L-0918 PlayerPrincipal room binding check succeeds when the target room ID matches. (PlayerPrincipalTest#assertBoundTo_matchingRoom_doesNotThrow)
- [ ] L-0919 PlayerPrincipal room binding check throws UnauthorisedActionException on a mismatched room ID. (PlayerPrincipalTest#assertBoundTo_mismatchedRoom_throws)
- ~~L-0920 PlayerPrincipal room binding check throws UnauthorisedActionException when the bound or target room ID is null. (PlayerPrincipalTest#assertBoundTo_nullBoundOrTargetRoom_throwsUnauthorised)~~ implied
- ~~L-0921 PlayerPrincipal room binding check uses the supplied custom error message on room mismatch or null. (PlayerPrincipalTest#assertBoundTo_customMessage_usesSuppliedWording)~~ implied
- ~~L-0922 PlayerPrincipal room binding check with custom message succeeds when the target room ID matches. (PlayerPrincipalTest#assertBoundTo_customMessage_matchingRoom_doesNotThrow)~~ implied
- [ ] L-0923 Routes private messages strictly to the replacement membership identity so retired WebSocket sessions cannot receive replacement private state. (GameStateServiceTest#retiredSocketCannotReceivePrivateMessagesForReplacementMembership)
- [ ] L-0924 Rejects queued REST and STOMP requests carrying a retired membership once the player leaves and rejoins with a replacement membership. (LifecycleCoordinationIT#queuedRetiredMembershipRequestsRejectReplacementMembership)
- ~~L-0925 Delegates password hashing on room creation and password verification on room join to the injected PasswordEncoder. (RoomServiceTest#passwordSecurity_UsesInjectedPasswordEncoderForHashingAndValidation)~~ plumbing
- ~~L-0926 Skips invoking PasswordEncoder when creating or joining public rooms with null or blank passwords. (RoomServiceTest#passwordSecurity_PublicRoomDoesNotInvokePasswordEncoder)~~ plumbing
- [ ] L-0927 Requires the room lock, existing room, non-blank claims, and matching active membership ID when validating player membership. (RoomServiceTest#validatePlayerMembership_EnforcesLockAndActiveMembership)

## Rate limits and payload caps

- [ ] L-0928 Client IP resolution ignores X-Forwarded-For and uses the socket remote address when proxy trust is disabled. (SecurityUtilsTest#getClientIp_TrustProxyFalse_ReturnsRemoteAddr)
- [ ] L-0929 Client IP resolution extracts and trims the first hop from X-Forwarded-For when proxy trust is enabled. (SecurityUtilsTest#getClientIp_TrustProxyTrue_ExtractsFirstForwardedIp)
- [ ] L-0930 Client IP resolution falls back to the socket remote address when X-Forwarded-For is missing, blank, or has an empty first entry. (SecurityUtilsTest#getClientIp_TrustProxyTrueWithMissingOrMalformedHeader_FallsBackToRemoteAddr)
- ~~L-0931 Maps TooManyRequestsException without positive wait to HTTP 429 ProblemDetail and omits Retry-After header. (ControllerExceptionHandlerTest#tooManyRequests_Returns429)~~ plumbing
- ~~L-0932 Maps TooManyRequestsException with a positive wait to HTTP 429 ProblemDetail with a Retry-After header. (ControllerExceptionHandlerTest#tooManyRequestsWithWait_Returns429WithRetryAfter)~~ plumbing
- [ ] L-0933 Repeated wrong passwords on join rate-limit only that room for that IP with 429 and Retry-After while refilling one attempt per interval. (RoomControllerIT#joinRoom_RepeatedWrongPasswords_LockRoomForThatIp)
- [ ] L-0934 Oversized HTTP payloads are rejected with HTTP 413 before rate-limit consumption or JWT validation runs. (HttpSecurityIT#oversizedPayloadRejectedWith413BeforeRateLimitAndJwt)
- [ ] L-0935 Chunked HTTP requests exceeding the 10KB payload cap without Content-Length return HTTP 413 ProblemDetail. (HttpSecurityIT#chunkedOversizedBodyReturns413)
- [ ] L-0936 Chunked HTTP requests within the 10KB payload cap are delivered intact to create a room. (HttpSecurityIT#chunkedBodyWithinLimitCreatesRoom)
- [ ] L-0937 Exhausting the REST rate limit returns HTTP 429 with Retry-After before JWT validation runs. (HttpSecurityIT#rateLimitExhaustionReturns429BeforeJwtValidation)
- [ ] L-0938 CORS preflight requests do not consume the endpoint rate-limit allowance. (HttpSecurityIT#preflightsDoNotConsumeTheRoomCreationAllowance)
- [ ] L-0939 STOMP SEND consumes a WebSocket rate-limit token keyed by playerName:roomId and allows messages within quota. (WebSocketRateLimitInterceptorTest#givenSendCommandUnderLimit_whenPreSend_thenConsumesTokenAndAllowsMessage)
- ~~L-0940 STOMP SEND falls back to Principal getName as the rate-limit key when the user is not a PlayerPrincipal. (WebSocketRateLimitInterceptorTest#givenSendCommandWithPlainPrincipal_whenPreSend_thenConsumesTokenByPrincipalName)~~ plumbing
- [ ] L-0941 STOMP SEND exceeding the WebSocket message rate limit throws MessageDeliveryException. (WebSocketRateLimitInterceptorTest#givenSendCommandOverLimit_whenPreSend_thenThrowsMessageDeliveryException)
- [ ] L-0942 STOMP CONNECT frames do not consume WebSocket message rate-limit tokens. (WebSocketRateLimitInterceptorTest#givenConnectCommand_whenPreSend_thenDoesNotConsumeToken)
- [ ] L-0943 STOMP SUBSCRIBE frames do not consume WebSocket message rate-limit tokens. (WebSocketRateLimitInterceptorTest#givenSubscribeCommand_whenPreSend_thenDoesNotConsumeToken)
- ~~L-0944 STOMP SEND frames without an authenticated user bypass rate-limit token consumption. (WebSocketRateLimitInterceptorTest#givenSendCommandWithoutUser_whenPreSend_thenAllowsWithoutConsuming)~~ implied
- [ ] L-0945 Exceeding the STOMP message rate limit closes the offending WebSocket session with an error. (WebSocketSecurityAndRateLimitIT#highMessageRateClosesSession)
- [ ] L-0946 The same player name in different rooms has isolated WebSocket rate-limit buckets. (WebSocketSecurityAndRateLimitIT#samePlayerNameInDifferentRoomsIsolatedWsRateLimits)
- [ ] L-0947 Endpoint rate limiting keys by remote IP address and ignores X-Forwarded-For when proxy trust is disabled. (EndpointRateLimitFilterTest#givenTrustProxyFalse_whenDoFilter_thenUseRemoteAddress)
- [ ] L-0948 Endpoint rate limiting extracts the client IP from X-Forwarded-For when proxy trust is enabled. (EndpointRateLimitFilterTest#givenTrustProxyTrue_whenDoFilter_thenExtractForwardedIp)
- [ ] L-0949 Exceeded rate limits on room create or join return HTTP 429 ProblemDetail with a Retry-After header and halt the filter chain. (EndpointRateLimitFilterTest#givenRateLimitExceeded_whenDoFilter_thenReturns429ProblemDetail)
- ~~L-0950 CORS preflight OPTIONS requests on room create and join pass through without consuming rate-limit tokens. (EndpointRateLimitFilterTest#givenCorsPreflight_whenDoFilter_thenPassThroughWithoutRateLimiting)~~ duplicate
- [ ] L-0951 Unrestricted endpoints such as actuator health pass through the rate-limit filter without consuming tokens. (EndpointRateLimitFilterTest#givenUnrestrictedEndpoint_whenDoFilter_thenPassThroughWithoutRateLimiting)
- [ ] L-0952 Requests with Content-Length at the exact 10,240-byte limit are allowed and forwarded with the full body intact. (PayloadSizeFilterTest#givenExactMaxContentLength_whenDoFilter_thenAllowRequest)
- ~~L-0953 Requests with Content-Length below the 10,240-byte limit pass through the filter. (PayloadSizeFilterTest#givenSmallContentLength_whenDoFilter_thenAllowRequest)~~ implied
- [ ] L-0954 Requests with declared Content-Length exceeding 10,240 bytes are rejected with HTTP 413 ProblemDetail before reaching downstream handlers. (PayloadSizeFilterTest#givenOversizedContentLength_whenDoFilter_thenRejectWith413)
- [ ] L-0955 Unknown-length streamed bodies of exactly 10,240 bytes are allowed and forwarded with exact bytes and computed content length. (PayloadSizeFilterTest#givenUnknownLengthBodyAtExactLimit_whenDoFilter_thenAllowAndForwardExactBytes)
- [ ] L-0956 Unknown-length streamed bodies of 10,241 bytes are rejected with HTTP 413 ProblemDetail before entering the filter chain. (PayloadSizeFilterTest#givenUnknownLengthBodyAt10241Bytes_whenDoFilter_thenRejectWith413BeforeChain)
- [ ] L-0957 Requests declaring a small Content-Length whose actual stream exceeds 10,240 bytes are rejected with HTTP 413. (PayloadSizeFilterTest#givenLyingSmallContentLengthWithOversizedStream_whenDoFilter_thenRejectWith413)
- ~~L-0958 Bodyless GET requests pass through PayloadSizeFilter untouched without reading the request input stream. (PayloadSizeFilterTest#givenGetRequestWithoutBody_whenDoFilter_thenPassThroughWithoutReadingStream)~~ plumbing
- [ ] L-0959 REST rate limiter permits REST_CAPACITY requests per key, rejects the next with a 3-second wait, and refills one token after 3,000 milliseconds. (RateLimitServiceTest#givenRestEndpoint_whenConsumedUpToLimit_thenRejectAndRefillDeterministically)
- [ ] L-0960 REST rate-limit buckets are isolated per key so exhausting one key does not throttle another. (RateLimitServiceTest#givenDifferentRestKeys_whenOneIsExhausted_thenOtherKeyStillSucceeds)
- [ ] L-0961 WebSocket rate limiter permits 5 messages per user, rejects the 6th, and refills one token after 200 milliseconds. (RateLimitServiceTest#givenWsUser_whenConsumedUpToLimit_thenRejectAndRefillDeterministically)
- [ ] L-0962 WebSocket rate-limit buckets are isolated per user so exhausting one user does not throttle another. (RateLimitServiceTest#givenDifferentWsUsers_whenOneIsExhausted_thenOtherUserStillSucceeds)
- [ ] L-0963 Disabling rate limiting allows REST and WebSocket requests to bypass all quota checks. (RateLimitServiceTest#givenRateLimitingDisabled_whenConsumedBeyondLimit_thenAllRequestsSucceed)
- ~~L-0964 Cleaning up a WebSocket user bucket resets that user's rate-limit quota. (RateLimitServiceTest#givenExhaustedWsUser_whenCleanedUp_thenNewQuotaAllocated)~~ plumbing
- ~~L-0965 Resetting RateLimitService clears all REST and WebSocket buckets and restores full quotas. (RateLimitServiceTest#givenExhaustedBuckets_whenReset_thenQuotasRefilled)~~ plumbing
- ~~L-0966 Periodic WebSocket bucket cleanup evicts idle buckets while keeping recently active ones. (RateLimitServiceTest#givenActiveAndIdleWsBuckets_whenPeriodicWsCleanupRuns_thenOnlyIdleBucketsRemoved)~~ plumbing
- [ ] L-0967 Repeated wrong join passwords block only the offending IP and room pair and refill one attempt after 30 seconds. (RateLimitServiceTest#givenRepeatedWrongPasswords_whenChecked_thenOnlyThatIpAndRoomAreBlockedAndRefillDeterministically)
- [ ] L-0968 Checking join-password eligibility without recording a failure does not consume the failure budget. (RateLimitServiceTest#givenOnlyChecks_whenCheckedManyTimes_thenStillAllowed)
- [ ] L-0969 Disabling rate limiting bypasses join-password lockout limits. (RateLimitServiceTest#givenRateLimitingDisabled_whenWrongPasswordsRecorded_thenNeverBlocked)
- ~~L-0970 Periodic REST bucket cleanup evicts idle REST and password-attempt buckets while keeping recently active ones. (RateLimitServiceTest#givenIdleAndActiveRestBuckets_whenPeriodicRestCleanupRuns_thenOnlyIdleRemoved)~~ plumbing
- ~~L-0971 Rate-limit error messages format wait times using singular seconds, plural seconds, or rounded-up minutes. (RateLimitServiceTest#retryMessageUsesReadableUnits)~~ implied

## Persistence and restart

- [ ] L-0972 Restoring a deck from a snapshot preserves the exact remaining draw order and isolates it from caller mutations. (DeckTest#testRestorePreservesExactFutureDrawOrderAndDefensivelyCopiesSnapshot)
- ~~L-0973 Restoring timer state defensively copies input maps and continues incrementing persisted timer versions. (GameSchedulingTest#restoreConstructor_DefensivelyCopiesMapsAndContinuesTimerVersions)~~ plumbing
- ~~L-0974 Restoring timer state from null maps initializes empty unmodifiable deadline and version snapshots. (GameSchedulingTest#restoreConstructor_NullMaps_ReturnEmptyImmutableSnapshots)~~ plumbing
- [ ] L-0975 Restoring a game from a snapshot preserves all match, seating, betting, timer, and settlement state while keeping settled showdowns idempotent. (GameTest#restoresFullSnapshotAndShowdownSettlementState)
- [ ] L-0976 Restoring a game rejects corrupt snapshots with missing game ID, invalid roster, bad max-players cap, unknown active players, null deck, or null ready gate. (GameTest#rejectsCorruptSnapshotInputs)
- [ ] L-0977 Restoring a game preserves the exact remaining deck draw sequence across streets and fails cleanly if the restored deck is exhausted. (GameTest#preservesRestoredDeckDrawOrderAndEmptyGuards)
- ~~L-0978 Restoring a game defensively copies snapshot collections so caller mutations after restore do not affect the game. (GameTest#isolatesCollectionsBeforeAndAfterBuild)~~ plumbing
- [ ] L-0979 Restoring a game falls back to roster seat order, zero timer versions, and a valid current player when optional fields are missing or stale. (GameTest#appliesSafeFallbacksForSeatOrderTimerVersionsAndCurrentPlayer)
- ~~L-0980 Player equality and hash code match by stable player ID regardless of name or chip changes. (PlayerTest#testEqualsAndHashCodeUseStablePlayerIdAcrossReconstructedInstances)~~ plumbing
- ~~L-0981 Restoring a player from snapshot fields reconstructs identity, cards, chips, bets, hand flags, disconnect state, and ready state. (PlayerTest#testRestoreBuilder)~~ plumbing
- ~~L-0982 Restoring a player with omitted card lists defaults cards to empty and hand rank to no hand. (PlayerTest#testRestoreBuilderHandlesNullCardLists)~~ plumbing
- ~~L-0983 Restoring a player rejects blank name, blank player ID, or negative chips. (PlayerTest#testRestoreBuilderValidatesIdentityAndChips)~~ plumbing
- ~~L-0984 Restoring a ready gate preserves its explicit state, active countdown status, and deadline. (ReadyGateTest#restoreConstructor_ExplicitStatePreserved)~~ plumbing
- ~~L-0985 Restoring a ready gate with a null state is rejected. (ReadyGateTest#restoreConstructor_NullStateThrows)~~ plumbing
- [ ] L-0986 Repairing a closed ready gate or one whose countdown matches its scheduled timer makes no timer changes. (ReadyGateTest#repairRecoveredGate_InactiveOrConsistentTimer_DoesNotBumpTimerVersion)
- [ ] L-0987 Repairing a recovered ready countdown overwrites a mismatched or missing scheduled ready-timeout deadline. (ReadyGateTest#repairRecoveredGate_MismatchedOrMissingScheduledTimer_OverwritesScheduledDeadline)
- [ ] L-0988 Repairing an active countdown with no deadline and fewer than two eligible players transitions to waiting for players. (ReadyGateTest#repairRecoveredGate_NullDeadlineWithFewerThanTwoEligible_MovesToWaitingForPlayers)
- [ ] L-0989 Repairing an active countdown with no deadline and enough eligible players sets the fallback deadline and schedules the timer. (ReadyGateTest#repairRecoveredGate_NullDeadlineWithTwoOrMoreEligible_OpensCountdownWithFallbackDeadline)
- ~~L-0990 Restoring a room preserves all fields, deadlines, and explicit membership IDs while generating IDs for blank or missing entries. (RoomTest#testRestoreBuilderPreservesFieldsAndExplicitMembershipIds)~~ plumbing
- ~~L-0991 Restoring a room fails if the player roster exceeds the room's maximum player capacity. (RoomTest#restoreBuilder_ExceedingMaxPlayers_ThrowsIllegalStateException)~~ plumbing
- ~~L-0992 Room construction and restoration require non-null clock and creation timestamp. (RoomTest#restoreBuilderAndClockConstructor_RejectNullTimestamps)~~ plumbing
- ~~L-0993 Restoring a room rejects duplicate, null, or blank player names. (RoomTest#restoreBuilder_RejectsInvalidPlayerNames)~~ plumbing
- ~~L-0994 Restoring seating with an empty or null hand seat order falls back to the table player list and exposes an unmodifiable snapshot. (TableSeatingTest#restoreConstructor_NullOrEmptyHandSeatOrder_FallsBackToTablePlayersAndReturnsImmutableSnapshot)~~ plumbing
- [ ] L-0995 Health indicator reports DOWN while startup recovery is still running. (PersistenceHealthIndicatorTest#isDownAndRecoveringUntilRecoveryCompletes)
- ~~L-0996 Health indicator reports recovering rather than memory-only when startup recovery is incomplete and saving fails. (PersistenceHealthIndicatorTest#reportsRecoveringRatherThanMemoryOnlyWhenRecoveryIsIncompleteAndSavingFails)~~ plumbing
- [ ] L-0997 Health indicator reports UP once startup recovery completes and persistence is healthy. (PersistenceHealthIndicatorTest#isUpAndDurableWhenRecoveredAndSavingWorks)
- ~~L-0998 Health indicator stays UP and reports memory-only details when saving fails after recovery. (PersistenceHealthIndicatorTest#staysUpButReportsMemoryOnlyWhenSavingFails)~~ plumbing
- [ ] L-0999 Non-health HTTP and WebSocket requests return 503 while startup recovery is running. (RecoveryTrafficGateTest#nonHealthRequestsAreRejectedWhileRecoveryIsRunning)
- [ ] L-1000 Actuator health requests pass through while startup recovery is running. (RecoveryTrafficGateTest#healthChecksPassWhileRecoveryIsRunning)
- [ ] L-1001 All incoming requests pass through once startup recovery completes. (RecoveryTrafficGateTest#everyRequestPassesOnceRecoveryIsComplete)
- [ ] L-1002 HTTP state reads and STOMP gameplay broadcasts continue during a storage write outage and persist the latest state once storage recovers. (PersistenceAvailabilityTransportIT#httpAndStompContinueDuringWriteOutage)
- [ ] L-1003 A failed command rolls back its changes before a queued command on the same room runs so the queued command sees only the prior accepted state. (PersistenceCoordinationIT#rollbackReplacementWhileRequestQueuedObservesCurrentObjectsAndAuthorization)
- [ ] L-1004 Startup recovery holds each room's lock during restoration so concurrent incoming commands wait until recovery finishes. (PersistenceCoordinationIT#persistenceRecoveryCoordinatesUnderRoomCoordinatorAndExcludesIncomingCommands)
- [ ] L-1005 A WAL write outage during a lobby join keeps the accepted state and post-save side effects in memory and saves the state once retry succeeds. (PersistenceCoordinationIT#storageOutageKeepsAcceptedLobbyStateAndPostSaveOrderUntilRetryHeals)
- [ ] L-1006 Queued commands and STOMP subscriptions carrying a retired membership are rejected after player replacement under durable persistence while the new membership persists. (PersistenceCoordinationIT#queuedRetiredMembershipRejectsReplacementUnderDurablePersistence)
- [ ] L-1007 A failed command during a pending WAL retry preserves the pending retry, restores prior connectivity and deadlines, discards rejected effects, and saves accepted state once healed. (PersistenceCoordinationIT#rollbackKeepsRetryRestoresConnectivityAndDeadlinesAndDiscardsRejectedEffects)
- [ ] L-1008 Active gameplay actions and broadcasts continue during a WAL prepare, commit, or flush outage and persist the latest state once storage heals. (PersistenceCoordinationIT#storageOutageKeepsGameplayRunningAndSavesLatestStateOnceHealed)
- [ ] L-1009 A failed room deletion retains a retryable deletion tombstone across subsequent errors and deletes the WAL file once storage heals. (PersistenceCoordinationIT#failedDeletionRetainsAndRetriesDeletionTombstone)
- [ ] L-1010 A rejected command for a nonexistent room during a storage write outage does not degrade persistence or queue a retry. (PersistenceCoordinationIT#rejectedMutationOnMissingRoomDuringWriteOutageDoesNotDegradePersistence)
- [ ] L-1011 A WAL write failure in one room isolates only that room while other rooms continue persisting changes and deleting their WAL files normally. (PersistenceCoordinationIT#perRoomWriteFailureIsolatesFailedRoomWhileOtherRoomPersistsAndDeletes)
- [ ] L-1012 Joining an expired lobby under persistence rejects the join, removes the room and its WAL file, and broadcasts lobby closure for inactivity. (PersistenceCoordinationIT#joiningExpiredLobbyUnderPersistenceRejectsAndClosesLobby)
- [ ] L-1013 Submitting a game action after the inactivity deadline is rejected with GAME_EXPIRED and the inactivity timer abandons the game. (PersistenceCoordinationIT#actingInExpiredGameThrowsGameExpiredAndTimerAbandonsGame)
- [ ] L-1014 Marking ready after the inactivity deadline is rejected with GAME_EXPIRED and the inactivity timer abandons the game. (PersistenceCoordinationIT#readyingInExpiredGameThrowsGameExpiredAndTimerAbandonsGame)
- [ ] L-1015 Claiming a win after the inactivity deadline is rejected with GAME_EXPIRED and the inactivity timer abandons the game. (PersistenceCoordinationIT#claimingWinInExpiredGameThrowsGameExpiredAndTimerAbandonsGame)
- [ ] L-1016 When post-action processing fails, the game state rolls back to before the action and no broadcasts are sent. (PersistenceCoordinationIT#failedApplyTurnOutcomeThrowsAndRollsBackGameState)
- ~~L-1017 Replacing a mutable room aggregate keeps runtime timers active while evicting the aggregate cancels them and drops the room. (PersistenceCoordinationIT#replacementAndEvictionCancelGameTimersAndKeepTheRoom)~~ plumbing
- [ ] L-1018 Executing the cleanup timer after a game ends removes the room and game from memory and deletes the WAL file. (PersistenceCoordinationIT#gameCleanupRemovesRoomAndGameAndDeletesWalFile)
- [ ] L-1019 Rejecting room creation for an already taken room name leaves no WAL file on disk. (PersistenceCoordinationIT#rejectedRoomCreationForTakenNameLeavesNoWalFile)
- [ ] L-1020 When room creation fails mid-command, the room, active game, timers, and WAL file are all cleaned up. (PersistenceCoordinationIT#failedRoomCreationCleansUpRoomsActiveGamesTimersAndWal)
- [ ] L-1021 Unrecoverable WAL enumeration or missing-key failures abort startup without accepting traffic and without quarantining or deleting files. (PersistenceRecoveryTest#unrecoverableStoreFailureAbortsStartupWithoutAcceptingTraffic)
- [ ] L-1022 A WAL snapshot whose room ID disagrees with its WAL file name is quarantined while remaining valid rooms recover. (PersistenceRecoveryTest#mismatchedRoomIdentityQuarantinesWalAndRecoversRemainingRooms)
- [ ] L-1023 A WAL containing a deletion tombstone deletes the WAL file during recovery without restoring a room. (PersistenceRecoveryTest#deletionTombstoneDeletesWalAndDoesNotInvokeHandler)
- [ ] L-1024 Startup recovery holds the room lock around each room's restoration and transitions readiness from refusing to accepting traffic once complete. (PersistenceRecoveryTest#restoreAcquiresRoomLockAroundHandlerAndPublishesReadinessTransitions)
- [ ] L-1025 A recovered room discarded by the restore handler deletes its WAL file without quarantining while valid rooms are kept. (PersistenceRecoveryTest#handlerDiscardDecisionDeletesWalWithoutQuarantine)
- [ ] L-1026 Startup recovery quarantines malformed or unrestorable WAL files to .wal.corrupted while restoring valid lobby and active game rooms. (PersistenceRecoveryTest#startupQuarantinesUnreadableAndUnrestorableRoomsWhileKeepingValidRooms)
- [ ] L-1027 Startup recovery quarantines snapshots containing unrecognized fields while still recovering valid rooms. (PersistenceRecoveryTest#startupQuarantinesSnapshotWithUnknownKeyAndRecoversValidRooms)
- [ ] L-1028 Startup recovery quarantines snapshots missing required fields while still recovering valid rooms. (PersistenceRecoveryTest#startupQuarantinesSnapshotWithMissingKeyAndRecoversValidRooms)
- [ ] L-1029 A snapshot that fails deserialization is quarantined during startup while remaining valid rooms still recover. (PersistenceRecoveryTest#corruptedSnapshotDeserializationFailureQuarantinesWalAndRecoversRemainingRooms)
- [ ] L-1030 A room whose restoration throws an error is quarantined during startup while remaining valid rooms still recover. (PersistenceRecoveryTest#handlerRestorationExceptionQuarantinesWalAndRecoversRemainingRooms)
- [ ] L-1031 When every WAL file is corrupted, startup quarantines them all and finishes startup without crashing. (PersistenceRecoveryTest#allRoomsCorruptedQuarantinesAllAndCompletesStartupWithoutCrash)
- [ ] L-1032 A failure deleting a deletion-tombstone WAL during recovery clears tracking without quarantining the file or aborting recovery. (PersistenceRecoveryTest#tombstoneDeleteFailureDoesNotQuarantineOrAbortRecovery)
- [ ] L-1033 A failure deleting a discarded room WAL during recovery clears tracking without quarantining the file or aborting recovery. (PersistenceRecoveryTest#discardedRoomDeleteFailureDoesNotQuarantineOrAbortRecovery)
- [ ] L-1034 A real WAL delete failure on a discarded or tombstone room during recovery does not quarantine the file or wedge store health. (PersistenceRecoveryTest#realStoreDeleteFailureDuringRecoveryDoesNotQuarantineOrWedgeStoreHealth)
- [ ] L-1035 A password-protected lobby and its player memberships survive a full application restart from the encrypted WAL. (PersistenceRestartIT#privateLobbySurvivesApplicationRestartFromEncryptedWal)
- [ ] L-1036 An active hand restores exact hole cards, state revision, and turn deadline across a full application restart and accepts the next legal action. (PersistenceRestartIT#activeFirstHandRestoresExactCardsAndAcceptsTheNextLegalAction)
- [ ] L-1037 Recovered active-game players receive a fresh disconnect grace period on restart and only the player who fails to reconnect is forfeited on expiry. (PersistenceRestartIT#recoveredGamePlayersGetFreshGraceAndOnlyTheMissingPlayerIsRemoved)
- [ ] L-1038 Recovered lobby players receive a fresh disconnect grace period on restart and only the player who fails to reconnect is removed on expiry. (PersistenceRestartIT#recoveredLobbyPlayersGetFreshGraceAndOnlyTheMissingPlayerIsRemoved)
- [ ] L-1039 Recovery preserves whichever disconnect deadline is later between a player's stored deadline and a fresh grace period from restart. (PersistenceRestartIT#recoveryKeepsTheLaterOfStoredDisconnectDeadlineAndFreshGrace)
- [ ] L-1040 A destroyed lobby deletes its WAL file and does not reappear after a restart. (PersistenceRestartIT#destroyedLobbyDoesNotComeBackAndItsWalIsRemoved)
- [ ] L-1041 A persisted lobby is kept at recovery before its inactivity deadline and discarded along with its WAL once the deadline is reached. (PersistenceRestartIT#lobbyIsDiscardedAtRecoveryOnceItsInactivityDeadlineIsReached)
- [ ] L-1042 A finished game whose cleanup deadline passed during downtime is deleted along with its WAL during recovery. (PersistenceRestartIT#finishedGameWhoseCleanupDeadlinePassedDuringDowntimeIsDeletedAtRecovery)
- [ ] L-1043 A finished game keeps its final result across a restart within the display window until the recovered cleanup timer deletes the room and WAL. (PersistenceRestartIT#finishedGameKeepsItsResultThroughRestartUntilTheRecoveredCleanupTimerFires)
- [ ] L-1044 An active game is preserved before its inactivity deadline and abandoned for inactivity with a cleanup timer once its deadline is reached during downtime. (PersistenceRestartIT#activeGameIsAbandonedAtRecoveryOnceItsInactivityDeadlineIsReached)
- [ ] L-1045 A recovered turn timeout is re-armed for its saved deadline and removes the overdue actor at that exact deadline. (PersistenceRestartIT#recoveredTurnTimeoutIsRearmedAndFiresAtItsSavedDeadline)
- [ ] L-1046 A turn timeout that became overdue during downtime fires on the first timer run after recovery. (PersistenceRestartIT#overdueTurnTimeoutFiresOnTheFirstTimerRunAfterRecovery)
- [ ] L-1047 A prepare-only WAL file left by a crash is deleted during recovery without restoring any room. (PersistenceRestartIT#prepareOnlyWalFileIsDeletedAtRecoveryAndRestoresNoRoom)
- [ ] L-1048 Failed lobby mutations roll back in memory so only accepted lobby changes survive a restart. (PersistenceRestartIT#failedRoomMutationsRollBackAndOnlyAcceptedChangesSurviveRestart)
- [ ] L-1049 Repeated failed game mutations preserve chips and revision so only the latest accepted action survives a restart. (PersistenceRestartIT#repeatedFailedGameMutationsKeepChipsAndTheLatestAcceptedActionSurvivesRestart)
- [ ] L-1050 Serializing and deserializing an active game preserves room settings, password verification, pot, current player, hole cards, and remaining deck order. (RoomSnapshotMapperTest#activeGameRoundTripPreservesExactNextCardsAndGameState)
- [ ] L-1051 Serializing and restoring a room preserves null, small, and far-future inactivity deadlines. (RoomSnapshotMapperTest#restoreSnapshotPreservesTheAcceptedInactivityDeadline)
- [ ] L-1052 Serializing and deserializing a settled game preserves pot settlement, hand payout, timer versions, hand number, ready gate state, and state revision. (RoomSnapshotMapperTest#settledGameEndRoundTripPreservesFinalPotSettlementAndRevision)
- [ ] L-1053 A deserialized settled game preserves its settled state so re-running end settlement or showdown does not double-pay chips. (RoomSnapshotMapperTest#restoredSettledGameRemainsIdempotentAcrossSettleGameEndAndConductShowdown)
- ~~L-1054 Hand payout record defensively copies pot-winning maps to prevent external mutation. (RoomSnapshotMapperTest#handPayoutDefensivelyCopiesAwardMaps)~~ plumbing
- [ ] L-1055 Serializing and deserializing a game paused for a disconnected survivor preserves pending forfeit details, out status, and room membership. (RoomSnapshotMapperTest#pausedForDisconnectedSurvivorRoundTripPreservesOutDepartedPlayerAndRoomMembership)
- [ ] L-1056 Serializing and deserializing a finished game preserves the full retained game-end response, payout, and disconnect deadline. (RoomSnapshotMapperTest#retainedFinishedGameResultRoundTripPreservesFullResponse)
- [ ] L-1057 Serializing and deserializing a mid-street betting round preserves the minimum raise and whether short all-ins reopen raising. (RoomSnapshotMapperTest#midStreetRoundTripPreservesRaiseMinimumAndReopeningLegality)
- [ ] L-1058 Serializing and deserializing an active game preserves room membership separately from departed or out game roster rows. (RoomSnapshotMapperTest#activeGameSnapshotPreservesRoomMembershipSeparatelyFromRetainedGameRows)
- [ ] L-1059 Snapshot deserialization fails with a persistence error when JSON contains unknown properties. (RoomSnapshotMapperTest#deserializeRejectsUnknownProperty)
- [ ] L-1060 Snapshot deserialization fails with a persistence error when JSON is missing a required property. (RoomSnapshotMapperTest#deserializeRejectsMissingCreatorProperty)
- [ ] L-1061 Snapshot deserialization fails with a persistence error when the room players array contains null. (RoomSnapshotMapperTest#deserializeRejectsNullRoomPlayerElement)
- [ ] L-1062 Serializing and deserializing a lobby with a null inactivity deadline preserves the null deadline and host. (RoomSnapshotMapperTest#lobbyRoundTripAcceptsNullInactivityDeadline)
- ~~L-1063 Capturing a snapshot detaches the saved image from subsequent mutations to live game objects. (RoomSnapshotMapperTest#captureSnapshot_DetachesSnapshotFromLiveMutation)~~ plumbing
- ~~L-1064 Mapping a null game returns null and mapping a fresh player copies player fields and empty card lists. (RoomSnapshotMapperTest#toGameState_NullGameAndFreshPlayer_AreHandled)~~ plumbing
- [ ] L-1065 Serializing a password-protected room stores only the password hash, never plaintext, and restores password verification. (RoomSnapshotMapperTest#passwordSecurity_SnapshotSerializesPasswordHashAndNeverPlaintext)
- [ ] L-1066 Serializing a public room stores a null password and restores the room as passwordless. (RoomSnapshotMapperTest#passwordSecurity_PublicRoomSnapshotSerializesNullPassword)
- [ ] L-1067 Serializing and deserializing a room preserves player membership IDs so existing JWT memberships remain valid. (RoomSnapshotMapperTest#snapshotAndRestoreRoom_PreservesPlayerMembershipIds)
- ~~L-1068 Captured snapshot JSON field paths match the independent finished-game fixture shape. (RoomSnapshotMapperTest#captureSnapshot_FieldNames_MatchIndependentFixture)~~ plumbing
- [ ] L-1069 Deserializing a retained finished-game JSON fixture restores the final result and accepts empty hole card lists. (RoomSnapshotMapperTest#deserialize_ValidRetainedFinishedResult_Restores)
- [ ] L-1070 Snapshot deserialization fails when a card array contains a null element. (RoomSnapshotMapperTest#deserialize_NullCardElement_IsRejected)
- [ ] L-1071 Serializing and deserializing an inactivity-abandoned game preserves the abandonment outcome without a winner. (RoomSnapshotMapperTest#abandonedGameRoundTripPreservesOutcomeWithoutWinner)
- [ ] L-1072 Snapshot deserialization rejects mismatched game IDs, negative pots, missing or null readyGateState, and stale properties. (RoomSnapshotMapperTest#deserialize_CorruptGame_IsRejectedWithSpecificMessage)
- ~~L-1073 Snapshot restoration rejects null snapshots, missing room state, blank room IDs, and out-of-range table parameters. (RoomSnapshotMapperTest#restoreSnapshot_InvalidSnapshot_IsRejectedWithSpecificMessage)~~ plumbing
- ~~L-1074 Snapshot restoration accepts minimum and maximum boundary table configuration values. (RoomSnapshotMapperTest#restoreSnapshot_BoundaryRoomParameters_AreAccepted)~~ plumbing
- [ ] L-1075 Restoring a deleted snapshot or serialized deletion tombstone produces a deleted marker with no room or game. (RoomSnapshotMapperTest#restoreSnapshot_DeletedSnapshot_ReturnsDeletedMarker)
- [ ] L-1076 Restoring a room whose stored host is absent falls back to the first current member or keeps the stored host if empty. (RoomSnapshotMapperTest#restoreSnapshot_HostReconciliation_FallsBackThroughMembership)
- ~~L-1077 Capturing a snapshot rejects a null room with a persistence error. (RoomSnapshotMapperTest#captureSnapshot_NullRoom_IsRejected)~~ plumbing
- ~~L-1078 Serializing a null snapshot image is rejected with a persistence error. (RoomSnapshotMapperTest#serialize_NullInputs_AreRejected)~~ plumbing
- [ ] L-1079 Deserializing malformed non-JSON bytes fails with a persistence error. (RoomSnapshotMapperTest#deserialize_GarbageBytes_AreRejected)
- ~~L-1080 Restoring room state with a null players list yields an empty player list and capturing keeps the host. (RoomSnapshotMapperTest#restoreRoom_MissingPlayers_AreHandled)~~ plumbing
- [ ] L-1081 Serializing and deserializing a pre-flop game preserves players, deck, blinds, and hole cards and allows betting actions to continue. (RoomSnapshotMapperTest#testPhase_PreFlop_RoundTripAndActionContinuity)
- [ ] L-1082 Serializing and deserializing a flop game preserves three community cards and remaining deck and allows dealing the turn. (RoomSnapshotMapperTest#testPhase_Flop_RoundTripAndProgression)
- [ ] L-1083 Serializing and deserializing a turn game preserves four community cards and allows dealing the river. (RoomSnapshotMapperTest#testPhase_Turn_RoundTripAndProgression)
- [ ] L-1084 Serializing and deserializing a river game preserves all five community cards and allows conducting showdown. (RoomSnapshotMapperTest#testPhase_River_RoundTripAndShowdown)
- [ ] L-1085 Serializing and deserializing a showdown game preserves the hand payout and allows resetting for a new hand. (RoomSnapshotMapperTest#testPhase_Showdown_RoundTripAndResetForNewHand)
- [ ] L-1086 Serializing and deserializing a settled game preserves whether the hand ended in a contested showdown or an uncontested fold win. (RoomSnapshotMapperTest#testSettlementRoundTrip_PreservesContestedShowdownVersusUncontestedFoldWin)
- [ ] L-1087 Serializing and deserializing a game in COUNTING_DOWN ready-gate state preserves the active countdown and its deadline. (RoomSnapshotMapperTest#testReadyGateState_CountingDown)
- [ ] L-1088 Serializing and deserializing a game in WAITING_FOR_PLAYERS ready-gate state preserves the inactive countdown state. (RoomSnapshotMapperTest#testReadyGateState_WaitingForPlayers)
- [ ] L-1089 Serializing and deserializing a game in CLOSED ready-gate state preserves the closed ready-gate state. (RoomSnapshotMapperTest#testReadyGateState_Closed)
- [ ] L-1090 Serializing and deserializing a game preserves scheduled task deadlines, timer versions, hand number, and state revision. (RoomSnapshotMapperTest#testScheduledTasksAndTimerVersionsRoundTrip)
- ~~L-1091 Repeated calls to seating getters on a game do not mutate captured snapshot state. (RoomSnapshotMapperTest#repeatedSeatingGetterCallsDoNotMutateCapturedSnapshot)~~ plumbing
- ~~L-1092 Nested durable mutations across different rooms are rejected when a room save scope is already active. (DurableMutationAspectTest#nestedMutationCrossRoomBoundaryThrowsPersistenceException)~~ plumbing
- ~~L-1093 Nested durable mutations across different rooms fail when another room's lock is held and persistence is disabled. (DurableMutationAspectTest#nestedCrossRoomMutationThrowsIllegalStateExceptionWhenPersistenceDisabled)~~ plumbing
- ~~L-1094 Nested durable mutations across different rooms fail when another room's lock is held and persistence is enabled. (DurableMutationAspectTest#nestedCrossRoomMutationThrowsIllegalStateExceptionWhenPersistenceEnabled)~~ plumbing
- ~~L-1095 Nested durable mutations on the same room succeed when persistence is disabled while keeping the lock until outer exit. (DurableMutationAspectTest#sameRoomNestedMutationSucceedsWhenPersistenceDisabled)~~ plumbing
- ~~L-1096 Nested durable mutations on the same room share one outer save and run post-save effects once after outer completion. (DurableMutationAspectTest#sameRoomNestedMutationWhenPersistenceEnabledSharesOuterSaveAndFiresPostSaveActionsOnce)~~ plumbing
- ~~L-1097 Concurrent calls on the same room are serialized one at a time when persistence is disabled. (DurableMutationAspectTest#persistenceOrderingAndCoordination_MemoryOnlyMode)~~ plumbing
- [ ] L-1098 A WAL commit failure still runs accepted post-save effects once and allows subsequent commands to proceed. (DurableMutationAspectTest#commitFailureKeepsAcceptedEffectsAndLaterMutationAvailable)
- ~~L-1099 Durable mutation entry rejects null or blank room ID arguments before executing. (DurableMutationAspectTest#blankRoomIdArgumentThrowsPersistenceException)~~ plumbing
- ~~L-1100 Durable mutation entry fails when the method lacks a room or game ID parameter annotation. (DurableMutationAspectTest#methodWithNeitherRoomIdNorGameIdParameterFails)~~ plumbing
- ~~L-1101 Durable mutation entry fails when a method declares both room and game ID parameter annotations. (DurableMutationAspectTest#methodWithBothRoomIdAndGameIdParametersFails)~~ plumbing
- ~~L-1102 Durable mutation entry acquires the lock for the parameter marked as the game ID. (DurableMutationAspectTest#gameIdParameterSelectsTheLockedRoom)~~ plumbing
- ~~L-1103 Durable mutation entry sets the room ID in logging context during execution and restores the prior value afterward. (DurableMutationAspectTest#roomIdIsInLoggingContextDuringMutationAndRestoredAfterward)~~ plumbing
- [ ] L-1104 A WAL prepare failure does not block an accepted command from completing and running its effects. (DurableMutationAspectTest#prepareFailureContinuesMutationAndEffects)
- [ ] L-1105 A snapshot serialization failure does not block an accepted command, its effects, or subsequent commands. (DurableMutationAspectTest#serializationFailureContinuesMutationAndLaterCommand)
- [ ] L-1106 A failed domain command throws its error, discards pending side effects, and skips snapshot serialization. (DurableMutationAspectTest#failedDomainMutationStillRejectsAndDiscardsEffects)
- ~~L-1107 Snapshot capture and serialization run while holding the shared room lock. (DurableMutationAspectTest#captureState_UsesSharedRoomCoordinatorForCaptureAndEncoding)~~ plumbing
- [ ] L-1108 A failure in a post-save callback does not reject the accepted command, degrade persistence, or suppress subsequent callbacks. (DurableMutationAspectTest#callbackFailureDoesNotRejectAcceptedMutationOrSuppressNextCallback)
- [ ] L-1109 A failed command restores in-memory room, game, and player connection state to the pre-mutation state while leaving the WAL unchanged. (DurableMutationAspectTest#failedMutationRestoresPreMutationSnapshotAndConnectionState)
- [ ] L-1110 When room creation fails and no prior room existed, no room aggregate remains registered in memory. (DurableMutationAspectTest#failedCreationEvictsAggregateWhenNoPreMutationRoomExists)
- [ ] L-1111 When no prior room existed in memory, a failed command does not resurrect a leftover WAL record into memory. (DurableMutationAspectTest#failedMutationDoesNotResurrectOldWalWithoutPreMutationRoom)
- [ ] L-1112 During a storage outage, a subsequent failed command rolls back to the latest accepted in-memory state rather than the stale WAL on disk. (DurableMutationAspectTest#failedMutationRollsBackToAcceptedPendingSaveState)
- [ ] L-1113 A transient serialization failure preserves the accepted room state in memory without eviction so later commands succeed. (DurableMutationAspectTest#serializationFailurePreservesAcceptedStateWithoutCorruption)
- [ ] L-1114 When a lobby command fails, the lobby rolls back to its prior state without creating a game or destroying the room. (DurableMutationAspectTest#lobbyMutationFailureEvictsGameAndPreservesLobbyRoom)
- [ ] L-1115 A failed room deletion retains an unsaved tombstone and deletes the WAL file once the retry succeeds. (DurableMutationAspectTest#failedDeletionSaveRetainsAndRetriesDeletionTombstone)
- ~~L-1116 A WAL prepare failure before a rejected command on an existing room queues a retry that heals on the next retry pass. (DurableMutationAspectTest#prepareFailureBeforeRejectedMutationQueuesRetryForExistingRoom)~~ plumbing
- [ ] L-1117 Pending save retries skip rooms whose lock is currently held without blocking and persist them once unlocked. (DurableMutationAspectTest#retryPendingSavesSkipsRoomWhileLockedAndSucceedsOnceUnlocked)
- [ ] L-1118 Repeated saves trigger automatic WAL compaction when the record-count threshold is reached, shrinking the WAL while preserving latest state. (DurableMutationAspectTest#automaticWalCompactionTriggersWhenRecordCountReachesThreshold)
- ~~L-1119 Failing to restore a pre-mutation snapshot during rollback evicts the room from memory and marks the store unhealthy. (DurableMutationAspectTest#rollbackRestorationFailureEvictsRoomAndMarksStoreUnhealthy)~~ plumbing
- ~~L-1120 Failing pre-mutation snapshot capture still allows an accepted command to succeed and heals on post-mutation checkpoint. (DurableMutationAspectTest#preMutationCaptureFailureStillAllowsAcceptedMutationAndQueuesRetry)~~ plumbing
- ~~L-1121 Failing pre-mutation snapshot capture followed by a domain failure evicts the room from memory to prevent dirty state. (DurableMutationAspectTest#preMutationCaptureFailureFollowedByDomainFailureEvictsAggregateToPreventDirtyState)~~ plumbing
- [ ] L-1122 WAL write failures mark a room unsaved across failed retries until a succeeding retry checkpoints the WAL and restores store health. (DurableMutationAspectTest#storeFailuresAreRecordedAndRetryHealsStore)
- ~~L-1123 A rejected command for a nonexistent room during a write outage does not degrade store health or queue a retry. (DurableMutationAspectTest#missingRoomRejectedMutationDuringPrepareOutageDoesNotDegradeStore)~~ duplicate
- ~~L-1124 A WAL write failure in one room leaves other rooms free to perform normal WAL appends and deletions. (DurableMutationAspectTest#otherRoomUsesOrdinaryAppendAndDeletesNormallyWhenAnotherRoomHasWriteFailure)~~ duplicate
- ~~L-1125 Deferred post-save callbacks execute immediately and in order when no save scope is active. (PostSaveActionsTest#runsImmediatelyAndInOrderWhenNoSaveContextIsActive)~~ plumbing
- ~~L-1126 Exceptions thrown by an un-scoped post-save callback are logged with stack trace without propagating. (PostSaveActionsTest#logsFailureWithStackTraceAndReturnsNormallyWhenNoSaveContextIsActive)~~ plumbing
- ~~L-1127 Exceptions thrown by a scoped post-save callback on flush are logged with stack trace and include the room ID. (PostSaveActionsTest#runScopedLogsActionFailureWithStackTrace)~~ plumbing
- ~~L-1128 Deferred callbacks queue until the save scope completes and continue running remaining callbacks if one fails. (PostSaveActionsTest#queuesUntilScopeCompletesAndContinuesAfterActionFailure)~~ plumbing
- ~~L-1129 An exception inside a save scope discards all queued callbacks and clears the active scope. (PostSaveActionsTest#throwingInsideRunScopedDiscardsQueuedActionsAndUnbindsScope)~~ plumbing
- ~~L-1130 A discarded scope drops any queued callbacks without executing them and clears the active scope. (PostSaveActionsTest#runDiscardedDropsQueuedActionsWithoutRunningThem)~~ plumbing
- ~~L-1131 Registering a null post-save callback is rejected with a NullPointerException. (PostSaveActionsTest#rejectsNullAction)~~ plumbing
- ~~L-1132 Registering a null post-save callback fails without disturbing callbacks already queued in the active scope. (PostSaveActionsTest#rejectsNullActionWithoutDisturbingActiveQueue)~~ plumbing
- ~~L-1133 A callback registered while post-save callbacks are executing runs immediately because the scope is already unbound. (PostSaveActionsTest#actionQueuedDuringPostSaveExecutionRunsImmediatelyBecauseScopeIsAlreadyUnbound)~~ plumbing
- [ ] L-1134 Committed WAL payloads recover intact while remaining encrypted without plaintext secrets on disk. (EncryptedWalStoreTest#committedPayloadRecoversWithoutAppearingAsPlaintext)
- [ ] L-1135 An uncommitted WAL prepare frame does not overwrite the last committed room state. (EncryptedWalStoreTest#uncommittedPrepareDoesNotReplaceLastCommittedState)
- [ ] L-1136 A torn final WAL frame is ignored on recovery while tampering inside a committed frame fails closed and degrades the store. (EncryptedWalStoreTest#tornFinalFrameIsIgnoredButCommittedPrefixTamperingFailsClosed)
- [ ] L-1137 Partial WAL frame headers of 1 to 7 bytes are truncated on recovery so subsequent commits append cleanly. (EncryptedWalStoreTest#partialFrameHeaderIsTruncatedSoSubsequentWritesDoNotCorruptWal)
- [ ] L-1138 Recovering a WAL file copied under a different room's name fails closed because frames are bound to their room ID. (EncryptedWalStoreTest#walCopiedToAnotherRoomFailsClosed)
- [ ] L-1139 Recovering a room WAL encrypted under a key missing from the keyring fails with MissingPersistenceKeyException. (EncryptedWalStoreTest#recoverLatestWithMissingKeyThrowsMissingPersistenceKeyException)
- [ ] L-1140 Startup WAL scan fails closed without quarantining the WAL when a historical encryption key is missing and succeeds once the key is restored. (EncryptedWalStoreTest#recoverAllFailsClosedWithoutQuarantiningWalWhenHistoricalKeyIsMissing)
- [ ] L-1141 Compacting a WAL under a rotated keyring re-encrypts the state with the current key so the previous key can be retired. (EncryptedWalStoreTest#rotationCompactsUnderCurrentKeySoOldKeyCanBeRetired)
- [ ] L-1142 A WAL commit failure marks only that room unhealthy and blocks its further appends while other rooms keep committing. (EncryptedWalStoreTest#commitFailureMarksFailedRoomUnhealthyWhileOtherRoomsCanStillAppend)
- [ ] L-1143 WAL compaction and deletion failures throw PersistenceException and mark their stores unhealthy. (EncryptedWalStoreTest#compactionAndDeleteFailuresMarkTheirStoresUnhealthy)
- [ ] L-1144 Recovering a WAL with a torn tail requires a full checkpoint before further appends are permitted. (EncryptedWalStoreTest#recoveredTornTailRequiresCheckpointBeforeFurtherAppends)
- [ ] L-1145 Recovering a never-committed WAL with a torn tail truncates the torn bytes, returns empty, and requires a checkpoint. (EncryptedWalStoreTest#recoverLatestOfNeverCommittedWalWithTornTailReturnsEmptyAfterTruncatingTail)
- [ ] L-1146 Recovering a complete prepare-only WAL returns empty without modifying the file or requiring a checkpoint. (EncryptedWalStoreTest#recoverLatestOfNeverCommittedCompleteWalLeavesFileAndCheckpointStateAlone)
- [ ] L-1147 Attempting to append to an unopened WAL that has a torn tail fails requiring a full checkpoint without modifying the file. (EncryptedWalStoreTest#appendingToColdStoreWithTornTailRequiresCheckpointAndLeavesFileUntouched)
- [ ] L-1148 Startup WAL scan quarantines a WAL containing an unpaired commit and torn tail intact without truncating it. (EncryptedWalStoreTest#recoverAllQuarantinesUnpairedCommitWithTornTailWithoutTruncatingIt)
- [ ] L-1149 Checking whether a WAL has committed state distinguishes committed, prepare-only, and missing WALs without truncating torn tails, deleting orphaned files, or altering checkpoint state. (EncryptedWalStoreTest#hasCommittedStateReportsCommittedStateWithoutTouchingFilesOrTracking)
- [ ] L-1150 Checking whether a tampered WAL has committed state fails without marking the store unhealthy or modifying the file. (EncryptedWalStoreTest#hasCommittedStateFailsOnCorruptWalWithoutRecordingAFailure)
- [ ] L-1151 Checkpointing one failed room clears only that room's failure and leaves other failed rooms unhealthy. (EncryptedWalStoreTest#checkpointOnlyClearsItsOwnRoomFailure)
- [ ] L-1152 A WAL checkpoint writes the documented frame layout and AES-GCM associated data at sequences 1 and 2 and resumes appends at sequence 3. (EncryptedWalStoreTest#checkpointedWalKeepsDocumentedFrameLayoutAndContinuesAtSequenceThree)
- [ ] L-1153 Truncated trailing WAL frame bodies are repaired on recovery so subsequent appends continue cleanly. (EncryptedWalStoreTest#tornTrailingFrameIsTruncatedSoSubsequentWritesDoNotCorruptWal)
- [ ] L-1154 Orphaned .wal.compacting temporary files are deleted on store initialization and during recovery scans. (EncryptedWalStoreTest#orphanedCompactingFilesAreCleanedUpOnStoreInitializationAndRecovery)
- [ ] L-1155 A room with a tampered WAL refuses further appends while other healthy rooms keep writing. (EncryptedWalStoreTest#tamperedRoomRefusesAppendsWhileOtherRoomsKeepWriting)
- [ ] L-1156 Quarantining a corrupted WAL moves it to .wal.corrupted, clears its room tracking, and restores store health. (EncryptedWalStoreTest#quarantineMovesFileClearsTrackingAndRestoresStoreHealth)
- [ ] L-1157 Healthy rooms continue committing and recovering normally after another room's WAL is quarantined. (EncryptedWalStoreTest#healthyRoomKeepsCommittingAfterAnotherRoomIsQuarantined)
- [ ] L-1158 Quarantining a room with no WAL file on disk clears its failure tracking without creating a corrupted file. (EncryptedWalStoreTest#quarantineWhenWalDoesNotExistCleansUpRoomTrackingSafely)
- [ ] L-1159 Quarantining rejects null, spaced, or path-traversal room IDs with PersistenceException. (EncryptedWalStoreTest#quarantineRejectsInvalidRoomIdWithPersistenceException)
- [ ] L-1160 Quarantined .wal.corrupted files are excluded from active WAL counts and startup recovery scans. (EncryptedWalStoreTest#quarantineExcludesQuarantinedFileFromWalCountAndRecoverAll)
- [ ] L-1161 Startup WAL scan quarantines WALs with corrupt headers or tampered ciphertext and recovers remaining valid rooms cleanly. (EncryptedWalStoreTest#recoverAllQuarantinesCorruptedWalFilesAndRecoversRemainingValidRooms)
- [ ] L-1162 Quarantining one room does not clear store errors or restore health while another room still has a write failure or startup recovery failed. (EncryptedWalStoreTest#quarantineDoesNotClearLastErrorWhenAnotherRoomStillHasWriteFailureOrRecoveryFailed)
- [ ] L-1163 Concurrent WAL prepare, commit, and checkpoint operations across distinct rooms persist and recover independently without interference. (EncryptedWalStoreTest#concurrentDistinctRoomsPersistAndRecoverIndependently)
- [ ] L-1164 Deleting a room's WAL succeeds for a failed room or while another room is failed and clears the deleted room's failure tracking. (EncryptedWalStoreTest#deleteSucceedsForFailedRoomOrWhileAnotherRoomIsFailedAndClearsTracking)
- [ ] L-1165 A delete failure on an uncommitted prepare-only WAL during startup recovery clears tracking without quarantining the file or wedging store health. (EncryptedWalStoreTest#recoverAllContinuesWithoutQuarantiningOrWedgingWhenUncommittedWalDeleteFails)
- ~~L-1166 Per-room WAL store operations throw IllegalStateException when called without holding the target room's lock while health checks remain lock-free. (EncryptedWalStoreTest#perRoomOperationsWithoutRoomCoordinatorLockThrowIllegalStateException)~~ plumbing
- [ ] L-1167 Tampering with the AES-GCM authentication tag byte in a WAL frame fails recovery authentication. (EncryptedWalStoreTest#flippingFinalByteInsideGcmTagFailsAuthentication)
- [ ] L-1168 Tampering with the encrypted payload byte in a WAL frame fails recovery authentication. (EncryptedWalStoreTest#flippingCiphertextPayloadByteFailsAuthentication)
- [ ] L-1169 Tampering with the authenticated sequence number in a WAL frame header fails recovery authentication. (EncryptedWalStoreTest#flippingAuthenticatedSequenceByteFailsAuthentication)
- [ ] L-1170 Tampering with a WAL frame magic header is rejected as a corrupt frame header. (EncryptedWalStoreTest#flippingFrameMagicIsReportedAsCorruptFrameHeader)
- [ ] L-1171 A WAL file missing intermediate transaction frames is rejected as gapped. (EncryptedWalStoreTest#walWithMissingTransactionFramesIsRejectedAsGapped)
- [ ] L-1172 A WAL file with out-of-order transaction sequences is rejected. (EncryptedWalStoreTest#walWithReorderedTransactionsIsRejected)
- [ ] L-1173 Committing a superseded WAL prepare transaction is rejected and marks the room unhealthy. (EncryptedWalStoreTest#commitOfSupersededTransactionIsRejectedAndDegradesRoom)
- [ ] L-1174 Committing the same WAL transaction twice is rejected. (EncryptedWalStoreTest#committingTheSameTransactionTwiceIsRejected)
- [ ] L-1175 A flush failure after writing a WAL commit degrades the room and requires a full checkpoint before further recovery. (EncryptedWalStoreTest#flushFailureAfterWriteDegradesRoomUntilCheckpointRepairsIt)
- [ ] L-1176 Deleting a room WAL fails closed and preserves the WAL file after startup recovery has failed. (EncryptedWalStoreTest#deleteFailsClosedAndPreservesWalAfterStartupRecoveryFailed)
- [ ] L-1177 Startup WAL scan fails closed when the store already has unsaved room failures. (EncryptedWalStoreTest#recoverAllFailsClosedWhenStoreIsAlreadyUnhealthy)
- [ ] L-1178 WAL size tracking reflects zero when absent, grows on prepare and commit, shrinks on compaction, and resets on deletion. (EncryptedWalStoreTest#walSizeTracksTheFileOnDisk)
- [ ] L-1179 Clearing a room's WAL tracking resets its failure state, checkpoint requirement, and cached sequence number. (EncryptedWalStoreTest#clearRoomTrackingForgetsCachedSequenceFailureAndCheckpointRequirement)
- [ ] L-1180 Keyring returns the configured current AES key and resolves previous rotated keys by ID. (EncryptionKeyringTest#returnsCurrentKeyAndSupportsRotatedPreviousKeys)
- [ ] L-1181 Requesting an unknown or empty key ID from the keyring throws MissingPersistenceKeyException. (EncryptionKeyringTest#unknownKeyIdThrowsMissingPersistenceKeyException)
- [ ] L-1182 Constructing a keyring with a null or blank current key ID fails with PersistenceException. (EncryptionKeyringTest#blankCurrentKeyIdIsRejected)
- [ ] L-1183 Constructing a keyring whose current key ID is missing from the key map fails with MissingPersistenceKeyException. (EncryptionKeyringTest#currentKeyIdAbsentFromKeysIsRejectedAsMissingKey)
- [ ] L-1184 Constructing a keyring with a non-256-bit current key is rejected. (EncryptionKeyringTest#non256BitCurrentKeyIsRejectedOnConstruction)
- [ ] L-1185 Constructing a keyring with a non-256-bit previous key is rejected. (EncryptionKeyringTest#non256BitPreviousKeyIsRejectedOnConstruction)
- [ ] L-1186 Keyring factory decodes valid Base64-encoded 256-bit AES keys. (EncryptionKeyringTest#fromBase64DecodesKeys)
- [ ] L-1187 Keyring factory rejects invalid Base64 key strings. (EncryptionKeyringTest#fromBase64RejectsInvalidBase64)
- [ ] L-1188 Keyring factory rejects Base64-decoded keys that are not 256-bit. (EncryptionKeyringTest#fromBase64RejectsDecodedKeyThatIsNot256Bit)
- [ ] L-1189 Maps PersistenceException on /ready and /unready frames to the generic readiness fallback without leaking WAL details or showing action-amount copy. (WebSocketExceptionHandlerTest#persistenceExceptionOnReadinessUsesReadinessFallback)
- ~~L-1190 Persistence is disabled by default in application properties via POKER_PERSISTENCE_ENABLED fallback false. (ConfigContractIT#givenApplicationProperties_whenChecked_thenPersistenceHasSafeDefaultFalse)~~ plumbing
- ~~L-1191 Persistence configuration resolves to disabled when POKER_PERSISTENCE_ENABLED is unset. (ConfigContractIT#givenUnsetEnvironmentVariable_whenResolvingPersistenceProperty_thenDefaultsToFalse)~~ plumbing
- ~~L-1192 Persistence configuration enables persistence when POKER_PERSISTENCE_ENABLED is true. (ConfigContractIT#givenEnvironmentVariableSet_whenResolvingPersistenceProperty_thenUsesIt)~~ plumbing
- [ ] L-1193 Recovered disconnect scheduling replaces prior timers, updates room absence state, reconciles active sockets, and evicts expired members. (WebSocketEventListenerTest#scheduleRecoveredDisconnect_ReplacesExistingTimerAndEvictsOrReconcilesActiveSession)
- ~~L-1194 Defers all six broadcast and private send methods until the post-save queue commits. (GameStateServiceTest#sendMethods_AreDeferredUntilThePostSaveQueueRuns)~~ plumbing
- ~~L-1195 Discards all queued broadcast and private send messages if the post-save queue is rolled back. (GameStateServiceTest#sendMethods_AreDiscardedWhenThePostSaveQueueIsCleared)~~ plumbing
- ~~L-1196 Freezes queued public and private game state payloads at queue time before subsequent in-memory mutations occur. (GameStateServiceTest#broadcastGameState_QueuedPayloadsAreFrozenBeforeLaterGameMutations)~~ plumbing
- ~~L-1197 Freezes the queued showdown broadcast payload at queue time before subsequent in-memory mutations occur. (GameStateServiceTest#broadcastShowdownResults_QueuedPayloadIsFrozenBeforeLaterGameMutations)~~ plumbing
- ~~L-1198 Freezes the queued auto-advance broadcast payload at queue time before subsequent in-memory mutations occur. (GameStateServiceTest#broadcastGameStateWithAutoAdvance_QueuedPayloadIsFrozenBeforeLaterGameMutations)~~ plumbing
- ~~L-1199 Delivers the exact frozen game-end response that was queued before subsequent in-memory mutations occur. (GameStateServiceTest#sendGameEnd_QueuedResponseIsFrozenBeforeLaterGameMutations)~~ plumbing
- ~~L-1200 Freezes the queued private notification recipient membership at queue time before later membership replacement occurs. (GameStateServiceTest#sendPrivatePlayerNotification_QueuedRecipientIsFrozenBeforeMembershipChanges)~~ plumbing
- ~~L-1201 Delivers queued action-error feedback to the originating session after the post-save queue commits. (GameStateServiceTest#sendActionError_QueuedFeedbackIsDeliveredToTheOriginSessionAfterThePostSaveQueueRuns)~~ plumbing
- [ ] L-1202 Does nothing when resuming recovered timers for a room with no active game. (RecoveredRoomTimerServiceTest#resumeRecoveredTimersNoOpsWhenGameNotActive)
- [ ] L-1203 Reschedules a missing ready-timeout task using the existing countdown deadline after recovery without broadcasting game state. (RecoveredRoomTimerServiceTest#resumeRecoveredTimersReschedulesMissingReadyTimeoutWithoutBroadcast)
- [ ] L-1204 Repairs a missing ready-countdown deadline on a recovered counting-down game, schedules the ready timeout, and broadcasts updated state. (RecoveredRoomTimerServiceTest#resumeRecoveredTimersRepairsMissingCountdownDeadlineBroadcastsAndSchedulesTimer)
- [ ] L-1205 Schedules the game inactivity timer using the room's stored deadline for a recovered active game. (RecoveredRoomTimerServiceTest#scheduleInactivityTimerSchedulesGameInactivityForActiveGame)
- [ ] L-1206 Skips scheduling an inactivity timer when restoring an already finished game. (RecoveredRoomTimerServiceTest#scheduleInactivityTimerSkipsFinishedGame)
- [ ] L-1207 Skips scheduling an inactivity timer when the recovered room has no inactivity deadline. (RecoveredRoomTimerServiceTest#scheduleInactivityTimerSkipsNullDeadline)
- [ ] L-1208 Schedules the lobby inactivity timer for a recovered lobby room that has no active game. (RecoveredRoomTimerServiceTest#scheduleInactivityTimerSchedulesLobbyInactivity)
- ~~L-1209 Requires the room lock to be held before scheduling recovered disconnect grace timers. (RecoveredRoomTimerServiceTest#scheduleDisconnectGraceRequiresRoomLockToBeHeld)~~ plumbing
- [ ] L-1210 Applies a fresh disconnect grace deadline to recovered lobby players upon restart. (RecoveredRoomTimerServiceTest#scheduleDisconnectGraceAppliesFreshGraceForLobbyPlayers)
- ~~L-1211 Returns null for a missing room aggregate and returns the stored room and game after install. (RoomAggregateStoreTest#findReturnsLiveRoomAndGame)~~ plumbing
- [ ] L-1212 Marks the room as started and schedules the game inactivity timer when replacing an aggregate with a game. (RoomAggregateStoreTest#replaceWithGameSchedulesInactivityTimer)
- [ ] L-1213 Drops the active game and leaves the room as an unstarted lobby when replacing an aggregate without a game. (RoomAggregateStoreTest#replaceWithoutGameRemovesLiveGame)
- [ ] L-1214 Removes both room and active game and cancels the lobby inactivity timer on aggregate removal. (RoomAggregateStoreTest#removeDropsRoomAndGame)
- ~~L-1215 Requires the room lock to be held for all RoomAggregateStore operations. (RoomAggregateStoreTest#methodsRequireRoomLock)~~ plumbing
- ~~L-1216 Requires the room lock to be held before restoring a recovered room aggregate. (RoomRestoreServiceTest#restoreRequiresRoomLockToBeHeld)~~ plumbing
- [ ] L-1217 Discards a recovered lobby whose inactivity deadline has expired without restoring it or scheduling timers. (RoomRestoreServiceTest#expiredLobbyReturnsDiscardWithoutRestoring)
- [ ] L-1218 Restores a recovered lobby with a future deadline and schedules both its lobby inactivity timer and fresh disconnect grace timers. (RoomRestoreServiceTest#lobbyWithFutureDeadlineRestoresSchedulesInactivityAndDisconnectGrace)
- [ ] L-1219 Discards a recovered finished game whose cleanup deadline has already expired without restoring it. (RoomRestoreServiceTest#expiredCleanupGameReturnsDiscardWithoutRestoring)
- [ ] L-1220 Restores an active game whose inactivity deadline has passed and immediately abandons it without resuming normal gameplay timers. (RoomRestoreServiceTest#inactiveActiveGameIsAbandonedOnRestoreWithoutResumingNormalTimers)
- [ ] L-1221 Restores an active game by marking players disconnected, clearing ready flags, preserving valid longer deadlines or applying fresh grace, and resuming timers. (RoomRestoreServiceTest#activeGameRestoresDeadlinesSchedulesInactivityAndResumesTimers)
- [ ] L-1222 Restores an unexpired finished game by resuming only its cleanup timer and skipping game inactivity scheduling. (RoomRestoreServiceTest#unexpiredFinishedGameSkipsGameInactivityAndResumesCleanupTimer)
- [ ] L-1223 Rolls back partially registered room, game, and pending disconnect timers if resuming game timers fails during restore. (RoomRestoreServiceTest#restoreEvictsPartiallyRegisteredAggregatesWhenResumeTimersThrows)
- [ ] L-1224 Rolls back partially registered room, game, and pending disconnect timers if abandoning an inactive game fails during restore. (RoomRestoreServiceTest#restoreEvictsPartiallyRegisteredAggregatesWhenAbandonGameThrows)
- [ ] L-1225 Rolls back partially registered lobby and pending disconnect timers if scheduling lobby disconnect grace fails during restore. (RoomRestoreServiceTest#restoreEvictsPartiallyRegisteredLobbyWhenDisconnectSchedulingThrows)

## Refusal mapping table

Every refusal produced by the old server, verified against the production source code. Ticket 13 (`web`) must reproduce these responses line for line.

### 1. HTTP infrastructure, security, CORS, and Bean Validation (`web`-only)

These refusals happen in filters, CORS, Spring MVC/Jackson decoding, or Bean Validation before any `Room`/`runtime` rule executes. All `ProblemDetail` responses use `Content-Type: application/problem+json` with `status`, `title` (standard HTTP reason phrase), and `detail`. None charge the join-password counter.

| Trigger / Filter | Refusal condition | Layer / `RejectionCode` | HTTP status | `ProblemDetail` `detail` text (or response body) | Charges join-password counter? |
| --- | --- | --- | --- | --- | --- |
| Any non-`/actuator/health*` request during startup recovery | `RecoveryTrafficGate`: `!recovery.isComplete()` | `web` | `503` | Servlet `sendError(503, "Recovery is not complete")` | No |
| Any HTTP request with body > 10,240 bytes | `PayloadSizeFilter`: declared `Content-Length > 10240` or unknown/chunked stream > 10,240 bytes | `web` | `413` | `"Request payload too large. Maximum allowed is 10KB."` | No |
| `POST /api/room/create` or `POST /api/room/join` over REST IP cap | `EndpointRateLimitFilter`: > 20 req/min per `(clientIp, path)` (OPTIONS preflight skipped) | `web` | `429` (+ `Retry-After`) | `RateLimitService.tooManyRequestsMessage(retryAfterSeconds)`: `"Too many requests. Please try again in <N> second(s)."` or `"Too many requests. Please try again in <M> minutes."` | No |
| CORS preflight or actual request from disallowed origin / disallowed method | Spring CORS (`CorsConfigurationSource`): origin not in `app.security.cors.allowed-origins` or method not in `GET, POST, OPTIONS` | `web` | `403` | Empty / Spring CORS rejection | No |
| Protected endpoint without `Authorization: Bearer ...` or non-Bearer scheme | `SecurityConfig` `authenticationEntryPoint` | `web` | `401` | `"Session expired or invalid token"` | No |
| Any HTTP request with invalid, expired, tampered, or claim-missing Bearer JWT | `JwtAuthenticationFilter` (`jwtService.parseValidPrincipal` empty) | `web` | `401` | `"Session expired or invalid token"` | No |
| `POST /api/room/create` malformed JSON | `ControllerExceptionHandler` (`HttpMessageNotReadableException`) | `web` | `400` | `"Malformed JSON request payload"` | No |
| `POST /api/room/join` malformed JSON | `ControllerExceptionHandler` (`HttpMessageNotReadableException`) | `web` | `400` | `"Malformed JSON request payload"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | Blank `roomName` | `web` | `400` | `"Room name is required"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `roomName.length > 50` | `web` | `400` | `"Room name must be 50 characters or less"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `roomName` contains control chars (`\p{Cntrl}`) | `web` | `400` | `"Room name cannot contain control characters"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `roomName` contains format chars (`\p{Cf}`) | `web` | `400` | `"Input contains illegal format characters."` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `roomName` contains HTML tags (`<...>`) | `web` | `400` | `"Input contains illegal HTML tags."` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | Blank `playerName` | `web` | `400` | `"Player name is required"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `playerName.length > 30` | `web` | `400` | `"Player name must be 30 characters or less"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `playerName` contains control chars | `web` | `400` | `"Player name cannot contain control characters"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `playerName` contains format chars | `web` | `400` | `"Input contains illegal format characters."` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `playerName` contains HTML tags | `web` | `400` | `"Input contains illegal HTML tags."` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `maxPlayers` null (`@NotNull`) | `web` | `400` | Default Bean Validation message (`"must not be null"`) | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `maxPlayers < 2` | `web` | `400` | `"Minimum 2 players required"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `maxPlayers > 10` | `web` | `400` | `"Maximum 10 players allowed"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `smallBlind` null (`@NotNull`) | `web` | `400` | Default Bean Validation message (`"must not be null"`) | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `smallBlind < 1` | `web` | `400` | `"Small blind must be at least 1"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `smallBlind > 10000` | `web` | `400` | `"Small blind cannot exceed 10,000"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `bigBlind` null (`@NotNull`) | `web` | `400` | Default Bean Validation message (`"must not be null"`) | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `bigBlind < 2` | `web` | `400` | `"Big blind must be at least 2"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `bigBlind > 20000` | `web` | `400` | `"Big blind cannot exceed 20,000"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `buyIn` null (`@NotNull`) | `web` | `400` | Default Bean Validation message (`"must not be null"`) | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `buyIn < 20` | `web` | `400` | `"Buy-in must be at least 20"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `buyIn > 1000000` | `web` | `400` | `"Buy-in cannot exceed 1,000,000"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `password.length > 50` | `web` | `400` | `"Password must be 50 characters or less"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `password` contains control chars | `web` | `400` | `"Password cannot contain control characters"` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `password` UTF-8 bytes > 72 | `web` | `400` | `"Password must be at most 72 UTF-8 bytes."` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `bigBlind < 2 * smallBlind` (`@AssertTrue`) | `web` / `INVALID_ROOM_SETTINGS` | `400` | `"Big blind must be at least twice the small blind."` | No |
| `POST /api/room/create` Bean Validation (`@Valid`) | `buyIn < bigBlind` (`@AssertTrue`) | `web` / `INVALID_ROOM_SETTINGS` | `400` | `"Buy-in must be at least the big blind amount."` | No |
| `POST /api/room/join` Bean Validation (`@Valid`) | Blank / overlong / control / format / HTML `roomName` or `playerName`, or `password` > 50 chars / control chars / > 72 UTF-8 bytes | `web` | `400` | Same exact field messages as `CreateRoomRequest` above | No |
| Any HTTP route | Missing required query/form parameter (`MissingServletRequestParameterException`) | `web` | `400` | `"Required parameter '<name>' is missing"` | No |
| Any HTTP route | `IllegalArgumentException` outside domain exceptions (e.g. `InputSanitizer`) | `web` | `400` | `"Invalid request"` | No |
| Any HTTP route | `SecurityException` outside domain exceptions | `web` | `403` | `"Access denied"` | No |
| Any HTTP route | Unresolvable route (`NoResourceFoundException`) | `web` | `404` | Empty body | No |
| Any HTTP route | Unsupported HTTP method (`HttpRequestMethodNotSupportedException`) | `web` | `405` | `"HTTP method not supported for this endpoint"` | No |
| Any HTTP route | Unacceptable `Accept` header (`HttpMediaTypeNotAcceptableException`) | `web` | `406` | Empty body | No |
| Any HTTP route | Unsupported `Content-Type` (`HttpMediaTypeNotSupportedException`) | `web` | `415` | `"Content-Type not supported"` | No |
| Any HTTP route | Unexpected `Exception` / `IllegalStateException` | `web` | `500` | `"An unexpected error occurred"` | No |

### 2. HTTP REST domain and authorization refusals

| Endpoint | Refusal condition | Proposed `RejectionCode` | HTTP status | `ProblemDetail` `detail` text | Charges join-password counter? |
| --- | --- | --- | --- | --- | --- |
| `POST /api/room/create` | `bigBlind < 2 * smallBlind` (room invariant fallback) | `INVALID_ROOM_SETTINGS` | `400` | `"Big blind must be at least twice the small blind."` | No |
| `POST /api/room/create` | `buyIn < bigBlind` (room invariant fallback) | `INVALID_ROOM_SETTINGS` | `400` | `"Buy-in must be at least the big blind amount."` | No |
| `POST /api/room/create` | Active (non-finished) room already uses `roomName` (case-insensitive) | `ROOM_NAME_TAKEN` | `400` | `"Room name '<sanitizedRoomName>' is already taken. Please choose a different name."` | No |
| `POST /api/room/join` | No active room matches `roomName` | `ROOM_NOT_FOUND` | `404` | `"Room not found"` | No |
| `POST /api/room/join` | Wrong-password rate limit exhausted for `(clientIp, roomId)` (10 failures / 5 min) | `web` (`RateLimitService`) | `429` (+ `Retry-After`) | `RateLimitService.tooManyRequestsMessage(retryAfterSeconds)` | No |
| `POST /api/room/join` | Lobby inactivity deadline elapsed (closes lobby before join) | `ROOM_EXPIRED` | `400` | `"Room has expired due to inactivity."` | No |
| `POST /api/room/join` | Game already started | `GAME_ALREADY_STARTED` | `400` | `"Cannot join room. The game has already started."` | No |
| `POST /api/room/join` | Room password is set and supplied password does not match | `WRONG_PASSWORD` | `400` | `"Invalid password"` | **Yes** |
| `POST /api/room/join` | Room has reached `maxPlayers` | `ROOM_FULL` | `400` | `"Room is full"` | No |
| `POST /api/room/join` | `playerName` already in room (case-insensitive) | `NAME_TAKEN` | `400` | `"Player name already taken"` | No |
| `GET /api/room/{roomId}` | Principal missing / non-`PlayerPrincipal` | `web` (`SecurityUtils`) | `403` | `"Invalid authentication principal"` | No |
| `GET /api/room/{roomId}` | JWT `roomId` does not match path `{roomId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this room."` | No |
| `GET /api/room/{roomId}` | Room does not exist, or lobby expired (closes lobby) | `ROOM_NOT_FOUND` / `ROOM_EXPIRED` | `404` | `"Room not found"` | No |
| `GET /api/room/{roomId}` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `POST /api/room/{roomId}/leave` | JWT `roomId` does not match path `{roomId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this room."` | No |
| `POST /api/room/{roomId}/leave` | Room does not exist, or lobby expired (closes lobby) | `ROOM_NOT_FOUND` / `ROOM_EXPIRED` | `404` | `"Room not found"` | No |
| `POST /api/room/{roomId}/leave` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `POST /api/room/{roomId}/start-game` | JWT `roomId` does not match path `{roomId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this room."` | No |
| `POST /api/room/{roomId}/start-game` | Room does not exist, or lobby expired (closes lobby) | `ROOM_NOT_FOUND` / `ROOM_EXPIRED` | `404` | `"Room not found"` | No |
| `POST /api/room/{roomId}/start-game` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `POST /api/room/{roomId}/start-game` | Caller is not the room host | `NOT_HOST` | `403` | `"Only the room host can start the game. Please ask the host to start."` | No |
| `POST /api/room/{roomId}/start-game` | Game has already started for this room | `GAME_ALREADY_STARTED` | `400` | `"Game has already started for this room."` | No |
| `POST /api/room/{roomId}/start-game` | Fewer than 2 players in the room | `NOT_ENOUGH_PLAYERS` | `403` | `"Need at least 2 players to start game. Please wait for more players to join."` | No |
| `GET /api/game/{gameId}/state` | JWT `roomId` does not match path `{gameId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this game."` | No |
| `GET /api/game/{gameId}/state` | Room missing (`Room not found`) | `ROOM_NOT_FOUND` | `404` | `"Room not found"` | No |
| `GET /api/game/{gameId}/state` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `GET /api/game/{gameId}/state` | Game not started, cleanup deadline expired, or game already over | `GAME_NOT_FOUND` | `404` | `"Game not found"` | No |
| `GET /api/game/{gameId}/state` | Caller is not in the game's roster (fallback guard) | `NOT_IN_GAME` | `403` | `"You are no longer part of this game."` | No |
| `GET /api/game/{gameId}/private-state` | JWT `roomId` does not match path `{gameId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this game."` | No |
| `GET /api/game/{gameId}/private-state` | Room missing | `ROOM_NOT_FOUND` | `404` | `"Room not found"` | No |
| `GET /api/game/{gameId}/private-state` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `GET /api/game/{gameId}/private-state` | Game not started, cleanup deadline expired, or game already over | `GAME_NOT_FOUND` | `404` | `"Game not found"` | No |
| `GET /api/game/{gameId}/private-state` | Caller is not in the game's roster (fallback guard) | `NOT_IN_GAME` | `403` | `"You are no longer part of this game."` | No |
| `GET /api/game/{gameId}/review` | JWT `roomId` does not match path `{gameId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this game."` | No |
| `GET /api/game/{gameId}/review` | Room missing | `ROOM_NOT_FOUND` | `404` | `"Room not found"` | No |
| `GET /api/game/{gameId}/review` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `GET /api/game/{gameId}/review` | Game missing or cleanup deadline expired | `GAME_NOT_FOUND` | `404` | `"Game not found"` | No |
| `GET /api/game/{gameId}/review` | Game has not finished yet | `GAME_STILL_RUNNING` | `409` | `"Game has not finished"` | No |
| `GET /api/game/{gameId}/review` | Caller did not participate in the finished game | `NOT_IN_GAME` | `403` | `"You are not part of this game's game result."` | No |
| `POST /api/game/{gameId}/claim-win` | JWT `roomId` does not match path `{gameId}` | `web` (`PlayerPrincipal`) | `403` | `"Token is not valid for this game."` | No |
| `POST /api/game/{gameId}/claim-win` | Room missing | `ROOM_NOT_FOUND` | `404` | `"Room not found"` | No |
| `POST /api/game/{gameId}/claim-win` | Stale or mismatched `membershipId` | `MEMBERSHIP_ENDED` | `401` | `"Token membership is stale or invalid."` | No |
| `POST /api/game/{gameId}/claim-win` | Game missing or cleanup deadline expired | `GAME_NOT_FOUND` | `404` | `"Game not found"` | No |
| `POST /api/game/{gameId}/claim-win` | Game inactivity deadline has elapsed (refuses without abandoning immediately) | `GAME_EXPIRED` | `400` | `"Game has expired due to inactivity."` | No |
| `POST /api/game/{gameId}/claim-win` | Game was already abandoned due to inactivity | `GAME_ABANDONED` | `400` | `"Game was abandoned due to inactivity."` | No |
| `POST /api/game/{gameId}/claim-win` | Caller cannot claim win right now (opponent connected, etc.) | `CLAIM_WIN_NOT_AVAILABLE` | `403` | `"Cannot claim win right now."` | No |

### 3. STOMP transport, security, and rate-limit refusals (`ERROR` frame + session close)

All refusals in this section terminate the WebSocket/STOMP session with a STOMP `ERROR` frame (`SUBSCRIBE` refusals send **zero** `RECEIPT` frames).

| Frame / Handshake | Refusal condition | Origin / Interceptor | Server response (`ERROR` `message` header or HTTP) | Session state | Charges join-password counter? |
| --- | --- | --- | --- | --- | --- |
| HTTP `GET /ws` upgrade | `Origin` header not in `app.security.cors.allowed-origins` | Spring WebSocket origin check | HTTP `403 Forbidden` (no upgrade) | Not connected | No |
| HTTP `/ws/**` during startup | `!recovery.isComplete()` | `RecoveryTrafficGate` | HTTP `503 Service Unavailable` | Not connected | No |
| STOMP `CONNECT` | Missing or non-`Bearer ` `Authorization` header | `WebSocketAuthInterceptor` | `ERROR` `"Missing WebSocket authorization token"` | Closed | No |
| STOMP `CONNECT` | Invalid, expired, or claim-missing JWT | `WebSocketAuthInterceptor` | `ERROR` `"Invalid WebSocket authorization token"` | Closed | No |
| STOMP `CONNECT` | Room exists and caller's `(playerName, membershipId)` is not active (or claim blank) | `WebSocketAuthInterceptor` (`MEMBERSHIP_ENDED`) | `ERROR` `"Token membership is stale or invalid."` | Closed | No |
| STOMP `SUBSCRIBE` | Unauthenticated session (no `PlayerPrincipal`) | `WebSocketAuthInterceptor` | `ERROR` `"Unauthorized: No principal found for subscription"` | Closed (no `RECEIPT`) | No |
| STOMP `SUBSCRIBE` | Room exists and caller's `(playerName, membershipId)` is not active | `WebSocketAuthInterceptor` (`MEMBERSHIP_ENDED`) | `ERROR` `"Token membership is stale or invalid."` | Closed (no `RECEIPT`) | No |
| STOMP `SUBSCRIBE` | `/room/{id}` or `/game/{id}` where `{id}` != principal `roomId` (including `/game/{id}/player-name/{other}/private`) | `WebSocketAuthInterceptor` | `ERROR` `"Forbidden: You are not authorized to subscribe to this destination."` | Closed (no `RECEIPT`) | No |
| STOMP `SEND` | Destination null, does not start with `/app/`, or blank after `/app/` | `WebSocketAuthInterceptor` | `ERROR` `"Access denied: SEND destination must start with /app/"` | Closed | No |
| STOMP `SEND` | Unauthenticated session (no `PlayerPrincipal`) | `WebSocketAuthInterceptor` | `ERROR` `"User not authorized for this room destination"` | Closed | No |
| STOMP `SEND` | Destination has a room segment not matching principal `roomId` | `WebSocketAuthInterceptor` | `ERROR` `"User not authorized for this room destination"` | Closed | No |
| STOMP `SEND` | Room exists and caller's `(playerName, membershipId)` is not active | `WebSocketAuthInterceptor` (`MEMBERSHIP_ENDED`) | `ERROR` `"Token membership is stale or invalid."` | Closed | No |
| STOMP `SEND` | Rate limit exceeded (> 5 `SEND` frames/sec for `playerName:roomId`) | `WebSocketRateLimitInterceptor` | `ERROR` `"Message rate limit exceeded. Maximum 5 messages per second allowed."` | Closed | No |

### 4. STOMP application feedback refusals (`/user/queue/private`, session stays OPEN)

Delivered to the caller's `/user/queue/private` as `PlayerFeedbackResponse(type, message, code, action)`. None close the STOMP session.

#### 4a. `/app/{gameId}/action` refusals (`type = ACTION_ERROR` when `action` is recoverable)

| Condition | Proposed `RejectionCode` | Feedback `code` | Feedback `action` | Exact feedback `message` | Charges join-password counter? |
| --- | --- | --- | --- | --- | --- |
| Room no longer exists (`room == null` passes `WebSocketAuthInterceptor`) OR game not started (`game == null`) | `ROOM_NOT_FOUND` / `GAME_NOT_FOUND` | `GAME_NOT_FOUND` | Requested `PlayerAction` | `"This game is no longer available."` | No |
| Game inactivity deadline has elapsed | `GAME_EXPIRED` | `GAME_EXPIRED` | Requested `PlayerAction` | `"Game has expired due to inactivity"` | No |
| Game already finished (`game.isGameOver()`) | `GAME_FINISHED` | `GAME_FINISHED` | Requested `PlayerAction` | `"This game has already ended."` | No |
| Hand already in `SHOWDOWN` | `HAND_COMPLETE` | `HAND_COMPLETE` | Requested `PlayerAction` | `"This hand is over. Wait for the next one."` | No |
| Hand is auto-advancing all-in streets | `HAND_ADVANCING` | `HAND_ADVANCING` | Requested `PlayerAction` | `"The next cards are being dealt. Wait for your turn."` | No |
| Turn deadline already elapsed (`now >= turnDeadline`) | `TURN_EXPIRED` | `TURN_EXPIRED` | Requested `PlayerAction` | `"Your time ran out for this turn."` | No |
| Caller is not the current acting player | `NOT_YOUR_TURN` | `NOT_YOUR_TURN` | Requested `PlayerAction` | `"It's not your turn yet."` | No |
| Current actor is marked disconnected | `PLAYER_DISCONNECTED` | `DISCONNECTED` | Requested `PlayerAction` | `"You're disconnected. Reconnect to take your turn."` | No |
| Player cannot act in the current hand (out/folded/all-in) | `ILLEGAL_ACTION` | `ACTION_NOT_AVAILABLE` | Requested `PlayerAction` | `"You can't act in this hand."` | No |
| `CHECK` while facing an active bet (`owed > 0`) | `CHECK_NOT_AVAILABLE` | `CHECK_NOT_AVAILABLE` | `CHECK` | `"You can't check: there's <owed> to call. Call, raise or fold."` | No |
| `CALL` when nothing is owed (`owed == 0`) | `CALL_NOT_AVAILABLE` | `CALL_NOT_AVAILABLE` | `CALL` | `"There's nothing to call. Check instead."` | No |
| `BET` when a bet is already active (`currentHighestBet > 0`) | `BET_NOT_AVAILABLE` | `BET_NOT_AVAILABLE` | `BET` | `"There's already a bet of <currentHighestBet>. Call or raise instead."` | No |
| `BET` / `RAISE` / aggressive `ALL_IN` when every opponent is already all-in | `BET_NOT_AVAILABLE` / `RAISE_NOT_AVAILABLE` | `BET_NOT_AVAILABLE` (`BET`) / `RAISE_NOT_AVAILABLE` (`RAISE` or `ALL_IN`) | Requested `PlayerAction` | `"Everyone else is all in. Call or fold."` (if `owed > 0`) or `"Everyone else is all in. Check or fold."` (if `owed == 0`) | No |
| `BET` with `amount == 0` in domain validation fallback | `ILLEGAL_ACTION` | `BET_AMOUNT_REQUIRED` | `BET` | `"Enter a bet greater than 0."` | No |
| `BET` / `RAISE` with `amount > player.chips` | `INSUFFICIENT_CHIPS` | `INSUFFICIENT_CHIPS` | `BET` or `RAISE` | `"You only have <chips> chips (you entered <amount>)."` | No |
| `BET` with `amount < bigBlind` and `amount < player.chips` | `MIN_BET` | `MIN_BET` | `BET` | `"The minimum bet is <bigBlind> chips (you entered <amount>)."` | No |
| `RAISE` when no active bet (`currentHighestBet == 0`) | `RAISE_NOT_AVAILABLE` | `RAISE_NOT_AVAILABLE` | `RAISE` | `"There's no bet to raise. Bet instead."` | No |
| `RAISE` / aggressive `ALL_IN` when betting has not reopened (`!canPlayerRaise`) | `RAISE_NOT_REOPENED` | `RAISE_NOT_REOPENED` | `RAISE` or `ALL_IN` | `"Betting hasn't reopened for you. Call or fold."` | No |
| `RAISE` with `amount == 0` in domain validation fallback | `ILLEGAL_ACTION` | `RAISE_AMOUNT_REQUIRED` | `RAISE` | `"Enter a raise greater than 0."` | No |
| `RAISE` below minimum total or below full raise increment (and `amount < player.chips`) | `MIN_RAISE` | `MIN_RAISE` | `RAISE` | `"The minimum raise is <minimumRaise> chips (you entered <amount>)."` | No |
| `BET` or `RAISE` with `amount == null` (DTO constructor) | `web` | `AMOUNT_REQUIRED` | `BET` or `RAISE` | `"Enter a positive amount"` | No |
| `BET` or `RAISE` with `amount == 0` (DTO constructor) | `web` | `AMOUNT_REQUIRED` | `BET` or `RAISE` | `"Amount must be positive; yours: 0"` | No |
| `BET` or `RAISE` with `amount < 0` (DTO constructor) | `web` | `NEGATIVE_AMOUNT` | `BET` or `RAISE` | `"Amount must be positive; yours: <amount>"` | No |
| `FOLD` / `CHECK` / `CALL` / `ALL_IN` with `amount == null` or `amount != 0` (DTO constructor) | `web` | `UNEXPECTED_AMOUNT` | `FOLD`/`CHECK`/`CALL`/`ALL_IN` | `"No amount needed; yours: <amount>"` | No |
| `amount > 10_000_000` (`@Max` Bean Validation) | `web` | `INVALID_ACTION_FORMAT` | Requested `PlayerAction` | `"Amount cannot exceed 10,000,000"` | No |
| Non-numeric `amount` or conversion/validation failure when `action` field is valid | `web` | `INVALID_ACTION_FORMAT` | Requested `PlayerAction` | `"Enter a valid action amount"` | No |
| Destination `{gameId}` differs from principal `roomId` (`GameController.assertBoundTo`) | `web` (`PlayerPrincipal`) | `ACTION_REJECTED` | Requested `PlayerAction` | `"That move isn't available right now."` | No |

#### 4b. `/app/{gameId}/ready` and `/app/{gameId}/unready` refusals (`type = ACTION_ERROR`, `code = ACTION_REJECTED`)

| Condition | Proposed `RejectionCode` | Feedback `code` | Feedback `action` | Exact feedback `message` | Charges join-password counter? |
| --- | --- | --- | --- | --- | --- |
| Room no longer exists (`room == null` passes `WebSocketAuthInterceptor`) | `ROOM_NOT_FOUND` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"Room not found"` | No |
| Game not started (`game == null`) | `GAME_NOT_FOUND` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"Game not found"` | No |
| Game inactivity deadline elapsed | `GAME_EXPIRED` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"Game has expired due to inactivity."` | No |
| Ready gate is not counting down (`CLOSED` or `WAITING_FOR_PLAYERS`) | `READY_GATE_CLOSED` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"The ready check has already closed."` | No |
| Caller not found in game roster | `NOT_IN_GAME` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"You are no longer part of this game."` | No |
| Caller is marked out (`player.isOut()`) | `PLAYER_OUT` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"You are out of this game."` | No |
| Ineligible player trying to `UNREADY` (disconnected or zero chips) | `ILLEGAL_ACTION` | `ACTION_REJECTED` | `UNREADY` | `"You can't change your ready status right now."` | No |
| Disconnected player trying to `READY` | `PLAYER_DISCONNECTED` | `ACTION_REJECTED` | `READY` | `"Reconnect before marking ready."` | No |
| Zero-chip player trying to `READY` | `NO_CHIPS` | `ACTION_REJECTED` | `READY` | `"You have no chips left, so you can't ready up."` | No |
| Unexpected internal / persistence error during `/ready` or `/unready` | `web` | `ACTION_REJECTED` | `READY` or `UNREADY` | `"Could not update readiness. Please try again."` | No |

#### 4c. Private notifications (`type = PLAYER_NOTIFICATION`, `code = null`, `action = null`)

| Trigger / Condition | Layer / `RejectionCode` | Exact `message` | Charges join-password counter? |
| --- | --- | --- | --- |
| `CALL` with `owed > player.chips` converted automatically to `ALL_IN` | `room` (`DomainEvent.PlayerNotice`) | `"Not enough chips to call — you're all in."` | No |
| Malformed action JSON (`{bad`), missing/invalid `action` field so `rejectedAction` is null | `web` (`WebSocketExceptionHandler`) | `"Invalid action request format. Please try again with a valid amount."` | No |
| Domain error (`PokerException`) on `/action` with unrecoverable payload or on non-`/action`/`/ready`/`/unready` destination | `web` (`WebSocketExceptionHandler`) | Exception's client message (truncated to 80 chars with `...`), or `"Request failed. Please try again."` if blank | No |
| Non-domain unexpected error on non-`/action`/`/ready`/`/unready` STOMP destination | `web` (`WebSocketExceptionHandler`) | `"Request failed. Please try again."` | No |

### 5. Final `RejectionCode` set for the rewrite

These are the `RejectionCode` enum constants decided by this mapping table for `room` (step 3), `runtime` (step 6), and the single `switch` in `web` (step 8 / ticket 13). Pure transport, rate-limit, CORS, JWT, Bean Validation, and malformed-JSON checks stay in `web` and never enter `runtime`/`room`.

- **Room creation & joining:** `INVALID_ROOM_SETTINGS`, `ROOM_NAME_TAKEN`, `WRONG_PASSWORD`, `NAME_TAKEN`, `ROOM_FULL`, `ROOM_EXPIRED`, `GAME_ALREADY_STARTED`
- **Starting & lobby:** `NOT_HOST`, `NOT_ENOUGH_PLAYERS`
- **Membership & lookup:** `MEMBERSHIP_ENDED`, `ROOM_NOT_FOUND`, `GAME_NOT_FOUND`, `NOT_IN_GAME`
- **Gameplay actions:** `GAME_FINISHED`, `HAND_COMPLETE`, `HAND_ADVANCING`, `TURN_EXPIRED`, `GAME_EXPIRED`, `NOT_YOUR_TURN`, `PLAYER_DISCONNECTED`, `INSUFFICIENT_CHIPS`, `CHECK_NOT_AVAILABLE`, `CALL_NOT_AVAILABLE`, `BET_NOT_AVAILABLE`, `RAISE_NOT_AVAILABLE`, `RAISE_NOT_REOPENED`, `MIN_BET`, `MIN_RAISE`, `ILLEGAL_ACTION`
- **Ready gate:** `READY_GATE_CLOSED`, `PLAYER_OUT`, `NO_CHIPS`
- **Claim-win & review:** `GAME_ABANDONED`, `CLAIM_WIN_NOT_AVAILABLE`, `GAME_STILL_RUNNING`

