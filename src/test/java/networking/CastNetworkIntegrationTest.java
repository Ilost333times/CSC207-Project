package networking;

import adapters.data.MatchSnapshot;
import adapters.viewmodel.ViewState;
import app.ClientAppBuilder;
import app.ClientAppBuilder.Connection;
import app.ServerAppBuilder;
import app.demo.CastDemoGame;
import entity.Game;
import entity.board.Direction;
import networking.client.GameClient;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import networking.server.GameRoom;
import networking.server.GameServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import usecase.castspell.CastInputData;
import usecase.castspell.CastOutputData;

import javax.swing.SwingUtilities;
import java.beans.PropertyChangeListener;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class CastNetworkIntegrationTest {
    private final List<Connection> clients = new ArrayList<>();
    private Game game;
    private GameRoom room;
    private GameServer server;
    private URI address;

    @BeforeEach void startServer() throws Exception {
        game = CastDemoGame.create();
        ServerAppBuilder builder = new ServerAppBuilder();
        room = builder.addMatch("MAIN", game);
        builder.addMatch("OTHER", CastDemoGame.create());
        server = builder.build(0);
        server.start();
        assertTrue(server.awaitStarted(5, TimeUnit.SECONDS));
        address = URI.create("ws://localhost:" + server.getPort());
    }

    @AfterEach void stopServer() throws Exception {
        for (Connection connection : clients) connection.client().closeBlocking();
        if (server != null) server.stop(1000);
        SwingUtilities.invokeAndWait(() -> { });
    }

    private Connection connect(String code) throws Exception {
        AtomicReference<Connection> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> created.set(new ClientAppBuilder().build(address, code)));
        Connection connection = created.get();
        clients.add(connection);
        assertTrue(connection.client().connectBlocking(5, TimeUnit.SECONDS));
        return connection;
    }

    @Test void castTravelsThroughBothClientsAndResumesAfterSharedGameUpdates() throws Exception {
        Connection first = connect("MAIN");
        await(first.gameState(), state -> state.gameStatus().startsWith("Player 1"));
        Connection second = connect("MAIN");
        await(first.controlsState(), state -> state.selectionEnabled());
        await(second.gameState(), state -> state.gameStatus().contains("Player 1's turn"));
        int targetHp = game.getBoard().getTile(3, 3).getCharacterCard().getHP();
        SwingUtilities.invokeAndWait(() -> {
            first.controller().selectCharacter(2, 3);
            first.controller().selectSpell(1);
            first.controller().selectDirection(Direction.RIGHT);
            first.controller().submitSelectedCast();
            first.controller().submitSelectedCast();
        });
        await(first.gameState(), state -> state.tileAt(2, 3).occupant().description().contains("Cast this turn"));
        await(second.castState(), state -> state.responseRequired());
        assertTrue(first.castState().getState().statusMessage().contains("Magic Missiles"));
        assertFalse(first.castState().getState().responseRequired());
        assertTrue(second.castState().getState().statusMessage().contains("RIGHT"));
        assertFalse(first.controlsState().getState().castEnabled());
        assertFalse(second.controlsState().getState().castEnabled());
        var pending = game.getPendingCast();
        assertSame(game.getBoard().getTile(2, 3).getSpells().get(1), pending.getSpell());
        assertSame(game.getPlayers().getFirst(), pending.getPlayer());
        assertEquals(targetHp, game.getBoard().getTile(3, 3).getCharacterCard().getHP());

        CountDownLatch rejected = new CountDownLatch(1);
        PropertyChangeListener listener = event -> {
            if (first.castState().getState().statusMessage().contains("match changed")) rejected.countDown();
        };
        first.castState().addPropertyChangeListener(listener);
        first.client().send(new MessageCodec().encode(MessageType.CAST_SPELL,
                new CastInputData("Player 1", 2, 3, 0, Direction.LEFT, -1)));
        assertTrue(rejected.await(5, TimeUnit.SECONDS));
        first.castState().removePropertyChangeListener(listener);
        assertSame(pending, game.getPendingCast(), "A duplicate request must preserve the original intent.");

        // Simulate the teammate's resolution completing against this same Game.
        synchronized (game) {
            game.clearPendingCast();
            room.publishState();
        }
        await(first.controlsState(), state -> state.selectionEnabled());
        assertFalse(first.controlsState().getState().castEnabled());
        assertTrue(game.isOrdinaryCardPlayAllowed());
        assertTrue(game.getBoard().getTile(2, 3).getCharacterCard().hasCastThisTurn());
        synchronized (game) {
            game.beginNextTurn();
            room.publishState();
        }
        await(second.controlsState(), state -> state.selectionEnabled());
        await(first.controlsState(), state -> !state.selectionEnabled());
        synchronized (game) {
            game.beginNextTurn();
            room.publishState();
        }
        await(first.gameState(), state -> state.gameStatus().contains("Your turn")
                && !state.tileAt(2, 3).occupant().description().contains("Cast this turn"));
        assertFalse(game.getBoard().getTile(2, 3).getCharacterCard().hasCastThisTurn());
    }

    @Test void reconnectRestoresPendingCastAndRoomsRemainSeparate() throws Exception {
        Connection first = connect("MAIN");
        await(first.gameState(), state -> state.gameStatus().startsWith("Player 1"));
        Connection second = connect("MAIN");
        Connection other = connect("OTHER");
        await(first.controlsState(), state -> state.selectionEnabled());
        await(other.gameState(), state -> state.gameStatus().contains("Waiting"));
        SwingUtilities.invokeAndWait(() -> {
            first.controller().selectCharacter(2, 3);
            first.controller().selectSpell(0);
            first.controller().submitSelectedCast();
        });
        await(second.castState(), state -> state.responseRequired());
        assertFalse(other.castState().getState().castPending());
        second.client().closeBlocking();
        await(first.gameState(), state -> state.gameStatus().contains("Waiting"));
        Connection replacement = connect("MAIN");
        await(replacement.castState(), state -> state.responseRequired());
        assertTrue(replacement.gameState().getState().gameStatus().startsWith("Player 2"));
        assertTrue(replacement.castState().getState().statusMessage().contains("Fireball"));
        assertFalse(replacement.controlsState().getState().castEnabled());
    }

    @Test void directRepeatWithLatestRevisionIsRejectedUntilTheNextOwnTurn() throws Exception {
        var snapshots = new ViewState<>(new MatchSnapshot(-1, "", "", false,
                List.of(), List.of(), 0, List.of(), null, null, List.of()));
        var receipts = new ViewState<>(0);
        var rejections = new ViewState<>("");
        var router = new MessageRouter<Void>();
        router.register(MessageType.MATCH_STATE, MatchSnapshot.class,
                (context, snapshot) -> snapshots.setState(snapshot));
        router.register(MessageType.CAST_SPELL, CastOutputData.class,
                (context, output) -> receipts.setState(receipts.getState() + 1));
        router.register(MessageType.REQUEST_REJECTED, String.class,
                (context, reason) -> rejections.setState(reason));
        GameClient first = new GameClient(address, router);
        MessageCodec codec = new MessageCodec();
        try {
            assertTrue(first.connectBlocking(5, TimeUnit.SECONDS));
            first.send(codec.encode(MessageType.JOIN_ROOM, "MAIN"));
            await(snapshots, snapshot -> snapshot.localPlayer().equals("Player 1"));
            Connection second = connect("MAIN");
            await(snapshots, MatchSnapshot::ready);

            first.send(codec.encode(MessageType.CAST_SPELL, new CastInputData(
                    "Player 1", 2, 3, 0, Direction.RIGHT, snapshots.getState().revision())));
            await(snapshots, snapshot -> snapshot.pendingCast() != null);
            assertEquals(1, receipts.getState());
            long castRevision = snapshots.getState().revision();
            synchronized (game) {
                game.clearPendingCast();
                room.publishState();
            }
            await(snapshots, snapshot -> snapshot.revision() > castRevision && snapshot.pendingCast() == null);
            await(second.castState(), state -> !state.castPending());

            // Bypass the UI with a fresh revision and a different equipped spell.
            long resolvedRevision = snapshots.getState().revision();
            first.send(codec.encode(MessageType.CAST_SPELL, new CastInputData(
                    "Player 1", 2, 3, 1, Direction.LEFT, resolvedRevision)));
            await(rejections, reason -> reason.startsWith("The request was not accepted."));
            synchronized (game) {
                assertNull(game.getPendingCast());
                assertTrue(game.getBoard().getTile(2, 3).getCharacterCard().hasCastThisTurn());
                assertTrue(game.isOrdinaryCardPlayAllowed());
            }
            assertEquals(1, receipts.getState());
            assertFalse(second.castState().getState().castPending());

            synchronized (game) {
                game.beginNextTurn();
                game.beginNextTurn();
                room.publishState();
            }
            await(snapshots, snapshot -> snapshot.revision() > resolvedRevision);
            first.send(codec.encode(MessageType.CAST_SPELL, new CastInputData(
                    "Player 1", 2, 3, 1, Direction.LEFT, snapshots.getState().revision())));
            await(snapshots, snapshot -> snapshot.pendingCast() != null);
            await(second.castState(), state -> state.responseRequired());
            assertEquals(2, receipts.getState());
            assertEquals(1, snapshots.getState().pendingCast().getSpellIndex());
        } finally {
            first.closeBlocking();
        }
    }

    @Test void thirdPlayerAndUnknownRoomReceiveVisibleRejection() throws Exception {
        Connection first = connect("MAIN");
        await(first.gameState(), state -> state.gameStatus().startsWith("Player 1"));
        Connection second = connect("MAIN");
        await(first.controlsState(), state -> state.selectionEnabled());
        Connection third = connect("MAIN");
        await(third.castState(), state -> state.statusMessage().contains("not accepted"));
        assertFalse(third.controlsState().getState().selectionEnabled());
        Connection unknown = connect("MISSING");
        await(unknown.castState(), state -> state.statusMessage().contains("not accepted"));
        assertFalse(unknown.controlsState().getState().selectionEnabled());
        assertFalse(second.castState().getState().castPending());
    }

    @Test void endedMatchReachesBothClientsAndRejectsDirectCastWithCurrentRevision() throws Exception {
        var snapshots = new ViewState<>(new MatchSnapshot(-1, "", "", false,
                List.of(), List.of(), 0, List.of(), null, null, List.of()));
        var rejections = new ViewState<>("");
        var router = new MessageRouter<Void>();
        router.register(MessageType.MATCH_STATE, MatchSnapshot.class,
                (context, snapshot) -> snapshots.setState(snapshot));
        router.register(MessageType.REQUEST_REJECTED, String.class,
                (context, reason) -> rejections.setState(reason));
        var first = new GameClient(address, router);
        var codec = new MessageCodec();
        try {
            assertTrue(first.connectBlocking(5, TimeUnit.SECONDS));
            first.send(codec.encode(MessageType.JOIN_ROOM, "MAIN"));
            await(snapshots, snapshot -> snapshot != null && snapshot.localPlayer().equals("Player 1"));
            Connection second = connect("MAIN");
            await(snapshots, MatchSnapshot::ready);
            synchronized (game) {
                game.markFinished();
                room.publishState();
            }
            await(snapshots, MatchSnapshot::gameOver);
            await(second.gameState(), state -> state.gameOver());
            await(second.controlsState(), state -> state.hint().equals("The game has ended."));
            assertFalse(second.controlsState().getState().selectionEnabled());
            assertFalse(second.controlsState().getState().castEnabled());

            // Bypass client filtering with an otherwise valid request at the current revision.
            long revision = snapshots.getState().revision();
            first.send(codec.encode(MessageType.CAST_SPELL,
                    new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, revision)));
            await(rejections, reason -> reason.startsWith("The request was not accepted."));
            synchronized (game) {
                assertNull(game.getPendingCast());
                assertFalse(game.getBoard().getTile(2, 3).getCharacterCard().hasCastThisTurn());
            }
            assertEquals(revision, snapshots.getState().revision());
            assertTrue(snapshots.getState().gameOver());
        } finally {
            first.closeBlocking();
        }
    }

    private static <T> void await(ViewState<T> state, Predicate<T> condition) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        PropertyChangeListener listener = event -> {
            if (condition.test(state.getState())) latch.countDown();
        };
        state.addPropertyChangeListener(listener);
        try {
            if (condition.test(state.getState())) latch.countDown();
            assertTrue(latch.await(8, TimeUnit.SECONDS), () -> "Timed out waiting for state: " + state.getState());
        } finally {
            state.removePropertyChangeListener(listener);
        }
    }
}
