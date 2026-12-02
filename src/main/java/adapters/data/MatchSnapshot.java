package adapters.data;

import usecase.castspell.CastOutputData;

import java.util.List;

/** Immutable transport data, with no references to the live game or UI components. */
public record MatchSnapshot(
        long revision, String localPlayer, String currentPlayer, boolean ready,
        List<TileData> board, List<CardData> hand, int drawCount,
        List<CardData> discard, CastOutputData pendingCast) {
    public MatchSnapshot {
        board = List.copyOf(board);
        hand = List.copyOf(hand);
        discard = List.copyOf(discard);
    }

    public record TileData(int x, int y, CardData occupant, List<CardData> spells) {
        public TileData { spells = List.copyOf(spells); }
    }

    public enum Kind { CHARACTER, SPELL, SORCERY }

    public record CardData(String name, String owner, Kind kind, int hp,
                           int damage, int range, boolean moved, boolean cast) { }
}
