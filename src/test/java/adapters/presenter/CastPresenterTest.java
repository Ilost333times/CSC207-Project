package adapters.presenter;

import adapters.data.CastControlsData;
import adapters.data.CastControlsData.Status;
import adapters.data.MatchSnapshot.CardData;
import adapters.data.MatchSnapshot.Kind;
import adapters.data.MatchSnapshot.TileData;
import adapters.viewmodel.CastControlsViewModel;
import adapters.viewmodel.CastViewModel;
import adapters.viewmodel.ViewState;
import entity.board.Direction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CastPresenterTest {
    @Test void formatsChoicesWithoutLosingCoordinatesOrDuplicateSpellIndices() {
        var controls = new ViewState<>(CastControlsViewModel.empty());
        var presenter = new CastPresenter(new ViewState<>(CastViewModel.idle()), controls);
        var character = new CardData("Aki", "Player 1", Kind.CHARACTER, 200, 0, 0, false, false);
        var spell = new CardData("Fireball", "Player 1", Kind.SPELL, 0, 50, 3, false, false);
        var tile = new TileData(2, 3, character, List.of(spell, spell));

        presenter.presentControls(new CastControlsData(List.of(tile), tile, 1,
                Direction.UPLEFT, true, true, Status.READY));

        var model = controls.getState();
        assertEquals("Aki · C4", model.character().label());
        assertEquals(2, model.character().x());
        assertEquals(3, model.character().y());
        assertEquals("1. Fireball", model.spells().getFirst().label());
        assertEquals("2. Fireball", model.spell().label());
        assertEquals(1, model.spell().index());
        assertEquals(Direction.UPLEFT, model.direction());
        assertTrue(model.castEnabled());
        assertTrue(model.selectionEnabled());
    }

    @Test void explainsEveryControlStatus() {
        var controls = new ViewState<>(CastControlsViewModel.empty());
        var presenter = new CastPresenter(new ViewState<>(CastViewModel.idle()), controls);
        Map<Status, String> hints = Map.of(
                Status.DISCONNECTED, "Not connected. Reopen the client to reconnect.",
                Status.WAITING_FOR_PLAYERS, "Waiting for both players to join.",
                Status.SUBMITTING, "Waiting for the server...",
                Status.PENDING_CAST, "A cast is awaiting response or resolution.",
                Status.OPPONENT_TURN, "Waiting for your turn.",
                Status.NO_CHARACTER, "No character is available to cast this turn.",
                Status.READY, "Select your character, an equipped spell, and a direction.",
                Status.GAME_OVER, "The game has ended.");
        for (Status status : Status.values()) {
            presenter.presentControls(new CastControlsData(List.of(), null, null,
                    Direction.RIGHT, false, false, status));
            assertEquals(hints.get(status), controls.getState().hint());
        }
    }
}
