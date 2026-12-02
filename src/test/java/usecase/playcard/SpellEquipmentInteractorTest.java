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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import usecase.confirmmove.ConfirmMoveInputData;
import usecase.confirmmove.ConfirmMoveInteractor;
import usecase.confirmmove.ConfirmMoveOutputBoundary;
import usecase.confirmmove.ConfirmMoveOutputData;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SpellEquipmentInteractorTest {
    private final Player player = new Player("Local");
    private final Player opponent = new Player("Opponent");
    private final Game game = TestGames.withFixedDeck(player, opponent);
    private final CharacterCard target = new CharacterCard(player, "Aki", 200, 3);
    private final List<PlayCardOutputData> successes = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private final PlayCardOutputBoundary output = new PlayCardOutputBoundary() {
        @Override
        public void presentCardPlayed(PlayCardOutputData data) {
            assertFalse(Thread.holdsLock(game));
            successes.add(data);
        }

        @Override
        public void presentPlayFailure(String reason) {
            assertFalse(Thread.holdsLock(game));
            failures.add(reason);
        }
    };
    private final PlayCardInteractor interactor = new PlayCardInteractor(game, player, output);

    @BeforeEach
    void prepareActualHandsAndFriendlyTarget() {
        game.dealInitialHands(36);
        game.getBoard().playCard(2, 3, target);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fresh", "moved", "cast", "movedAndCast"})
    void equipsTheExactDuplicateNameHandSelectionAndEmitsOneSuccessWithoutChangingActions(String state) {
        if (state.equals("moved") || state.equals("movedAndCast")) target.recordMove();
        if (state.equals("cast") || state.equals("movedAndCast")) target.recordCast();
        boolean moved = target.hasMovedThisTurn();
        boolean cast = target.hasCastThisTurn();
        game.getBoard().playCard(2, 3, new SpellCard(player, "Magic Missiles"));
        var tile = game.getBoard().getTile(2, 3);
        var spellList = tile.getSpells();
        SpellCard first = spellList.getFirst();
        var before = game.getHandCards(player);
        var duplicates = before.stream().filter(card -> card.getName().equals("Fireball")).toList();
        SpellCard selected = (SpellCard) duplicates.get(1);
        int selectedIndex = indexOf(selected);
        var expectedHand = new ArrayList<>(before);
        expectedHand.remove(selectedIndex);
        var opponentHand = game.getHandCards(opponent);

        new PlayCardController(interactor).onPlayCardClicked(selectedIndex, 2, 3);

        assertEquals(List.of(new PlayCardOutputData(selectedIndex, 2, 3, "Fireball", true)), successes);
        assertTrue(failures.isEmpty());
        assertSame(target, tile.getCharacterCard());
        assertSame(spellList, tile.getSpells());
        assertEquals(2, spellList.size());
        assertSame(first, spellList.get(0));
        // Yuhang selects this exact instance via tile.getSpells().get(spellIndex).
        assertSame(selected, spellList.get(1));
        assertEquals(100, spellList.get(1).getDamage());
        assertEquals(3, spellList.get(1).getRange());
        assertEquals(2, spellList.get(1).getAoE());
        assertEquals(0, selected.getCharges(), "Equipment must not invent charge requirements");
        var after = game.getHandCards(player);
        assertEquals(expectedHand.size(), after.size());
        for (int index = 0; index < after.size(); index++) assertSame(expectedHand.get(index), after.get(index));
        assertTrue(after.stream().anyMatch(card -> card == duplicates.get(0)));
        assertTrue(after.stream().noneMatch(card -> card == selected));
        assertEquals(opponentHand, game.getHandCards(opponent));
        assertEquals(moved, target.hasMovedThisTurn());
        assertEquals(cast, target.hasCastThisTurn());
        assertEquals(200, target.getHP());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Fireball", "Magic Missiles"})
    void bothSupportedSpellTypesCanBeEquippedInEitherOrder(String firstName) {
        String secondName = firstName.equals("Fireball") ? "Magic Missiles" : "Fireball";
        SpellCard first = spell(firstName);
        SpellCard second = spell(secondName);
        interactor.playCard(new PlayCardInputData(indexOf(first), 2, 3));
        interactor.playCard(new PlayCardInputData(indexOf(second), 2, 3));
        assertEquals(2, successes.size());
        assertTrue(failures.isEmpty());
        assertEquals(List.of(first, second), game.getBoard().getTile(2, 3).getSpells());
        assertEquals(34, game.getHandCards(player).size());
    }

    @Test
    void equippingAfterCastingDoesNotRestoreMovementEligibilityOrClearTheCastFlag() {
        target.recordCast();
        interactor.playCard(new PlayCardInputData(indexOf(spell("Fireball")), 2, 3));
        assertEquals(1, successes.size());
        List<String> moveFailures = new ArrayList<>();
        new ConfirmMoveInteractor(game, player, new ConfirmMoveOutputBoundary() {
            @Override
            public void presentMoveConfirmed(ConfirmMoveOutputData data) { fail("Movement after casting must remain rejected"); }
            @Override
            public void presentMoveFailure(String reason) { moveFailures.add(reason); }
        }).confirmMove(new ConfirmMoveInputData(2, 3, 2, 4));
        assertEquals(List.of("A character cannot move after casting."), moveFailures);
        assertTrue(target.hasCastThisTurn());
        assertFalse(target.hasMovedThisTurn());
    }

    @Test
    void freshCharacterCanMoveWithItsNewlyEquippedSpell() {
        SpellCard selected = spell("Fireball");
        interactor.playCard(new PlayCardInputData(indexOf(selected), 2, 3));
        assertEquals(1, successes.size());
        List<ConfirmMoveOutputData> moves = new ArrayList<>();
        new ConfirmMoveInteractor(game, player, new ConfirmMoveOutputBoundary() {
            @Override
            public void presentMoveConfirmed(ConfirmMoveOutputData data) { moves.add(data); }
            @Override
            public void presentMoveFailure(String reason) { fail(reason); }
        }).confirmMove(new ConfirmMoveInputData(2, 3, 2, 4));
        assertEquals(1, moves.size());
        assertTrue(game.getBoard().getTile(2, 3).isEmpty());
        assertSame(selected, game.getBoard().getTile(2, 4).getSpells().getFirst());
        assertTrue(target.hasMovedThisTurn());
        assertFalse(target.hasCastThisTurn());
    }

    @ParameterizedTest
    @MethodSource("allTargets")
    void destinationQueriesAndExecutionShareRulesForEachSupportedSpell(String name, int x, int y) {
        game.getBoard().playCard(2, 3, new SpellCard(player, "Magic Missiles"));
        CharacterCard afterCast = new CharacterCard(player, "Kia", 200, 3);
        afterCast.recordCast();
        game.getBoard().playCard(3, 4, afterCast);
        game.getBoard().playCard(4, 2, new CharacterCard(opponent, "Kia", 200, 3));
        CharacterCard ko = new CharacterCard(player, "Aki", 200, 3);
        ko.takeDamage(200);
        game.getBoard().playCard(1, 1, ko);
        SpellCard selected = spell(name);
        int index = indexOf(selected);
        var hand = game.getHandCards(player);
        var oldSpells = game.getBoard().getTile(2, 3).getSpells();
        var oldContents = List.copyOf(oldSpells);
        Set<BoardPosition> expected = name.equals("Fireball")
                ? Set.of(new BoardPosition(2, 3), new BoardPosition(3, 4)) : Set.of(new BoardPosition(3, 4));

        Set<BoardPosition> destinations = interactor.getValidDestinations(index);

        assertEquals(expected, destinations);
        assertThrows(UnsupportedOperationException.class, () -> destinations.add(new BoardPosition(0, 0)));
        assertEquals(hand, game.getHandCards(player));
        assertTrue(successes.isEmpty());
        assertTrue(failures.isEmpty());
        interactor.playCard(new PlayCardInputData(index, x, y));
        if (expected.contains(new BoardPosition(x, y))) {
            assertEquals(List.of(new PlayCardOutputData(index, x, y, name, true)), successes);
            assertTrue(failures.isEmpty());
            assertSame(selected, game.getBoard().getTile(x, y).getSpells().getLast());
            assertEquals(hand.size() - 1, game.getHandCards(player).size());
        } else {
            assertTrue(successes.isEmpty());
            assertEquals(1, failures.size());
            assertEquals(hand, game.getHandCards(player));
            assertSame(oldSpells, game.getBoard().getTile(2, 3).getSpells());
            assertEquals(oldContents, oldSpells);
            assertNull(game.getBoard().getTile(3, 4).getSpells());
        }
        assertTrue(afterCast.hasCastThisTurn());
        assertFalse(afterCast.hasMovedThisTurn());
    }

    static Stream<Arguments> allTargets() {
        return Stream.of("Fireball", "Magic Missiles").flatMap(name -> IntStream.range(0, 6).boxed()
                .flatMap(x -> IntStream.range(0, 6).mapToObj(y -> Arguments.of(name, x, y))));
    }

    @Test
    void staleDuplicateAddedAfterAQueryIsRejectedWithoutRemovingAnotherHandCard() {
        SpellCard selected = spell("Fireball");
        int index = indexOf(selected);
        assertEquals(Set.of(new BoardPosition(2, 3)), interactor.getValidDestinations(index));
        SpellCard otherFireball = new SpellCard(player, "Fireball");
        synchronized (game) { game.getBoard().playCard(2, 3, otherFireball); }
        var before = game.getHandCards(player);
        interactor.playCard(new PlayCardInputData(index, 2, 3));
        assertEquals(List.of("This character already has a spell named Fireball."), failures);
        assertTrue(successes.isEmpty());
        assertEquals(before, game.getHandCards(player));
        assertEquals(List.of(otherFireball), game.getBoard().getTile(2, 3).getSpells());
    }

    private SpellCard spell(String name) {
        return (SpellCard) game.getHandCards(player).stream().filter(card -> card instanceof SpellCard
                && card.getName().equals(name)).findFirst().orElseThrow();
    }

    private int indexOf(Card selected) {
        var hand = game.getHandCards(player);
        for (int index = 0; index < hand.size(); index++) if (hand.get(index) == selected) return index;
        throw new AssertionError("The selected canonical card is not in hand");
    }
}
