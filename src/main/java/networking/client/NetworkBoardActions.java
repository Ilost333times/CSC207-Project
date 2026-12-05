package networking.client;

import adapters.data.MatchSnapshot;
import adapters.viewmodel.GameViewModel;
import entity.board.BoardPosition;
import networking.protocol.BoardActionRequest;
import networking.protocol.MessageType;
import usecase.confirmmove.ConfirmMoveInputBoundary;
import usecase.confirmmove.ConfirmMoveInputData;
import usecase.playcard.PlayCardInputBoundary;
import usecase.playcard.PlayCardInputData;

import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/** Uses server-provided highlights and submits selections against the same snapshot on the EDT. */
public final class NetworkBoardActions implements PlayCardInputBoundary, ConfirmMoveInputBoundary {
    private final BiConsumer<MessageType, Object> send;
    private MatchSnapshot snapshot;
    private boolean submitting;
    private String rejection = "";

    public NetworkBoardActions(BiConsumer<MessageType, Object> send) { this.send = send; }

    public String receiveMatch(MatchSnapshot next) {
        snapshot = next;
        submitting = false;
        String feedback = rejection;
        rejection = "";
        return feedback;
    }

    public boolean reject(String reason) {
        if (!submitting) return false;
        rejection = reason;
        return true;
    }

    public void disconnect() {
        snapshot = null;
        submitting = false;
        rejection = "";
    }

    @Override public Set<BoardPosition> getValidDestinations(int handIndex) {
        return canAct() ? destinations(snapshot.playTargets(), handIndex) : Set.of();
    }

    @Override public Set<BoardPosition> getValidDestinations(int x, int y) {
        if (!canAct() || x < 0 || y < 0 || x >= GameViewModel.BOARD_SIZE || y >= GameViewModel.BOARD_SIZE) {
            return Set.of();
        }
        return destinations(snapshot.moveTargets(), GameViewModel.tileIndex(x, y));
    }

    @Override public void playCard(PlayCardInputData selection) {
        if (canAct()) submit(MessageType.PLAY_CARD, new BoardActionRequest.Play(snapshot.revision(), selection));
    }

    @Override public void confirmMove(ConfirmMoveInputData selection) {
        if (canAct()) submit(MessageType.MOVE, new BoardActionRequest.Move(snapshot.revision(), selection));
    }

    private void submit(MessageType type, Object request) {
        send.accept(type, request);
        submitting = true;
    }

    private boolean canAct() {
        return !submitting && snapshot != null && snapshot.ready() && snapshot.pendingCast() == null
                && snapshot.localPlayer().equals(snapshot.currentPlayer());
    }

    private static Set<BoardPosition> destinations(List<Set<BoardPosition>> choices, int index) {
        return index >= 0 && index < choices.size() ? choices.get(index) : Set.of();
    }
}
