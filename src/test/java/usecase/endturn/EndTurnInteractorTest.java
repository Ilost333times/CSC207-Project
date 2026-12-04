package usecase.endturn;

import entity.Game;
import entity.GameResult;
import entity.Player;
import entity.PendingCast;
import app.demo.CastDemoGame;
import entity.board.Direction;
import usecase.resolvecast.ResolveCastInput;
import usecase.resolvecast.ResolveCastInteractor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class EndTurnInteractorTest {

    private static class FakePresenter implements EndTurnOutputBoundary {
        Player nextPlayer;
        GameResult standing;
        GameResult endedResult;
        String failure;

        @Override
        public void presentTurnEnded(Player nextPlayer, GameResult standing) {
            this.nextPlayer = nextPlayer;
            this.standing = standing;
        }

        @Override
        public void presentGameEnded(GameResult result) {
            this.endedResult = result;
        }

        @Override
        public void presentEndTurnFailure(String reason) {
            this.failure = reason;
        }
    }

    private static Game gameWith(String... names) {
        ArrayList<Player> players = new ArrayList<>();
        for (String n : names) players.add(new Player(n));
        Game game = new Game(players);
        game.dealInitialHands(5);
        return game;
    }

    @Test
    void endTurn_advancesToNextPlayer() {
        Game game = gameWith("Alice", "Bob");
        FakePresenter presenter = new FakePresenter();

        new EndTurnInteractor(presenter).endTurn(game);

        assertNull(presenter.failure);
        assertNull(presenter.endedResult);
        assertNotNull(presenter.nextPlayer);
        assertEquals("Bob", presenter.nextPlayer.getName());
        assertEquals("Bob", game.getCurrentPlayer().getName());
        assertNotNull(presenter.standing);
    }

    @Test
    void endTurn_presentsGameEndedWhenAlreadyFinished() {
        Game game = gameWith("Alice", "Bob");
        game.markFinished();
        FakePresenter presenter = new FakePresenter();

        new EndTurnInteractor(presenter).endTurn(game);

        assertNull(presenter.failure);
        assertNull(presenter.nextPlayer);
        assertNotNull(presenter.endedResult);
        assertEquals("Alice", game.getCurrentPlayer().getName());
    }

    @Test
    void endTurn_rejectsNullGame() {
        FakePresenter presenter = new FakePresenter();
        new EndTurnInteractor(presenter).endTurn(null);

        assertNull(presenter.nextPlayer);
        assertNull(presenter.endedResult);
        assertNotNull(presenter.failure);
    }

    @Test
    void pendingCastBlocksDrawTurnSwitchAndActionResetUntilResolved() {
        Game game = CastDemoGame.create();
        var caster = game.getPlayers().getFirst();
        var opponent = game.getPlayers().getLast();
        var tile = game.getBoard().getTile(2, 3);
        var character = tile.getCharacterCard();
        var nextCharacter = game.getBoard().getTile(3, 3).getCharacterCard();
        character.recordCast();
        nextCharacter.recordMove();
        nextCharacter.recordCast();
        var pending = new PendingCast(caster, character, 2, 3, tile.getSpells().getFirst(), Direction.UP);
        game.setPendingCast(pending);
        var hand = game.getHandCards(caster);
        int drawCount = game.getDrawCount(caster);
        FakePresenter presenter = new FakePresenter();

        new EndTurnInteractor(presenter).endTurn(game);

        assertEquals("Resolve the pending cast before ending the turn.", presenter.failure);
        assertNull(presenter.nextPlayer);
        assertNull(presenter.endedResult);
        assertSame(caster, game.getCurrentPlayer());
        assertSame(pending, game.getPendingCast());
        assertSame(opponent, game.getCastResponder());
        assertEquals(hand, game.getHandCards(caster));
        assertEquals(drawCount, game.getDrawCount(caster));
        assertTrue(character.hasCastThisTurn());
        assertTrue(nextCharacter.hasCastThisTurn());
        assertTrue(nextCharacter.hasMovedThisTurn());
        assertTrue(game.getDiscard(caster).isEmpty());
        assertThrows(IllegalStateException.class, game::endTurn, "Direct entity calls must enforce the same rule.");

        new ResolveCastInteractor(game, opponent, result -> { }).execute(new ResolveCastInput(0));
        var afterResolution = new FakePresenter();
        new EndTurnInteractor(afterResolution).endTurn(game);
        assertNull(afterResolution.failure);
        assertSame(opponent, afterResolution.nextPlayer);
        assertEquals(drawCount - 1, game.getDrawCount(caster));
        assertEquals(hand.size() + 1, game.getHandCards(caster).size());
        assertNull(game.getPendingCast());
        assertFalse(nextCharacter.hasCastThisTurn());
        assertFalse(nextCharacter.hasMovedThisTurn());
    }
}
