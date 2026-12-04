package networking;

import adapters.data.MatchSnapshot;
import app.demo.CastDemoGame;
import app.ServerAppBuilder;
import entity.board.Direction;
import usecase.castresponse.CastResponseInput;
import usecase.castspell.CastInputData;
import usecase.resolvecast.ResolveCastInput;
import usecase.resolvecast.ResolveCastResult;
import entity.Game;
import entity.Player;
import frameworks.GameSnapshotReader;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import networking.server.GameRoom;
import org.java_websocket.WebSocket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test void castReactionsAndPassPublishToBothConnectionsInOrder() {
        var responseGame = CastDemoGame.createResponseDemo();
        var builder = new ServerAppBuilder();
        builder.addMatch("MAIN", responseGame);
        var server = builder.build(0);
        var first = new SocketProbe();
        var second = new SocketProbe();
        server.onMessage(first.socket, codec.encode(MessageType.JOIN_ROOM, "MAIN"));
        server.onMessage(second.socket, codec.encode(MessageType.JOIN_ROOM, "MAIN"));
        server.onMessage(first.socket, codec.encode(MessageType.CAST_SPELL,
                new CastInputData("Player 1", 2, 3, 1, Direction.UP, revision(first))));
        var before = snapshot(second);
        assertEquals("Player 2", before.castResponder());
        var hand = before.hand();
        int mirror = handIndex(second, "Mirror");

        server.onMessage(second.socket, codec.encode(MessageType.RESPOND_TO_SPELL,
                new CastResponseInput(mirror, 2, 2, Direction.RIGHT, before.revision())));
        for (var probe : List.of(first, second)) {
            var updated = snapshot(probe);
            assertEquals("Player 1", updated.castResponder());
            assertEquals(Direction.RIGHT, updated.board().get(2 * 6 + 2).facing());
        }
        assertEquals(hand.size() - 1, snapshot(second).hand().size());

        server.onMessage(first.socket, codec.encode(MessageType.RESPOND_TO_SPELL,
                new CastResponseInput(handIndex(first, "Redirect"), 0, 0, Direction.LEFT, revision(first))));
        assertEquals(Direction.LEFT, snapshot(second).pendingCast().getDirection());
        int redirectId = snapshot(second).reactions().stream().filter(card -> card.name().equals("Redirect"))
                .findFirst().orElseThrow().id();
        server.onMessage(second.socket, codec.encode(MessageType.RESPOND_TO_SPELL,
                new CastResponseInput(handIndex(second, "Deflect"), 0, 0, null, revision(second), redirectId)));
        for (var probe : List.of(first, second)) {
            var updated = snapshot(probe);
            assertEquals(Direction.UP, updated.pendingCast().getDirection());
            assertTrue(updated.reactions().stream().anyMatch(card -> card.id() == redirectId && card.negated()));
        }

        server.onMessage(first.socket, codec.encode(MessageType.RESOLVE_CAST,
                new ResolveCastInput(revision(first))));
        for (var probe : List.of(first, second)) {
            var resolution = codec.decode(probe.messages.get(probe.messages.size() - 2));
            assertEquals(MessageType.RESOLVE_CAST, resolution.type());
            assertFalse(codec.decodePayload(resolution, ResolveCastResult.class).steps().isEmpty());
            assertNull(snapshot(probe).pendingCast());
            assertNull(snapshot(probe).castResponder());
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void rejectsWrongResponderWithFreshRevisionAndAllowsTheNewResponderAfterReaction(boolean useMirror) {
        var responseGame = CastDemoGame.createResponseDemo();
        var builder = new ServerAppBuilder();
        builder.addMatch("AUTH", responseGame);
        var server = builder.build(0);
        var first = new SocketProbe();
        var second = new SocketProbe();
        server.onMessage(first.socket, codec.encode(MessageType.JOIN_ROOM, "AUTH"));
        server.onMessage(second.socket, codec.encode(MessageType.JOIN_ROOM, "AUTH"));
        server.onMessage(first.socket, codec.encode(MessageType.CAST_SPELL,
                new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, revision(first))));
        var pending = responseGame.getPendingCast();
        var target = responseGame.getBoard().getTile(3, 3).getCharacterCard();
        int hp = target.getHP();
        var hand = responseGame.getHandCards(responseGame.getPlayers().getLast());
        long version = revision(first);
        long results = first.messages.stream().map(codec::decode)
                .filter(message -> message.type() == MessageType.RESOLVE_CAST).count();

        String unauthorized = useMirror ? codec.encode(MessageType.RESPOND_TO_SPELL,
                new CastResponseInput(handIndex(second, "Mirror"), 2, 2, Direction.UP, version))
                : codec.encode(MessageType.RESOLVE_CAST, new ResolveCastInput(version));
        server.onMessage(first.socket, unauthorized);

        assertEquals(MessageType.REQUEST_REJECTED,
                codec.decode(first.messages.get(first.messages.size() - 2)).type());
        assertEquals(version, revision(first));
        assertSame(pending, responseGame.getPendingCast());
        assertSame(responseGame.getPlayers().getLast(), responseGame.getCastResponder());
        assertEquals(hand, responseGame.getHandCards(responseGame.getPlayers().getLast()));
        assertEquals(hp, target.getHP());
        assertNull(responseGame.getBoard().getTile(2, 2).getSorceryCard());
        assertEquals(results, first.messages.stream().map(codec::decode)
                .filter(message -> message.type() == MessageType.RESOLVE_CAST).count());

        server.onMessage(second.socket, codec.encode(MessageType.RESPOND_TO_SPELL,
                new CastResponseInput(handIndex(second, "Mirror"), 2, 2, Direction.UP, revision(second))));
        assertSame(responseGame.getPlayers().getFirst(), responseGame.getCastResponder());
        long afterReaction = revision(second);
        server.onMessage(second.socket, codec.encode(MessageType.RESOLVE_CAST, new ResolveCastInput(afterReaction)));
        assertEquals(afterReaction, revision(second));
        assertSame(pending, responseGame.getPendingCast());
        server.onMessage(first.socket, codec.encode(MessageType.RESOLVE_CAST, new ResolveCastInput(revision(first))));
        assertNull(responseGame.getPendingCast());
        assertEquals(afterReaction + 1, revision(first));
        assertNull(snapshot(second).pendingCast());
    }

    private int handIndex(SocketProbe probe, String name) {
        var hand = snapshot(probe).hand();
        return java.util.stream.IntStream.range(0, hand.size())
                .filter(index -> hand.get(index).name().equals(name)).findFirst().orElseThrow();
    }

    private void dispatch(SocketProbe connection, long version) {
        room.getRouter().dispatch(connection.socket,
                codec.decode(codec.encode(MessageType.MOVE, new Request(version))));
    }

    private long revision(SocketProbe connection) {
        return snapshot(connection).revision();
    }

    private MatchSnapshot snapshot(SocketProbe connection) {
        return connection.messages.stream().map(codec::decode)
                .filter(message -> message.type() == MessageType.MATCH_STATE)
                .map(message -> codec.decodePayload(message, MatchSnapshot.class))
                .reduce((previous, current) -> current).orElseThrow();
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
