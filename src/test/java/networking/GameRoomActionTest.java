package networking;

import adapters.data.MatchSnapshot;
import app.demo.CastDemoGame;
import entity.Game;
import entity.Player;
import frameworks.GameSnapshotReader;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import networking.server.GameRoom;
import org.java_websocket.WebSocket;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GameRoomActionTest {
    private final Game game = CastDemoGame.create();
    private final GameRoom room = new GameRoom(game, new GameSnapshotReader(game)::snapshot);
    private final MessageCodec codec = new MessageCodec();

    record Request(long revision) { }

    @Test void sharedActionGatewayChecksReadinessMembershipRevisionAndReplay() {
        SocketProbe first = new SocketProbe();
        SocketProbe second = new SocketProbe();
        SocketProbe outsider = new SocketProbe();
        AtomicInteger actions = new AtomicInteger();
        room.registerAction(MessageType.MOVE, Request.class, Request::revision, (player, request) -> {
            assertSame(game.getPlayers().getFirst(), player);
            assertTrue(Thread.holdsLock(game));
            actions.incrementAndGet();
        });
        room.join(first.socket);
        dispatch(first, revision(first));
        assertEquals(0, actions.get(), "A second connection is required.");
        room.join(second.socket);
        long version = revision(first);
        dispatch(outsider, version);
        dispatch(first, version - 1);
        assertEquals(0, actions.get());
        dispatch(first, version);
        assertEquals(1, actions.get());
        assertEquals(version + 1, revision(first));
        dispatch(first, version);
        assertEquals(1, actions.get(), "Replaying an accepted revision must not execute again.");
    }

    @Test void targetedDeliveryUsesTheCanonicalPlayersServerSocket() {
        SocketProbe first = new SocketProbe();
        SocketProbe second = new SocketProbe();
        room.join(first.socket);
        room.join(second.socket);
        first.messages.clear();
        second.messages.clear();
        room.sendToPlayer(game.getPlayers().getFirst(), "first-player-only");
        assertEquals(List.of("first-player-only"), first.messages);
        assertTrue(second.messages.isEmpty());
        room.sendToPlayer(new Player("Player 1"), "unbound-player");
        assertEquals(1, first.messages.size());
        assertTrue(second.messages.isEmpty());
    }

    private void dispatch(SocketProbe connection, long version) {
        room.getRouter().dispatch(connection.socket,
                codec.decode(codec.encode(MessageType.MOVE, new Request(version))));
    }

    private long revision(SocketProbe connection) {
        return connection.messages.stream().map(codec::decode)
                .filter(message -> message.type() == MessageType.MATCH_STATE)
                .map(message -> codec.decodePayload(message, MatchSnapshot.class))
                .reduce((previous, current) -> current).orElseThrow().revision();
    }

    private static final class SocketProbe {
        private final List<String> messages = new ArrayList<>();
        private final WebSocket socket = (WebSocket) Proxy.newProxyInstance(
                WebSocket.class.getClassLoader(), new Class<?>[]{WebSocket.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "isOpen" -> true;
                        case "send" -> { messages.add((String) args[0]); yield null; }
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "toString" -> "SocketProbe";
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }
}
