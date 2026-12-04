package usecase;

import adapters.presenter.GamePresenter;
import entity.Game;
import entity.Player;
import entity.TestGames;
import entity.board.Direction;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import frameworks.GameCastDataAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import usecase.castresponse.CastResponseInput;
import usecase.castresponse.CastResponseInteractor;
import usecase.castspell.CastInputData;
import usecase.castspell.CastInteractor;
import usecase.confirmmove.ConfirmMoveInputData;
import usecase.confirmmove.ConfirmMoveInteractor;
import usecase.confirmmove.ConfirmMoveOutputBoundary;
import usecase.confirmmove.ConfirmMoveOutputData;
import usecase.endgame.EndGameInteractor;
import usecase.playcard.PlayCardInputData;
import usecase.playcard.PlayCardInteractor;
import usecase.playcard.PlayCardOutputBoundary;
import usecase.playcard.PlayCardOutputData;
import usecase.resolvecast.ResolveCastInput;
import usecase.resolvecast.ResolveCastInteractor;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Finished matches reject direct requests even when a client still has an old selection. */
class GameOverActionsTest {
    private Game game;
    private Player player;
    private CharacterCard character;
    private final Outcomes outcomes = new Outcomes();

    @BeforeEach void setUp() {
        player = new Player("Player 1");
        var opponent = new Player("Player 2");
        game = TestGames.withFixedDeck(player, opponent);
        game.dealInitialHands(36);
        character = new CharacterCard(player, "Aki", 150, 3);
        game.getBoard().playCard(2, 3, character);
        game.getBoard().playCard(2, 3, new SpellCard(player, "Fireball"));
        game.getBoard().playCard(3, 3, new CharacterCard(opponent, "Kia", 150, 3));
        assertFalse(game.isGameOver());
    }

    private void endGame(boolean automatic) {
        if (automatic) {
            game.getBoard().playCard(5, 0, new CharacterCard(player, "Winner", 1000, 3));
        } else {
            new EndGameInteractor(new GamePresenter()).endGame(game);
        }
        assertTrue(game.isGameOver());
    }

    private CastInputData castRequest() {
        return new CastInputData(player.getName(), 2, 3, 0, Direction.RIGHT, 0);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void castCannotCreatePendingStateOrConsumeAnActionAfterGameOver(boolean automatic) {
        var sent = new AtomicInteger();
        var cast = new CastInteractor(new GameCastDataAccess(game), output -> sent.incrementAndGet());
        endGame(automatic);
        assertEquals("The game has ended.", assertThrows(IllegalStateException.class,
                () -> cast.execute(castRequest())).getMessage());
        assertNull(game.getPendingCast());
        assertFalse(character.hasCastThisTurn());
        assertTrue(game.isOrdinaryCardPlayAllowed());
        assertEquals(0, sent.get());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void moveQueryAndPreviouslyValidMoveAreRejectedWithoutMutation(boolean automatic) {
        var move = new ConfirmMoveInteractor(game, player, outcomes);
        var request = new ConfirmMoveInputData(2, 3, 1, 3);
        assertFalse(move.getValidDestinations(2, 3).isEmpty());
        var spells = List.copyOf(game.getBoard().getTile(2, 3).getSpells());
        endGame(automatic);
        assertTrue(move.getValidDestinations(2, 3).isEmpty());
        move.confirmMove(request);
        assertEquals("The game has ended.", outcomes.failure);
        assertEquals(0, outcomes.successes);
        assertSame(character, game.getBoard().getTile(2, 3).getCharacterCard());
        assertEquals(spells, game.getBoard().getTile(2, 3).getSpells());
        assertNull(game.getBoard().getTile(1, 3).getCharacterCard());
        assertFalse(character.hasMovedThisTurn());
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void cardPlacementAndEquipmentPreserveHandAndBoardAfterGameOver(boolean automatic, boolean spell) {
        var hand = game.getHandCards(player);
        int index = IntStream.range(0, hand.size()).filter(i -> spell
                ? hand.get(i) instanceof SpellCard && hand.get(i).getName().equals("Magic Missiles")
                : hand.get(i) instanceof CharacterCard).findFirst().orElseThrow();
        var play = new PlayCardInteractor(game, player, outcomes);
        assertFalse(play.getValidDestinations(index).isEmpty());
        var destination = play.getValidDestinations(index).iterator().next();
        var tile = game.getBoard().getTile(destination.x(), destination.y());
        var occupant = tile.getCharacterCard();
        var spells = tile.getSpells() == null ? null : List.copyOf(tile.getSpells());
        endGame(automatic);
        assertTrue(play.getValidDestinations(index).isEmpty());
        play.playCard(new PlayCardInputData(index, destination.x(), destination.y()));
        assertEquals("The game has ended.", outcomes.failure);
        assertEquals(0, outcomes.successes);
        assertEquals(hand, game.getHandCards(player));
        assertSame(occupant, tile.getCharacterCard());
        assertEquals(spells, tile.getSpells());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void queuedResponseCannotConsumeOpponentsCardAfterGameOver(boolean automatic) {
        new CastInteractor(new GameCastDataAccess(game), output -> { }).execute(castRequest());
        var pending = game.getPendingCast();
        var responder = game.getCastResponder();
        var hand = game.getHandCards(responder);
        int index = IntStream.range(0, hand.size()).filter(i -> hand.get(i).getName().equals("Mirror"))
                .findFirst().orElseThrow();
        endGame(automatic);
        assertThrows(IllegalStateException.class, () -> new CastResponseInteractor(game, responder)
                .execute(new CastResponseInput(index, 0, 0, Direction.LEFT, 0)));
        assertEquals(hand, game.getHandCards(responder));
        assertSame(responder, game.getCastResponder());
        assertSame(pending, game.getPendingCast());
        assertTrue(pending.reactions().isEmpty());
        assertNull(game.getBoard().getTile(0, 0).getSorceryCard());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void queuedResolutionCannotDamageTheFinalBoardAfterGameOver(boolean automatic) {
        new CastInteractor(new GameCastDataAccess(game), output -> { }).execute(castRequest());
        var pending = game.getPendingCast();
        var target = game.getBoard().getTile(3, 3).getCharacterCard();
        int hp = target.getHP();
        var presented = new AtomicInteger();
        var resolve = new ResolveCastInteractor(game, game.getCastResponder(), result -> presented.incrementAndGet());
        endGame(automatic);
        assertThrows(IllegalStateException.class, () -> resolve.execute(new ResolveCastInput(0)));
        assertSame(pending, game.getPendingCast());
        assertEquals(hp, target.getHP());
        assertEquals(0, presented.get());
    }

    private static final class Outcomes implements ConfirmMoveOutputBoundary, PlayCardOutputBoundary {
        int successes;
        String failure;

        public void presentMoveConfirmed(ConfirmMoveOutputData data) { successes++; }
        public void presentCardPlayed(PlayCardOutputData data) { successes++; }
        public void presentMoveFailure(String reason) { failure = reason; }
        public void presentPlayFailure(String reason) { failure = reason; }
    }
}
