package usecase.castresponse;

import app.demo.CastDemoGame;
import entity.Game;
import entity.Player;
import entity.board.Direction;
import frameworks.GameCastDataAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import usecase.castspell.CastInputData;
import usecase.castspell.CastInteractor;
import usecase.resolvecast.ResolveCastInput;
import usecase.resolvecast.ResolveCastInteractor;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class CastResponderAuthorizationTest {
    private final Game game = CastDemoGame.createResponseDemo();
    private final Player caster = game.getPlayers().getFirst();
    private final Player opponent = game.getPlayers().getLast();

    private void cast() {
        new CastInteractor(new GameCastDataAccess(game), output -> { })
                .execute(new CastInputData(caster.getName(), 2, 3, 0, Direction.RIGHT, 0));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void wrongSeatOrSameNameImpostorCannotConsumeTheRespondersMirror(boolean impostor) {
        cast();
        Player actor = impostor ? new Player(opponent.getName()) : caster;
        var pending = game.getPendingCast();
        var hand = game.getHandCards(opponent);
        int mirror = IntStream.range(0, hand.size()).filter(i -> hand.get(i).getName().equals("Mirror"))
                .findFirst().orElseThrow();

        var error = assertThrows(IllegalStateException.class, () -> new CastResponseInteractor(game, actor)
                .execute(new CastResponseInput(mirror, 2, 2, Direction.UP, 0)));

        assertTrue(error.getMessage().contains("current responder"));
        assertEquals(hand, game.getHandCards(opponent));
        assertSame(pending, game.getPendingCast());
        assertSame(opponent, game.getCastResponder());
        assertTrue(pending.reactions().isEmpty());
        assertNull(game.getBoard().getTile(2, 2).getSorceryCard());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void wrongSeatOrSameNameImpostorCannotPassAndResolveTheCast(boolean impostor) {
        cast();
        Player actor = impostor ? new Player(opponent.getName()) : caster;
        var pending = game.getPendingCast();
        var target = game.getBoard().getTile(3, 3).getCharacterCard();
        int hp = target.getHP();
        var notifications = new AtomicInteger();

        var error = assertThrows(IllegalStateException.class,
                () -> new ResolveCastInteractor(game, actor, output -> notifications.incrementAndGet())
                        .execute(new ResolveCastInput(0)));

        assertTrue(error.getMessage().contains("current responder"));
        assertSame(pending, game.getPendingCast());
        assertSame(opponent, game.getCastResponder());
        assertEquals(hp, target.getHP());
        assertEquals(0, notifications.get());
        assertTrue(game.getDiscard(opponent).isEmpty());
        assertTrue(game.getDiscard(caster).isEmpty());
    }

    @Test void requestsWithoutAPendingCastFailWithoutConsumingCardsOrPublishingResults() {
        var hand = game.getHandCards(opponent);
        var notifications = new AtomicInteger();
        var responseError = assertThrows(IllegalStateException.class,
                () -> new CastResponseInteractor(game, opponent)
                        .execute(new CastResponseInput(0, 2, 2, Direction.UP, 0)));
        var resolveError = assertThrows(IllegalStateException.class,
                () -> new ResolveCastInteractor(game, opponent, output -> notifications.incrementAndGet())
                        .execute(new ResolveCastInput(0)));
        assertEquals("There is no cast awaiting a response.", responseError.getMessage());
        assertEquals(responseError.getMessage(), resolveError.getMessage());
        assertEquals(hand, game.getHandCards(opponent));
        assertEquals(0, notifications.get());
        assertNull(game.getCastResponder());
    }
}
