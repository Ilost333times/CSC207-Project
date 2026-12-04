package adapters.data;

import entity.board.Direction;

import java.util.List;

/** Unformatted selection state passed from the controller to the presenter. */
public record CastControlsData(
        List<MatchSnapshot.TileData> characters,
        MatchSnapshot.TileData selectedCharacter,
        Integer spellIndex, Direction direction,
        boolean selectionEnabled, boolean castEnabled, Status status) {
    public CastControlsData {
        characters = List.copyOf(characters);
    }

    public enum Status {
        DISCONNECTED, WAITING_FOR_PLAYERS, SUBMITTING, PENDING_CAST,
        OPPONENT_TURN, NO_CHARACTER, READY, GAME_OVER
    }
}
