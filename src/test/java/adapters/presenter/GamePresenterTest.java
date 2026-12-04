package adapters.presenter;

import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import entity.Game;
import entity.GameResult;
import entity.Player;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import org.junit.jupiter.api.Test;
import usecase.confirmmove.ConfirmMoveInputData;
import usecase.confirmmove.ConfirmMoveInteractor;
import usecase.startgame.StartGameInteractor;
import usecase.playcard.PlayCardInputData;
import usecase.playcard.PlayCardInteractor;
import entity.SavedGameResult;
import entity.PendingCast;
import entity.board.BoardPosition;
import entity.board.Direction;
import usecase.endturn.EndTurnInteractor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GamePresenterTest {
    private final Player player = new Player("Player 1");
    private final Player opponent = new Player("Player 2");
    private final Game game = new Game(new ArrayList<>(List.of(player, opponent)));
    private final ViewState<GameViewModel> state = new ViewState<>(new GameViewModel("Player 1's turn", 42,
            GameViewModel.emptyBoard(), List.of(new GameViewModel.CardViewData("Hand", GameViewModel.CardType.SPELL, "Spell")),
            30, 2, new GameViewModel.CardViewData("Discard", GameViewModel.CardType.SORCERY, "Sorcery")));
    private final GamePresenter presenter = new GamePresenter(state, player);

    @Test
    void publishesImmutableBoardInColumnRowCoordinatesAndCorrectPlayerPerspective() {
        CharacterCard card = new CharacterCard(player, "Aki", 200, 3);
        game.getBoard().playCard(1, 3, card);
        game.getBoard().playCard(1, 3, new SpellCard(opponent, "Fireball"));
        game.getBoard().playCard(4, 2, new CharacterCard(opponent, "Kia", 200, 3));

        presenter.presentGameStarted(game);

        var snapshot = state.getState();
        assertSame(game, presenter.getCurrentGame());
        assertEquals("Aki", snapshot.tileAt(1, 3).occupant().name());
        assertEquals("Fireball", snapshot.tileAt(1, 3).spells().getFirst().name());
        assertNull(snapshot.tileAt(3, 1).occupant());
        assertFalse(snapshot.tileAt(1, 3).opponentControlled());
        assertTrue(snapshot.tileAt(4, 2).opponentControlled());
        assertThrows(UnsupportedOperationException.class, snapshot.board()::clear);
        assertThrows(UnsupportedOperationException.class, snapshot.tileAt(1, 3).spells()::clear);
        card.takeDamage(100);
        game.getBoard().getTile(1, 3).clearTile();
        assertEquals(200, snapshot.tileAt(1, 3).occupant().currentHp());
        assertEquals("Fireball", snapshot.tileAt(1, 3).spells().getFirst().name());
    }

    @Test
    void successfulMovePublishesNewBoardAndPreservesUnrelatedState() {
        game.getBoard().playCard(1, 3, new CharacterCard(player, "Aki", 200, 3));
        presenter.presentGameStarted(game);
        var before = state.getState();

        new ConfirmMoveInteractor(game, player, presenter).confirmMove(new ConfirmMoveInputData(1, 3, 2, 3));

        var after = state.getState();
        assertNull(after.tileAt(1, 3).occupant());
        assertEquals("Aki", after.tileAt(2, 3).occupant().name());
        assertEquals("Moved B4 to C4.", after.moveFeedback());
        assertEquals(before.gameStatus(), after.gameStatus());
        assertEquals(before.hand(), after.hand());
        assertEquals(before.drawCount(), after.drawCount());
        assertEquals(before.discardCount(), after.discardCount());
        assertEquals(before.topDiscard(), after.topDiscard());
        assertEquals(before.remainingTurnSeconds(), after.remainingTurnSeconds());
        assertTrue(after.movementRevision() > before.movementRevision());
    }

    @Test
    void repeatedRejectionsPublishFeedbackAndInvalidateSelectionEvenWithUnchangedBoard() {
        presenter.presentGameStarted(game);
        var before = state.getState();
        AtomicInteger notifications = new AtomicInteger();
        state.addPropertyChangeListener(event -> notifications.incrementAndGet());
        presenter.presentMoveFailure("Destination became occupied.");
        presenter.presentMoveFailure("Destination became occupied.");
        assertEquals(2, notifications.get());
        assertEquals(before.board(), state.getState().board());
        assertEquals(before.gameStatus(), state.getState().gameStatus());
        assertEquals("Destination became occupied.", state.getState().moveFeedback());
    }

    @Test
    void actualHandSnapshotPreservesOrderAndIdentityWithoutExposingEntities() {
        game.dealInitialHands(36);
        presenter.presentGameStarted(game);
        var snapshot = state.getState();
        var hand = game.getHandCards(player);
        assertEquals(hand.stream().map(entity.card.Card::getName).toList(),
                snapshot.hand().stream().map(GameViewModel.CardViewData::name).toList());
        assertEquals(36, snapshot.hand().stream().map(GameViewModel.CardViewData::cardId).distinct().count());
        assertTrue(snapshot.hand().stream().allMatch(card -> card.cardId() > 0));
        assertThrows(UnsupportedOperationException.class, snapshot.hand()::clear);
        presenter.refreshGameView();
        assertEquals(snapshot.hand(), state.getState().hand());
        int index = 0;
        while (!(hand.get(index) instanceof CharacterCard)) index++;
        var before = snapshot.hand().get(index);
        ((CharacterCard) hand.get(index)).takeDamage(10);
        presenter.refreshGameView();
        assertEquals(before.currentHp() - 10, state.getState().hand().get(index).currentHp());
        assertEquals(before.cardId(), state.getState().hand().get(index).cardId());
        assertEquals(before.currentHp(), snapshot.hand().get(index).currentHp());
    }

    @Test
    void successfulPlayPublishesBoardAndHandTogetherAndRetainsUnrelatedHud() {
        game.dealInitialHands(36);
        presenter.presentGameStarted(game);
        var before = state.getState();
        int index = 0;
        while (before.hand().get(index).type() != GameViewModel.CardType.CHARACTER) index++;
        var played = before.hand().get(index);
        var expectedHand = new ArrayList<>(before.hand());
        expectedHand.remove(index);
        AtomicInteger notifications = new AtomicInteger();
        AtomicInteger refreshes = new AtomicInteger();
        presenter.setOnGameChanged(refreshes::incrementAndGet);
        state.addPropertyChangeListener(event -> {
            var published = (GameViewModel) event.getNewValue();
            assertEquals(expectedHand, published.hand());
            assertEquals(played, published.tileAt(0, 5).occupant());
            notifications.incrementAndGet();
        });

        new PlayCardInteractor(game, player, presenter).playCard(new PlayCardInputData(index, 0, 5));

        var after = state.getState();
        assertEquals(1, notifications.get());
        assertEquals(1, refreshes.get());
        assertEquals("Placed " + played.name() + " at A6.", after.moveFeedback());
        assertEquals(before.gameStatus(), after.gameStatus());
        assertEquals(before.remainingTurnSeconds(), after.remainingTurnSeconds());
        assertEquals(before.drawCount(), after.drawCount());
        assertEquals(before.discardCount(), after.discardCount());
        assertEquals(before.topDiscard(), after.topDiscard());
        assertEquals(36, before.hand().size());
    }

    @Test
    void handPresentationUsesCanonicalLocalPlayerAndPlayRejectionsInvalidateSelection() {
        game.dealInitialHands(36);
        game.placeCharacterFromHand(player, game.getHandCards(player).stream()
                .filter(CharacterCard.class::isInstance).findFirst().orElseThrow(), 0, 5);
        var opponentState = new ViewState<>(GameViewModel.empty());
        var opponentPresenter = new GamePresenter(opponentState, opponent);
        opponentPresenter.presentGameStarted(game);
        assertEquals(36, opponentState.getState().hand().size());
        assertTrue(opponentState.getState().tileAt(0, 5).opponentControlled());
        var before = opponentState.getState();
        opponentPresenter.presentPlayFailure("It is not your turn.");
        opponentPresenter.presentPlayFailure("It is not your turn.");
        assertEquals(before.hand(), opponentState.getState().hand());
        assertEquals(before.board(), opponentState.getState().board());
        assertEquals(before.movementRevision() + 2, opponentState.getState().movementRevision());
        assertEquals("It is not your turn.", opponentState.getState().moveFeedback());
    }

    @Test
    void equipmentPublishesTheExactSpellIdentityWithUpdatedHandAndPreservedHud() {
        game.dealInitialHands(36);
        game.getBoard().playCard(1, 3, new CharacterCard(player, "Aki", 200, 3));
        game.getBoard().playCard(1, 3, new SpellCard(player, "Magic Missiles"));
        presenter.presentGameStarted(game);
        var before = state.getState();
        int index = 0;
        while (!before.hand().get(index).name().equals("Fireball")) index++;
        var selected = before.hand().get(index);
        AtomicInteger notifications = new AtomicInteger();
        state.addPropertyChangeListener(event -> {
            var snapshot = (GameViewModel) event.getNewValue();
            assertEquals(35, snapshot.hand().size());
            assertEquals(selected, snapshot.tileAt(1, 3).spells().getLast());
            assertTrue(snapshot.hand().stream().noneMatch(card -> card.cardId() == selected.cardId()));
            notifications.incrementAndGet();
        });

        new PlayCardInteractor(game, player, presenter).playCard(new PlayCardInputData(index, 1, 3));

        var after = state.getState();
        assertEquals(1, notifications.get());
        assertEquals("Equipped Fireball at B4.", after.moveFeedback());
        assertEquals(before.tileAt(1, 3).occupant(), after.tileAt(1, 3).occupant());
        assertEquals(before.tileAt(1, 3).spells().getFirst(), after.tileAt(1, 3).spells().getFirst());
        assertEquals(before.drawCount(), after.drawCount());
        assertEquals(before.discardCount(), after.discardCount());
        assertEquals(before.topDiscard(), after.topDiscard());
        assertEquals(before.remainingTurnSeconds(), after.remainingTurnSeconds());
        assertEquals(before.gameStatus(), after.gameStatus());
        assertEquals(36, before.hand().size());
    }

    @Test
    void refreshesCurrentPlayerAndRealPileCountsAfterEndingATurn() {
        game.dealInitialHands(5);
        presenter.presentGameStarted(game);
        assertEquals(44, state.getState().drawCount());
        assertEquals(0, state.getState().discardCount());
        assertNull(state.getState().topDiscard());
        assertEquals("Player 1's turn", state.getState().gameStatus());

        new EndTurnInteractor(presenter).endTurn(game);

        var snapshot = state.getState();
        assertEquals("Player 2's turn", snapshot.gameStatus());
        assertEquals("Now Player 2's turn.", snapshot.moveFeedback());
        assertEquals(43, snapshot.drawCount());
        assertEquals(6, snapshot.hand().size());
        assertEquals(game.getHandCards(player).stream().map(entity.card.Card::getName).toList(),
                snapshot.hand().stream().map(GameViewModel.CardViewData::name).toList());
        assertEquals(42, snapshot.remainingTurnSeconds());
    }

    @Test
    void refreshesDiscardCountAndTopCardFromTheSameGameAsTheBoard() {
        var character = new CharacterCard(player, "Aki", 100, 3);
        var spell = new SpellCard(player, "Fireball");
        game.getBoard().playCard(1, 3, character);
        game.getBoard().playCard(1, 3, spell);
        presenter.presentGameStarted(game);
        var previous = state.getState();
        var spellData = previous.tileAt(1, 3).spells().getFirst();

        game.damageCharacterAt(new BoardPosition(1, 3), 100);
        presenter.refreshGameView();

        assertTrue(state.getState().tileAt(1, 3).isEmpty());
        assertEquals(2, state.getState().discardCount());
        assertEquals(spellData, state.getState().topDiscard());
        assertEquals(0, previous.discardCount(), "Previously published snapshots remain immutable.");
    }

    @Test
    void rejectedEndTurnPublishesPendingStateAndFeedbackWithoutChangingTurnOrPiles() {
        var character = new CharacterCard(player, "Aki", 100, 3);
        var spell = new SpellCard(player, "Fireball");
        game.getBoard().playCard(1, 3, character);
        presenter.presentGameStarted(game);
        var before = state.getState();
        game.setPendingCast(new PendingCast(player, character, 1, 3, spell, Direction.RIGHT));

        new EndTurnInteractor(presenter).endTurn(game);

        var rejected = state.getState();
        assertTrue(rejected.castPending());
        assertEquals("Resolve the pending cast before ending the turn.", rejected.moveFeedback());
        assertEquals(before.gameStatus(), rejected.gameStatus());
        assertEquals(before.drawCount(), rejected.drawCount());
        assertEquals(before.hand(), rejected.hand());
        assertTrue(rejected.withGameOver(false).withGameStatus("Updated").withRemainingTurnSeconds(10)
                .withGameUpdate(rejected.board(), rejected.hand(), "Updated").castPending());
        game.clearPendingCast();
        presenter.refreshGameView();
        assertFalse(state.getState().castPending());
    }

    @Test
    void originalStartGameAndResultPresentationRemainCompatible() {
        GamePresenter original = new GamePresenter();
        AtomicInteger refreshes = new AtomicInteger();
        original.setOnGameChanged(refreshes::incrementAndGet);
        new StartGameInteractor(original).startGame("First", "Second");
        Game startedGame = original.getCurrentGame();
        assertNotNull(startedGame);
        assertEquals(1, refreshes.get());
        GameResult result = new GameResult("First", "Second", 100, 50, "First", LocalDateTime.now());
        SavedGameResult saved = new SavedGameResult(result, List.of());
        original.presentSaveSuccess("slot");
        original.presentSaveFailure("slot", "Failure");
        original.presentResultLoaded(saved);
        original.presentLoadFailure("missing", "Missing");
        original.presentStartFailure("Invalid names");
        assertSame(saved, original.getLastLoadedResult());
        assertSame(result, original.getLastLoadedResult().result());
        assertSame(startedGame, original.getCurrentGame());
        assertEquals(1, refreshes.get());
    }
}
