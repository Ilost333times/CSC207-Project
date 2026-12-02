package view;

import adapters.controller.ConfirmMoveController;
import adapters.controller.PlayCardController;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import app.ClientAppBuilder;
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
import org.junit.jupiter.params.provider.ValueSource;
import usecase.confirmmove.ConfirmMoveInteractor;
import usecase.playcard.PlayCardInputBoundary;
import usecase.playcard.PlayCardInputData;
import usecase.playcard.PlayCardInteractor;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Complete local equipment flow using Swing components on the EDT, without windows. */
class SpellEquipmentViewTest {
    private Player player;
    private Player opponent;
    private Player actor;
    private Game game;
    private CharacterCard aki;
    private CharacterCard cel;
    private ClientAppBuilder.LocalGame local;
    private GameView view;

    @BeforeEach
    void preparePreviewLikeLocalGame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            player = new Player("Local");
            opponent = new Player("Opponent");
            actor = player;
            game = TestGames.withFixedDeck(player, opponent);
            game.dealInitialHands(36);
            aki = new CharacterCard(player, "Aki", 200, 3);
            cel = new CharacterCard(player, "Cel", 150, 4);
            game.getBoard().playCard(1, 2, aki);
            game.getBoard().playCard(1, 2, new SpellCard(player, "Fireball"));
            game.getBoard().playCard(4, 3, cel);
            game.getBoard().playCard(2, 2, new CharacterCard(opponent, "Kia", 200, 3));
            local = new ClientAppBuilder().buildLocalGame(game, player,
                    new ViewState<>(GameViewModel.empty().withGameStatus("Local's turn")));
            view = local.view();
        });
    }

    @Test
    void selectingASpellHighlightsExactlyTheAuthoritativeFriendlyTargets() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = handIndex("Magic Missiles");
            var hand = game.getHandCards(player);
            handButton(index).doClick(0);
            var expected = new PlayCardInteractor(game, player, local.presenter()).getValidDestinations(index);
            assertEquals(Set.of(new BoardPosition(1, 2), new BoardPosition(4, 3)), expected);
            for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) {
                assertEquals(expected.contains(new BoardPosition(x, y)), highlighted(x, y));
            }
            assertFalse(highlighted(2, 2));
            assertFalse(highlighted(0, 5));
            assertTrue(handButton(index).isSelected());
            assertEquals("Confirm Play", confirm().getText());
            assertEquals("Cancel Play", cancel().getText());
            assertFalse(confirm().isEnabled());
            assertTrue(cancel().isEnabled());
            assertTrue(feedback().contains("highlighted character"));
            assertEquals(hand, game.getHandCards(player));
        });
    }

    @Test
    void duplicateOpponentAndEmptyClicksCannotSelectOrReplaceAnEquipmentTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = handIndex("Fireball");
            Card selected = game.getHandCards(player).get(index);
            var akiSpells = List.copyOf(game.getBoard().getTile(1, 2).getSpells());
            handButton(index).doClick(0);
            assertFalse(highlighted(1, 2));
            assertTrue(highlighted(4, 3));
            tile(1, 2).doClick(0);
            tile(2, 2).doClick(0);
            tile(0, 5).doClick(0);
            assertFalse(confirm().isEnabled());
            assertEquals("Confirm Play", confirm().getText());
            assertTrue(handButton(index).isSelected());
            tile(4, 3).doClick(0);
            tile(1, 2).doClick(0);
            assertTrue(confirm().isEnabled());
            confirm().doClick(0);
            assertSame(selected, game.getBoard().getTile(4, 3).getSpells().getFirst());
            assertEquals(akiSpells, game.getBoard().getTile(1, 2).getSpells());
            assertEquals("Equipped Fireball at E4.", feedback());
            assertSelectionCleared();
        });
    }

    @Test
    void equipmentTransfersTheSelectedDuplicateInstanceAndPublishesBoardAndHandTogether() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var before = local.state().getState();
            var hand = game.getHandCards(player);
            List<Integer> duplicates = matchingIndices("Magic Missiles");
            int index = duplicates.get(1);
            Card selected = hand.get(index);
            long selectedId = before.hand().get(index).cardId();
            long otherId = before.hand().get(duplicates.get(0)).cardId();
            var expectedHand = new ArrayList<>(hand);
            expectedHand.remove(index);
            AtomicInteger publications = new AtomicInteger();
            local.state().addPropertyChangeListener(event -> {
                var snapshot = (GameViewModel) event.getNewValue();
                assertEquals(35, snapshot.hand().size());
                assertEquals(selectedId, snapshot.tileAt(1, 2).spells().getLast().cardId());
                assertTrue(snapshot.hand().stream().noneMatch(card -> card.cardId() == selectedId));
                publications.incrementAndGet();
            });

            selectEquipment(index, 1, 2);
            confirm().doClick(0);

            assertEquals(1, publications.get());
            assertSame(selected, game.getBoard().getTile(1, 2).getSpells().getLast());
            for (int position = 0; position < expectedHand.size(); position++) {
                assertSame(expectedHand.get(position), game.getHandCards(player).get(position));
            }
            var after = local.state().getState();
            assertEquals(List.of("Fireball", "Magic Missiles"), after.tileAt(1, 2).spells().stream()
                    .map(GameViewModel.CardViewData::name).toList());
            assertTrue(after.hand().stream().anyMatch(card -> card.cardId() == otherId));
            assertEquals(before.hand().get(index).name(), selected.getName());
            assertEquals(36, before.hand().size());
            assertEquals(before.gameStatus(), after.gameStatus());
            assertEquals(before.drawCount(), after.drawCount());
            assertEquals(before.discardCount(), after.discardCount());
            assertEquals(before.remainingTurnSeconds(), after.remainingTurnSeconds());
            assertTrue(tile(1, 2).getAccessibleContext().getAccessibleName().contains("2 spells equipped"));
            assertThrows(UnsupportedOperationException.class, after.tileAt(1, 2).spells()::clear);
            assertEquals("Equipped Magic Missiles at B3.", feedback());
            assertSelectionCleared();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"moved", "cast", "movedAndCast"})
    void equipmentAfterActionsPreservesBothTrackers(String action) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            if (action.equals("moved") || action.equals("movedAndCast")) cel.recordMove();
            if (action.equals("cast") || action.equals("movedAndCast")) cel.recordCast();
            boolean moved = cel.hasMovedThisTurn();
            boolean cast = cel.hasCastThisTurn();
            local.presenter().refreshGameView();
            selectEquipment(handIndex("Fireball"), 4, 3);
            confirm().doClick(0);
            assertEquals("Fireball", game.getBoard().getTile(4, 3).getSpells().getFirst().getName());
            assertEquals(moved, cel.hasMovedThisTurn());
            assertEquals(cast, cel.hasCastThisTurn());
            assertEquals(150, cel.getHP());
        });
    }

    @Test
    void switchingAndCancelingAllThreeModesOnlyChangesPresentation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var hand = game.getHandCards(player);
            var spells = List.copyOf(game.getBoard().getTile(1, 2).getSpells());
            int spellIndex = handIndex("Magic Missiles");
            selectEquipment(spellIndex, 1, 2);
            int characterIndex = handIndex("Aki");
            handButton(characterIndex).doClick(0);
            assertTrue(highlighted(0, 5));
            assertFalse(highlighted(1, 2));
            assertFalse(confirm().isEnabled());
            tile(0, 5).doClick(0);
            handButton(handIndex("Fireball")).doClick(0);
            assertTrue(highlighted(4, 3));
            assertFalse(highlighted(0, 5));
            cancel().doClick(0);
            assertEquals("Play canceled.", feedback());
            tile(1, 2).doClick(0);
            assertEquals("Confirm Move", confirm().getText());
            tile(1, 3).doClick(0);
            handButton(spellIndex).doClick(0);
            assertEquals("Confirm Play", confirm().getText());
            assertFalse(confirm().isEnabled());
            handButton(spellIndex).doClick(0);
            assertSelectionCleared();
            assertEquals(hand, game.getHandCards(player));
            assertEquals(spells, game.getBoard().getTile(1, 2).getSpells());
            assertSame(aki, game.getBoard().getTile(1, 2).getCharacterCard());
            assertFalse(aki.hasMovedThisTurn());
            assertFalse(aki.hasCastThisTurn());
            assertTrue(game.getBoard().getTile(0, 5).isEmpty());
        });
    }

    @Test
    void aCharacterCanBePlacedEquippedAndMovedThroughTheExistingControls() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = handIndex("Aki");
            Card character = game.getHandCards(player).get(index);
            handButton(index).doClick(0);
            tile(0, 5).doClick(0);
            confirm().doClick(0);
            int spellIndex = handIndex("Magic Missiles");
            Card spell = game.getHandCards(player).get(spellIndex);
            selectEquipment(spellIndex, 0, 5);
            confirm().doClick(0);
            tile(0, 5).doClick(0);
            assertEquals("Confirm Move", confirm().getText());
            assertTrue(highlighted(0, 4));
            tile(0, 4).doClick(0);
            confirm().doClick(0);
            assertSame(character, game.getBoard().getTile(0, 4).getCharacterCard());
            assertSame(spell, game.getBoard().getTile(0, 4).getSpells().getFirst());
            assertTrue(game.getBoard().getTile(0, 5).isEmpty());
            assertEquals(34, local.state().getState().hand().size());
            assertEquals("Magic Missiles", local.state().getState().tileAt(0, 4).spells().getFirst().name());
            assertEquals("Moved A6 to A5.", feedback());
            assertSelectionCleared();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "phase", "KO"})
    void finalValidationRejectsAStaleTargetAndRefreshesFeedbackWithoutHandRemoval(String change) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            selectEquipment(handIndex("Fireball"), 4, 3);
            String expected;
            synchronized (game) {
                switch (change) {
                    case "duplicate" -> { game.getBoard().playCard(4, 3, new SpellCard(player, "Fireball")); expected = "already has"; }
                    case "phase" -> { game.setOrdinaryCardPlayAllowed(false); expected = "response or resolution"; }
                    case "KO" -> { cel.takeDamage(150); expected = "awaits rule confirmation"; }
                    default -> throw new AssertionError(change);
                }
            }
            var before = game.getHandCards(player);
            confirm().doClick(0);
            assertEquals(before, game.getHandCards(player));
            assertTrue(feedback().contains(expected));
            assertEquals(36, local.state().getState().hand().size());
            assertSelectionCleared();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"hand", "board", "turn", "phase", "action"})
    void relevantRefreshesClearSelectionsBeforeTheIndexCanBeReused(String change) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = handIndex("Magic Missiles");
            Card selected = game.getHandCards(player).get(index);
            selectEquipment(index, 1, 2);
            synchronized (game) {
                switch (change) {
                    case "hand" -> game.equipSpellFromHand(player, selected, 4, 3);
                    case "board" -> game.getBoard().playCard(0, 0, new CharacterCard(opponent, "Kia", 200, 3));
                    case "turn" -> game.beginNextTurn();
                    case "phase" -> game.setOrdinaryCardPlayAllowed(false);
                    case "action" -> cel.recordCast();
                }
            }
            local.presenter().refreshGameView();
            var afterRefresh = game.getHandCards(player);
            var akiSpells = List.copyOf(game.getBoard().getTile(1, 2).getSpells());
            assertSelectionCleared();
            confirm().doClick(0);
            assertEquals(afterRefresh, game.getHandCards(player));
            assertEquals(akiSpells, game.getBoard().getTile(1, 2).getSpells());
        });
    }

    @Test
    void duplicateNameReorderingWithTheSameRevisionStillInvalidatesTheHandSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var before = local.state().getState();
            var indices = matchingIndices("Magic Missiles");
            selectEquipment(indices.get(0), 1, 2);
            var changed = new ArrayList<>(before.hand());
            Collections.swap(changed, indices.get(0), indices.get(1));
            local.state().setState(withHand(before, changed));
            assertSelectionCleared();
            confirm().doClick(0);
            assertEquals(36, game.getHandCards(player).size());
            assertEquals(1, game.getBoard().getTile(1, 2).getSpells().size());
        });
    }

    @Test
    void evenARefreshQueuedBehindTheClickPreventsSubmittingAnOldSnapshot() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var before = local.state().getState();
            var indices = matchingIndices("Magic Missiles");
            selectEquipment(indices.get(0), 1, 2);
            var changed = new ArrayList<>(before.hand());
            Collections.swap(changed, indices.get(0), indices.get(1));
            // Publication occurs while this EDT callback is active; rendering is still queued.
            try {
                CompletableFuture.runAsync(() -> local.state().setState(withHand(before, changed))).get(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            confirm().doClick(0);
            assertTrue(feedback().contains("Selection changed"));
            assertSelectionCleared();
            assertEquals(36, game.getHandCards(player).size());
            assertEquals(1, game.getBoard().getTile(1, 2).getSpells().size());
        });
    }

    @Test
    void aRefreshDuringDestinationLookupCannotInstallAnAlreadyStaleSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger submissions = new AtomicInteger();
            PlayCardInteractor delegate = new PlayCardInteractor(game, player, local.presenter());
            replaceView(new PlayCardInputBoundary() {
                @Override
                public void playCard(PlayCardInputData data) { submissions.incrementAndGet(); delegate.playCard(data); }
                @Override
                public Set<BoardPosition> getValidDestinations(int index) {
                    var result = delegate.getValidDestinations(index);
                    local.presenter().refreshGameView();
                    return result;
                }
            });
            handButton(handIndex("Magic Missiles")).doClick(0);
            assertTrue(feedback().contains("Selection changed"));
            assertSelectionCleared();
            confirm().doClick(0);
            assertEquals(0, submissions.get());
        });
    }

    @Test
    void duplicateReentrantAndAlreadyQueuedConfirmationsSubmitOnlyOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger submissions = new AtomicInteger();
            PlayCardInteractor delegate = new PlayCardInteractor(game, player, local.presenter());
            replaceView(new PlayCardInputBoundary() {
                @Override
                public void playCard(PlayCardInputData data) {
                    submissions.incrementAndGet();
                    assertFalse(confirm().isEnabled());
                    assertFalse(cancel().isEnabled());
                    // Exercise the action guard even when a caller bypasses button enabled state.
                    confirm().getActionListeners()[0].actionPerformed(new ActionEvent(confirm(), 0, "queued"));
                    handButton(handIndex("Aki")).doClick(0);
                    delegate.playCard(data);
                }
                @Override
                public Set<BoardPosition> getValidDestinations(int index) { return delegate.getValidDestinations(index); }
            });
            selectEquipment(handIndex("Magic Missiles"), 1, 2);
            confirm().doClick(0);
            confirm().doClick(0);
            confirm().getActionListeners()[0].actionPerformed(new ActionEvent(confirm(), 0, "queued"));
            assertEquals(1, submissions.get());
            assertEquals(35, game.getHandCards(player).size());
            assertEquals(2, game.getBoard().getTile(1, 2).getSpells().size());
            assertSelectionCleared();
        });
    }

    @Test
    void timerUpdatesRetainTheSelectionAndDoNotPreventConfirmation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            selectEquipment(handIndex("Magic Missiles"), 1, 2);
            String instruction = feedback();
            local.state().setState(local.state().getState().withRemainingTurnSeconds(42));
            assertTrue(confirm().isEnabled());
            assertEquals(instruction, feedback());
            confirm().doClick(0);
            assertEquals("Equipped Magic Missiles at B3.", feedback());
            assertEquals(42, local.state().getState().remainingTurnSeconds());
        });
    }

    @Test
    void noEligibleTargetsLeavesEquipmentCancellableWithoutSwitchingToMovement() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            game.equipSpellFromHand(player, game.getHandCards(player).get(handIndex("Fireball")), 4, 3);
            local.presenter().refreshGameView();
            int index = handIndex("Fireball");
            handButton(index).doClick(0);
            assertTrue(feedback().contains("No eligible equipment targets"));
            tile(1, 2).doClick(0);
            assertEquals("Confirm Play", confirm().getText());
            assertFalse(confirm().isEnabled());
            assertTrue(cancel().isEnabled());
            cancel().doClick(0);
            assertSelectionCleared();
            assertEquals(35, game.getHandCards(player).size());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"KO", "revived", "healed"})
    void koAndRevivalAmbiguityRemainsExcludedByTheAuthoritativeQuery(String state) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            cel.takeDamage(150);
            if (state.equals("revived")) cel.revive();
            if (state.equals("healed")) cel.takeDamage(-50);
            local.presenter().refreshGameView();
            handButton(handIndex("Fireball")).doClick(0);
            assertFalse(highlighted(4, 3));
            assertFalse(confirm().isEnabled());
            tile(4, 3).doClick(0);
            assertFalse(confirm().isEnabled());
            assertEquals(36, game.getHandCards(player).size());
        });
    }

    @Test
    void secondPlayerUsesTheSameColumnRowMappingForEquipmentAndPresentation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            game.beginNextTurn();
            actor = opponent;
            game.getBoard().playCard(1, 4, new CharacterCard(opponent, "Kia", 200, 3));
            local = new ClientAppBuilder().buildLocalGame(game, opponent, new ViewState<>(GameViewModel.empty()));
            view = local.view();
            int index = handIndex("Magic Missiles");
            Card selected = game.getHandCards(opponent).get(index);
            selectEquipment(index, 1, 4);
            assertFalse(highlighted(1, 2));
            confirm().doClick(0);
            assertSame(selected, game.getBoard().getTile(1, 4).getSpells().getFirst());
            assertNull(game.getBoard().getTile(4, 1).getSpells());
            assertEquals("Magic Missiles", local.state().getState().tileAt(1, 4).spells().getFirst().name());
            assertFalse(local.state().getState().tileAt(1, 4).opponentControlled());
            assertEquals("Equipped Magic Missiles at B5.", feedback());
        });
    }

    private void replaceView(PlayCardInputBoundary input) {
        view = new GameView(new ConfirmMoveController(new ConfirmMoveInteractor(game, actor, local.presenter())),
                new PlayCardController(input));
        local.state().addPropertyChangeListener(view);
        view.render(local.state().getState());
    }

    private GameViewModel withHand(GameViewModel before, List<GameViewModel.CardViewData> hand) {
        return new GameViewModel(before.gameStatus(), before.remainingTurnSeconds(), before.board(), hand,
                before.drawCount(), before.discardCount(), before.topDiscard(), before.movementRevision(), before.moveFeedback());
    }

    private int handIndex(String name) { return matchingIndices(name).getFirst(); }

    private List<Integer> matchingIndices(String name) {
        var hand = game.getHandCards(actor);
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < hand.size(); index++) if (hand.get(index).getName().equals(name)) indices.add(index);
        assertFalse(indices.isEmpty());
        return indices;
    }

    private void selectEquipment(int index, int x, int y) {
        handButton(index).doClick(0);
        assertTrue(highlighted(x, y));
        tile(x, y).doClick(0);
        assertEquals("Confirm Play", confirm().getText());
        assertTrue(confirm().isEnabled());
    }

    private void assertSelectionCleared() {
        assertFalse(confirm().isEnabled());
        assertFalse(cancel().isEnabled());
        for (int index = 0; index < local.state().getState().hand().size(); index++) assertFalse(handButton(index).isSelected());
        for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) assertFalse(highlighted(x, y));
    }

    private JButton handButton(int index) { return component(view, "hand-card-" + index, JButton.class); }
    private JButton tile(int x, int y) { return component(view, "tile-" + (char) ('A' + x) + (y + 1), JButton.class); }
    private JButton confirm() { return component(view, "confirm-move", JButton.class); }
    private JButton cancel() { return component(view, "cancel-move", JButton.class); }
    private String feedback() { return component(view, "move-feedback", JLabel.class).getText(); }
    private boolean highlighted(int x, int y) { return "Highlighted tile".equals(tile(x, y).getAccessibleContext().getAccessibleDescription()); }

    private static <T extends Component> T component(Component root, String name, Class<T> type) {
        if (name.equals(root.getName()) && type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            T found = component(child, name, type);
            if (found != null) return found;
        }
        return null;
    }
}
