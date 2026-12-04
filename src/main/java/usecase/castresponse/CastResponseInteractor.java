package usecase.castresponse;

import entity.Game;
import entity.Player;

import java.util.Objects;

public final class CastResponseInteractor implements CastResponseInputBoundary {
    private final Game game;
    private final Player actingPlayer;

    public CastResponseInteractor(Game game, Player actingPlayer) {
        this.game = Objects.requireNonNull(game);
        this.actingPlayer = Objects.requireNonNull(actingPlayer);
    }

    @Override
    public void execute(CastResponseInput input) {
        synchronized (game) {
            if (game.isGameOver()) {
                throw new IllegalStateException("The game has ended.");
            }
            if (game.getPendingCast() == null) {
                throw new IllegalStateException("There is no cast awaiting a response.");
            }
            if (actingPlayer != game.getCastResponder()) {
                throw new IllegalStateException("Only the current responder can respond to this cast.");
            }
            game.playCastResponse(input.handIndex(), input.x(), input.y(), input.direction(), input.target());
        }
    }
}
