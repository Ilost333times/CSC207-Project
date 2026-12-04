package usecase.endturn;

import entity.Game;
import entity.GameResult;
import entity.Player;

public class EndTurnInteractor implements EndTurnInputBoundary {

    private final EndTurnOutputBoundary presenter;

    public EndTurnInteractor(EndTurnOutputBoundary presenter) {
        this.presenter = presenter;
    }

    @Override
    public void endTurn(Game game) {
        if (game == null) {
            presenter.presentEndTurnFailure("No active game to end turn for.");
            return;
        }
        try {
            boolean gameOver;
            GameResult standing;
            Player nextPlayer;
            synchronized (game) {
                gameOver = game.isGameOver();
                if (!gameOver) {
                    game.endTurn();
                }
                standing = game.finish();
                nextPlayer = game.getCurrentPlayer();
            }
            if (gameOver) {
                presenter.presentGameEnded(standing);
            } else {
                presenter.presentTurnEnded(nextPlayer, standing);
            }
        } catch (Exception e) {
            String message = e.getMessage();
            presenter.presentEndTurnFailure(message != null ? message : "Could not end turn.");
        }
    }
}
