package frameworks;

import adapters.data.MatchSnapshot;
import adapters.data.MatchSnapshot.CardData;
import adapters.data.MatchSnapshot.Kind;
import adapters.data.MatchSnapshot.TileData;
import entity.Game;
import entity.Player;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import usecase.castspell.CastOutputData;

import java.util.ArrayList;
import java.util.List;

/** Copies the authoritative game into values before they cross the network. */
public final class GameSnapshotReader {
    private final Game game;

    public GameSnapshotReader(Game game) { this.game = game; }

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
                    board.add(new TileData(x, y, card(occupant), spells));
                }
            }
            CastOutputData pendingData = null;
            var pending = game.getPendingCast();
            if (pending != null) {
                var spells = game.getBoard().getTile(pending.getX(), pending.getY()).getSpells();
                int index = spells == null ? -1 : spells.indexOf(pending.getSpell());
                pendingData = new CastOutputData(pending.getPlayer().getName(), pending.getX(),
                        pending.getY(), index, pending.getSpell().getName(), pending.getDirection());
            }
            return new MatchSnapshot(revision, viewer.getName(), game.getCurrentPlayer().getName(),
                    ready, board, game.getHandCards(viewer).stream().map(this::card).toList(),
                    game.getDrawCount(viewer), game.getDiscard(viewer).stream().map(this::card).toList(),
                    pendingData);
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
