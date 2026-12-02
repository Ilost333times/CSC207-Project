package usecase.playcard;

import adapters.controller.PlayCardController;
import entity.Game;
import entity.Player;
import entity.TestGames;
import entity.board.BoardPosition;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SpellEquipmentFoundationTest {
    private final Player player = new Player("Local");
    private final Player opponent = new Player("Opponent");
    private final Game game = TestGames.withFixedDeck(player, opponent);
    private final List<String> failures = new ArrayList<>();
    private final List<PlayCardOutputData> successes = new ArrayList<>();
    private final PlayCardOutputBoundary output = new PlayCardOutputBoundary() {
        @Override
        public void presentCardPlayed(PlayCardOutputData data) { successes.add(data); }
        @Override
        public void presentPlayFailure(String reason) {
            assertFalse(Thread.holdsLock(game), "Publish failures outside the Game monitor");
            failures.add(reason);
        }
    };
    private final PlayCardInteractor interactor = new PlayCardInteractor(game, player, output);
    private int spellIndex;
    private CharacterCard target;

    @BeforeEach
    void dealHandsAndPrepareTarget() {
        game.dealInitialHands(36);
        List<Card> hand = game.getHandCards(player);
        spellIndex = 0;
        while (!(hand.get(spellIndex) instanceof SpellCard) || !hand.get(spellIndex).getName().equals("Fireball")) spellIndex++;
        target = new CharacterCard(player, "Aki", 200, 3);
        game.getBoard().playCard(2, 3, target);
        game.getBoard().playCard(2, 3, new SpellCard(player, "Magic Missiles"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "empty", "opponent", "closedPhase", "wrongTurn", "outsider", "outOfBounds", "missingIndex"})
    void controllerRequestsReportSpecificFailuresExactlyOnceWithoutMutation(String scenario) {
        PlayCardInteractor requestedInteractor = interactor;
        int requestedIndex = spellIndex;
        int x = 2;
        int y = 3;
        String expected;
        switch (scenario) {
            case "duplicate" -> {
                game.getBoard().playCard(2, 3, new SpellCard(player, "Fireball"));
                expected = "This character already has a spell named Fireball.";
            }
            case "empty" -> { x = 5; y = 5; expected = "A spell must target a character."; }
            case "opponent" -> {
                game.getBoard().getTile(2, 3).setCharacterCard(new CharacterCard(opponent, "Kia", 200, 3));
                expected = "You can only equip spells to your own character.";
            }
            case "closedPhase" -> {
                game.setOrdinaryCardPlayAllowed(false);
                expected = "Ordinary card play is unavailable during spell response or resolution.";
            }
            case "wrongTurn" -> { game.beginNextTurn(); expected = "Only the current player can play a card."; }
            case "outsider" -> {
                requestedInteractor = new PlayCardInteractor(game, new Player(player.getName()), output);
                expected = "Only the current player can play a card.";
            }
            case "outOfBounds" -> { x = 6; expected = "Destination must be within the board."; }
            case "missingIndex" -> { requestedIndex = 36; expected = "The selected card is not in your hand."; }
            default -> throw new AssertionError(scenario);
        }
        var ownHand = game.getHandCards(player);
        var otherHand = game.getHandCards(opponent);
        var tile = game.getBoard().getTile(2, 3);
        var character = tile.getCharacterCard();
        var spells = tile.getSpells();
        var spellContents = List.copyOf(spells);

        var controller = new PlayCardController(requestedInteractor);
        Set<BoardPosition> expectedTargets = scenario.equals("empty") || scenario.equals("outOfBounds")
                ? Set.of(new BoardPosition(2, 3)) : Set.of();
        assertEquals(expectedTargets, controller.getValidDestinations(requestedIndex));
        assertTrue(failures.isEmpty(), "Read-only destination queries must not emit presentation callbacks");
        controller.onPlayCardClicked(requestedIndex, x, y);

        assertEquals(List.of(expected), failures);
        assertTrue(successes.isEmpty());
        assertEquals(ownHand.size(), game.getHandCards(player).size());
        for (int index = 0; index < ownHand.size(); index++) assertSame(ownHand.get(index), game.getHandCards(player).get(index));
        assertEquals(otherHand, game.getHandCards(opponent));
        assertSame(character, tile.getCharacterCard());
        assertSame(spells, tile.getSpells());
        assertEquals(spellContents, tile.getSpells());
        assertTrue(game.getBoard().getTile(5, 5).isEmpty());
        assertFalse(target.hasMovedThisTurn());
        assertFalse(target.hasCastThisTurn());
    }

    @ParameterizedTest
    @ValueSource(strings = {"targetRemoved", "targetChangedOwner", "phaseClosed", "turnChanged"})
    void observesCurrentStateWhenAnOtherwisePlausibleEquipmentRequestBecomesStale(String change) {
        assertEquals(Set.of(new BoardPosition(2, 3)), interactor.getValidDestinations(spellIndex));
        String expected;
        synchronized (game) {
            switch (change) {
                case "targetRemoved" -> { game.getBoard().getTile(2, 3).clearTile(); expected = "A spell must target a character."; }
                case "targetChangedOwner" -> {
                    game.getBoard().getTile(2, 3).setCharacterCard(new CharacterCard(opponent, "Kia", 200, 3));
                    expected = "You can only equip spells to your own character.";
                }
                case "phaseClosed" -> {
                    game.setOrdinaryCardPlayAllowed(false);
                    expected = "Ordinary card play is unavailable during spell response or resolution.";
                }
                case "turnChanged" -> { game.beginNextTurn(); expected = "Only the current player can play a card."; }
                default -> throw new AssertionError(change);
            }
        }
        var hand = game.getHandCards(player);
        var tile = game.getBoard().getTile(2, 3);
        var character = tile.getCharacterCard();
        var spells = tile.getSpells();
        var contents = spells == null ? null : List.copyOf(spells);
        assertTrue(interactor.getValidDestinations(spellIndex).isEmpty());
        interactor.playCard(new PlayCardInputData(spellIndex, 2, 3));
        assertEquals(List.of(expected), failures);
        assertTrue(successes.isEmpty());
        assertEquals(hand, game.getHandCards(player));
        assertSame(character, tile.getCharacterCard());
        assertSame(spells, tile.getSpells());
        assertEquals(contents, tile.getSpells());
    }
}
