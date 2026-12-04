package frameworks;

import entity.Game;
import entity.PendingCast;
import entity.Player;
import entity.board.Board;
import usecase.castspell.CastGameDataAccess;

import java.util.function.Supplier;

public class GameCastDataAccess implements CastGameDataAccess {
    private final Game game;

    public GameCastDataAccess(Game game) {
        this.game = game;
    }

    @Override
    public <T> T withGameLock(Supplier<T> operation) {
        synchronized (game) {
            return operation.get();
        }
    }

    @Override
    public Board getBoard() {
        return game.getBoard();
    }

    @Override
    public boolean isGameOver() {
        return game.isGameOver();
    }

    @Override
    public Player getCurrentPlayer() {
        return game.getCurrentPlayer();
    }

    @Override
    public PendingCast getPendingCast() {
        return game.getPendingCast();
    }

    @Override
    public void savePendingCast(PendingCast pendingCast) {
        game.setPendingCast(pendingCast);
    }
}
