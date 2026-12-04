package adapters.presenter;

import adapters.data.CastControlsData;
import adapters.data.MatchSnapshot.TileData;
import adapters.viewmodel.CastControlsViewModel.CharacterChoice;
import adapters.viewmodel.CastControlsViewModel.SpellChoice;
import adapters.viewmodel.CastViewModel;
import adapters.viewmodel.CastControlsViewModel;
import adapters.viewmodel.ViewState;
import usecase.castspell.CastOutputData;

import java.util.List;
import java.util.stream.IntStream;

public class CastPresenter {
    private final ViewState<CastViewModel> viewState;
    private final ViewState<CastControlsViewModel> controls;

    public CastPresenter(ViewState<CastViewModel> viewState) {
        this(viewState, new ViewState<>(CastControlsViewModel.empty()));
    }

    public CastPresenter(ViewState<CastViewModel> viewState,
                         ViewState<CastControlsViewModel> controls) {
        this.viewState = viewState;
        this.controls = controls;
    }

    public void presentControls(CastControlsData data) {
        List<CharacterChoice> characters = data.characters().stream().map(this::characterChoice).toList();
        TileData selected = data.selectedCharacter();
        List<SpellChoice> spells = selected == null ? List.of()
                : IntStream.range(0, selected.spells().size())
                        .mapToObj(index -> new SpellChoice(index,
                                (index + 1) + ". " + selected.spells().get(index).name())).toList();
        SpellChoice spell = data.spellIndex() == null ? null : spells.get(data.spellIndex());
        String hint = switch (data.status()) {
            case DISCONNECTED -> "Not connected. Reopen the client to reconnect.";
            case WAITING_FOR_PLAYERS -> "Waiting for both players to join.";
            case SUBMITTING -> "Waiting for the server...";
            case PENDING_CAST -> "A cast is awaiting response or resolution.";
            case OPPONENT_TURN -> "Waiting for your turn.";
            case NO_CHARACTER -> "No character is available to cast this turn.";
            case READY -> "Select your character, an equipped spell, and a direction.";
            case GAME_OVER -> "The game has ended.";
        };
        controls.setState(new CastControlsViewModel(characters,
                selected == null ? null : characterChoice(selected), spells, spell,
                data.direction(), data.selectionEnabled(), data.castEnabled(), hint));
    }

    private CharacterChoice characterChoice(TileData tile) {
        return new CharacterChoice(tile.x(), tile.y(), tile.occupant().name()
                + " · " + (char) ('A' + tile.x()) + (tile.y() + 1));
    }

    public void presentConnectionUnavailable(String message) {
        viewState.setState(new CastViewModel(message, false, false));
    }

    public void presentRequestNotAccepted(String message) {
        viewState.setState(new CastViewModel(message, false, false));
    }

    public void presentCastSubmitting() {
        viewState.setState(new CastViewModel(
                "Sending cast...",
                true,
                false
        ));
    }

    public void presentCastSent(CastOutputData outputData) {
        String message =
                "You cast " + outputData.getSpellName()
                        + ". Waiting for your opponent's response.";

        viewState.setState(new CastViewModel(
                message,
                true,
                false
        ));
    }

    public void presentCastWaiting(CastOutputData output, String responder, boolean localCaster) {
        if (localCaster) {
            presentCastSent(output);
        } else {
            viewState.setState(new CastViewModel(
                    "Waiting for " + responder + " to respond to " + output.getSpellName() + ".", true, false));
        }
    }

    public void presentCastReceived(CastOutputData outputData) {
        String message =
                outputData.getPlayerName()
                        + " cast " + outputData.getSpellName()
                        + " toward " + outputData.getDirection()
                        + ". Choose a response.";

        viewState.setState(new CastViewModel(
                message,
                true,
                true
        ));
    }

    public void presentCastFinished() {
        viewState.setState(CastViewModel.idle());
    }
}
