package app;

import adapters.data.MatchSnapshot;
import adapters.presenter.MatchPresenter;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import app.demo.CastDemoGame;
import entity.Game;
import entity.Player;
import entity.TestGames;
import entity.card.CharacterCard;
import frameworks.GameSnapshotReader;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import usecase.hostgame.HostGameDataAccess;
import view.GameView;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GameOverUiIntegrationTest {
    @TempDir Path saves;

    @Test void endGameButtonInvalidatesMovementAndPreventsNewActionsButKeepsSavingAvailable() throws Exception {
        Game game = CastDemoGame.create();
        var character = game.getBoard().getTile(2, 3).getCharacterCard();
        var local = local(game);
        SwingUtilities.invokeAndWait(() -> {
            click(local.view(), "tile-C4");
            click(local.view(), "tile-B4");
            assertTrue(button(local.view(), "confirm-move").isEnabled());
            click(local.view(), "end-game");
            assertTrue(game.isGameOver());
            assertTrue(local.state().getState().gameOver());
            assertEquals("Game over", local.state().getState().gameStatus());
            assertFalse(button(local.view(), "confirm-move").isEnabled());
            assertFalse(button(local.view(), "end-turn").isEnabled());
            assertFalse(button(local.view(), "end-game").isEnabled());
            assertTrue(button(local.view(), "save-game").isEnabled());
            assertTrue(button(local.view(), "load-game").isEnabled());
            click(local.view(), "tile-C4");
            click(local.view(), "tile-B4");
            click(local.view(), "confirm-move");
            click(local.view(), "end-turn");
            assertSame(character, game.getBoard().getTile(2, 3).getCharacterCard());
            assertNull(game.getBoard().getTile(1, 3).getCharacterCard());
            assertFalse(character.hasMovedThisTurn());
            assertSame(game.getPlayers().getFirst(), game.getCurrentPlayer());
            local.menuActions().saveGame("ended-match");
            local.menuActions().loadSave("ended-match");
            assertNotNull(local.presenter().getLastLoadedResult());
        });
    }

    @Test void endGameInvalidatesHandSelectionAndBlocksAnotherPlaySelection() throws Exception {
        var player = new Player("Player 1");
        Game game = TestGames.withFixedDeck(player, new Player("Player 2"));
        game.dealInitialHands(36);
        var hand = game.getHandCards(player);
        int index = IntStream.range(0, hand.size()).filter(i -> hand.get(i) instanceof CharacterCard)
                .findFirst().orElseThrow();
        var local = local(game);
        SwingUtilities.invokeAndWait(() -> {
            click(local.view(), "hand-card-" + index);
            click(local.view(), "tile-A6");
            assertTrue(button(local.view(), "confirm-move").isEnabled());
            click(local.view(), "end-game");
            click(local.view(), "confirm-move");
            click(local.view(), "hand-card-" + index);
            click(local.view(), "tile-A6");
            assertFalse(button(local.view(), "confirm-move").isEnabled());
            click(local.view(), "confirm-move");
            assertEquals(hand, game.getHandCards(player));
            assertNull(game.getBoard().getTile(0, 5).getCharacterCard());
        });
    }

    @Test void aFreshGameDoesNotInheritThePreviousGamesTerminalFlag() throws Exception {
        var game = CastDemoGame.create();
        var local = local(game);
        SwingUtilities.invokeAndWait(() -> {
            click(local.view(), "end-game");
            var replacement = TestGames.withFixedDeck(game.getPlayers().toArray(Player[]::new));
            local.presenter().presentGameStarted(replacement);
            assertFalse(local.state().getState().gameOver());
            assertFalse(local.state().getState().gameStatus().contains("Game over"));
            assertTrue(button(local.view(), "end-turn").isEnabled());
        });
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void terminalFlagSurvivesNetworkSerializationAndPresentationForBothPlayers(int viewer) {
        var game = CastDemoGame.create();
        var reader = new GameSnapshotReader(game);
        var player = game.getPlayers().get(viewer);
        assertFalse(reader.snapshot(player, 1, true).gameOver());
        game.markFinished();
        var codec = new MessageCodec();
        var snapshot = codec.decodePayload(codec.decode(codec.encode(MessageType.MATCH_STATE,
                reader.snapshot(player, 2, true))), MatchSnapshot.class);
        var state = new ViewState<>(GameViewModel.empty());
        var presenter = new MatchPresenter(state);
        presenter.present(snapshot);
        assertTrue(snapshot.gameOver());
        assertTrue(state.getState().gameOver());
        assertTrue(state.getState().gameStatus().contains("Game over"));
        assertFalse(presenter.castReaction(snapshot).canRespond());
        var updated = state.getState().withRemainingTurnSeconds(4).withGameStatus("Updated")
                .withGameUpdate(state.getState().board(), state.getState().hand(), "Updated");
        assertTrue(updated.gameOver(), "Other display updates must preserve the terminal flag.");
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

    private static void click(GameView view, String name) { button(view, name).doClick(0); }

    private static JButton button(Container root, String name) {
        var found = find(root, name);
        assertInstanceOf(JButton.class, found, name);
        return (JButton) found;
    }

    private static Component find(Container root, String name) {
        for (Component component : root.getComponents()) {
            if (name.equals(component.getName())) return component;
            if (component instanceof Container child) {
                Component found = find(child, name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
