package usecase.resolvecast;

import app.demo.CastDemoGame;
import entity.Game;
import entity.PendingCast;
import entity.board.BoardPosition;
import entity.board.Direction;
import entity.card.CharacterCard;
import entity.card.SorceryCard;
import entity.card.SpellCard;
import org.junit.jupiter.api.Test;
import usecase.castresponse.CastResponseInput;
import usecase.castresponse.CastResponseInteractor;

import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class CastReactionTest {
    private final Game game = CastDemoGame.createResponseDemo();
    private final entity.Player caster = game.getPlayers().getFirst();
    private final entity.Player opponent = game.getPlayers().getLast();

    @Test void consumesExactMirrorAndHandsResponseToOtherSeat() {
        start(2, 3, 4, false);
        var response = new CastResponseInteractor(game, opponent);
        int firstIndex = mirrorIndex(opponent);
        var firstMirror = game.getHandCards(opponent).get(firstIndex);
        response.execute(new CastResponseInput(firstIndex, 4, 3, Direction.UP, 2));
        assertSame(firstMirror, game.getBoard().getTile(4, 3).getSorceryCard());
        assertFalse(game.getHandCards(opponent).contains(firstMirror));
        assertSame(caster, game.getCastResponder());
        assertSame(caster, game.getCurrentPlayer());
        assertFalse(game.isOrdinaryCardPlayAllowed());

        new CastResponseInteractor(game, caster)
                .execute(new CastResponseInput(mirrorIndex(caster), 4, 1, Direction.LEFT, 3));
        assertSame(opponent, game.getCastResponder());
        assertEquals(Direction.LEFT, game.getBoard().getTile(4, 1).getSorceryCard().getFacing());
    }

    @Test void reflectionResetsFullRangeAndCanTurnPerpendicular() {
        start(2, 3, 3, false);
        addMirror(4, 3, Direction.UP);
        var target = new CharacterCard(opponent, "Kia", 100, 2);
        game.getBoard().playCard(4, 0, target);
        var result = resolve();
        assertEquals(new BoardPosition(4, 0), result.steps().getLast().position());
        assertTrue(result.steps().getLast().hit());
        assertEquals(90, target.getHP());
        assertNull(game.getPendingCast());
        assertNull(game.getCastResponder());
        assertTrue(game.isOrdinaryCardPlayAllowed());
        assertSame(caster, game.getCurrentPlayer());
        assertNotNull(game.getBoard().getTile(4, 3).getSorceryCard());
    }

    @Test void sameDirectionReflectsBackAndNonPiercingStopsAtFirstCharacter() {
        var character = start(2, 3, 4, false);
        addMirror(4, 3, Direction.RIGHT);
        var result = resolve();
        assertEquals(new BoardPosition(2, 3), result.steps().getLast().position());
        assertEquals(90, character.getHP());
        assertFalse(result.loop());
    }

    @Test void piercingCycleKnocksOutCharactersAndDiscardsEquipment() {
        var character = start(2, 3, 4, true);
        var spell = game.getPendingCast().getSpell();
        addMirror(4, 3, Direction.RIGHT);
        addMirror(0, 3, Direction.LEFT);
        var secondCharacter = new CharacterCard(opponent, "Kia", 100, 2);
        game.getBoard().playCard(3, 3, secondCharacter);
        var result = resolve();
        assertTrue(result.loop());
        assertEquals(10, result.steps().size());
        assertEquals(java.util.List.of(new BoardPosition(3, 3), new BoardPosition(2, 3)), result.loopKnockouts());
        assertEquals(0, secondCharacter.getHP());
        assertTrue(game.getDiscard(opponent).contains(secondCharacter));
        assertEquals(0, character.getHP());
        assertTrue(game.getBoard().getTile(2, 3).isEmpty());
        assertTrue(game.getDiscard(caster).containsAll(java.util.List.of(character, spell)));
    }

    @Test void emptyLoopTerminatesEvenForNonPiercingSpell() {
        start(2, 1, 4, false);
        addMirror(4, 1, Direction.DOWN);
        addMirror(4, 4, Direction.DOWN);
        var result = resolve();
        assertTrue(result.loop());
        assertTrue(result.loopKnockouts().isEmpty());
        assertEquals(8, result.steps().size());
    }

    @Test void flightCanLeaveBoardWithoutHittingTheCaster() {
        var character = start(5, 0, 4, true);
        assertTrue(resolve().steps().isEmpty());
        assertEquals(100, character.getHP());
    }

    @Test void latestRedirectIsDisplayedAndDeflectRestoresPreviousDirection() {
        start(2, 3, 3, false);
        play(opponent, "Redirect", Direction.UP, null);
        play(caster, "Redirect", Direction.DOWN, null);
        var reader = new frameworks.GameSnapshotReader(game);
        var snapshot = reader.snapshot(opponent, 2, true);
        assertEquals(Direction.DOWN, snapshot.pendingCast().getDirection());
        assertEquals(1, snapshot.reactions().size(), "Previous Redirect is hidden");

        play(opponent, "Deflect", null, 1);
        assertEquals(Direction.UP, reader.snapshot(caster, 3, true).pendingCast().getDirection());
        assertEquals(new BoardPosition(2, 2), resolve().steps().getFirst().position());
        assertEquals(2, game.getDiscard(opponent).size());
        assertEquals(1, game.getDiscard(caster).size());
    }

    @Test void counteringDeflectReactivatesRedirect() {
        start(2, 3, 3, false);
        play(opponent, "Redirect", Direction.UP, null);
        play(caster, "Deflect", null, 0);
        assertEquals(Direction.RIGHT, game.getPendingCast().effectiveDirection(game.getPendingCast().negatedReactions()));
        play(opponent, "Deflect", null, 1);
        assertEquals(new BoardPosition(2, 2), resolve().steps().getFirst().position());
    }

    @Test void deflectSuppressesMirrorForThisCastWithoutRemovingIt() {
        start(2, 3, 3, false);
        new CastResponseInteractor(game, opponent).execute(
                new CastResponseInput(mirrorIndex(opponent), 3, 3, Direction.UP, 2));
        play(caster, "Deflect", null, 0);
        assertEquals(new BoardPosition(5, 3), resolve().steps().getLast().position());
        assertEquals(Direction.UP, game.getBoard().getTile(3, 3).getSorceryCard().getFacing());
    }

    private void play(entity.Player player, String name, Direction direction, Integer target) {
        var hand = game.getHandCards(player);
        int index = IntStream.range(0, hand.size()).filter(i -> hand.get(i).getName().equals(name))
                .findFirst().orElseThrow();
        new CastResponseInteractor(game, player).execute(new CastResponseInput(index, 0, 0, direction, 0, target));
    }

    private CharacterCard start(int x, int y, int range, boolean piercing) {
        game.getBoard().getTile(2, 3).clearTile();
        game.getBoard().getTile(3, 3).clearTile();
        var character = new CharacterCard(caster, "Aki", 100, 2);
        var spell = new SpellCard(caster, "Test");
        spell.setRange(range);
        spell.setDamage(10);
        spell.setPiercing(piercing);
        game.getBoard().playCard(x, y, character);
        game.getBoard().playCard(x, y, spell);
        game.setPendingCast(new PendingCast(caster, character, x, y, spell, Direction.RIGHT));
        return character;
    }

    private void addMirror(int x, int y, Direction direction) {
        var mirror = new SorceryCard(opponent, "Mirror", true);
        mirror.face(direction);
        game.getBoard().playCard(x, y, mirror);
    }

    private int mirrorIndex(entity.Player player) {
        var hand = game.getHandCards(player);
        return IntStream.range(0, hand.size()).filter(i -> hand.get(i).getName().equals("Mirror"))
                .findFirst().orElseThrow();
    }

    private ResolveCastResult resolve() {
        var result = new AtomicReference<ResolveCastResult>();
        new ResolveCastInteractor(game, game.getCastResponder(), result::set).execute(new ResolveCastInput(0));
        return result.get();
    }
}
