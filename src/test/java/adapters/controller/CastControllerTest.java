package adapters.controller;

import adapters.presenter.CastPresenter;
import adapters.viewmodel.CastControlsViewModel;
import adapters.viewmodel.CastViewModel;
import adapters.viewmodel.ViewState;
import app.demo.CastDemoGame;
import entity.Game;
import entity.board.Direction;
import entity.card.CharacterCardFactory;
import entity.card.SpellCardFactory;
import frameworks.GameSnapshotReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import usecase.castspell.CastInputData;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CastControllerTest {
    private Game game;
    private ViewState<CastControlsViewModel> controls;
    private ViewState<CastViewModel> status;
    private List<CastInputData> sent;
    private CastController controller;

    @BeforeEach void setUp() {
        game = CastDemoGame.create();
        controls = new ViewState<>(CastControlsViewModel.empty());
        status = new ViewState<>(CastViewModel.idle());
        sent = new ArrayList<>();
        controller = new CastController(sent::add, new CastPresenter(status, controls));
        controller.connected();
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 10, true));
    }

    @Test void selectionSendsExactSpellAndDirectionOnceUntilServerReplies() {
        assertFalse(controls.getState().castEnabled());
        controller.selectCharacter(2, 3);
        controller.selectSpell(1);
        controller.selectDirection(Direction.UPLEFT);
        assertTrue(controls.getState().castEnabled());
        controller.submitSelectedCast();
        controller.submitSelectedCast();
        assertEquals(1, sent.size());
        CastInputData request = sent.getFirst();
        assertEquals("Player 1", request.getPlayerName());
        assertEquals(2, request.getX());
        assertEquals(3, request.getY());
        assertEquals(1, request.getSpellIndex());
        assertEquals(Direction.UPLEFT, request.getDirection());
        assertEquals(10, request.getRevision());
        assertFalse(controls.getState().selectionEnabled());
        assertTrue(status.getState().castPending());
        assertNull(game.getPendingCast(), "The client must not mutate the server game.");
    }

    @Test void finishedSnapshotClearsSelectionAndBlocksFurtherCastRequests() {
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        assertTrue(controls.getState().castEnabled());
        game.markFinished();
        // A terminal flag must take effect even without a revision change.
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 10, true));
        assertFalse(controls.getState().selectionEnabled());
        assertFalse(controls.getState().castEnabled());
        assertTrue(controls.getState().characters().isEmpty());
        assertNull(controls.getState().character());
        assertNull(controls.getState().spell());
        assertEquals("The game has ended.", controls.getState().hint());
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        controller.submitSelectedCast();
        assertTrue(sent.isEmpty());
    }

    @Test void opponentAndKnockedOutCharactersCannotBeSelected() {
        controller.selectCharacter(3, 3);
        controller.selectSpell(0);
        controller.submitSelectedCast();
        assertTrue(sent.isEmpty());
        game.getBoard().getTile(2, 3).getCharacterCard().takeDamage(10000);
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 11, true));
        assertTrue(controls.getState().characters().isEmpty());
        assertFalse(controls.getState().castEnabled());
    }

    @Test void refreshedTurnAndSpellListInvalidateUnavailableChoices() {
        controller.selectCharacter(2, 3);
        controller.selectSpell(1);
        game.getBoard().getTile(2, 3).getSpells().remove(1);
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 11, true));
        assertNull(controls.getState().spell());
        game.beginNextTurn();
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 12, true));
        assertFalse(controls.getState().selectionEnabled());
        controller.selectSpell(0);
        controller.submitSelectedCast();
        assertTrue(sent.isEmpty());
    }

    @Test void castCharacterIsRemovedAndCannotBeReselectedAfterResolution() {
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        game.getBoard().getTile(2, 3).getCharacterCard().recordCast();
        // Even a same-revision refresh must discard a selection that is no longer eligible.
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 10, true));
        assertTrue(controls.getState().characters().isEmpty());
        assertNull(controls.getState().character());
        assertNull(controls.getState().spell());
        assertFalse(controls.getState().castEnabled());
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        controller.submitSelectedCast();
        assertTrue(sent.isEmpty());
    }

    @Test void anotherOwnedCharacterRemainsSelectableAfterTheFirstCasts() {
        var player = game.getCurrentPlayer();
        game.getBoard().playCard(1, 3, new CharacterCardFactory().create(player, "Cel"));
        game.getBoard().playCard(1, 3, new SpellCardFactory().create(player, "Fireball"));
        game.getBoard().getTile(2, 3).getCharacterCard().recordCast();
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(player, 11, true));
        assertEquals(1, controls.getState().characters().size());
        controller.selectCharacter(1, 3);
        controller.selectSpell(0);
        controller.submitSelectedCast();
        assertEquals(1, sent.size());
        assertEquals(1, sent.getFirst().getX());
    }

    @Test void characterBecomesSelectableAgainOnItsOwnersNextTurn() {
        game.getBoard().getTile(2, 3).getCharacterCard().recordCast();
        game.beginNextTurn();
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 11, true));
        assertTrue(controls.getState().characters().isEmpty());
        assertFalse(controls.getState().selectionEnabled());
        game.beginNextTurn();
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 12, true));
        assertEquals(1, controls.getState().characters().size());
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        assertTrue(controls.getState().castEnabled());
        controller.submitSelectedCast();
        assertEquals(1, sent.size());
    }

    @Test void replacingAnEquippedSpellClearsThePreviousSelection() {
        controller.selectCharacter(2, 3);
        controller.selectSpell(1);
        game.getBoard().getTile(2, 3).getSpells().set(1,
                new entity.card.SpellCardFactory().create(game.getPlayers().getFirst(), "Fireball"));
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 11, true));
        assertNull(controls.getState().spell());
        controller.submitSelectedCast();
        assertTrue(sent.isEmpty());
        controller.selectCharacter(2, 3);
        controller.selectSpell(1);
        controller.submitSelectedCast();
        assertEquals(11, sent.getFirst().getRevision());
    }

    @Test void deliveryFailureDisablesControlsUntilReconnect() {
        controller = new CastController(input -> {
            throw new CastDeliveryException(new IllegalStateException("Disconnected"));
        }, new CastPresenter(status, controls));
        controller.connected();
        controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 10, true));
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        controller.submitSelectedCast();
        assertFalse(controls.getState().selectionEnabled());
        assertFalse(status.getState().castPending());
        assertTrue(status.getState().statusMessage().contains("Reconnect"));
    }

    @Test void aNewRevisionRequiresReselectionEvenWhenCardValuesAreIdentical() {
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        var previous = new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 10, true);
        var refreshed = new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 11, true);
        controller.receiveMatch(refreshed);
        assertNull(controls.getState().character());
        assertNull(controls.getState().spell());
        controller.submitSelectedCast();
        assertTrue(sent.isEmpty());
        controller.selectCharacter(2, 3);
        controller.selectSpell(0);
        controller.receiveMatch(previous);
        controller.submitSelectedCast();
        assertEquals(11, sent.getFirst().getRevision());
    }
}
