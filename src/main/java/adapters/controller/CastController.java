package adapters.controller;

import adapters.data.CastControlsData;
import adapters.data.CastControlsData.Status;
import adapters.data.MatchSnapshot;
import adapters.data.MatchSnapshot.TileData;
import adapters.presenter.CastPresenter;
import entity.board.Direction;
import usecase.castspell.CastInputBoundary;
import usecase.castspell.CastInputData;
import usecase.castspell.CastOutputData;

import java.util.List;

public class CastController {
    private final CastInputBoundary castInput;
    private final CastPresenter presenter;
    private MatchSnapshot match;
    private TileData selectedCharacter;
    private Integer selectedSpellIndex;
    private Direction selectedDirection = Direction.RIGHT;
    private boolean connected;
    private boolean submitting;
    private String rejection = "";

    public CastController(CastInputBoundary castInput, CastPresenter presenter) {
        this.castInput = castInput;
        this.presenter = presenter;
    }

    public void connected() {
        connected = true;
        publishControls();
    }

    public void disconnected(String message) {
        connected = false;
        submitting = false;
        match = null;
        selectedCharacter = null;
        selectedSpellIndex = null;
        presenter.presentConnectionUnavailable(message);
        publishControls();
    }

    public void receiveMatch(MatchSnapshot snapshot) {
        if (match != null && snapshot.revision() < match.revision()) return;
        if (match != null && snapshot.revision() > match.revision()) {
            // A move, equipment change, or turn transition requires a fresh selection.
            selectedCharacter = null;
            selectedSpellIndex = null;
        }
        TileData previousCharacter = selectedCharacter;
        match = snapshot;
        submitting = false;
        if (previousCharacter != null) {
            selectedCharacter = characters().stream()
                    .filter(tile -> tile.x() == previousCharacter.x() && tile.y() == previousCharacter.y())
                    .findFirst().orElse(null);
        }
        if (selectedSpellIndex != null && (selectedCharacter == null
                || selectedSpellIndex >= selectedCharacter.spells().size()
                || !previousCharacter.spells().get(selectedSpellIndex)
                        .equals(selectedCharacter.spells().get(selectedSpellIndex)))) {
            selectedSpellIndex = null;
        }
        if (snapshot.gameOver()) {
            presenter.presentCastFinished();
        } else if (snapshot.pendingCast() != null) {
            if (snapshot.localPlayer().equals(snapshot.castResponder())) {
                presenter.presentCastReceived(snapshot.pendingCast());
            } else {
                presenter.presentCastWaiting(snapshot.pendingCast(), snapshot.castResponder(),
                        snapshot.localPlayer().equals(snapshot.pendingCast().getPlayerName()));
            }
        } else if (!rejection.isEmpty()) {
            presenter.presentRequestNotAccepted(rejection);
        } else {
            presenter.presentCastFinished();
        }
        publishControls();
    }

    public void receiveCast(CastOutputData output) {
        submitting = true;
        rejection = "";
        presentCast(output);
        publishControls();
    }

    public void requestNotAccepted(String message) {
        rejection = message;
        // Wait for the authoritative snapshot sent immediately after this notice.
        presenter.presentRequestNotAccepted(message);
    }

    public void selectCharacter(int x, int y) {
        if (!canSelect()) return;
        selectedCharacter = characters().stream()
                .filter(tile -> tile.x() == x && tile.y() == y).findFirst().orElse(null);
        selectedSpellIndex = null;
        rejection = "";
        publishControls();
    }

    public void selectSpell(int index) {
        if (!canSelect()) return;
        selectedSpellIndex = selectedCharacter != null && index >= 0
                && index < selectedCharacter.spells().size() ? index : null;
        publishControls();
    }

    public void selectDirection(Direction direction) {
        if (!canSelect()) return;
        selectedDirection = direction;
        publishControls();
    }

    /** The single UI submission path always uses the latest received match revision. */
    public void submitSelectedCast() {
        if (!canSelect() || selectedCharacter == null || selectedSpellIndex == null
                || selectedDirection == null) return;
        CastInputData input = new CastInputData(match.localPlayer(), selectedCharacter.x(),
                selectedCharacter.y(), selectedSpellIndex, selectedDirection, match.revision());
        submitting = true;
        rejection = "";
        presenter.presentCastSubmitting();
        publishControls();
        try {
            castInput.execute(input);
        } catch (CastDeliveryException exception) {
            disconnected(exception.getMessage());
        }
    }

    private void presentCast(CastOutputData output) {
        if (match != null && match.localPlayer().equals(output.getPlayerName())) {
            presenter.presentCastSent(output);
        } else {
            presenter.presentCastReceived(output);
        }
    }

    private boolean canSelect() {
        return connected && match != null && match.ready() && !match.gameOver() && !submitting
                && match.pendingCast() == null && match.localPlayer().equals(match.currentPlayer());
    }

    private List<TileData> characters() {
        if (match == null || match.gameOver()) return List.of();
        return match.board().stream().filter(tile -> tile.occupant() != null
                && tile.occupant().kind() == MatchSnapshot.Kind.CHARACTER
                && tile.occupant().hp() > 0
                && tile.occupant().owner().equals(match.localPlayer())
                && !tile.occupant().cast()
                && !tile.spells().isEmpty()).toList();
    }

    private void publishControls() {
        Status status;
        List<TileData> choices = characters();
        if (!connected) status = Status.DISCONNECTED;
        else if (match == null || !match.ready()) status = Status.WAITING_FOR_PLAYERS;
        else if (match.gameOver()) status = Status.GAME_OVER;
        else if (submitting) status = Status.SUBMITTING;
        else if (match.pendingCast() != null) status = Status.PENDING_CAST;
        else if (!match.localPlayer().equals(match.currentPlayer())) status = Status.OPPONENT_TURN;
        else if (choices.isEmpty()) status = Status.NO_CHARACTER;
        else status = Status.READY;
        boolean selectionEnabled = canSelect();
        presenter.presentControls(new CastControlsData(choices, selectedCharacter,
                selectedSpellIndex, selectedDirection, selectionEnabled,
                selectionEnabled && selectedCharacter != null && selectedSpellIndex != null
                        && selectedDirection != null, status));
    }
}
