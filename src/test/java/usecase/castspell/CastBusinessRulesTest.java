package usecase.castspell;

import app.demo.CastDemoGame;
import entity.Game;
import entity.board.Direction;
import entity.card.CharacterCardFactory;
import entity.card.SpellCardFactory;
import frameworks.GameCastDataAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** Business rules hold when the use case runs without a network room or UI. */
class CastBusinessRulesTest {
    private Game game;
    private RecordingCastOutput output;
    private CastInteractor interactor;

    @BeforeEach void setUp() {
        game = CastDemoGame.create();
        output = new RecordingCastOutput();
        interactor = new CastInteractor(new GameCastDataAccess(game), output);
    }

    @Test void wrongTurnDoesNotSaveRecordOrSend() {
        assertThrows(IllegalStateException.class, () -> interactor.execute(
                new CastInputData("Player 2", 3, 3, 0, Direction.LEFT, 0)));
        assertNull(game.getPendingCast());
        assertFalse(game.getBoard().getTile(3, 3).getCharacterCard().hasCastThisTurn());
        assertFalse(game.getBoard().getTile(2, 3).getCharacterCard().hasCastThisTurn());
        assertEquals(0, output.getSendCount());
    }

    @Test void pendingCastCannotBeOverwrittenByAnotherDirectRequest() {
        interactor.execute(new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, 0));
        var original = game.getPendingCast();
        assertThrows(IllegalStateException.class, () -> interactor.execute(
                new CastInputData("Player 1", 2, 3, 1, Direction.LEFT, 0)));
        assertSame(original, game.getPendingCast());
        assertEquals(1, output.getSendCount());
        assertEquals(Direction.RIGHT, output.getOutputData().getDirection());
    }

    @Test void nextPlayerCanCastAfterResolutionAndTurnTransition() {
        interactor.execute(new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, 0));
        game.clearPendingCast();
        game.beginNextTurn();
        interactor.execute(new CastInputData("Player 2", 3, 3, 0, Direction.LEFT, 0));
        assertSame(game.getPlayers().get(1), game.getPendingCast().getPlayer());
        assertTrue(game.getBoard().getTile(3, 3).getCharacterCard().hasCastThisTurn());
        assertEquals(2, output.getSendCount());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void resolvingACastDoesNotAllowTheSameCharacterToCastAgain(int spellIndex) {
        interactor.execute(new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, 0));
        var originalOutput = output.getOutputData();
        game.clearPendingCast();

        assertThrows(IllegalStateException.class, () -> interactor.execute(
                new CastInputData("Player 1", 2, 3, spellIndex, Direction.LEFT, 0)));
        assertNull(game.getPendingCast());
        assertTrue(game.isOrdinaryCardPlayAllowed());
        assertTrue(game.getBoard().getTile(2, 3).getCharacterCard().hasCastThisTurn());
        assertEquals(1, output.getSendCount());
        assertSame(originalOutput, output.getOutputData());
    }

    @Test void anotherOwnedCharacterCanCastInTheSameTurn() {
        var player = game.getCurrentPlayer();
        var other = new CharacterCardFactory().create(player, "Cel");
        game.getBoard().playCard(1, 3, other);
        game.getBoard().playCard(1, 3, new SpellCardFactory().create(player, "Fireball"));
        interactor.execute(new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, 0));
        game.clearPendingCast();

        interactor.execute(new CastInputData("Player 1", 1, 3, 0, Direction.RIGHT, 0));
        assertSame(other, game.getPendingCast().getCharacter());
        assertTrue(other.hasCastThisTurn());
        assertEquals(2, output.getSendCount());
    }

    @Test void characterCanCastAgainWhenItsOwnersNextTurnBegins() {
        var character = game.getBoard().getTile(2, 3).getCharacterCard();
        interactor.execute(new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, 0));
        game.clearPendingCast();
        game.beginNextTurn();
        assertTrue(character.hasCastThisTurn());
        game.beginNextTurn();
        assertFalse(character.hasCastThisTurn());

        interactor.execute(new CastInputData("Player 1", 2, 3, 1, Direction.LEFT, 0));
        assertSame(character, game.getPendingCast().getCharacter());
        assertTrue(character.hasCastThisTurn());
        assertEquals(2, output.getSendCount());
    }

    @Test void currentPlayerCannotCastUsingAnOpponentsCharacter() {
        assertThrows(IllegalStateException.class, () -> interactor.execute(
                new CastInputData("Player 1", 3, 3, 0, Direction.LEFT, 0)));
        assertNull(game.getPendingCast());
        assertFalse(game.getBoard().getTile(3, 3).getCharacterCard().hasCastThisTurn());
        assertEquals(0, output.getSendCount());
        assertTrue(game.isOrdinaryCardPlayAllowed());
    }

    @Test void knockedOutCharacterCannotCastOrConsumeAnAction() {
        var character = game.getBoard().getTile(2, 3).getCharacterCard();
        character.takeDamage(character.getHP());
        assertThrows(IllegalStateException.class, () -> interactor.execute(
                new CastInputData("Player 1", 2, 3, 0, Direction.RIGHT, 0)));
        assertNull(game.getPendingCast());
        assertFalse(character.hasCastThisTurn());
        assertEquals(0, output.getSendCount());
        assertTrue(game.isOrdinaryCardPlayAllowed());
    }

    @Test void emptyTileIsRejectedWithoutSavingOrSending() {
        assertThrows(IllegalStateException.class, () -> interactor.execute(
                new CastInputData("Player 1", 0, 0, 0, Direction.RIGHT, 0)));
        assertNull(game.getPendingCast());
        assertEquals(0, output.getSendCount());
        assertTrue(game.isOrdinaryCardPlayAllowed());
    }
}
