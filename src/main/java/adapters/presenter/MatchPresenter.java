package adapters.presenter;

import adapters.data.MatchSnapshot;
import adapters.viewmodel.CastReactionViewModel;
import adapters.viewmodel.CastReactionViewModel.Arrow;
import adapters.viewmodel.GameViewModel;
import entity.board.BoardPosition;
import java.util.ArrayList;
import java.util.HashSet;
import adapters.viewmodel.GameViewModel.CardType;
import adapters.viewmodel.GameViewModel.CardViewData;
import adapters.viewmodel.GameViewModel.TileViewData;
import adapters.viewmodel.ViewState;

/** Converts a server snapshot into local-player display data. */
public final class MatchPresenter {
    private final ViewState<GameViewModel> state;

    public MatchPresenter(ViewState<GameViewModel> state) { this.state = state; }

    public void present(MatchSnapshot snapshot) {
        String status = snapshot.gameOver() ? "Game over" : !snapshot.ready() ? "Waiting for the other player"
                : snapshot.localPlayer().equals(snapshot.currentPlayer())
                ? "Your turn" : snapshot.currentPlayer() + "'s turn";
        var board = snapshot.board().stream().map(tile -> new TileViewData(
                card(tile.occupant()), tile.spells().stream().map(this::card).toList(),
                tile.occupant() != null
                        && !snapshot.localPlayer().equals(tile.occupant().owner()))).toList();
        var discard = snapshot.discard();
        state.setState(new GameViewModel(snapshot.localPlayer() + " · " + status,
                0, board, snapshot.hand().stream().map(this::card).toList(),
                snapshot.drawCount(), discard.size(),
                discard.isEmpty() ? null : card(discard.getLast())).withGameOver(snapshot.gameOver())
                .withCastPending(snapshot.pendingCast() != null));
    }

    public CastReactionViewModel castReaction(MatchSnapshot snapshot) {
        var arrows = new ArrayList<Arrow>();
        var destinations = new HashSet<BoardPosition>();
        var mirrors = new HashSet<Integer>();
        var redirects = new HashSet<Integer>();
        var deflects = new HashSet<Integer>();
        var reactions = snapshot.reactions().stream().map(entry -> new CastReactionViewModel.Reaction(
                entry.id(), entry.name(), entry.owner(), entry.tile(), entry.direction(),
                entry.target(), entry.negated())).toList();
        var pending = snapshot.pendingCast();
        boolean canRespond = !snapshot.gameOver() && pending != null && snapshot.ready()
                && snapshot.localPlayer().equals(snapshot.castResponder());
        String status = "";
        for (var tile : snapshot.board()) {
            if (tile.facing() != null && reactions.stream().noneMatch(entry -> entry.negated()
                    && new BoardPosition(tile.x(), tile.y()).equals(entry.tile()))) {
                arrows.add(new Arrow(tile.x(), tile.y(), tile.facing()));
            }
            if (canRespond && tile.occupant() == null && tile.spells().isEmpty()) {
                destinations.add(new BoardPosition(tile.x(), tile.y()));
            }
        }
        if (pending != null) {
            arrows.add(new Arrow(pending.getX(), pending.getY(), pending.getDirection()));
            status = pending.getPlayerName() + " · " + pending.getSpellName() + " · "
                    + pending.getDirection() + " · " + (canRespond ? "Play Sorcery or Pass"
                    : "Waiting for " + snapshot.castResponder());
        }
        if (canRespond) {
            for (int index = 0; index < snapshot.hand().size(); index++) {
                var card = snapshot.hand().get(index);
                if (card.kind() != MatchSnapshot.Kind.SORCERY) continue;
                switch (card.name()) {
                    case "Mirror" -> mirrors.add(index);
                    case "Redirect" -> redirects.add(index);
                    case "Deflect" -> {
                        if (reactions.stream().anyMatch(entry -> !entry.negated())) deflects.add(index);
                    }
                }
            }
        }
        if (snapshot.gameOver()) status = "Game over";
        return new CastReactionViewModel(snapshot.revision(), canRespond, status,
                java.util.List.copyOf(arrows), java.util.Set.copyOf(mirrors), java.util.Set.copyOf(destinations),
                java.util.Set.copyOf(redirects), java.util.Set.copyOf(deflects), reactions);
    }

    private CardViewData card(MatchSnapshot.CardData card) {
        if (card == null) return null;
        CardType type = CardType.valueOf(card.kind().name());
        String description = switch (card.kind()) {
            case SPELL -> "Spell · " + card.damage() + " damage · Range " + card.range();
            case CHARACTER -> "Character" + (card.moved() ? " · Moved" : "")
                    + (card.cast() ? " · Cast this turn" : "");
            case SORCERY -> "Sorcery";
        };
        return new CardViewData(card.name(), type, description,
                card.kind() == MatchSnapshot.Kind.CHARACTER ? card.hp() : null);
    }
}
