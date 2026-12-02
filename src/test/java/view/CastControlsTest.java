package view;

import adapters.controller.CastController;
import adapters.presenter.CastPresenter;
import adapters.presenter.MatchPresenter;
import adapters.viewmodel.CastControlsViewModel;
import adapters.viewmodel.CastViewModel;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import app.demo.CastDemoGame;
import entity.board.Direction;
import frameworks.GameSnapshotReader;
import org.junit.jupiter.api.Test;
import usecase.castspell.CastInputData;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class CastControlsTest {
    @Test void boardAndControlsForwardUserSelectionsWithoutSendingDuringRendering() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var game = CastDemoGame.create();
            var controls = new ViewState<>(CastControlsViewModel.empty());
            var cast = new ViewState<>(CastViewModel.idle());
            var board = new ViewState<>(GameViewModel.empty());
            var requests = new ArrayList<CastInputData>();
            var controller = new CastController(requests::add, new CastPresenter(cast, controls));
            var view = new GameView();
            view.bindCastController(controller);
            controls.addPropertyChangeListener(view);
            cast.addPropertyChangeListener(view);
            board.addPropertyChangeListener(view);
            var snapshot = new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 7, true);
            new MatchPresenter(board).present(snapshot);
            controller.connected();
            controller.receiveMatch(snapshot);
            JButton submit = (JButton) find(view, "cast-submit");
            assertFalse(submit.isEnabled());
            ((JButton) find(view, "tile-C4")).doClick();
            JComboBox<?> spells = (JComboBox<?>) find(view, "cast-spell");
            assertEquals(2, spells.getItemCount());
            spells.setSelectedIndex(1);
            ((JComboBox<?>) find(view, "cast-direction")).setSelectedItem(Direction.LEFT);
            assertTrue(submit.isEnabled());
            assertTrue(requests.isEmpty());
            submit.doClick();
            assertEquals(1, requests.size());
            assertEquals(1, requests.getFirst().getSpellIndex());
            assertEquals(Direction.LEFT, requests.getFirst().getDirection());
            assertFalse(submit.isEnabled());

            // Resolution clears pending state, but the server still reports the action as spent.
            game.getBoard().getTile(2, 3).getCharacterCard().recordCast();
            controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 8, true));
            assertEquals(0, ((JComboBox<?>) find(view, "cast-character")).getItemCount());
            ((JButton) find(view, "tile-C4")).doClick();
            assertFalse(submit.isEnabled());
            submit.doClick();
            assertEquals(1, requests.size());

            game.beginNextTurn();
            game.beginNextTurn();
            controller.receiveMatch(new GameSnapshotReader(game).snapshot(game.getPlayers().getFirst(), 9, true));
            ((JButton) find(view, "tile-C4")).doClick();
            spells.setSelectedIndex(0);
            assertTrue(submit.isEnabled());
            controller.disconnected("Disconnected");
            assertFalse(((JComboBox<?>) find(view, "cast-character")).isEnabled());
        });
    }

    private static Component find(Container parent, String name) {
        for (Component child : parent.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container container) {
                Component found = find(container, name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
