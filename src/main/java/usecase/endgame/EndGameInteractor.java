package usecase.endgame;

import entity.Game;
import entity.GameResult;

public class EndGameInteractor implements EndGameInputBoundary {

    private final EndGameOutputBoundary presenter;

    public EndGameInteractor(EndGameOutputBoundary presenter) {
        this.presenter = presenter;
    }

    @Override
    public void endGame(Game game) {
        if (game == null) {
            presenter.presentEndFailure("No active game to end.");
            return;
        }
        try {
            GameResult result;
            synchronized (game) {
                result = game.finish();
                game.markFinished();
            }
            presenter.presentGameEnded(result);
        } catch (Exception e) {
            String message = e.getMessage();
            presenter.presentEndFailure(message != null ? message : "Could not end game.");
        }
    }
}
