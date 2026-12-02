package entity;

import entity.card.CardFactory;
import entity.card.CharacterCardFactory;
import entity.card.SorceryCardFactory;
import entity.card.SpellCardFactory;
import entity.deck.Deck;

import java.util.ArrayList;
import java.util.List;

public final class TestGames {
    private TestGames() {
    }

    public static Game withFixedDeck(Player... players) {
        return new Game(new ArrayList<>(List.of(players)), TestGames::createDeck);
    }

    // A full 36-card deal includes distinct copies of the cards used in placement and equipment tests.
    private static Deck createDeck(Player owner) {
        Deck deck = new Deck();
        CharacterCardFactory characters = new CharacterCardFactory();
        SpellCardFactory spells = new SpellCardFactory();
        SorceryCardFactory sorceries = new SorceryCardFactory();

        addCopies(deck, characters, owner, "Aki", 6);
        addCopies(deck, characters, owner, "Kia", 6);
        addCopies(deck, spells, owner, "Magic Missiles", 8);
        addCopies(deck, spells, owner, "Fireball", 8);
        addCopies(deck, sorceries, owner, "Mirror", 4);
        addCopies(deck, sorceries, owner, "Redirect", 4);
        return deck;
    }

    private static void addCopies(Deck deck, CardFactory factory, Player owner, String name, int count) {
        for (int i = 0; i < count; i++) {
            deck.addCard(factory.create(owner, name));
        }
    }
}
