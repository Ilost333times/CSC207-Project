package frameworks;

import entity.Game;
import entity.Player;
import entity.board.IllegalMoveException;
import usecase.confirmmove.ConfirmMoveInteractor;
import usecase.confirmmove.ConfirmMoveOutputBoundary;
import usecase.confirmmove.ConfirmMoveOutputData;
import usecase.playcard.PlayCardInteractor;
import usecase.playcard.PlayCardOutputBoundary;
import usecase.playcard.PlayCardOutputData;

/** Binds board use cases to the room's canonical player. The room publishes the resulting state. */
public record GameBoardActions(Game game) implements PlayCardOutputBoundary, ConfirmMoveOutputBoundary {
    public PlayCardInteractor playFor(Player player) {
        return new PlayCardInteractor(game, player, this);
    }

    public ConfirmMoveInteractor moveFor(Player player) {
        return new ConfirmMoveInteractor(game, player, this);
    }

    @Override public void presentCardPlayed(PlayCardOutputData result) { }
    @Override public void presentMoveConfirmed(ConfirmMoveOutputData result) { }

    @Override public void presentPlayFailure(String reason) { throw new IllegalMoveException(reason); }
    @Override public void presentMoveFailure(String reason) { throw new IllegalMoveException(reason); }
}
