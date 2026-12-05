package networking.protocol;

import usecase.confirmmove.ConfirmMoveInputData;
import usecase.playcard.PlayCardInputData;

/** The revision binds the selection's coordinates and hand index to a single room snapshot. */
public final class BoardActionRequest {
    private BoardActionRequest() { }

    public record Play(long revision, PlayCardInputData selection) { }
    public record Move(long revision, ConfirmMoveInputData selection) { }
}
