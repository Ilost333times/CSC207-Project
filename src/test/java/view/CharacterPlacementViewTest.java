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
import entity.card.SorceryCard;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Uses real Swing buttons and the complete local use-case wiring without opening windows. */
class CharacterPlacementViewTest {
    private Player player;
    private Player opponent;
    private Game game;
    private CharacterCard boardCharacter;
    private ClientAppBuilder.LocalGame local;
    private GameView view;

    @BeforeEach
    void createLocalGameWithActualHand() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            player = new Player("Player 1");
            opponent = new Player("Player 2");
            game = TestGames.withFixedDeck(player, opponent);
            game.dealInitialHands(36);
            boardCharacter = new CharacterCard(player, "Cel", 150, 4);
            game.getBoard().playCard(2, 2, boardCharacter);
            game.getBoard().playCard(4, 4, new CharacterCard(opponent, "Kia", 200, 3));
            local = new ClientAppBuilder().buildLocalGame(game, player,
                    new ViewState<>(GameViewModel.empty().withGameStatus("Player 1's turn")));
            view = local.view();
        });
    }

    @Test
    void rendersEveryActualHandCardInOrderWithSeparateIdentityAndAccessiblePosition() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var hand = game.getHandCards(player);
            var displayed = local.state().getState().hand();
            assertEquals(hand.size(), displayed.size());
            assertEquals(hand.size(), displayed.stream().map(GameViewModel.CardViewData::cardId).distinct().count());
            for (int index = 0; index < hand.size(); index++) {
                assertEquals(hand.get(index).getName(), displayed.get(index).name());
                assertEquals(displayed.get(index).cardId(), handButton(index).getClientProperty("card-id"));
                assertTrue(handButton(index).getAccessibleContext().getAccessibleName()
                        .startsWith("Hand card " + (index + 1) + " of " + hand.size()));
                assertEquals(handButton(index).getAccessibleContext().getAccessibleName(), handButton(index).getToolTipText());
                assertNotNull(handButton(index).getIcon());
            }
            assertNull(component(view, "hand-card-" + hand.size(), JButton.class));
        });
    }

    @Test
    void selectingACharacterUsesOnlyAuthoritativePlacementHighlights() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = characterIndex();
            var before = game.getHandCards(player);
            handButton(index).doClick(0);
            Set<BoardPosition> expected = new PlayCardInteractor(game, player, local.presenter()).getValidDestinations(index);
            for (int x = 0; x < 6; x++) {
                for (int y = 0; y < 6; y++) {
                    assertEquals(expected.contains(new BoardPosition(x, y)), highlighted(x, y));
                }
            }
            assertTrue(highlighted(0, 5));
            assertFalse(highlighted(0, 0));
            assertTrue(handButton(index).isSelected());
            assertTrue(handButton(index).isBorderPainted());
            assertEquals("Confirm Play", confirm().getText());
            assertEquals("Cancel Play", cancel().getText());
            assertFalse(confirm().isEnabled());
            assertTrue(cancel().isEnabled());
            assertEquals(before, game.getHandCards(player));
        });
    }

    @Test
    void invalidClicksDoNotChooseOrReplaceAPlacementTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            handButton(characterIndex()).doClick(0);
            tile(0, 0).doClick(0);
            assertFalse(confirm().isEnabled());
            tile(0, 5).doClick(0);
            tile(0, 0).doClick(0);
            tile(4, 4).doClick(0);
            assertEquals("Confirm Play", confirm().getText());
            assertTrue(confirm().isEnabled());
            confirm().doClick(0);
            assertNotNull(game.getBoard().getTile(0, 5).getCharacterCard());
            assertTrue(game.getBoard().getTile(0, 0).isEmpty());
        });
    }

    @Test
    void placesExactDuplicateNameSelectionAndRemovesOnlyItsHandButtonData() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<Card> before = game.getHandCards(player);
            List<Integer> duplicates = new ArrayList<>();
            for (int index = 0; index < before.size(); index++) {
                if (before.get(index).getName().equals("Aki")) duplicates.add(index);
            }
            int selectedIndex = duplicates.get(1);
            Card selected = before.get(selectedIndex);
            var beforeView = local.state().getState();
            long selectedId = beforeView.hand().get(selectedIndex).cardId();
            long otherId = beforeView.hand().get(duplicates.getFirst()).cardId();
            assertNotEquals(selectedId, otherId);
            List<Card> expected = new ArrayList<>(before);
            expected.remove(selectedIndex);

            handButton(selectedIndex).doClick(0);
            tile(0, 5).doClick(0);
            confirm().doClick(0);

            assertSame(selected, game.getBoard().getTile(0, 5).getCharacterCard());
            assertEquals(expected.size(), game.getHandCards(player).size());
            for (int index = 0; index < expected.size(); index++) {
                assertSame(expected.get(index), game.getHandCards(player).get(index));
                assertEquals(expected.get(index).getName(), local.state().getState().hand().get(index).name());
            }
            var after = local.state().getState();
            assertEquals(selectedId, after.tileAt(0, 5).occupant().cardId());
            assertTrue(after.hand().stream().noneMatch(card -> card.cardId() == selectedId));
            assertTrue(after.hand().stream().anyMatch(card -> card.cardId() == otherId));
            assertEquals("Placed Aki at A6.", feedback());
            assertTrue(tile(0, 5).getAccessibleContext().getAccessibleName().contains("Aki"));
            assertNull(component(view, "hand-card-35", JButton.class));
            assertSelectionCleared();
        });
    }

    @Test
    void cancellationAndReselectionNeverModifyGameState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var before = game.getHandCards(player);
            List<Integer> characters = new ArrayList<>();
            for (int index = 0; index < before.size(); index++) {
                if (before.get(index) instanceof CharacterCard) characters.add(index);
            }
            int first = characters.get(0);
            int second = characters.get(1);
            selectPlacement(first);
            handButton(second).doClick(0);
            assertFalse(handButton(first).isSelected());
            assertTrue(handButton(second).isSelected());
            assertFalse(confirm().isEnabled());
            cancel().doClick(0);
            assertEquals("Play canceled.", feedback());
            assertSelectionCleared();
            handButton(first).doClick(0);
            handButton(first).doClick(0);
            assertSelectionCleared();
            assertEquals(before, game.getHandCards(player));
            assertTrue(game.getBoard().getTile(0, 5).isEmpty());
        });
    }

    @Test
    void placementAndMovementAreMutuallyExclusiveInBothDirections() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var hand = game.getHandCards(player);
            tile(2, 2).doClick(0);
            tile(2, 3).doClick(0);
            assertEquals("Confirm Move", confirm().getText());
            int index = characterIndex();
            handButton(index).doClick(0);
            assertEquals("Confirm Play", confirm().getText());
            assertFalse(confirm().isEnabled());
            tile(0, 5).doClick(0);
            tile(2, 2).doClick(0);
            assertFalse(handButton(index).isSelected());
            assertEquals("Confirm Move", confirm().getText());
            assertFalse(confirm().isEnabled());
            tile(2, 3).doClick(0);
            confirm().doClick(0);
            assertSame(boardCharacter, game.getBoard().getTile(2, 3).getCharacterCard());
            assertEquals(hand, game.getHandCards(player));
        });
    }

    @Test
    void newlyPlacedCharacterCanImmediatelyUseTheExistingMovementFlow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = characterIndex();
            CharacterCard selected = (CharacterCard) game.getHandCards(player).get(index);
            selectPlacement(index);
            confirm().doClick(0);
            assertFalse(selected.hasMovedThisTurn());
            assertFalse(selected.hasCastThisTurn());
            tile(0, 5).doClick(0);
            assertEquals("Confirm Move", confirm().getText());
            assertTrue(highlighted(0, 4));
            tile(0, 4).doClick(0);
            confirm().doClick(0);
            assertSame(selected, game.getBoard().getTile(0, 4).getCharacterCard());
            assertTrue(game.getBoard().getTile(0, 5).isEmpty());
            assertTrue(selected.hasMovedThisTurn());
            assertEquals("Moved A6 to A5.", feedback());
            assertSelectionCleared();
        });
    }

    @Test
    void rejectsAStaleDestinationWithFeedbackAndNoHandRemoval() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = characterIndex();
            var before = game.getHandCards(player);
            selectPlacement(index);
            synchronized (game) {
                game.getBoard().playCard(0, 5, new CharacterCard(opponent, "Kia", 200, 3));
            }
            confirm().doClick(0);
            assertTrue(feedback().contains("occupied"));
            assertEquals(before, game.getHandCards(player));
            assertEquals(before.size(), local.state().getState().hand().size());
            assertTrue(local.state().getState().tileAt(0, 5).opponentControlled());
            assertSelectionCleared();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"board", "turn", "action", "phase"})
    void refreshInvalidatesPlacementSelectionAfterRelevantChanges(String change) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            selectPlacement(characterIndex());
            synchronized (game) {
                switch (change) {
                    case "board" -> game.getBoard().playCard(5, 5, new CharacterCard(opponent, "Kia", 200, 3));
                    case "turn" -> game.beginNextTurn();
                    case "action" -> boardCharacter.recordCast();
                    case "phase" -> game.setOrdinaryCardPlayAllowed(false);
                }
            }
            local.presenter().refreshGameView();
            assertSelectionCleared();
            assertEquals(36, game.getHandCards(player).size());
        });
    }

    @Test
    void handIdentityChangeInvalidatesSelectionEvenWhenNamesAndPresentationRevisionMatch() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var before = local.state().getState();
            List<GameViewModel.CardViewData> hand = new ArrayList<>(before.hand());
            List<Integer> duplicates = new ArrayList<>();
            for (int index = 0; index < hand.size(); index++) if (hand.get(index).name().equals("Aki")) duplicates.add(index);
            int first = duplicates.get(0);
            int second = duplicates.get(1);
            selectPlacement(first);
            java.util.Collections.swap(hand, first, second);
            // Exercise the view's hand-change detection independently of the presenter's revision bump.
            local.state().setState(new GameViewModel(before.gameStatus(), before.remainingTurnSeconds(), before.board(),
                    hand, before.drawCount(), before.discardCount(), before.topDiscard(),
                    before.movementRevision(), before.moveFeedback()));
            assertSelectionCleared();
        });
    }

    @Test
    void externalHandTransferRefreshClearsSelectionAndReindexesRemainingButtons() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = characterIndex();
            var hand = game.getHandCards(player);
            selectPlacement(index);
            game.placeCharacterFromHand(player, hand.get(index), 5, 5);
            local.presenter().refreshGameView();
            assertSelectionCleared();
            assertEquals(35, local.state().getState().hand().size());
            for (int position = 0; position < 35; position++) {
                assertEquals(game.getHandCards(player).get(position).getName(),
                        local.state().getState().hand().get(position).name());
                assertNotNull(handButton(position));
            }
            assertNull(component(view, "hand-card-35", JButton.class));
            assertTrue(game.getBoard().getTile(0, 5).isEmpty());
        });
    }

    @Test
    void timerTickPreservesPendingPlacement() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int index = characterIndex();
            selectPlacement(index);
            String instruction = feedback();
            local.state().setState(local.state().getState().withRemainingTurnSeconds(10));
            assertTrue(confirm().isEnabled());
            assertEquals("Confirm Play", confirm().getText());
            assertTrue(handButton(index).isSelected());
            assertEquals(instruction, feedback());
        });
    }

    @Test
    void sorceryCannotEnterPlacementOrSubmit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var hand = game.getHandCards(player);
            int index = -1;
            for (int position = 0; position < hand.size(); position++) {
                if (hand.get(position) instanceof SorceryCard) {
                    index = position;
                    break;
                }
            }
            selectPlacement(characterIndex());
            handButton(index).doClick(0);
            assertSelectionCleared();
            assertTrue(feedback().contains("Sorcery Cards"));
            assertEquals(hand, game.getHandCards(player));
        });
    }

    @Test
    void secondPlayersPlacementUsesTheOppositeRowWithoutTransposingCoordinates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            game.beginNextTurn();
            local = new ClientAppBuilder().buildLocalGame(game, opponent, new ViewState<>(GameViewModel.empty()));
            view = local.view();
            List<Card> hand = game.getHandCards(opponent);
            int index = 0;
            while (!(hand.get(index) instanceof CharacterCard)) index++;
            Card selected = hand.get(index);
            handButton(index).doClick(0);
            assertTrue(highlighted(5, 0));
            assertFalse(highlighted(0, 5));
            tile(5, 0).doClick(0);
            confirm().doClick(0);
            assertSame(selected, game.getBoard().getTile(5, 0).getCharacterCard());
            assertEquals(selected.getName(), local.state().getState().tileAt(5, 0).occupant().name());
            assertNull(local.state().getState().tileAt(0, 5).occupant());
            assertFalse(local.state().getState().tileAt(5, 0).opponentControlled());
            assertTrue(feedback().contains("F1"));
        });
    }

    @Test
    void duplicateAndReentrantConfirmationOnlySubmitsOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger requests = new AtomicInteger();
            PlayCardInteractor delegate = new PlayCardInteractor(game, player, local.presenter());
            PlayCardInputBoundary boundary = new PlayCardInputBoundary() {
                @Override
                public void playCard(PlayCardInputData inputData) {
                    requests.incrementAndGet();
                    assertFalse(confirm().isEnabled());
                    confirm().doClick(0);
                    delegate.playCard(inputData);
                }

                @Override
                public Set<BoardPosition> getValidDestinations(int handIndex) { return delegate.getValidDestinations(handIndex); }
            };
            view = new GameView(new ConfirmMoveController(new ConfirmMoveInteractor(game, player, local.presenter())),
                    new PlayCardController(boundary));
            local.state().addPropertyChangeListener(view);
            view.render(local.state().getState());
            selectPlacement(characterIndex());
            confirm().doClick(0);
            confirm().doClick(0);
            assertEquals(1, requests.get());
            assertEquals(35, game.getHandCards(player).size());
            assertSelectionCleared();
        });
    }

    private int characterIndex() {
        var hand = game.getHandCards(player);
        for (int index = 0; index < hand.size(); index++) if (hand.get(index) instanceof CharacterCard) return index;
        throw new AssertionError("No character in fixture");
    }

    private void selectPlacement(int index) {
        handButton(index).doClick(0);
        tile(0, 5).doClick(0);
        assertEquals("Confirm Play", confirm().getText());
        assertTrue(confirm().isEnabled());
    }

    private void assertSelectionCleared() {
        assertFalse(confirm().isEnabled());
        assertFalse(cancel().isEnabled());
        assertEquals("Confirm Move", confirm().getText());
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
