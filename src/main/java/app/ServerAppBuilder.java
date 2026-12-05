package app;

import entity.Game;
import entity.board.IllegalMoveException;
import frameworks.GameBoardActions;
import frameworks.GameCastDataAccess;
import frameworks.GameSnapshotReader;
import networking.MessageRouter;
import networking.protocol.BoardActionRequest;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import networking.server.GameRoom;
import networking.server.GameServer;
import networking.server.RoomManager;
import org.java_websocket.WebSocket;
import usecase.castresponse.CastResponseInput;
import usecase.castresponse.CastResponseInteractor;
import usecase.castspell.CastInteractor;
import usecase.resolvecast.ResolveCastInput;
import usecase.resolvecast.ResolveCastInteractor;

/** Composition root: connects concrete implementations to the use-case interfaces. */
public final class ServerAppBuilder {
    private final RoomManager rooms = new RoomManager();
    private final MessageRouter<WebSocket> lobby = new MessageRouter<>();

    public ServerAppBuilder() {
        lobby.register(MessageType.JOIN_ROOM, String.class, rooms::join);
    }

    public GameRoom addMatch(String code, Game game) {
        GameRoom room = new GameRoom(game, new GameSnapshotReader(game)::snapshot);
        MessageCodec codec = new MessageCodec();
        room.registerCast(new CastInteractor(new GameCastDataAccess(game),
                output -> room.broadcast(codec.encode(MessageType.CAST_SPELL, output))));
        var response = new CastResponseInteractor(game);
        var resolve = new ResolveCastInteractor(game,
                result -> room.broadcast(codec.encode(MessageType.RESOLVE_CAST, result)));
        // Successful actions publish both players' snapshots through the shared room handler.
        room.registerAction(MessageType.RESPOND_TO_SPELL, CastResponseInput.class, CastResponseInput::revision,
                (player, request) -> response.execute(request));
        room.registerAction(MessageType.RESOLVE_CAST, ResolveCastInput.class, ResolveCastInput::revision,
                (player, request) -> resolve.execute(request));
        var boardActions = new GameBoardActions(game);
        room.registerAction(MessageType.PLAY_CARD, BoardActionRequest.Play.class, BoardActionRequest.Play::revision,
                (player, request) -> boardActions.playFor(player).playCard(request.selection()));
        room.registerAction(MessageType.MOVE, BoardActionRequest.Move.class, BoardActionRequest.Move::revision,
                (player, request) -> {
                    // Resolution still refers to the original board and casting tile.
                    if (game.getPendingCast() != null) {
                        throw new IllegalMoveException("Wait for the spell to resolve before moving.");
                    }
                    boardActions.moveFor(player).confirmMove(request.selection());
                });
        rooms.addRoom(code, room);
        return room;
    }

    public GameServer build(int port) { return new GameServer(port, lobby, rooms); }
}
