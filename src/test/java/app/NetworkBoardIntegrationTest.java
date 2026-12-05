package app;

import adapters.data.MatchSnapshot;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.ViewState;
import entity.Game;
import entity.Player;
import entity.TestGames;
import entity.board.BoardPosition;
import entity.card.Card;
import networking.MessageRouter;
import networking.client.GameClient;
import networking.protocol.BoardActionRequest;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import networking.server.GameServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import usecase.confirmmove.ConfirmMoveInputData;
import usecase.playcard.PlayCardInputData;
import view.GameView;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class NetworkBoardIntegrationTest {
    private final Player firstPlayer = new Player("Player 1");
    private final Player secondPlayer = new Player("Player 2");
    private final Game game = TestGames.withFixedDeck(firstPlayer, secondPlayer);
    private final List<GameClient> clients = new ArrayList<>();
    private final MessageCodec codec = new MessageCodec();
    private GameServer server;
    private URI address;

    @BeforeEach void startServer() throws Exception {
        game.dealInitialHands(36);
        var builder = new ServerAppBuilder();
        builder.addMatch("MAIN", game);
        server = builder.build(0);
        server.start();
        assertTrue(server.awaitStarted(5, TimeUnit.SECONDS));
        address = URI.create("ws://localhost:" + server.getPort());
    }

    @AfterEach void stopServer() throws Exception {
        for (var client : clients) client.closeBlocking();
        if (server != null) server.stop(1000);
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test void productionViewsPlaceEquipMoveAndThenCastAndResolve() throws Exception {
        var before = game.getHandCards(firstPlayer);
        int chosenIndex = indexOf(before, "Aki") + 1;
        Card chosen = before.get(chosenIndex);
        assertEquals("Aki", chosen.getName());
        var first = connectView();
        await(first.connection().gameState(), state -> state.gameStatus().contains("Waiting"));
        var second = connectView();
        await(first.connection().gameState(), state -> state.gameStatus().contains("Your turn"));
        await(second.connection().gameState(), state -> state.gameStatus().startsWith("Player 2"));

        SwingUtilities.invokeAndWait(() -> {
            click(first.view(), "hand-card-" + chosenIndex);
            assertHighlighted(first.view(), "tile-B6");
            click(first.view(), "tile-B6");
            click(first.view(), "confirm-move");
        });
        await(first.connection().gameState(), state -> state.hand().size() == 35);
        await(second.connection().gameState(), state -> occupiedBy(state, 1, 5, "Aki"));
        var remaining = new ArrayList<>(before);
        remaining.remove(chosenIndex);
        assertEquals(remaining, game.getHandCards(firstPlayer));
        assertSame(chosen, game.getBoard().getTile(1, 5).getCharacterCard());
        assertEquals(36, second.connection().gameState().getState().hand().size());

        int spellIndex = indexOf(remaining, "Fireball");
        Card spell = remaining.get(spellIndex);
        SwingUtilities.invokeAndWait(() -> {
            click(first.view(), "hand-card-" + spellIndex);
            assertHighlighted(first.view(), "tile-B6");
            click(first.view(), "tile-B6");
            click(first.view(), "confirm-move");
        });
        await(first.connection().gameState(), state -> state.hand().size() == 34);
        await(second.connection().gameState(), state -> state.tileAt(1, 5).spells().size() == 1);
        assertSame(spell, game.getBoard().getTile(1, 5).getSpells().getFirst());

        SwingUtilities.invokeAndWait(() -> {
            click(first.view(), "tile-B6");
            assertHighlighted(first.view(), "tile-B5");
            assertNull(first.connection().controlsState().getState().character(),
                    "Selecting a character to move must not also select it to cast");
            click(first.view(), "tile-B5");
            click(first.view(), "confirm-move");
        });
        for (var client : List.of(first, second)) {
            await(client.connection().gameState(), state -> occupiedBy(state, 1, 4, "Aki")
                    && state.tileAt(1, 5).occupant() == null && state.tileAt(1, 4).spells().size() == 1);
        }
        assertSame(spell, game.getBoard().getTile(1, 4).getSpells().getFirst());

        long beforeCast = second.connection().gameState().getState().movementRevision();
        SwingUtilities.invokeAndWait(() -> {
            ((JComboBox<?>) component(first.view(), "cast-character")).setSelectedIndex(0);
            ((JComboBox<?>) component(first.view(), "cast-spell")).setSelectedIndex(0);
            click(first.view(), "cast-submit");
        });
        await(second.connection().gameState(), state -> state.movementRevision() > beforeCast);
        await(second.connection().castState(), state -> state.responseRequired());
        SwingUtilities.invokeAndWait(() -> {
            click(second.view(), "hand-card-" + indexOf(game.getHandCards(secondPlayer), "Redirect"));
            click(second.view(), "place-mirror");  // Same response control for Redirect and Mirror.
        });
        await(second.connection().gameState(), state -> state.hand().size() == 35);
        await(first.connection().castState(), state -> state.responseRequired());
        SwingUtilities.invokeAndWait(() -> click(first.view(), "cast-pass"));
        await(first.connection().castState(), state -> !state.castPending());
        await(second.connection().castState(), state -> !state.castPending());
        assertNull(game.getPendingCast());
        assertTrue(game.getBoard().getTile(1, 4).getCharacterCard().hasCastThisTurn());
    }

    @Test void roomRejectsWrongTurnStaleAndInvalidActionsWithoutRetargetingHandIndex() throws Exception {
        var first = new Probe();
        first.nextSnapshot();
        var second = new Probe();
        var initial = first.nextSnapshot();
        var opponent = second.nextSnapshot();
        assertTrue(initial.ready());
        assertEquals(initial.revision(), opponent.revision());
        assertTrue(opponent.playTargets().isEmpty());
        assertTrue(opponent.moveTargets().isEmpty());

        var hand = game.getHandCards(firstPlayer);
        var otherHand = game.getHandCards(secondPlayer);
        int index = indexOf(hand, "Kia");
        second.send(MessageType.PLAY_CARD, new BoardActionRequest.Play(opponent.revision(),
                new PlayCardInputData(index, 1, 0)));
        second.rejected("Only the current player");
        assertEquals(opponent.revision(), second.nextSnapshot().revision());
        assertEquals(otherHand, game.getHandCards(secondPlayer));

        var play = new BoardActionRequest.Play(initial.revision(), new PlayCardInputData(index, 1, 5));
        first.send(MessageType.PLAY_CARD, play);
        var afterPlay = first.nextSnapshot();
        second.nextSnapshot();
        assertSame(hand.get(index), game.getBoard().getTile(1, 5).getCharacterCard());

        var move = new ConfirmMoveInputData(1, 5, 1, 4);
        first.send(MessageType.MOVE, new BoardActionRequest.Move(initial.revision(), move));
        first.rejected("The match changed");
        assertEquals(afterPlay.revision(), first.nextSnapshot().revision());
        first.send(MessageType.MOVE, new BoardActionRequest.Move(afterPlay.revision(),
                new ConfirmMoveInputData(1, 5, 1, 5)));
        first.rejected("different tiles");
        assertEquals(afterPlay.revision(), first.nextSnapshot().revision());

        first.send(MessageType.MOVE, new BoardActionRequest.Move(afterPlay.revision(), move));
        var afterMove = first.nextSnapshot();
        second.nextSnapshot();
        assertSame(hand.get(index), game.getBoard().getTile(1, 4).getCharacterCard());
        assertSame(hand.get(index + 1), game.getHandCards(firstPlayer).get(index));
        assertTrue(afterMove.playTargets().get(index).contains(new BoardPosition(1, 5)),
                "Without revision validation the old index would now play a different card");
        first.send(MessageType.PLAY_CARD, play);
        first.rejected("The match changed");
        var afterReplay = first.nextSnapshot();
        assertEquals(afterMove, afterReplay);
        assertNull(game.getBoard().getTile(1, 5).getCharacterCard());
        assertEquals(35, game.getHandCards(firstPlayer).size());
    }

    private record ViewClient(GameView view, ClientAppBuilder.Connection connection) { }

    private ViewClient connectView() throws Exception {
        var result = new AtomicReference<ViewClient>();
        SwingUtilities.invokeAndWait(() -> {
            var view = new GameView();
            var connection = new ClientAppBuilder().build(address, "MAIN", view);
            connection.gameState().addPropertyChangeListener(view);
            connection.castState().addPropertyChangeListener(view);
            connection.controlsState().addPropertyChangeListener(view);
            result.set(new ViewClient(view, connection));
        });
        connect(result.get().connection().client());
        return result.get();
    }

    private final class Probe {
        private final LinkedBlockingQueue<MatchSnapshot> snapshots = new LinkedBlockingQueue<>();
        private final LinkedBlockingQueue<String> rejections = new LinkedBlockingQueue<>();
        private final GameClient client;

        Probe() throws Exception {
            var router = new MessageRouter<Void>();
            router.register(MessageType.MATCH_STATE, MatchSnapshot.class, (context, value) -> snapshots.add(value));
            router.register(MessageType.REQUEST_REJECTED, String.class, (context, value) -> rejections.add(value));
            client = new GameClient(address, router);
            connect(client);
            send(MessageType.JOIN_ROOM, "MAIN");
        }

        void send(MessageType type, Object payload) { client.send(codec.encode(type, payload)); }

        MatchSnapshot nextSnapshot() throws InterruptedException {
            var snapshot = snapshots.poll(5, TimeUnit.SECONDS);
            assertNotNull(snapshot, "Expected a match snapshot");
            return snapshot;
        }

        void rejected(String reason) throws InterruptedException {
            String rejection = rejections.poll(5, TimeUnit.SECONDS);
            assertNotNull(rejection, "Expected a request rejection");
            assertTrue(rejection.contains(reason), rejection);
        }
    }

    private void connect(GameClient client) throws Exception {
        clients.add(client);
        assertTrue(client.connectBlocking(5, TimeUnit.SECONDS));
    }

    private static int indexOf(List<Card> hand, String name) {
        return IntStream.range(0, hand.size()).filter(i -> name.equals(hand.get(i).getName())).findFirst().orElseThrow();
    }

    private static boolean occupiedBy(GameViewModel state, int x, int y, String character) {
        var occupant = state.tileAt(x, y).occupant();
        return occupant != null && character.equals(occupant.name());
    }

    private static void click(GameView view, String name) {
        var button = (JButton) component(view, name);
        assertNotNull(button, name);
        assertTrue(button.isEnabled(), name);
        button.doClick(0);
    }

    private static void assertHighlighted(GameView view, String name) {
        var tile = (JButton) component(view, name);
        assertEquals("Highlighted tile", tile.getAccessibleContext().getAccessibleDescription());
    }

    private static Component component(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container container) {
            for (var child : container.getComponents()) {
                var match = component(child, name);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static <T> void await(ViewState<T> state, Predicate<T> ready) throws InterruptedException {
        var updated = new CountDownLatch(1);
        java.beans.PropertyChangeListener listener = event -> {
            if (ready.test(state.getState())) updated.countDown();
        };
        state.addPropertyChangeListener(listener);
        try {
            if (!ready.test(state.getState())) assertTrue(updated.await(5, TimeUnit.SECONDS), "Expected a state update");
        } finally {
            state.removePropertyChangeListener(listener);
        }
    }
}
