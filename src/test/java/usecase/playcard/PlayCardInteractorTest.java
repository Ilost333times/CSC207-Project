package usecase.playcard;

import entity.Game;
import entity.Player;
import entity.TestGames;
import entity.board.BoardPosition;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SorceryCard;
import entity.card.SpellCard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayCardInteractorTest {
    private final Player player = new Player("Player 1");
    private final Player opponent = new Player("Player 2");
    private final Game game = TestGames.withFixedDeck(player, opponent);
    private final RecordingPresenter presenter = new RecordingPresenter();

    @BeforeEach
    void dealKnownCardTypesWithoutDependingOnShuffleOrder() {
        game.dealInitialHands(36);
        game.getBoard().playCard(1, 1, new CharacterCard(player, "Aki", 200, 3));
        game.getBoard().playCard(1, 1, new SpellCard(player, "Fireball"));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void rejectsInvalidSelectionWithSpecificReasonWithoutChangingState(PlayCardInputData request, String reason) {
        assertRejected(player, request, reason);
    }

    static Stream<Arguments> invalidRequests() {
        String bounds = "Destination must be within the board.";
        String hand = "The selected card is not in your hand.";
        return Stream.of(
                Arguments.of(null, "A play request is required."),
                Arguments.of(new PlayCardInputData(-1, 0, 0), hand),
                Arguments.of(new PlayCardInputData(36, 0, 0), hand),
                Arguments.of(new PlayCardInputData(Integer.MAX_VALUE, 0, 0), hand),
                Arguments.of(new PlayCardInputData(0, -1, 0), bounds),
                Arguments.of(new PlayCardInputData(0, 6, 0), bounds),
                Arguments.of(new PlayCardInputData(0, 0, -1), bounds),
                Arguments.of(new PlayCardInputData(0, 0, 6), bounds),
                Arguments.of(new PlayCardInputData(0, Integer.MIN_VALUE, 0), bounds)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"spell", "sorcery"})
    void spellWithoutTargetAndUnsupportedSorceryAreRejectedWithoutMutation(String type) {
        List<Card> hand = game.getHandCards(player);
        int selected = -1;
        for (int index = 0; index < hand.size(); index++) {
            Card card = hand.get(index);
            if (type.equals("character") && card instanceof CharacterCard
                    || type.equals("spell") && card instanceof SpellCard
                    || type.equals("sorcery") && card instanceof SorceryCard) {
                selected = index;
                break;
            }
        }
        assertTrue(selected >= 0);
        assertRejected(player, new PlayCardInputData(selected, 0, 0), type.equals("spell")
                ? "A spell must target a character."
                : "Character placement requires a Character Card; Sorcery remains unsupported.");
    }

    @ParameterizedTest
    @CsvSource({"0, 5", "1, 0"})
    void usesCanonicalPlayerOrderForOppositeStartingRows(int playerIndex, int row) {
        game.getBoard().getTile(1, 1).clearTile();
        Player actor = playerIndex == 0 ? player : opponent;
        if (playerIndex == 1) game.beginNextTurn();
        Card selected = characterInHand(actor);
        int index = handIndex(actor, selected);
        PlayCardInteractor interactor = new PlayCardInteractor(game, actor, presenter);
        Set<BoardPosition> expected = IntStream.range(0, 6).mapToObj(x -> new BoardPosition(x, row))
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(row, game.getStartingRow(actor));
        assertEquals(expected, interactor.getValidDestinations(index));
        assertSuccessfulPlay(actor, selected, 4, row);
        assertTrue(game.getCharacterPlacementDestinations(actor, selected).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"1, 2", "3, 2", "2, 1", "2, 3"})
    void placesBesideFriendlyCharacterInEachOrthogonalDirection(int x, int y) {
        game.getBoard().getTile(1, 1).clearTile();
        game.getBoard().playCard(2, 2, new CharacterCard(player, "Kia", 200, 3));
        assertSuccessfulPlay(player, characterInHand(player), x, y);
    }

    @Test
    void rejectsDiagonalOnlyAdjacency() {
        game.getBoard().getTile(1, 1).clearTile();
        game.getBoard().playCard(2, 2, new CharacterCard(player, "Kia", 200, 3));
        assertRejected(player, new PlayCardInputData(handIndex(player, characterInHand(player)), 3, 3),
                "Place the character on your starting row or next to a friendly character.");
    }

    @Test
    void opponentCharacterDoesNotProvidePlacementAdjacency() {
        game.getBoard().playCard(2, 2, new CharacterCard(opponent, "Kia", 200, 3));
        assertRejected(player, new PlayCardInputData(handIndex(player, characterInHand(player)), 2, 3),
                "Place the character on your starting row or next to a friendly character.");
    }

    @Test
    void rejectsOppositeStartingRowWithoutFriendlyAdjacency() {
        game.getBoard().getTile(1, 1).clearTile();
        assertRejected(player, new PlayCardInputData(handIndex(player, characterInHand(player)), 4, 0),
                "Place the character on your starting row or next to a friendly character.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"character", "sorcery", "spells"})
    void rejectsOccupiedStartingTileWithoutChangingEitherHand(String contents) {
        switch (contents) {
            case "character" -> game.getBoard().playCard(0, 5, new CharacterCard(opponent, "Kia", 200, 3));
            case "sorcery" -> game.getBoard().playCard(0, 5, new SorceryCard(opponent, "Mirror", true));
            case "spells" -> game.getBoard().getTile(0, 5).addSpell(new SpellCard(opponent, "Fireball"));
        }
        assertRejected(player, new PlayCardInputData(handIndex(player, characterInHand(player)), 0, 5),
                "Target space is occupied.");
    }

    @Test
    void selectsExactDuplicateNameInstanceAndPreservesEveryRemainingHandEntry() {
        var duplicates = game.getHandCards(player).stream().filter(card -> card.getName().equals("Aki")).toList();
        Card selected = duplicates.get(1);
        assertSuccessfulPlay(player, selected, 0, 5);
        assertTrue(game.getHandCards(player).stream().anyMatch(card -> card == duplicates.getFirst()));
        var beforeRetry = snapshot();
        assertThrows(entity.board.IllegalMoveException.class,
                () -> game.placeCharacterFromHand(player, selected, 1, 5));
        assertEquals(beforeRetry, snapshot());
    }

    @Test
    void playedCanonicalCharacterCannotBeTransferredAgainOrProduceAnotherSuccess() {
        Card selected = characterInHand(player);
        PlayCardInputData request = new PlayCardInputData(handIndex(player, selected), 0, 5);
        PlayCardInteractor interactor = new PlayCardInteractor(game, player, presenter);
        interactor.playCard(request);
        assertEquals(1, presenter.successes.size());
        var afterFirstPlay = snapshot();

        var rejected = assertThrows(entity.board.IllegalMoveException.class,
                () -> game.placeCharacterFromHand(player, selected, 1, 5));

        assertEquals("The selected card is not in your hand.", rejected.getMessage());
        assertEquals(1, presenter.successes.size());
        assertTrue(presenter.failures.isEmpty());
        assertEquals(afterFirstPlay, snapshot());
        assertSame(selected, game.getBoard().getTile(0, 5).getCharacterCard());
    }

    @Test
    void noUnconfirmedPerTurnPlayLimitIsIntroduced() {
        Card first = characterInHand(player);
        assertSuccessfulPlay(player, first, 0, 5);
        presenter.successes.clear();
        assertSuccessfulPlay(player, characterInHand(player), 1, 5);
    }

    @Test
    void newCharacterRetainsImmediateMovementAndCastingEligibility() {
        CharacterCard selected = (CharacterCard) characterInHand(player);
        assertSuccessfulPlay(player, selected, 0, 5);
        assertFalse(selected.hasMovedThisTurn());
        assertFalse(selected.hasCastThisTurn());
        List<usecase.confirmmove.ConfirmMoveOutputData> moves = new ArrayList<>();
        var movePresenter = new usecase.confirmmove.ConfirmMoveOutputBoundary() {
            @Override
            public void presentMoveConfirmed(usecase.confirmmove.ConfirmMoveOutputData output) { moves.add(output); }

            @Override
            public void presentMoveFailure(String reason) { throw new AssertionError(reason); }
        };
        new usecase.confirmmove.ConfirmMoveInteractor(game, player, movePresenter)
                .confirmMove(new usecase.confirmmove.ConfirmMoveInputData(0, 5, 0, 4));
        assertEquals(1, moves.size());
        assertSame(selected, game.getBoard().getTile(0, 4).getCharacterCard());
        selected.recordCast();
        assertTrue(selected.hasMovedThisTurn());
        assertTrue(selected.hasCastThisTurn());
    }

    @Test
    void cardAlreadyOnBoardCannotBePlacedAgainEvenIfHandIsInconsistent() {
        Card selected = characterInHand(player);
        game.getBoard().playCard(2, 2, selected);
        int index = handIndex(player, selected);
        assertTrue(new PlayCardInteractor(game, player, presenter).getValidDestinations(index).isEmpty());
        assertRejected(player, new PlayCardInputData(index, 0, 5), "The selected card is already on the board.");
    }

    @Test
    void spellResponseGateBlocksQueriesAndExecutionUntilTrustedLifecycleReopensIt() {
        Card selected = characterInHand(player);
        int index = handIndex(player, selected);
        game.setOrdinaryCardPlayAllowed(false);
        assertTrue(new PlayCardInteractor(game, player, presenter).getValidDestinations(index).isEmpty());
        assertRejected(player, new PlayCardInputData(index, 0, 5),
                "Ordinary card play is unavailable during spell response or resolution.");
        presenter.failures.clear();
        game.setOrdinaryCardPlayAllowed(true);
        assertSuccessfulPlay(player, selected, 0, 5);
    }

    @ParameterizedTest
    @MethodSource("allPlacementTargets")
    void destinationQueryExactlyMatchesExecutionForBothPlayers(int playerIndex, int x, int y) {
        Player actor = playerIndex == 0 ? player : opponent;
        if (playerIndex == 1) game.beginNextTurn();
        game.getBoard().playCard(4, 3, new CharacterCard(opponent, "Kia", 200, 3));
        Card selected = characterInHand(actor);
        int index = handIndex(actor, selected);
        PlayCardInteractor interactor = new PlayCardInteractor(game, actor, presenter);
        var before = snapshot();
        Set<BoardPosition> targets = interactor.getValidDestinations(index);
        assertEquals(before, snapshot());
        assertThrows(UnsupportedOperationException.class, () -> targets.add(new BoardPosition(8, 8)));
        interactor.playCard(new PlayCardInputData(index, x, y));
        if (targets.contains(new BoardPosition(x, y))) {
            assertEquals(List.of(new PlayCardOutputData(index, x, y, selected.getName())), presenter.successes);
            assertTrue(presenter.failures.isEmpty());
            assertSame(selected, game.getBoard().getTile(x, y).getCharacterCard());
        } else {
            assertTrue(presenter.successes.isEmpty());
            assertEquals(1, presenter.failures.size());
            assertEquals(before, snapshot());
        }
    }

    static Stream<Arguments> allPlacementTargets() {
        return IntStream.range(0, 2).boxed().flatMap(playerIndex -> IntStream.range(0, 6).boxed()
                .flatMap(x -> IntStream.range(0, 6).mapToObj(y -> Arguments.of(playerIndex, x, y))));
    }

    @Test
    void queryRejectsInvalidIndicesAndWrongActorsWithoutPublishingAnOutcome() {
        PlayCardInteractor interactor = new PlayCardInteractor(game, player, presenter);
        assertTrue(interactor.getValidDestinations(-1).isEmpty());
        assertTrue(interactor.getValidDestinations(36).isEmpty());
        assertTrue(new PlayCardInteractor(game, opponent, presenter).getValidDestinations(0).isEmpty());
        assertTrue(new PlayCardInteractor(game, new Player(player.getName()), presenter).getValidDestinations(0).isEmpty());
        assertTrue(presenter.successes.isEmpty());
        assertTrue(presenter.failures.isEmpty());
    }

    @Test
    void aDestinationChangedAfterHighlightingIsRevalidatedBeforeExecution() {
        Card selected = characterInHand(player);
        int index = handIndex(player, selected);
        assertTrue(new PlayCardInteractor(game, player, presenter).getValidDestinations(index).contains(new BoardPosition(0, 5)));
        game.getBoard().playCard(0, 5, new CharacterCard(opponent, "Kia", 200, 3));
        assertRejected(player, new PlayCardInputData(index, 0, 5), "Target space is occupied.");
    }

    private Card characterInHand(Player actor) {
        return game.getHandCards(actor).stream().filter(CharacterCard.class::isInstance).findFirst().orElseThrow();
    }

    private int handIndex(Player actor, Card selected) {
        List<Card> hand = game.getHandCards(actor);
        for (int index = 0; index < hand.size(); index++) if (hand.get(index) == selected) return index;
        throw new AssertionError("Fixture card is not in hand");
    }

    private void assertSuccessfulPlay(Player actor, Card selected, int x, int y) {
        int index = handIndex(actor, selected);
        List<Card> expectedHand = new ArrayList<>(game.getHandCards(actor));
        expectedHand.remove(index);
        Player other = actor == player ? opponent : player;
        List<Card> untouchedHand = game.getHandCards(other);
        new PlayCardInteractor(game, actor, presenter).playCard(new PlayCardInputData(index, x, y));
        assertEquals(List.of(new PlayCardOutputData(index, x, y, selected.getName())), presenter.successes);
        assertTrue(presenter.failures.isEmpty());
        assertSame(selected, game.getBoard().getTile(x, y).getCharacterCard());
        assertEquals(expectedHand.size(), game.getHandCards(actor).size());
        for (int position = 0; position < expectedHand.size(); position++) {
            assertSame(expectedHand.get(position), game.getHandCards(actor).get(position));
        }
        assertEquals(untouchedHand, game.getHandCards(other));
        assertFalse(((CharacterCard) selected).hasMovedThisTurn());
        assertFalse(((CharacterCard) selected).hasCastThisTurn());
    }

    @Test
    void reconstructedPlayerCannotImpersonateCanonicalCurrentPlayer() {
        assertRejected(new Player(player.getName()), new PlayCardInputData(0, 0, 0),
                "Only the current player can play a card.");
    }

    @Test
    void opponentCannotPlayDuringCurrentPlayersTurn() {
        assertRejected(opponent, new PlayCardInputData(0, 0, 0),
                "Only the current player can play a card.");
    }

    @Test
    void changingTurnIsObservedOnTheNextRequest() {
        game.beginNextTurn();
        assertRejected(player, new PlayCardInputData(0, 0, 0),
                "Only the current player can play a card.");
    }

    @Test
    void indexInAnEmptyHandDoesNotSelectACardFromAnOpponentsHand() {
        Game empty = new Game(new ArrayList<>(List.of(player, opponent)));
        new PlayCardInteractor(empty, player, presenter).playCard(new PlayCardInputData(0, 0, 0));
        assertFailureOnly("The selected card is not in your hand.");
        assertTrue(empty.getHandCards(player).isEmpty());
        assertTrue(empty.getHandCards(opponent).isEmpty());
        assertTrue(empty.getBoard().getTile(0, 0).isEmpty());
    }

    @Test
    void noActivePlayerCannotAuthorizeAPlay() {
        Game empty = new Game(new ArrayList<>());
        new PlayCardInteractor(empty, player, presenter).playCard(new PlayCardInputData(0, 0, 0));
        assertFailureOnly("Only the current player can play a card.");
        assertTrue(empty.getBoard().getTile(0, 0).isEmpty());
    }

    @Test
    void defensivelyRejectsForeignOwnedCardEvenIfHandDataIsInconsistent() {
        Card foreign = game.getHandCards(opponent).getFirst();
        // Test the ownership guard without changing private collections or exposing a hand mutator.
        Game inconsistent = new Game(new ArrayList<>(List.of(player, opponent))) {
            @Override
            public synchronized List<Card> getHandCards(Player owner) { return List.of(foreign); }
        };
        new PlayCardInteractor(inconsistent, player, presenter).playCard(new PlayCardInputData(0, 0, 0));
        assertFailureOnly("You can only play your own card.");
        assertEquals(List.of(foreign), inconsistent.getHandCards(player));
        assertTrue(inconsistent.getBoard().getTile(0, 0).isEmpty());
    }

    private void assertRejected(Player actor, PlayCardInputData request, String reason) {
        List<Object> before = snapshot();
        new PlayCardInteractor(game, actor, presenter).playCard(request);
        assertFailureOnly(reason);
        assertEquals(before, snapshot());
    }

    private List<Object> snapshot() {
        List<Object> state = new ArrayList<>();
        state.add(game.getCurrentPlayer());
        state.add(game.isOrdinaryCardPlayAllowed());
        for (Player owner : List.of(player, opponent)) {
            List<Card> hand = game.getHandCards(owner);
            state.add(hand);
            for (Card card : hand) addCardState(state, card);
        }
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                var tile = game.getBoard().getTile(x, y);
                addCardState(state, tile.getCharacterCard());
                state.add(tile.getSorceryCard());
                state.add(tile.getSpells() == null ? null : List.copyOf(tile.getSpells()));
            }
        }
        return state;
    }

    private void addCardState(List<Object> state, Card card) {
        state.add(card);
        if (card instanceof CharacterCard character) {
            state.add(character.getHP());
            state.add(character.hasMovedThisTurn());
            state.add(character.hasCastThisTurn());
            state.add(character.hasBeenKnockedOut());
        }
    }

    private void assertFailureOnly(String reason) {
        assertEquals(List.of(reason), presenter.failures);
        assertTrue(presenter.successes.isEmpty());
    }

    private static class RecordingPresenter implements PlayCardOutputBoundary {
        private final List<String> failures = new ArrayList<>();
        private final List<PlayCardOutputData> successes = new ArrayList<>();

        @Override
        public void presentCardPlayed(PlayCardOutputData outputData) { successes.add(outputData); }

        @Override
        public void presentPlayFailure(String reason) { failures.add(reason); }
    }
}
