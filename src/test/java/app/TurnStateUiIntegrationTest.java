package app;

import adapters.presenter.MatchPresenter;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import app.demo.CastDemoGame;
import entity.Game;
import entity.PendingCast;
import entity.board.Direction;
import frameworks.GameSnapshotReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import usecase.hostgame.HostGameDataAccess;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TurnStateUiIntegrationTest {
    @TempDir Path saves;

    @Test void pendingCastDisablesEndTurnAndResolutionReenablesIt() throws Exception {
        var game = CastDemoGame.create();
        var local = local(game);
        SwingUtilities.invokeAndWait(() -> {
            JButton endTurn = button(local.view(), "end-turn");
            assertTrue(endTurn.isEnabled());
            startCast(game);
            local.presenter().refreshGameView();
            assertTrue(local.state().getState().castPending());
            assertFalse(endTurn.isEnabled());
            var pending = game.getPendingCast();
            var hand = game.getHandCards(game.getCurrentPlayer());
            endTurn.doClick(0);
            assertEquals("Player 1", game.getCurrentPlayer().getName());
            assertSame(pending, game.getPendingCast());
            assertEquals(hand, game.getHandCards(game.getCurrentPlayer()));

            new usecase.resolvecast.ResolveCastInteractor(game, game.getCastResponder(), result -> { })
                    .execute(new usecase.resolvecast.ResolveCastInput(0));
            local.presenter().refreshGameView();
            assertTrue(endTurn.isEnabled());
            endTurn.doClick(0);
            assertEquals("Player 2's turn", local.state().getState().gameStatus());
            assertEquals(43, local.state().getState().drawCount());
            assertEquals(6, local.state().getState().hand().size());
        });
    }

    @Test void queuedPendingSnapshotPreventsClickBeforeTheButtonIsRepainted() throws Exception {
        var game = CastDemoGame.create();
        var local = local(game);
        SwingUtilities.invokeAndWait(() -> {
            var endTurn = button(local.view(), "end-turn");
            assertTrue(endTurn.isEnabled());
            Thread notification = new Thread(() -> local.state().setState(
                    local.state().getState().withCastPending(true)));
            notification.start();
            try {
                notification.join(5000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
            assertFalse(notification.isAlive());
            assertTrue(endTurn.isEnabled(), "The EDT has not rendered the queued update yet.");
            endTurn.doClick(0);
            assertSame(game.getPlayers().getFirst(), game.getCurrentPlayer());
            assertEquals(44, game.getDrawCount(game.getCurrentPlayer()));
        });
        SwingUtilities.invokeAndWait(() -> assertFalse(button(local.view(), "end-turn").isEnabled()));
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void networkPresentationTracksPendingCastForBothPlayers(int viewer) {
        var game = CastDemoGame.create();
        var state = new ViewState<>(GameViewModel.empty());
        var presenter = new MatchPresenter(state);
        var reader = new GameSnapshotReader(game);
        var player = game.getPlayers().get(viewer);
        startCast(game);
        presenter.present(reader.snapshot(player, 1, true));
        assertTrue(state.getState().castPending());
        game.clearPendingCast();
        presenter.present(reader.snapshot(player, 2, true));
        assertFalse(state.getState().castPending());
    }

    private void startCast(Game game) {
        var tile = game.getBoard().getTile(2, 3);
        game.setPendingCast(new PendingCast(game.getCurrentPlayer(), tile.getCharacterCard(),
                2, 3, tile.getSpells().getFirst(), Direction.UP));
    }

    private ClientAppBuilder.LocalMenuGame local(Game game) throws Exception {
        var result = new AtomicReference<ClientAppBuilder.LocalMenuGame>();
        SwingUtilities.invokeAndWait(() -> result.set(new ClientAppBuilder().buildLocalMenuGame(
                game, game.getPlayers().getFirst(), new ViewState<>(GameViewModel.empty()), saves,
                new HostGameDataAccess() {
                    public String createRoom(String name) { return "LOCAL"; }
                    public void onOpponentJoined(OpponentJoinedListener listener) { }
                    public void close() { }
                }, (nickname, code) -> "Host", () -> { }, () -> { })));
        return result.get();
    }

    private static JButton button(Container root, String name) {
        for (Component component : root.getComponents()) {
            if (name.equals(component.getName())) return (JButton) component;
            if (component instanceof Container child) {
                JButton found = button(child, name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
