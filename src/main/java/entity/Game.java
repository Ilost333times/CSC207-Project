package entity;

import entity.board.Board;
import entity.board.BoardPosition;
import entity.board.Direction;
import entity.board.IllegalMoveException;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import entity.card.SorceryCard;
import entity.deck.Deck;
import entity.deck.DeckFactory;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

public class Game {
    private Board board;
    private HashMap<Player, Deck> drawPiles;
    private HashMap<Player, Deck> discardPiles;
    private HashMap<Player, Deck> handPiles;
    private final ArrayList<Player> players;
    private int turn;
    private int maxTurn;
    private PendingCast pendingCast;
    private Player castResponder;
    private boolean ordinaryCardPlayAllowed = true;
    private boolean ordinaryCardPlayAllowedByPhase = true;
    private boolean finished;

    /// Initializes a new Game
    /// @param playerNames An ArrayList of the names of the players that will be playing this game
    public Game(ArrayList<Player> playerNames) {
        this(playerNames, DeckFactory::createDeck);
    }

    Game(ArrayList<Player> playerNames, Function<Player, Deck> deckFactory) {
        board = new Board();
        drawPiles = new HashMap<>();
        discardPiles = new HashMap<>();
        handPiles = new HashMap<>();

        this.players = new ArrayList<>(playerNames);

        turn = 0;
        maxTurn = playerNames.size();

        for (Player player : playerNames) {
            discardPiles.put(player, new Deck());
            handPiles.put(player, new Deck());

            // The only non-empty deck should be the draw pile deck
            drawPiles.put(player, deckFactory.apply(player));
        }
    }

    public synchronized void dealInitialHands(int cardsPerPlayer) {
        for (Player player : players) {
            Deck draw = drawPiles.get(player);
            Deck hand = handPiles.get(player);
            for (int i = 0; i < cardsPerPlayer && !draw.isEmpty(); i++) {
                hand.addCard(draw.drawCard());
            }
        }
    }

    public synchronized GameResult finish() {
        if (players.size() != 2 || players.get(0) == players.get(1)) {
            throw new IllegalStateException("Game result requires two distinct players.");
        }
        Player p1 = players.get(0);
        Player p2 = players.get(1);

        int p1Score = board.calculateScore(p1);
        int p2Score = board.calculateScore(p2);

        String winnerName;
        if (p1Score > p2Score) winnerName = p1.getName();
        else if (p2Score > p1Score) winnerName = p2.getName();
        else winnerName = null;

        return new GameResult(
                p1.getName(), p2.getName(),
                p1Score, p2Score,
                winnerName, LocalDateTime.now()
        );
    }

    /** TODO: Confirm the winning score with the team. */
    private static final int WIN_SCORE = 1000;

    public synchronized boolean isGameOver() {
        if (finished) {
            return true;
        }
        if (players.size() != 2) {
            return false;
        }
        int p1Score = board.calculateScore(players.get(0));
        int p2Score = board.calculateScore(players.get(1));
        return p1Score >= WIN_SCORE || p2Score >= WIN_SCORE;
    }
    public synchronized void markFinished() {
        finished = true;
    }
    /// Ends the current turn
    /// Ends the current turn: the current player draws one card, then
    /// beginNextTurn() resets the new player's character actions and advances turn.
    /// Win-condition checking is delegated to the EndTurnInteractor, which calls finish().
    public synchronized void endTurn() {
        if (finished) {
            throw new IllegalStateException("Game has already ended.");
        }
        if (pendingCast != null) {
            throw new IllegalStateException("Resolve the pending cast before ending the turn.");
        }
        Player current = getCurrentPlayer();
        if (current == null) {
            throw new IllegalStateException("There are no players in this game.");
        }
        Deck draw = drawPiles.get(current);
        Deck hand = handPiles.get(current);
        if (!draw.isEmpty()) {
            hand.addCard(draw.drawCard());
        }
        beginNextTurn();
    }
    public Board getBoard() { return board; }

    public synchronized List<Player> getPlayers() { return List.copyOf(players); }

    public synchronized List<Card> getHandCards(Player player) {
        return handFor(player).getCards();
    }

    /** Matches the Play Card lifecycle hook; pending casts temporarily block ordinary play. */
    public synchronized void setOrdinaryCardPlayAllowed(boolean allowed) {
        ordinaryCardPlayAllowedByPhase = allowed;
        ordinaryCardPlayAllowed = allowed && pendingCast == null;
    }

    /** Fixed world coordinates for two players: constructor player 0 starts at the bottom. */
    public synchronized int getStartingRow(Player player) {
        handFor(player);
        if (players.size() != 2 || players.getFirst() == players.getLast()) {
            throw new IllegalStateException("Character placement requires two distinct players.");
        }
        return player == players.getFirst() ? 5 : 0;
    }

    public synchronized boolean isOrdinaryCardPlayAllowed() { return ordinaryCardPlayAllowed; }

    public synchronized int getDrawCount(Player player) { return drawPiles.get(player).size(); }

    public synchronized List<Card> getDiscard(Player player) {
        return discardPiles.get(player).getCards();
    }

    /** Includes turn, hand membership, ownership, type, phase and geometry eligibility. */
    public synchronized Set<BoardPosition> getCharacterPlacementDestinations(Player player, Card card) {
        if (characterSelectionFailure(player, card) != null) {
            return Set.of();
        }
        int startingRow = getStartingRow(player);
        Set<BoardPosition> destinations = new HashSet<>();
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                if (board.isMovementDestinationEmpty(x, y)
                        && matchesCharacterPlacementGeometry(player, startingRow, x, y)) {
                    destinations.add(new BoardPosition(x, y));
                }
            }
        }
        return Set.copyOf(destinations);
    }

    /** Full Character Card authorization and transfer, serialized against other match mutations. */
    public synchronized void placeCharacterFromHand(Player player, Card card, int x, int y) {
        String failure = characterSelectionFailure(player, card);
        if (failure != null) {
            throw new IllegalMoveException(failure);
        }
        if (!board.isInBounds(x, y)) {
            throw new IllegalMoveException("Destination must be within the board.");
        }
        if (!board.isMovementDestinationEmpty(x, y)) {
            throw new IllegalMoveException("Target space is occupied.");
        }
        if (!matchesCharacterPlacementGeometry(player, getStartingRow(player), x, y)) {
            throw new IllegalMoveException("Place the character on your starting row or next to a friendly character.");
        }
        transferHandCardToBoard(player, card, x, y);
    }

    private String characterSelectionFailure(Player player, Card card) {
        String failure = handSelectionFailure(player, card);
        if (failure != null) {
            return failure;
        }
        if (!(card instanceof CharacterCard)) {
            return "Character placement requires a Character Card; Sorcery remains unsupported.";
        }
        if (isCardOnBoard(card)) {
            return "The selected card is already on the board.";
        }
        if (players.size() != 2 || players.getFirst() == players.getLast()) {
            return "Character placement requires two distinct players.";
        }
        return null;
    }

    /** Common authorization for selecting an actual hand instance, independent of card type. */
    private String handSelectionFailure(Player player, Card card) {
        if (isGameOver()) {
            return "The game has ended.";
        }
        if (player == null || getCurrentPlayer() != player) {
            return "Only the current player can play a card.";
        }
        if (!ordinaryCardPlayAllowed) {
            return "Ordinary card play is unavailable during spell response or resolution.";
        }
        if (card == null) {
            return "A card is required.";
        }
        if (card.getOwner() != player) {
            return "You can only play your own card.";
        }
        if (!handFor(player).containsCard(card)) {
            return "The selected card is not in your hand.";
        }
        return null;
    }

    /** Uses the same authorization and target rules as equipment execution. */
    public synchronized Set<BoardPosition> getSpellEquipmentDestinations(Player player, Card card) {
        if (spellSelectionFailure(player, card) != null) {
            return Set.of();
        }
        Set<BoardPosition> destinations = new HashSet<>();
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                if (spellTargetFailure(player, card, x, y) == null) {
                    destinations.add(new BoardPosition(x, y));
                }
            }
        }
        return Set.copyOf(destinations);
    }

    /**
     * Appends the canonical hand spell without consuming or resetting character actions.
     * KO/revival eligibility is temporarily withheld pending team confirmation, using the
     * existing KO-history marker to detect ambiguity rather than defining a permanent ban.
     */
    public synchronized void equipSpellFromHand(Player player, Card card, int x, int y) {
        String failure = spellSelectionFailure(player, card);
        if (failure == null) {
            failure = spellTargetFailure(player, card, x, y);
        }
        if (failure != null) {
            throw new IllegalMoveException(failure);
        }
        transferHandCardToBoard(player, card, x, y);
    }

    private String spellSelectionFailure(Player player, Card card) {
        String failure = handSelectionFailure(player, card);
        if (failure != null) {
            return failure;
        }
        if (!(card instanceof SpellCard)) {
            return "Spell equipment requires a Spell Card.";
        }
        if (isCardOnBoard(card)) {
            return "The selected card is already on the board.";
        }
        return null;
    }

    private String spellTargetFailure(Player player, Card card, int x, int y) {
        if (!board.isInBounds(x, y)) {
            return "Destination must be within the board.";
        }
        CharacterCard target = board.getTile(x, y).getCharacterCard();
        if (target == null) {
            return "A spell must target a character.";
        }
        if (target.getOwner() != player) {
            return "You can only equip spells to your own character.";
        }
        if (target.getHP() <= 0 || target.hasBeenKnockedOut()) {
            return "Spell equipment for KO'd or revived characters awaits rule confirmation.";
        }
        var spells = board.getTile(x, y).getSpells();
        if (spells != null && spells.stream().anyMatch(spell -> spell != null
                && Objects.equals(spell.getName(), card.getName()))) {
            return "This character already has a spell named " + card.getName() + ".";
        }
        return null;
    }

    private boolean matchesCharacterPlacementGeometry(Player player, int startingRow, int x, int y) {
        if (y == startingRow) {
            return true;
        }
        int[][] neighbors = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] step : neighbors) {
            int neighborX = x + step[0];
            int neighborY = y + step[1];
            if (board.isInBounds(neighborX, neighborY)) {
                CharacterCard neighbor = board.getTile(neighborX, neighborY).getCharacterCard();
                if (neighbor != null && neighbor.getOwner() == player) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Atomic transfer primitive, not gameplay authorization. Callers must validate the agreed
     * placement/phase rules under this Game's lock before using it. Board.playCard retains
     * its existing behavior; no costs, placement zones or reaction timing are introduced.
     * A rejected placement leaves the hand intact. Cards are never recreated by name.
     */
    public synchronized void transferHandCardToBoard(Player player, Card card, int x, int y) {
        Deck hand = handFor(player);
        if (player != getCurrentPlayer()) {
            throw new IllegalMoveException("Only the current player can play a card.");
        }
        if (!ordinaryCardPlayAllowed) {
            throw new IllegalMoveException("Ordinary card play is unavailable during spell response or resolution.");
        }
        if (card == null) {
            throw new IllegalArgumentException("A card is required.");
        }
        if (card.getOwner() != player) {
            throw new IllegalMoveException("You can only play your own card.");
        }
        if (!hand.containsCard(card)) {
            throw new IllegalMoveException("The selected card is not in your hand.");
        }
        if (!board.isInBounds(x, y)) {
            throw new IllegalMoveException("Destination must be within the board.");
        }
        if (isCardOnBoard(card)) {
            throw new IllegalMoveException("The selected card is already on the board.");
        }
        List<Card> originalHand = hand.getCards();
        var destination = board.getTile(x, y);
        var originalCharacter = destination.getCharacterCard();
        var originalSorcery = destination.getSorceryCard();
        var originalSpells = destination.getSpells();
        var originalSpellContents = originalSpells == null ? null : new ArrayList<>(originalSpells);
        try {
            board.playCard(x, y, card);
            if (!hand.removeCard(card)) {
                throw new IllegalStateException("The selected card could not be removed from the hand.");
            }
        } catch (RuntimeException failure) {
            // Synchronization prevents interleaving, not partial mutations: recover both sides.
            destination.setCharacterCard(originalCharacter);
            destination.setSorceryCard(originalSorcery);
            if (originalSpells != null) {
                originalSpells.clear();
                originalSpells.addAll(originalSpellContents);
            }
            destination.setSpells(originalSpells);
            while (!hand.isEmpty()) {
                hand.drawCard();
            }
            originalHand.forEach(hand::addCard);
            throw failure;
        }
    }

    private boolean isCardOnBoard(Card card) {
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                var tile = board.getTile(x, y);
                if (tile.getCharacterCard() == card || tile.getSorceryCard() == card
                        || tile.getSpells() != null && tile.getSpells().stream().anyMatch(spell -> spell == card)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Deck handFor(Player player) {
        if (player == null || players.stream().noneMatch(existing -> existing == player)) {
            throw new IllegalArgumentException("Player does not belong to this game.");
        }
        return handPiles.get(player);
    }

    public synchronized Player getCurrentPlayer() {
        return players.isEmpty() ? null : players.get(turn);
    }

    /**
     * Turn lifecycle hook for End Turn to call after its other work succeeds.
     * Does not draw cards, check wins, or implement the End Turn use case.
     * Match actions, including future casts, must synchronize on this Game.
     */
    public synchronized void beginNextTurn() {
        if (players.isEmpty()) {
            throw new IllegalStateException("There are no players in this game.");
        }
        turn = (turn + 1) % maxTurn;
        Player owner = getCurrentPlayer();
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                resetOwnedCharacter(board.getTile(x, y).getCharacterCard(), owner);
            }
        }
        // Include off-board cards so replaying one cannot retain stale action flags.
        for (HashMap<Player, Deck> piles : List.of(drawPiles, handPiles, discardPiles)) {
            for (Deck pile : piles.values()) {
                for (Card card : pile.getCards()) {
                    resetOwnedCharacter(card, owner);
                }
            }
        }
    }

    private void resetOwnedCharacter(Card card, Player owner) {
        if (card instanceof CharacterCard character && character.getOwner() == owner) {
            character.resetTurnActions();
        }
    }

    public synchronized PendingCast getPendingCast() {
        return pendingCast;
    }

    public synchronized void setPendingCast(PendingCast pendingCast) {
        this.pendingCast = pendingCast;
        castResponder = pendingCast == null ? null : otherPlayer(pendingCast.getPlayer());
        ordinaryCardPlayAllowed = pendingCast == null && ordinaryCardPlayAllowedByPhase;
        if (pendingCast != null) {
            for (int y = 0; y < 6; y++) {
                for (int x = 0; x < 6; x++) {
                    var mirror = board.getTile(x, y).getSorceryCard();
                    if (mirror != null && mirror.getFacing() != null) {
                        pendingCast.addReaction(mirror, new BoardPosition(x, y), mirror.getFacing(), null);
                    }
                }
            }
        }
    }

    public synchronized Player getCastResponder() {
        return castResponder;
    }

    public synchronized void playCastResponse(int handIndex, int x, int y, Direction facing, Integer target) {
        Deck hand = handFor(castResponder);
        SorceryCard card = (SorceryCard) hand.getCards().get(handIndex);
        BoardPosition position = null;
        if (card.getName().equals("Mirror")) {
            board.playCard(x, y, card);
            card.face(facing);
            position = new BoardPosition(x, y);
        }
        pendingCast.addReaction(card, position, facing, target);
        hand.removeCard(card);
        castResponder = otherPlayer(castResponder);
    }

    public synchronized void finishCast() {
        for (var reaction : pendingCast.reactions()) {
            if (reaction.tile() == null) discardPiles.get(reaction.card().getOwner()).addCard(reaction.card());
        }
        clearPendingCast();
    }

    private Player otherPlayer(Player player) {
        return players.getFirst() == player ? players.getLast() : players.getFirst();
    }

    /** Returns whether a character was present and took damage. */
    public synchronized boolean damageCharacterAt(BoardPosition position, int damage) {
        var tile = board.getTile(position.x(), position.y());
        var character = tile.getCharacterCard();
        if (character == null) return false;
        character.takeDamage(damage);
        if (character.getHP() == 0) {
            discardPiles.get(character.getOwner()).addCard(character);
            if (tile.getSpells() != null) {
                for (SpellCard spell : tile.getSpells()) discardPiles.get(spell.getOwner()).addCard(spell);
            }
            tile.clearTile();
        }
        return true;
    }

    public synchronized void clearPendingCast() {
        setPendingCast(null);
    }
}
