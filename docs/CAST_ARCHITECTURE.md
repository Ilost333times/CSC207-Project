# Cast Spell: running and integrating the feature

Cast now runs from a Swing selection through a real WebSocket connection to the
server's shared `Game`. The server saves `PendingCast`, records the character's
cast action, and sends the intent to the opponent and a receipt to the caster.
Both clients receive fresh, value-only match snapshots. Cast does not apply damage.

## Run in IntelliJ

Use JDK 21 or newer and reload the Maven project if IntelliJ requests it.

1. Open `src/main/java/app/demo/CastDemoMain.java`.
2. Run `CastDemoMain.main()` using the green gutter triangle.
3. Two game windows connect to one local server on an automatically chosen port.
   The status line identifies each player's seat. Connection order determines the seat.
4. In the **Player 1** window, choose **Aki · C4**, an equipped spell, and a direction.
   You can also click C4 on the board to select Aki.
5. Click **Cast spell**. The caster sees a waiting message; the other window shows
   the spell and direction and indicates that a response is required.
6. Close both windows to stop the demo server. Run again for a fresh scenario.

The prepared board belongs to `CastDemoGame`; it is not the normal game's initial
board. It makes Cast testable while the team's Play Card flow is being integrated.
The demo intentionally remains at the pending-cast stage until Cast Response and
Resolve Cast are connected. The Pass button is disabled because those actions
are separate teammates' use cases.

### Two devices

On the host, run `app.ServerMain` with program arguments:

```text
--cast-demo --port=8080
```

On each device, run `app.ClientMain` with these program arguments, replacing
`HOST_LAN_IP` with the host's reachable LAN address:

```text
ws://HOST_LAN_IP:8080 MAIN
```

Both devices must be able to reach the host port. `localhost` refers to the device
running that client, so use it only when the server is on that same device.
The first two connections take the two seats; later connections cannot join a
full match. Reopening a disconnected client takes the vacant seat and restores
the pending cast from the authoritative snapshot. This is a trusted two-player
prototype, without account authentication or a reconnect token.

Running `ServerMain` without `--cast-demo` uses the existing Start Game use case,
which starts with an empty board. Play Card must populate that board before Cast
can be selected. Host/join menus are not wired by this Cast change; the direct
client entry point uses a server address and room code.

## Responsibilities and dependencies

| Layer | Classes | Responsibility |
| --- | --- | --- |
| Entities | `Game`, `Board`, `CharacterCard`, `SpellCard`, `PendingCast` | Hold authoritative game state and action records. No UI or networking imports. |
| Use case | `CastInputBoundary`, `CastInputData`, `CastInteractor` | Define and execute the application action using entities. |
| Use-case ports | `CastGameDataAccess`, `CastOutputBoundary`, `CastOutputData` | Define the data access and output contracts that outer implementations satisfy. |
| Interface adapters | `CastController`, `CastPresenter`, `MatchPresenter` | Interpret UI selections and convert received values into presentation state. |
| Presentation data | `CastControlsViewModel`, `CastViewModel`, `GameViewModel`, `ViewState` | Describe controls, cast status, and board/hand state; notify the view when values change. |
| Shared adapter data | `MatchSnapshot`, `CastControlsData` | Carry copied match values and unformatted selection state. They never expose the live `Game`. |
| Data access implementation | `GameCastDataAccess`, `GameSnapshotReader` | Read/write the same server game and copy it into network-safe values. |
| Network implementations | `CastNetworkInput`, `CastNetworkOutput`, `GameClient`, `GameServer`, `GameRoom`, `RoomManager` | Encode/decode, send/receive, assign connections to matches, and serialize actions on each game's lock. |
| Swing | `GameView`, `BoardPanel`, `CastControlsPanel` | Render states and forward user gestures to the controller. |
| Composition roots | `ClientAppBuilder`, `ServerAppBuilder`, entry-point classes | Construct concrete objects and inject them through the interfaces. |

The runtime flow below is **not** the source dependency direction:

```mermaid
sequenceDiagram
    participant View as GameView / CastControlsPanel
    participant Controller as CastController
    participant Client as CastNetworkInput / GameClient
    participant Room as GameServer / GameRoom
    participant Cast as CastInteractor
    participant Data as GameCastDataAccess / Game
    participant Output as CastNetworkOutput
    participant UI as Both clients' Presenters / ViewStates
    View->>Controller: Character, spell index, direction, submit
    Controller->>Client: CastInputBoundary.execute(input)
    Client->>Room: CAST_SPELL request
    Room->>Cast: CastInputBoundary.execute(input)
    Cast->>Data: Save PendingCast
    Cast->>Data: CharacterCard.recordCast()
    Cast->>Output: CastOutputBoundary.sendCastToOpponent(output)
    Output->>Room: Broadcast intent and caster receipt
    Room->>UI: CAST_SPELL + MATCH_STATE
    UI->>View: Notify updated ViewModels
```

`CastInteractor` depends on `CastGameDataAccess` and `CastOutputBoundary`, **not**
on `GameCastDataAccess` or `CastNetworkOutput`. Those concrete outer classes
implement the interfaces defined by the use-case layer. This is dependency
inversion; moving a class to a differently named package alone would not provide it.

Both `CastInteractor` and `CastNetworkInput` implement `CastInputBoundary` for
different runtime locations. On the client, that interface forwards the request.
On the server, the same interface executes the actual use case.

`CastPresenter` receives the decoded server output on the client. It is not the
server's output-boundary implementation: `CastNetworkOutput` has that role.
`CastViewModel` contains status text; `CastControlsViewModel` contains selectable
options and enabled flags; `GameViewModel` contains the board and the local hand.
`GameView` listens to all three `ViewState` instances.

`networking` and `frameworks` contain outer implementations. Inner code does not
import either package, Swing, Gson, or WebSocket. `app` is allowed to know the
concrete classes because it assembles the application.

## State and action rules

- The controller enables Cast only when both players are connected, it is the
  local player's turn, and no cast is being submitted or awaiting resolution.
- Character choices are alive, locally owned characters with equipped spells
  that have not cast this turn.
  Each spell retains its actual list index, including when names are duplicated.
- The controller locks submission before sending. A network failure disables
  the controls until reconnection.
- A match revision accompanies every request. `GameRoom` checks connection
  readiness, membership, and message revision, then supplies the connection's
  canonical player name. `CastInteractor` enforces the current-player and
  no-pending-cast rules and checks that the selected character exists, belongs
  to the current player, has positive HP, and has not cast this turn before
  saving, recording, or sending. These rules also apply when the use case is
  called without a network room. The interactor still assumes valid coordinates,
  an equipped spell index, and a direction from the controller.
- `CastController.submitSelectedCast()` is the single UI submission entry point.
  It always includes the latest match revision. The old positional `execute(...)`
  entry point and implicit revision constructor have been removed.
- A newer match revision clears both character and spell selections. Movement,
  equipment updates, and turn changes require a fresh choice, even if two cards
  happen to have identical display values. Older snapshots are ignored.
- The controller publishes unformatted `CastControlsData`. `CastPresenter` owns
  coordinate labels, numbered spell labels, status hints, and ViewModel assembly.
- Player identity comes from the socket's seat, not the player name in a message.
- Only the server records the cast. Receiving a notification does not execute the
  interactor again or consume another action.
- `CastInteractor` executes validation, pending storage, and action recording
  through `CastGameDataAccess.withGameLock`. `GameCastDataAccess` uses the same
  `Game` monitor as Move, Play Card, and turn changes. A direct call is therefore
  serialized too. Output is invoked after the interactor's own lock scope ends;
  a network room may retain its enclosing lock through publication.
- Saving `PendingCast` disables ordinary card play through the same
  `ordinaryCardPlayAllowed` state used by the proposed Play Card implementation.
  Clearing it removes only the Cast restriction. An independent restriction set
  through `setOrdinaryCardPlayAllowed(false)` remains in effect until explicitly
  released. The snapshot reader uses the shared `getHandCards(Player)` API.
- `recordCast()` records an action. The Cast use case allows each character to
  cast once per turn; other eligible characters may still cast after resolution.
  Clearing a pending cast does not reset that action record. `beginNextTurn()`
  resets the new current player's action flags, restoring casting eligibility
  when the character's owner's next turn begins.
- A disconnected client receives a fresh pending intent after rejoining. The
  server does not undo an accepted cast because an output connection closed.
- The snapshot includes the receiving player's hand only. It contains no mutable
  board, player, or card entity references.

## Teammate integration points

Keep one `Game` per match. Pass the already-created game to:

```java
GameRoom room = serverBuilder.addMatch(roomCode, existingGame);
```

Move, Cast Response, Resolve Cast, and End Turn should use this same object.
`room.registerAction(type, inputClass, requestRevision, handler)` checks connection
membership, readiness, and revision before invoking the handler under the game
lock. It then publishes a new revision and snapshots. The handler gets the
canonical player associated with the connection. `requestRevision` extracts the
version from a network request; the local Move/Play Card DTOs do not contain one,
so their network adapters must wrap them in a versioned request. A presenter-local
movement revision is not the authoritative match revision.

`room.sendToPlayer(player, message)` targets the bound server-side WebSocket for
that canonical player. It does not use a client-side `GameClient` on the server.

If a teammate's code is invoked outside that router, mutate and publish together:

```java
synchronized (existingGame) {
    // Execute the teammate's use case against existingGame.
    room.publishState();
}
```

Resolve Cast clears `existingGame.clearPendingCast()` after completing its own
response/effect rules. End Turn calls `existingGame.beginNextTurn()` at the proper
turn transition. Neither happens automatically in the Cast use case.

Publishing a snapshot with no pending cast clears the cast notification and
re-enables controls if the current player can act. Publishing a turn change
updates which client may select Cast. The integration tests simulate these two
teammate hooks; they do not implement the missing rules.

## Verification

Run the Maven `test` lifecycle in IntelliJ or `mvn test` with JDK 21 or newer.
Tests use temporary local WebSocket ports and headless Swing components; no
remote server is required. Local socket permission is necessary.

Coverage includes the real shared-game interactor, selected spell/direction,
direct-use-case turn and pending-cast rules, presenter formatting, selection refresh,
double submission, stale request preservation, action records, deferred damage,
both clients' notifications, reconnect restoration, separate rooms, full/missing
rooms, UI controls, snapshot copying/serialization, and import dependency rules.

The additional shared-game tests cover phase restrictions, Move/Cast action flags,
concurrent Cast requests, shared locking, stale selection invalidation, targeted
delivery, and the revision checks required by future network actions.

See [the open-PR compatibility review](OPEN_PR_COMPATIBILITY.md) for reviewed
upstream revisions, temporary integration-test results, and remaining joint work.

`CastInteractorCheck` and `PendingCastStorageCheck` remain runnable as standalone
checks, and `CastWorkflowTest` also includes them in the Maven suite.
