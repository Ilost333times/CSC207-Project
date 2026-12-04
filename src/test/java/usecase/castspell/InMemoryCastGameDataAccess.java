package usecase.castspell;

import entity.PendingCast;
import entity.Player;
import entity.board.Board;

import java.util.function.Supplier;

public class InMemoryCastGameDataAccess implements CastGameDataAccess {
    private final Board board;
    private final Player currentPlayer;
    private PendingCast pendingCast;

    public InMemoryCastGameDataAccess(Board board, Player currentPlayer) {
        this.board = board;
        this.currentPlayer = currentPlayer;
    }

    @Override
    public synchronized <T> T withGameLock(Supplier<T> operation) {
        return operation.get();
    }

    @Override
    public Board getBoard() {
        return board;
    }

    @Override
    public boolean isGameOver() {
        return false;
    }

    @Override
    public Player getCurrentPlayer() {
        return currentPlayer;
    }

    @Override
    public void savePendingCast(PendingCast pendingCast) {
        this.pendingCast = pendingCast;
    }

    @Override
    public PendingCast getPendingCast() {
        return pendingCast;
    }
}
