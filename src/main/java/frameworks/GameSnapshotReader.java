package frameworks;

import adapters.data.MatchSnapshot;
import adapters.data.MatchSnapshot.CardData;
import adapters.data.MatchSnapshot.Kind;
import adapters.data.MatchSnapshot.TileData;
import entity.Game;
import entity.Player;
import entity.board.BoardPosition;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import usecase.castspell.CastOutputData;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Copies the authoritative game into values before they cross the network. */
public final class GameSnapshotReader {
    private final Game game;
    private final GameBoardActions boardActions;

    public GameSnapshotReader(Game game) {
        this.game = game;
        this.boardActions = new GameBoardActions(game);
    }

    public MatchSnapshot snapshot(Player viewer, long revision, boolean ready) {
        synchronized (game) {
            List<TileData> board = new ArrayList<>();
            for (int y = 0; y < 6; y++) {
                for (int x = 0; x < 6; x++) {
                    var tile = game.getBoard().getTile(x, y);
                    Card occupant = tile.getCharacterCard() != null
                            ? tile.getCharacterCard() : tile.getSorceryCard();
                    var spells = tile.getSpells() == null ? List.<CardData>of()
                            : tile.getSpells().stream().map(this::card).toList();
                    var sorcery = tile.getSorceryCard();
                    board.add(new TileData(x, y, card(occupant), spells,
                            sorcery == null ? null : sorcery.getFacing()));
                }
            }
            CastOutputData pendingData = null;
            var pending = game.getPendingCast();
            var reactions = new ArrayList<MatchSnapshot.ReactionData>();
            if (pending != null) {
                var spells = game.getBoard().getTile(pending.getX(), pending.getY()).getSpells();
                int index = spells == null ? -1 : spells.indexOf(pending.getSpell());
                var negated = pending.negatedReactions();
                var redirect = pending.activeRedirect(negated);
                var entries = pending.reactions();
                for (int id = 0; id < entries.size(); id++) {
                    var entry = entries.get(id);
                    if (entry.card().getName().equals("Redirect")
                            && !java.util.Objects.equals(redirect, id) && !negated.contains(id)) continue;
                    reactions.add(new MatchSnapshot.ReactionData(id, entry.card().getName(),
                            entry.card().getOwner().getName(), entry.tile(), entry.direction(),
                            entry.target(), negated.contains(id)));
                }
                pendingData = new CastOutputData(pending.getPlayer().getName(), pending.getX(),
                        pending.getY(), index, pending.getSpell().getName(), pending.effectiveDirection(negated));
            }
            var hand = game.getHandCards(viewer).stream().map(this::card).toList();
            List<Set<BoardPosition>> playTargets = new ArrayList<>();
            List<Set<BoardPosition>> moveTargets = new ArrayList<>();
            if (ready && viewer == game.getCurrentPlayer() && pending == null) {
                var play = boardActions.playFor(viewer);
                var move = boardActions.moveFor(viewer);
                for (int index = 0; index < hand.size(); index++) {
                    playTargets.add(play.getValidDestinations(index));
                }
                for (var tile : board) {
                    moveTargets.add(move.getValidDestinations(tile.x(), tile.y()));
                }
            }
            return new MatchSnapshot(revision, viewer.getName(), game.getCurrentPlayer().getName(),
                    ready, board, hand,
                    game.getDrawCount(viewer), game.getDiscard(viewer).stream().map(this::card).toList(),
                    pendingData, pending == null ? null : game.getCastResponder().getName(), reactions,
                    playTargets, moveTargets);
        }
    }

    private CardData card(Card card) {
        if (card == null) return null;
        if (card instanceof CharacterCard character) {
            return new CardData(card.getName(), card.getOwner().getName(), Kind.CHARACTER,
                    character.getHP(), 0, 0, character.hasMovedThisTurn(), character.hasCastThisTurn());
        }
        if (card instanceof SpellCard spell) {
            return new CardData(card.getName(), card.getOwner().getName(), Kind.SPELL,
                    0, spell.getDamage(), spell.getRange(), false, false);
        }
        return new CardData(card.getName(), card.getOwner().getName(), Kind.SORCERY,
                0, 0, 0, false, false);
    }
}
