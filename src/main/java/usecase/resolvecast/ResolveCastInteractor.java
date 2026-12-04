package usecase.resolvecast;

import entity.Game;
import entity.Player;
import entity.board.BoardPosition;
import entity.board.Directions;
import entity.board.GridTransform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

public final class ResolveCastInteractor implements ResolveCastInputBoundary {
    private final Game game;
    private final Player actingPlayer;
    private final ResolveCastOutputBoundary output;

    public ResolveCastInteractor(Game game, Player actingPlayer, ResolveCastOutputBoundary output) {
        this.game = Objects.requireNonNull(game);
        this.actingPlayer = Objects.requireNonNull(actingPlayer);
        this.output = Objects.requireNonNull(output);
    }

    @Override
    public void execute(ResolveCastInput input) {
        ResolveCastResult result;
        synchronized (game) {
            if (game.isGameOver()) {
                throw new IllegalStateException("The game has ended.");
            }
            if (game.getPendingCast() == null) {
                throw new IllegalStateException("There is no cast awaiting a response.");
            }
            if (actingPlayer != game.getCastResponder()) {
                throw new IllegalStateException("Only the current responder can resolve this cast.");
            }
            result = resolve();
            game.finishCast();
        }
        output.present(result);
    }

    private ResolveCastResult resolve() {
        var cast = game.getPendingCast();
        var spell = cast.getSpell();
        var board = game.getBoard();
        var origin = new BoardPosition(cast.getX(), cast.getY());
        var negated = cast.negatedReactions();
        var reactions = cast.reactions();
        var inactiveTiles = new java.util.HashSet<BoardPosition>();
        for (int index : negated) {
            var tile = reactions.get(index).tile();
            if (tile != null) inactiveTiles.add(tile);
        }
        var flight = new GridTransform(origin.x(), origin.y(), cast.effectiveDirection(negated));
        var steps = new ArrayList<ResolveCastResult.Step>();
        var departures = new HashMap<GridTransform, Integer>();
        int remaining = spell.getRange();
        while (remaining > 0) {
            flight = flight.step();
            if (!board.isInBounds(flight.x(), flight.y())) break;
            remaining--;
            var tile = board.getTile(flight.x(), flight.y());
            var position = new BoardPosition(flight.x(), flight.y());
            boolean hit = tile.getCharacterCard() != null;
            steps.add(new ResolveCastResult.Step(position, hit));
            if (hit) {
                game.damageCharacterAt(position, spell.getDamage());
                if (!spell.isPiercing()) break;
            }

            var mirror = tile.getSorceryCard();
            if (mirror != null && mirror.getFacing() != null && !inactiveTiles.contains(position)) {
                var outgoing = mirror.getFacing() == flight.direction()
                        ? Directions.reverse(flight.direction()) : mirror.getFacing();
                flight = new GridTransform(flight.x(), flight.y(), outgoing);
                remaining = spell.getRange();
                // A repeated departure has the same direction and full range.
                Integer earlier = departures.putIfAbsent(flight, steps.size());
                if (earlier != null) {
                    List<BoardPosition> knockouts = spell.isPiercing() && spell.getDamage() > 0
                            ? steps.subList(earlier, steps.size()).stream()
                                .filter(ResolveCastResult.Step::hit).map(ResolveCastResult.Step::position)
                                .distinct().filter(p -> game.damageCharacterAt(p, Integer.MAX_VALUE)).toList()
                            : List.of();
                    return new ResolveCastResult(origin, steps, knockouts, true);
                }
            }
        }
        return new ResolveCastResult(origin, steps, List.of(), false);
    }
}
