package app;

import entity.Game;
import frameworks.GameCastDataAccess;
import frameworks.GameSnapshotReader;
import networking.MessageRouter;
import networking.protocol.MessageType;
import networking.server.CastNetworkOutput;
import networking.server.GameRoom;
import networking.server.GameServer;
import networking.server.RoomManager;
import org.java_websocket.WebSocket;
import usecase.castspell.CastInteractor;

/** Composition root: connects concrete implementations to the use-case interfaces. */
public final class ServerAppBuilder {
    private final RoomManager rooms = new RoomManager();
    private final MessageRouter<WebSocket> lobby = new MessageRouter<>();

    public ServerAppBuilder() {
        lobby.register(MessageType.JOIN_ROOM, String.class, rooms::join);
    }

    public GameRoom addMatch(String code, Game game) {
        GameRoom room = new GameRoom(game, new GameSnapshotReader(game)::snapshot);
        room.registerCast(new CastInteractor(new GameCastDataAccess(game),
                new CastNetworkOutput(room::broadcast)));
        rooms.addRoom(code, room);
        return room;
    }

    public GameServer build(int port) { return new GameServer(port, lobby, rooms); }
}
