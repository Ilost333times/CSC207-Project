package adapters.data;

import entity.board.Direction;
import entity.board.BoardPosition;
import usecase.castspell.CastOutputData;

import java.util.List;
import java.util.Set;

/** Immutable transport data, with no references to the live game or UI components. */
public record MatchSnapshot(
        long revision, String localPlayer, String currentPlayer, boolean ready,
        List<TileData> board, List<CardData> hand, int drawCount,
        List<CardData> discard, CastOutputData pendingCast, String castResponder, List<ReactionData> reactions,
        List<Set<BoardPosition>> playTargets, List<Set<BoardPosition>> moveTargets) {
    public MatchSnapshot {
        board = List.copyOf(board);
        hand = List.copyOf(hand);
        discard = List.copyOf(discard);
        reactions = List.copyOf(reactions);
        playTargets = playTargets.stream().map(Set::copyOf).toList();
        moveTargets = moveTargets.stream().map(Set::copyOf).toList();
    }

    public MatchSnapshot(long revision, String localPlayer, String currentPlayer, boolean ready,
                         List<TileData> board, List<CardData> hand, int drawCount, List<CardData> discard,
                         CastOutputData pendingCast, String castResponder, List<ReactionData> reactions) {
        this(revision, localPlayer, currentPlayer, ready, board, hand, drawCount, discard, pendingCast,
                castResponder, reactions, List.of(), List.of());
    }

    public record TileData(int x, int y, CardData occupant, List<CardData> spells, Direction facing) {
        public TileData(int x, int y, CardData occupant, List<CardData> spells) {
            this(x, y, occupant, spells, null);
        }

        public TileData { spells = List.copyOf(spells); }
    }

    public record ReactionData(int id, String name, String owner, BoardPosition tile,
                               Direction direction, Integer target, boolean negated) { }

    public enum Kind { CHARACTER, SPELL, SORCERY }

    public record CardData(String name, String owner, Kind kind, int hp,
                           int damage, int range, boolean moved, boolean cast) { }
}
