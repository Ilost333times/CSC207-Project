package usecase.castspell;

import entity.PendingCast;
import entity.Player;
import entity.board.Direction;
import entity.board.Tile;
import entity.card.CharacterCard;
import entity.card.SpellCard;

public class CastInteractor implements CastInputBoundary {
    private final CastGameDataAccess gameDataAccess;
    private final CastOutputBoundary outputBoundary;

    public CastInteractor(CastGameDataAccess gameDataAccess,
                          CastOutputBoundary outputBoundary) {
        this.gameDataAccess = gameDataAccess;
        this.outputBoundary = outputBoundary;
    }

    // The view/controller supplies an equipped spell and direction.
    // The use case owns turn, character eligibility, and pending-cast rules under the shared match lock.
    @Override
    public void execute(CastInputData inputData) {
        CastOutputData outputData = gameDataAccess.withGameLock(() -> prepareCast(inputData));
        outputBoundary.sendCastToOpponent(outputData);
    }

    private CastOutputData prepareCast(CastInputData inputData) {
        if (gameDataAccess.isGameOver()) {
            throw new IllegalStateException("The game has ended.");
        }
        int x = inputData.getX();
        int y = inputData.getY();
        int spellIndex = inputData.getSpellIndex();
        Direction direction = inputData.getDirection();

        Player currentPlayer = gameDataAccess.getCurrentPlayer();
        if (!currentPlayer.getName().equals(inputData.getPlayerName())) {
            throw new IllegalStateException("Only the current player can cast.");
        }
        if (gameDataAccess.getPendingCast() != null) {
            throw new IllegalStateException("A cast is awaiting resolution.");
        }

        Tile tile = gameDataAccess.getBoard().getTile(x, y);
        CharacterCard character = tile.getCharacterCard();
        if (character == null) {
            throw new IllegalStateException("There is no character on the selected tile.");
        }
        if (character.getOwner() != currentPlayer) {
            throw new IllegalStateException("The selected character does not belong to the current player.");
        }
        if (character.getHP() <= 0) {
            throw new IllegalStateException("A knocked-out character cannot cast.");
        }
        if (character.hasCastThisTurn()) {
            throw new IllegalStateException("This character has already cast this turn.");
        }
        SpellCard spell = tile.getSpells().get(spellIndex);

        PendingCast pendingCast = new PendingCast(
                currentPlayer,
                character,
                x,
                y,
                spell,
                direction
        );

        gameDataAccess.savePendingCast(pendingCast);
        character.recordCast();

        return new CastOutputData(
                currentPlayer.getName(),
                x,
                y,
                spellIndex,
                spell.getName(),
                direction
        );

    }
}
