package usecase.playcard;

import entity.Game;
import entity.Player;
import entity.card.Card;
import entity.card.SpellCard;
import entity.board.BoardPosition;
import entity.board.IllegalMoveException;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Character placement and spell equipment for a canonically bound local/session player. */
public class PlayCardInteractor implements PlayCardInputBoundary {
    private final Game game;
    private final Player actingPlayer;
    private final PlayCardOutputBoundary presenter;

    public PlayCardInteractor(Game game, Player actingPlayer, PlayCardOutputBoundary presenter) {
        this.game = Objects.requireNonNull(game);
        this.actingPlayer = Objects.requireNonNull(actingPlayer);
        this.presenter = Objects.requireNonNull(presenter);
    }

    @Override
    public void playCard(PlayCardInputData inputData) {
        String failure = null;
        PlayCardOutputData outputData = null;
        synchronized (game) {
            try {
                Card card = selectCard(inputData);
                if (card instanceof SpellCard) {
                    game.equipSpellFromHand(actingPlayer, card, inputData.destinationX(), inputData.destinationY());
                } else {
                    game.placeCharacterFromHand(actingPlayer, card, inputData.destinationX(), inputData.destinationY());
                }
                outputData = new PlayCardOutputData(inputData.handIndex(), inputData.destinationX(),
                        inputData.destinationY(), card.getName(), card instanceof SpellCard);
            } catch (IllegalMoveException | IllegalArgumentException | IllegalStateException rejected) {
                failure = rejected.getMessage() == null || rejected.getMessage().isBlank()
                        ? "The card could not be played." : rejected.getMessage();
            }
        }
        if (outputData != null) {
            presenter.presentCardPlayed(outputData);
        } else {
            presenter.presentPlayFailure(failure);
        }
    }

    @Override
    public Set<BoardPosition> getValidDestinations(int handIndex) {
        synchronized (game) {
            if (game.getCurrentPlayer() != actingPlayer) {
                return Set.of();
            }
            List<Card> hand = game.getHandCards(actingPlayer);
            if (handIndex < 0 || handIndex >= hand.size()) {
                return Set.of();
            }
            Card card = hand.get(handIndex);
            return card instanceof SpellCard ? game.getSpellEquipmentDestinations(actingPlayer, card)
                    : game.getCharacterPlacementDestinations(actingPlayer, card);
        }
    }

    private Card selectCard(PlayCardInputData inputData) {
        if (inputData == null) {
            throw new IllegalMoveException("A play request is required.");
        }
        if (!game.getBoard().isInBounds(inputData.destinationX(), inputData.destinationY())) {
            throw new IllegalMoveException("Destination must be within the board.");
        }
        if (game.getCurrentPlayer() != actingPlayer) {
            throw new IllegalMoveException("Only the current player can play a card.");
        }
        List<Card> hand = game.getHandCards(actingPlayer);
        if (inputData.handIndex() < 0 || inputData.handIndex() >= hand.size()) {
            throw new IllegalMoveException("The selected card is not in your hand.");
        }
        return hand.get(inputData.handIndex());
    }
}
