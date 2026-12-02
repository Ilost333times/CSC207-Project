package entity;

import entity.board.IllegalMoveException;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SorceryCard;
import entity.card.SpellCard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GameSpellEquipmentFoundationTest {
    private static final String PENDING_RULES = "Spell equipment for KO'd or revived characters awaits rule confirmation.";
    private final Player player = new Player("Local");
    private final Player opponent = new Player("Opponent");
    private final Game game = TestGames.withFixedDeck(player, opponent);
    private final CharacterCard target = new CharacterCard(player, "Aki", 200, 3);
    private SpellCard selected;

    @BeforeEach
    void prepareCanonicalHandAndExistingEquipment() {
        game.dealInitialHands(36);
        selected = spellInHand(player);
        game.getBoard().playCard(1, 3, target);
        game.getBoard().playCard(1, 3, new SpellCard(player, "Magic Missiles"));
        game.getBoard().playCard(4, 2, new CharacterCard(opponent, "Kia", 200, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nullPlayer", "outsider", "wrongTurn", "nullCard", "foreignCard", "missingInstance",
            "wrongType", "closedPhase", "xLow", "xHigh", "yLow", "yHigh", "empty", "opponent",
            "sorceryOnly", "spellsOnly", "alreadyEquipped", "foreignTargetSameName"})
    void checksConfirmedRequirementsAndPreservesAllStateAfterRejection(String scenario) {
        Player actor = player;
        Card card = selected;
        int x = 1;
        int y = 3;
        String reason;
        switch (scenario) {
            case "nullPlayer" -> { actor = null; reason = "Only the current player can play a card."; }
            case "outsider" -> { actor = new Player(player.getName()); reason = "Only the current player can play a card."; }
            case "wrongTurn" -> { actor = opponent; card = spellInHand(opponent); reason = "Only the current player can play a card."; }
            case "nullCard" -> { card = null; reason = "A card is required."; }
            case "foreignCard" -> { card = spellInHand(opponent); reason = "You can only play your own card."; }
            case "missingInstance" -> { card = new SpellCard(player, selected.getName()); reason = "The selected card is not in your hand."; }
            case "wrongType" -> {
                card = game.getHandCards(player).stream().filter(CharacterCard.class::isInstance).findFirst().orElseThrow();
                reason = "Spell equipment requires a Spell Card.";
            }
            case "closedPhase" -> {
                game.setOrdinaryCardPlayAllowed(false);
                reason = "Ordinary card play is unavailable during spell response or resolution.";
            }
            case "xLow" -> { x = -1; reason = "Destination must be within the board."; }
            case "xHigh" -> { x = 6; reason = "Destination must be within the board."; }
            case "yLow" -> { y = -1; reason = "Destination must be within the board."; }
            case "yHigh" -> { y = 6; reason = "Destination must be within the board."; }
            case "empty" -> { x = 5; y = 5; reason = "A spell must target a character."; }
            case "opponent" -> { x = 4; y = 2; reason = "You can only equip spells to your own character."; }
            case "sorceryOnly" -> {
                x = 5; y = 5;
                game.getBoard().playCard(x, y, new SorceryCard(player, "Mirror", true));
                reason = "A spell must target a character.";
            }
            case "spellsOnly" -> {
                x = 5; y = 5;
                game.getBoard().getTile(x, y).addSpell(new SpellCard(player, "Magic Missiles"));
                reason = "A spell must target a character.";
            }
            case "alreadyEquipped" -> {
                game.getBoard().getTile(1, 3).addSpell(selected);
                reason = "The selected card is already on the board.";
            }
            case "foreignTargetSameName" -> {
                game.getBoard().getTile(1, 3).setCharacterCard(new CharacterCard(new Player(player.getName()), "Aki", 200, 3));
                reason = "You can only equip spells to your own character.";
            }
            default -> throw new AssertionError(scenario);
        }
        Player requestedActor = actor;
        Card requestedCard = card;
        int requestedX = x;
        int requestedY = y;
        assertRejectedWithoutMutation(() -> game.equipSpellFromHand(requestedActor, requestedCard, requestedX, requestedY), reason);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fresh", "moved", "cast", "movedAndCast", "mixedSorcery", "injured"})
    void equipmentSucceedsWithoutConsumingOrResettingActions(String state) {
        switch (state) {
            case "moved" -> target.recordMove();
            case "cast" -> target.recordCast();
            case "movedAndCast" -> { target.recordMove(); target.recordCast(); }
            case "injured" -> target.takeDamage(50);
            case "mixedSorcery" -> game.getBoard().getTile(1, 3).setSorceryCard(new SorceryCard(player, "Mirror", true));
            case "fresh" -> { }
            default -> throw new AssertionError(state);
        }
        boolean moved = target.hasMovedThisTurn();
        boolean cast = target.hasCastThisTurn();
        int hp = target.getHP();
        var tile = game.getBoard().getTile(1, 3);
        var originalSpells = tile.getSpells();
        SpellCard existing = originalSpells.getFirst();
        var sorcery = tile.getSorceryCard();

        game.equipSpellFromHand(player, selected, 1, 3);

        assertEquals(35, game.getHandCards(player).size());
        assertTrue(game.getHandCards(player).stream().noneMatch(card -> card == selected));
        assertSame(originalSpells, tile.getSpells());
        assertEquals(List.of(existing, selected), tile.getSpells());
        assertSame(target, tile.getCharacterCard());
        assertSame(sorcery, tile.getSorceryCard());
        assertEquals(hp, target.getHP());
        assertEquals(moved, target.hasMovedThisTurn());
        assertEquals(cast, target.hasCastThisTurn());
    }

    @ParameterizedTest
    @ValueSource(strings = {"KO", "revived", "healed"})
    void ambiguousKoHistoryIsTemporarilyRejectedWithoutClearingHistoryOrActions(String state) {
        target.recordMove();
        target.recordCast();
        target.takeDamage(200);
        if (state.equals("revived")) target.revive();
        if (state.equals("healed")) target.takeDamage(-50);
        assertTrue(game.getSpellEquipmentDestinations(player, selected).isEmpty());
        assertRejectedWithoutMutation(() -> game.equipSpellFromHand(player, selected, 1, 3), PENDING_RULES);
    }

    @Test
    void secondPlayerCanEquipDuringTheirOwnTurn() {
        game.beginNextTurn();
        SpellCard ownSpell = spellInHand(opponent);
        game.equipSpellFromHand(opponent, ownSpell, 4, 2);
        assertSame(ownSpell, game.getBoard().getTile(4, 2).getSpells().getFirst());
        assertEquals(35, game.getHandCards(opponent).size());
        assertEquals(36, game.getHandCards(player).size());
    }

    @Test
    void duplicateNamesAreRejectedEvenForDifferentInstancesAndDifferentStats() {
        SpellCard equipped = new SpellCard(player, "Fireball");
        equipped.setDamage(999);
        game.getBoard().getTile(1, 3).addSpell(equipped);
        List<Card> sameName = game.getHandCards(player).stream().filter(card -> card.getName().equals("Fireball")).toList();
        assertNotSame(sameName.get(0), sameName.get(1));
        for (Card card : sameName.subList(0, 2)) {
            assertNotSame(equipped, card);
            assertRejectedWithoutMutation(() -> game.equipSpellFromHand(player, card, 1, 3),
                    "This character already has a spell named Fireball.");
        }
    }

    @Test
    void differentSpellTypesCanBeEquippedWithoutAnArbitraryEquipmentCap() {
        var tile = game.getBoard().getTile(1, 3);
        // Synthetic existing types test the absence of a cap without extending production factories.
        for (int index = 0; index < 20; index++) tile.addSpell(new SpellCard(player, "Fixture spell " + index));
        var expected = new ArrayList<>(tile.getSpells());
        game.equipSpellFromHand(player, selected, 1, 3);
        expected.add(selected);
        assertEquals(expected, tile.getSpells());
        assertEquals(22, tile.getSpells().size());
    }

    /** Mechanical transfer regression only: this primitive is not gameplay authorization. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void existingTransferPrimitiveAppendsExactInstanceAndPreservesHandAndSpellOrder(boolean existingEquipment) {
        var tile = game.getBoard().getTile(1, 3);
        // No duplicate-rule decision: the fixture has at most one different, existing spell.
        tile.setSpells(existingEquipment ? new ArrayList<>(List.of(new SpellCard(player, "Magic Missiles"))) : null);
        List<SpellCard> oldSpells = tile.getSpells();
        List<SpellCard> expectedSpells = oldSpells == null ? new ArrayList<>() : new ArrayList<>(oldSpells);
        List<Card> before = game.getHandCards(player);
        List<Card> duplicates = before.stream().filter(card -> card.getName().equals("Fireball")).toList();
        Card chosen = duplicates.get(1);
        List<Card> expectedHand = new ArrayList<>(before);
        int chosenIndex = -1;
        for (int index = 0; index < expectedHand.size(); index++) if (expectedHand.get(index) == chosen) chosenIndex = index;
        assertTrue(chosenIndex >= 0);
        expectedHand.remove(chosenIndex);
        var opponentHand = game.getHandCards(opponent);
        expectedSpells.add((SpellCard) chosen);

        game.transferHandCardToBoard(player, chosen, 1, 3);

        assertSame(target, tile.getCharacterCard());
        if (existingEquipment) assertSame(oldSpells, tile.getSpells());
        assertEquals(expectedSpells.size(), tile.getSpells().size());
        for (int index = 0; index < expectedSpells.size(); index++) assertSame(expectedSpells.get(index), tile.getSpells().get(index));
        List<Card> after = game.getHandCards(player);
        assertEquals(expectedHand.size(), after.size());
        for (int index = 0; index < expectedHand.size(); index++) assertSame(expectedHand.get(index), after.get(index));
        assertTrue(after.stream().noneMatch(card -> card == chosen));
        assertTrue(after.stream().anyMatch(card -> card == duplicates.get(0)));
        assertEquals(opponentHand, game.getHandCards(opponent));
        assertRejectedWithoutMutation(() -> game.transferHandCardToBoard(player, chosen, 1, 3),
                "The selected card is not in your hand.");
    }

    private SpellCard spellInHand(Player owner) {
        return (SpellCard) game.getHandCards(owner).stream().filter(card -> card instanceof SpellCard
                && card.getName().equals("Fireball")).findFirst().orElseThrow();
    }

    private void assertRejectedWithoutMutation(Runnable operation, String reason) {
        var before = snapshot();
        List<Object> spellLists = new ArrayList<>();
        for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) spellLists.add(game.getBoard().getTile(x, y).getSpells());
        var rejected = assertThrows(IllegalMoveException.class, operation::run);
        assertEquals(reason, rejected.getMessage());
        assertEquals(before, snapshot());
        int index = 0;
        for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) assertSame(spellLists.get(index++), game.getBoard().getTile(x, y).getSpells());
    }

    private List<Object> snapshot() {
        List<Object> result = new ArrayList<>();
        result.add(game.getCurrentPlayer());
        result.add(game.isOrdinaryCardPlayAllowed());
        result.add(game.getHandCards(player));
        result.add(game.getHandCards(opponent));
        for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) {
            var tile = game.getBoard().getTile(x, y);
            var character = tile.getCharacterCard();
            result.add(character);
            if (character != null) {
                result.add(character.getHP());
                result.add(character.hasMovedThisTurn());
                result.add(character.hasCastThisTurn());
                result.add(character.hasBeenKnockedOut());
            }
            result.add(tile.getSorceryCard());
            result.add(tile.getSpells() == null ? null : List.copyOf(tile.getSpells()));
        }
        return result;
    }
}
