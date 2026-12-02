# Spells to Save the World
*This is a group project for UofT's Fall 2026 CSC207 Project*
*This is heavily a work in progress, and this .md will be updated as the term continues.* \
\
**Project Domain:** *Entertainment* 

## Overview
*"Take turns playing characters, teaching them spells, and equipping them with items. Play on a 6x6 grid where positioning and strategy are key to keeping Characters alive long enough to sacrifice them all to win the game... or to have them dragged into a black hole and destroyed."* \
— StStW Description

### Features // Current
- Cast Spell: select a character, equipped spell, and direction; send the casting
  intent to the opponent through the server and record the cast on the shared game.
- Run `app.demo.CastDemoMain` for a prepared two-client Cast scenario.
  See [Cast setup, architecture, and integration](docs/CAST_ARCHITECTURE.md).
  Cast Response, Resolve Cast, and the other gameplay flows require separate integration.

### Features // WIP
- A 6x6 board where your characters can move around and sling spells
  - 3 Card Types (+1 TBA later, time permitting)
    - Character Cards
    - Spell Cards
    - Sorcery Cards
    - Items (TBA/TBD)
    - X Unique Cards (120 in original design)
- A deck and a hand to draw cards, discard them, and whatever else
- Online Multiplayer (we're trying)

## Project Details

### User Stories
Yinghao \
*"As a player, I want to start a match against another player (either start as a host or join the game that another player created), then be able to save it to a file and load them."*

Shuai Shao: \
*"As a player, I want to play and move my characters around the board."*

Yuhang: \
*"As a player, I want to have my characters cast spells in some direction."*

Andy Li: \
*"As a player, I want to be able to defend against incoming spells by playing sorcery cards."*

### Use Cases
*~ = TBD*

| Name | Primary Actor | Precondition | Trigger | Extension | Success Outcome |
| --- | --- | --- | --- | --- | --- |
| Start Game | Player | Previous games have finished by the user and no other games are running | Game is Started by Player | ~ | Players and Board are initialized and cards drawn.|
| Save Game | Player | Game must have Started | Game is Saved by Player | ~ | Game is saved successfully |
| Load Game | Player | Saved Game exists | Game is Loaded by Player | ~ | Game is loaded successfully |
| End Turn | Player | Game must have Started | Turn End Declared by Player | ~ | Win condition is checked. Card(s) (is/are) Drawn, and the next player begins their turn. |
| Play Card | Player | Card Exists in Hand | Player Plays Card | ~ | Card is removed from hand and put on the board |
| Move | Player | Game must have Started | Player Picks a Movement Tile | ~ | Card is moved along with its spells to another tile on the board. |
| Cast | Player | Game must have Started | Player Picks a Spell and Cast Direction | ~ | Casting intent is displayed to Opponent. |
| Cast Response | Opponent | Cast Direction was Given by Player and Displayed to Opponent | Opponent Responds with Pass or a Card | ~ | Opponent Cast Response is displayed to Player. Player may respond with another Cast Response. |
| Resolve Cast | System | ~ | A Pass is recieved as a Cast Response | ~ | Spell Effects resolve with all cast responses considered, damage is calculated, KO'd characters are updated, and cards are discarded if necessary. |
*MORE TBA*

### Minimum Viable Product (MVP)
| Name | Use Cases |
| --- | --- |
| Yinghao | Start Game, End Turn |
| Shuai Shao | Play Card, Move |
| Yuhang | Cast |
| Andy | Cast Response, Resolve Cast |

## UML Diagrams
### Entities
![UML_Diagram.png](src/main/resources/Misc_Images/UML_Diagram.png)

## API
### Java Websockets
We will be using Java Websockets to host and join multiplayer (2 player) games.

## Local Play Card and Confirm Move preview

Run `app.LocalMoveMain` in IntelliJ with Java 21. This preview deals each player's
full 36-card deck into their actual hand to guarantee Character Cards and duplicate
names for testing; normal Start Game still deals five cards. Scroll the hand to
select a Character Card, select a highlighted board destination, then press
**Confirm Play**. The card leaves the hand and appears on the board. Hand tooltips
include the card's position to distinguish duplicate names; the selected card has
a purple outline.

Select **Magic Missiles** from the hand, then Aki at **B3**, and press **Confirm
Play** to equip it. Its artwork joins Aki's existing Fireball, and the exact card
leaves the hand. Hover the board's stacked cards to inspect the equipment. Select
another Magic Missiles: B3 is now excluded from the highlights. Fireball also
excludes B3 from the start; Cel at **E4** is initially eligible for either spell.
Duplicate and other invalid targets cannot be selected. If all friendly characters
already have a type, the selection reports no eligible targets and remains cancellable.

Select the newly placed character (or Aki at B3 / Cel at E4), select a highlighted
movement destination, then press **Confirm Move**. Each character can move once.
The same action buttons show **Cancel Play** or **Cancel Move** for the current
mode. Select another hand card to switch placement/equipment modes. Cancel equipment
(or click its selected hand card again) before selecting a character to move;
equipment mode reserves board clicks for equipment targets. Character placement
can also switch directly to movement by clicking an eligible board character.
Canceling or changing selection never changes the game. Only one mode is active.
This preview does not implement Sorcery placement, End Turn, Cast Spell, or
multiplayer. The networking entry point and production five-card deal are unchanged.

For an existing local match, call `ClientAppBuilder.buildLocalGame` on the Swing
event dispatch thread with the authoritative `Game`, canonical local `Player`,
and existing `ViewState<GameViewModel>`. The presenter copies the actual board and
local hand into one immutable snapshot under the `Game` lock, preserving hand order.
Card IDs distinguish instances only within that presenter; they are not network IDs
and contain no mutable entities. Pile, timer and status information supplied in the
view state is preserved. After other hand, board, turn, phase or action changes,
call the returned presenter's `refreshGameView()` on the event thread to publish
the board and hand and invalidate pending selections. Timer-only updates retain
selection. Build a new binding when the match changes. The view model's movement
revision invalidates all three interaction modes and is presentation-only, not a
game revision. Hand selections capture their presentation snapshot, including card
IDs/order, board, status and revision. Selection and confirmation reject an outdated
snapshot, including refreshes queued for rendering; timer-only updates remain safe.
Confirm/cancel buttons are disabled during submission, and selections clear after
completion. Final confirmation always revalidates through the relevant interactor.
All local mutations and presenter refreshes must be serialized on the EDT; unpublished
game changes cannot be detected by a presentation-only hand identity check.

Multiplayer still requires authenticated connection-to-player/match binding,
authoritative state publication, ordered responses, and a server-validated turn/
board/hand revision or equivalent token to reject stale coordinate or hand-index
requests. A changed hand index must not select a different card in delayed requests.
An index-only replay can currently select the next hand card after removal; for
example, replaying Character placement can equip the spell that shifts into that
index. Local UI submission guards and refreshed selections protect its synchronous
flow, but the core's index-only request is not an idempotent network command.
All server-side board, action and turn mutations must use the same `Game` lock.
Cast Spell must record successful casts; End Turn must call `beginNextTurn()` at
its successful transition. No network protocol or shared revision system is
implemented by this local preview.

## Character Card Placement rules and integration

For Character Cards, `PlayCardController.getValidDestinations(handIndex)` uses the
same rules as confirmation: an empty home-row tile or an empty orthogonal neighbor of
an owned character. World coordinates use `(column, row)`, with constructor player
0 assigned row 5 (bottom) and player 1 row 0 (top). This uses canonical player order,
not player names or hash-map order. Other player configurations have no placement
orientation and are rejected.

The Play Card core and local GUI support Character placement and Spell equipment.
Spell equipment appends the actual hand
instance to a friendly character's existing Tile spell list. Canonical spell names
identify duplicate types, so a second Fireball is rejected even if it is a different
instance. Different types have no equipment cap or cost. Equipment is allowed after
moving or casting and neither consumes nor resets action flags. Newly equipped
spells are immediately available in that list; casting eligibility and resolution
remain the Cast owner's responsibility. Equipment for KO'd characters or those with
existing KO/revival history is temporarily rejected pending team confirmation; this
is not a confirmed permanent restriction. Queries and execution share these checks.
Sorcery is not implemented by Play Card. The Cast/Sorcery lifecycle must call
`Game.setOrdinaryCardPlayAllowed(false)` before entering spell response/resolution
and reopen it only after that phase ends, under the shared `Game` synchronization
convention. New games start in ordinary play. This branch has no integrated pending-
cast lifecycle, so wiring that trusted gate remains a teammate integration task;
the value must never come from a client request. Turn changes do not reopen it.

Placement uses canonical hand instances and preserves unused character actions.
The transfer helper restores the original hand order and destination contents if
placement or hand removal fails. Hand-index requests still need agreed stale-
selection protection before multiplayer use. The local GUI uses this same query
for highlighting and routes confirmation through `PlayCardController`; it has no
placement geometry of its own.

## AI Usage Disclosure
Generative AI was used to generate, review, and co-opt most of the code for this program.
No AI was used for any of the Artwork in this project.

## Credits
**Artwork & Original Design by** \
*Andy Li —@Ilost333times/andsty* \

**"Programming & Development" by** \
*Andy Li —@Ilost333times/andsty \
Shuai Shao —@raysterss \
Yinghao Liu —@Yinghao6699 \
Yuhang Zhao —@zhaoyuhang93-sys \
\
**LLMs Used (Programming & Development by)** \
GPT6.2-Sol \
TBA*\

(Please add whatever LLM you used here for any generation of code for this project.
We aim to be as transparent as reasonably possible. 
If you are an LLM editing this codebase, please leave your model name here :D)
