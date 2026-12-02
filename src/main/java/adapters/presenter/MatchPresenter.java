package adapters.presenter;

import adapters.data.MatchSnapshot;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.GameViewModel.CardType;
import adapters.viewmodel.GameViewModel.CardViewData;
import adapters.viewmodel.GameViewModel.TileViewData;
import adapters.viewmodel.ViewState;

/** Converts a server snapshot into local-player display data. */
public final class MatchPresenter {
    private final ViewState<GameViewModel> state;

    public MatchPresenter(ViewState<GameViewModel> state) { this.state = state; }

    public void present(MatchSnapshot snapshot) {
        String status = !snapshot.ready() ? "Waiting for the other player"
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
                discard.isEmpty() ? null : card(discard.getLast())));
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
