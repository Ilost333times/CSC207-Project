package entity;

import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import entity.deck.Deck;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ValueSource;
import usecase.playcard.PlayCardInputData;
import usecase.playcard.PlayCardInteractor;
import usecase.playcard.PlayCardOutputBoundary;
import usecase.playcard.PlayCardOutputData;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class GameTransferRecoveryTest {
    @ParameterizedTest
    @MethodSource("failureModes")
    void failedRemovalRestoresHandOrderAndOriginalTileIncludingSpellListIdentity(String cardType, String mode)
            throws Exception {
        Player player = new Player("Player 1");
        Player opponent = new Player("Player 2");
        Game game = TestGames.withFixedDeck(player, opponent);
        game.dealInitialHands(36);
        List<Card> originalHand = game.getHandCards(player);
        List<Card> opponentHand = game.getHandCards(opponent);
        Card selected = originalHand.stream().filter(card -> cardType.equals("character")
                ? card instanceof CharacterCard : card instanceof SpellCard && card.getName().equals("Fireball"))
                .findFirst().orElseThrow();
        var destination = game.getBoard().getTile(0, 5);
        CharacterCard originalCharacter = !cardType.equals("character")
                ? new CharacterCard(player, "Kia", 200, 3) : null;
        destination.setCharacterCard(originalCharacter);
        var originalSpells = new ArrayList<SpellCard>();
        if (originalCharacter != null) {
            originalSpells.add(new SpellCard(player, "Magic Missiles"));
            originalCharacter.recordMove();
            originalCharacter.recordCast();
        }
        destination.setSpells(originalSpells);
        List<SpellCard> spellContents = List.copyOf(originalSpells);
        AtomicBoolean observedPlacement = new AtomicBoolean();
        Deck faulty = new Deck() {
            @Override
            public boolean removeCard(Card card) {
                observedPlacement.set(destination.getCharacterCard() == selected
                        || destination.getSpells().stream().anyMatch(spell -> spell == selected));
                if (mode.equals("false-before")) return false;
                if (mode.equals("throw-before")) throw new IllegalStateException("Injected removal failure.");
                assertTrue(super.removeCard(card));
                if (mode.equals("partial-hand")) drawCard();
                if (mode.equals("false-after")) return false;
                throw new IllegalStateException("Injected removal failure.");
            }
        };
        originalHand.forEach(faulty::addCard);
        replaceHandForFailureInjection(game, player, faulty);

        assertThrows(IllegalStateException.class, () -> {
            if (cardType.equals("equipment")) game.equipSpellFromHand(player, selected, 0, 5);
            else game.transferHandCardToBoard(player, selected, 0, 5);
        });

        assertTrue(observedPlacement.get(), "The fault must happen after board placement");
        assertEquals(originalHand.size(), game.getHandCards(player).size());
        for (int index = 0; index < originalHand.size(); index++) {
            assertSame(originalHand.get(index), game.getHandCards(player).get(index));
        }
        assertEquals(opponentHand, game.getHandCards(opponent));
        assertSame(originalCharacter, destination.getCharacterCard());
        assertSame(originalSpells, destination.getSpells());
        assertEquals(spellContents, originalSpells);
        assertNull(destination.getSorceryCard());
        if (originalCharacter != null) {
            assertEquals(200, originalCharacter.getHP());
            assertTrue(originalCharacter.hasMovedThisTurn());
            assertTrue(originalCharacter.hasCastThisTurn());
        }
        if (selected instanceof CharacterCard character) {
            assertFalse(character.hasMovedThisTurn());
            assertFalse(character.hasCastThisTurn());
        }
    }

    static Stream<Arguments> failureModes() {
        return Stream.of("character", "spell", "equipment").flatMap(type ->
                Stream.of("false-before", "throw-before", "false-after", "throw-after", "partial-hand")
                        .map(mode -> Arguments.of(type, mode)));
    }

    @ParameterizedTest
    @MethodSource("interactorFailures")
    void interactorReportsOneFailureAfterPartialRemovalAndRestoresState(String type, boolean hasMessage) throws Exception {
        Player player = new Player("Player 1");
        Game game = TestGames.withFixedDeck(player, new Player("Player 2"));
        game.dealInitialHands(36);
        List<Card> originalHand = game.getHandCards(player);
        Card selected = originalHand.stream().filter(card -> type.equals("character")
                ? card instanceof CharacterCard : card instanceof SpellCard && card.getName().equals("Fireball"))
                .findFirst().orElseThrow();
        CharacterCard target = null;
        if (type.equals("spell")) {
            target = new CharacterCard(player, "Aki", 200, 3);
            target.recordCast();
            game.getBoard().playCard(0, 5, target);
            game.getBoard().playCard(0, 5, new SpellCard(player, "Magic Missiles"));
        }
        var originalSpells = game.getBoard().getTile(0, 5).getSpells();
        var originalSpellContents = originalSpells == null ? null : List.copyOf(originalSpells);
        Deck faulty = new Deck() {
            @Override
            public boolean removeCard(Card card) {
                assertTrue(super.removeCard(card));
                throw hasMessage ? new IllegalStateException("Injected removal failure.") : new IllegalStateException();
            }
        };
        originalHand.forEach(faulty::addCard);
        replaceHandForFailureInjection(game, player, faulty);
        List<String> failures = new ArrayList<>();
        List<PlayCardOutputData> successes = new ArrayList<>();
        PlayCardOutputBoundary presenter = new PlayCardOutputBoundary() {
            @Override
            public void presentCardPlayed(PlayCardOutputData outputData) { successes.add(outputData); }

            @Override
            public void presentPlayFailure(String reason) { failures.add(reason); }
        };

        new PlayCardInteractor(game, player, presenter)
                .playCard(new PlayCardInputData(originalHand.indexOf(selected), 0, 5));

        assertEquals(List.of(hasMessage ? "Injected removal failure." : "The card could not be played."), failures);
        assertTrue(successes.isEmpty());
        assertEquals(originalHand, game.getHandCards(player));
        var tile = game.getBoard().getTile(0, 5);
        assertSame(target, tile.getCharacterCard());
        assertSame(originalSpells, tile.getSpells());
        assertEquals(originalSpellContents, tile.getSpells());
        if (target != null) {
            assertTrue(target.hasCastThisTurn());
            assertFalse(target.hasMovedThisTurn());
        }
    }

    static Stream<Arguments> interactorFailures() {
        return Stream.of("character", "spell").flatMap(type -> Stream.of(true, false).map(message -> Arguments.of(type, message)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"character", "spell"})
    void concurrentRequestsForOneCanonicalCardCanOnlyTransferItOnce(String type) throws Exception {
        Player player = new Player("Player 1");
        Game game = TestGames.withFixedDeck(player, new Player("Player 2"));
        game.dealInitialHands(36);
        List<Card> before = game.getHandCards(player);
        Card selected = before.stream().filter(card -> type.equals("character")
                ? card instanceof CharacterCard : card instanceof SpellCard && card.getName().equals("Fireball"))
                .findFirst().orElseThrow();
        if (type.equals("spell")) {
            for (int x = 0; x < 2; x++) game.getBoard().playCard(x, 5, new CharacterCard(player, "Aki", 200, 3));
        }
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var requests = java.util.stream.IntStream.range(0, 2).mapToObj(x -> executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                try {
                    if (type.equals("spell")) game.equipSpellFromHand(player, selected, x, 5);
                    else game.placeCharacterFromHand(player, selected, x, 5);
                    return true;
                } catch (entity.board.IllegalMoveException rejected) {
                    assertEquals("The selected card is not in your hand.", rejected.getMessage());
                    return false;
                }
            })).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int successes = 0;
            for (var request : requests) if (request.get(5, TimeUnit.SECONDS)) successes++;
            assertEquals(1, successes);
        }
        int placements = 0;
        for (int x = 0; x < 2; x++) {
            var tile = game.getBoard().getTile(x, 5);
            if (tile.getCharacterCard() == selected || tile.getSpells() != null && tile.getSpells().contains(selected)) placements++;
        }
        assertEquals(1, placements);
        List<Card> expected = before.stream().filter(card -> card != selected).toList();
        assertEquals(expected.size(), game.getHandCards(player).size());
        for (int index = 0; index < expected.size(); index++) {
            assertSame(expected.get(index), game.getHandCards(player).get(index));
        }
    }

    /** Documents the existing index-only contract; this is not a network replay guarantee. */
    @Test
    void unversionedHandIndexResolvesTheCurrentCardAndCannotIdentifyAnOldSelection() throws Exception {
        Player player = new Player("Player 1");
        Game game = TestGames.withFixedDeck(player, new Player("Player 2"));
        game.dealInitialHands(36);
        var original = game.getHandCards(player);
        Card character = original.stream().filter(CharacterCard.class::isInstance).findFirst().orElseThrow();
        Card spell = original.stream().filter(SpellCard.class::isInstance).findFirst().orElseThrow();
        Deck orderedHand = new Deck();
        orderedHand.addCard(character);
        orderedHand.addCard(spell);
        replaceHandForFailureInjection(game, player, orderedHand);
        List<PlayCardOutputData> successes = new ArrayList<>();
        PlayCardInteractor interactor = new PlayCardInteractor(game, player, new PlayCardOutputBoundary() {
            @Override
            public void presentCardPlayed(PlayCardOutputData data) { successes.add(data); }
            @Override
            public void presentPlayFailure(String reason) { fail(reason); }
        });
        PlayCardInputData request = new PlayCardInputData(0, 0, 5);

        interactor.playCard(request);
        assertEquals(List.of(spell), game.getHandCards(player));
        interactor.playCard(request);

        assertEquals(2, successes.size(), "Separate index-only calls resolve against the current hand");
        assertSame(character, game.getBoard().getTile(0, 5).getCharacterCard());
        assertEquals(List.of(spell), game.getBoard().getTile(0, 5).getSpells());
        assertTrue(game.getHandCards(player).isEmpty());
    }

    /** Test-only fault injection; no mutable-hand setter or storage seam is added to production. */
    @SuppressWarnings("unchecked")
    private static void replaceHandForFailureInjection(Game game, Player player, Deck replacement) throws Exception {
        Field field = Game.class.getDeclaredField("handPiles");
        field.setAccessible(true);
        ((Map<Player, Deck>) field.get(game)).put(player, replacement);
    }
}
