package app;

import adapters.controller.CastController;
import adapters.controller.ConfirmMoveController;
import adapters.controller.PlayCardController;
import adapters.data.MatchSnapshot;
import adapters.presenter.CastPresenter;
import adapters.presenter.GamePresenter;
import adapters.presenter.MatchPresenter;
import adapters.viewmodel.CastControlsViewModel;
import adapters.viewmodel.CastViewModel;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import entity.Game;
import entity.Player;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;
import java.util.Objects;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import networking.MessageRouter;
import networking.client.CastNetworkInput;
import networking.client.GameClient;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import usecase.confirmmove.ConfirmMoveInteractor;
import usecase.playcard.PlayCardInteractor;
import view.GameView;
import usecase.castspell.CastOutputData;

public final class ClientAppBuilder {
    public record Connection(GameClient client, CastController controller,
                             ViewState<GameViewModel> gameState,
                             ViewState<CastViewModel> castState,
                             ViewState<CastControlsViewModel> controlsState) { }

    public Connection build(URI address, String roomCode) {
        var gameState = new ViewState<>(GameViewModel.empty().withGameStatus("Connecting..."));
        var castState = new ViewState<>(CastViewModel.idle());
        var controlsState = new ViewState<>(CastControlsViewModel.empty());
        var castPresenter = new CastPresenter(castState, controlsState);
        var matchPresenter = new MatchPresenter(gameState);
        MessageRouter<Void> router = new MessageRouter<>();
        GameClient client = new GameClient(address, router);
        CastController controller = new CastController(new CastNetworkInput(client::send), castPresenter);
        router.register(MessageType.MATCH_STATE, MatchSnapshot.class, (context, snapshot) -> {
            matchPresenter.present(snapshot);
            controller.receiveMatch(snapshot);
        });
        router.register(MessageType.CAST_SPELL, CastOutputData.class,
                (context, output) -> controller.receiveCast(output));
        router.register(MessageType.REQUEST_REJECTED, String.class,
                (context, reason) -> controller.requestNotAccepted(reason));
        router.register(MessageType.PLAYER_DISCONNECTED, String.class,
                (context, reason) -> castPresenter.presentConnectionUnavailable(reason));
        client.setConnectionListeners(() -> {
            controller.connected();
            try {
                client.send(new MessageCodec().encode(MessageType.JOIN_ROOM, roomCode));
            } catch (RuntimeException exception) {
                controller.disconnected("Could not join the match. Reopen the client to reconnect.");
            }
        }, reason -> {
            controller.disconnected(reason);
            gameState.setState(gameState.getState().withGameStatus("Disconnected"));
        });
        return new Connection(client, controller, gameState, castState, controlsState);
    }

    public JFrame showWindow(URI address, String roomCode) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Create the game window on the event dispatch thread.");
        }
        Connection connection = build(address, roomCode);
        GameView view = new GameView();
        view.bindCastController(connection.controller());
        connection.gameState().addPropertyChangeListener(view);
        connection.castState().addPropertyChangeListener(view);
        connection.controlsState().addPropertyChangeListener(view);
        view.render(connection.gameState().getState());
        view.renderCast(connection.castState().getState());
        view.renderCastControls(connection.controlsState().getState());

        JFrame frame = new JFrame("Spells to Save the World · " + roomCode);
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setContentPane(view);
        frame.setSize(1120, 850);
        frame.setMinimumSize(new Dimension(860, 700));
        frame.setLocationByPlatform(true);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent event) {
                connection.gameState().removePropertyChangeListener(view);
                connection.castState().removePropertyChangeListener(view);
                connection.controlsState().removePropertyChangeListener(view);
                connection.client().close();
            }
        });
        frame.setVisible(true);
        connection.client().connect();
        return frame;
    }

    /**
     * Builds one local match on the EDT. The caller supplies the authoritative Game and
     * canonical player; network session authentication is deliberately not inferred here.
     */
    public LocalGame buildLocalGame(Game game, Player localPlayer, ViewState<GameViewModel> state) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Build the local game on the Swing event dispatch thread.");
        }
        Objects.requireNonNull(game);
        GamePresenter presenter = new GamePresenter(state, localPlayer);
        ConfirmMoveController controller = new ConfirmMoveController(new ConfirmMoveInteractor(game, localPlayer, presenter));
        PlayCardController playController = new PlayCardController(new PlayCardInteractor(game, localPlayer, presenter));
        GameView view = new GameView(controller, playController);
        state.addPropertyChangeListener(view);
        presenter.presentGameStarted(game);
        return new LocalGame(view, presenter, state);
    }

    /** The presenter refresh hook invalidates selections after external local game changes. */
    public record LocalGame(GameView view, GamePresenter presenter, ViewState<GameViewModel> state) { }
}
