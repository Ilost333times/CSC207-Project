package adapters.presenter;

import entity.Game;
import entity.GameResult;
import entity.Player;
import entity.SavedGameResult;
import entity.card.Card;
import entity.card.CharacterCard;
import entity.card.SpellCard;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.GameViewModel.CardViewData;
import adapters.viewmodel.GameViewModel.CardType;
import adapters.viewmodel.GameViewModel.TileViewData;
import adapters.viewmodel.ViewState;
import usecase.confirmmove.ConfirmMoveOutputBoundary;
import usecase.confirmmove.ConfirmMoveOutputData;
import usecase.endgame.EndGameOutputBoundary;
import usecase.playcard.PlayCardOutputBoundary;
import usecase.playcard.PlayCardOutputData;
import usecase.hostgame.HostGameOutputBoundary;
import usecase.joingame.JoinGameOutputBoundary;
import usecase.loadgame.LoadGameOutputBoundary;
import usecase.savegame.SaveGameOutputBoundary;
import usecase.startgame.StartGameOutputBoundary;
import usecase.endturn.EndTurnOutputBoundary;
import java.util.function.Consumer;

import java.util.ArrayList;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Objects;


public class GamePresenter implements StartGameOutputBoundary, SaveGameOutputBoundary, LoadGameOutputBoundary,
        ConfirmMoveOutputBoundary, PlayCardOutputBoundary, EndGameOutputBoundary,
        HostGameOutputBoundary, JoinGameOutputBoundary, EndTurnOutputBoundary {

    private Game currentGame;
    private SavedGameResult lastLoadedResult;
    private Runnable onGameChanged;
    private final ViewState<GameViewModel> gameState;
    private final Player localPlayer;
    private final IdentityHashMap<Card, Long> cardIds = new IdentityHashMap<>();
    private long nextCardId = 1;

    public GamePresenter() {
        gameState = null;
        localPlayer = null;
    }

    public GamePresenter(ViewState<GameViewModel> gameState, Player localPlayer) {
        this.gameState = Objects.requireNonNull(gameState);
        this.localPlayer = Objects.requireNonNull(localPlayer);
    }

    public void setOnGameChanged(Runnable callback) { this.onGameChanged = callback; }
    public Game getCurrentGame() { return currentGame; }
    public SavedGameResult getLastLoadedResult() { return lastLoadedResult; }

    @Override
    public void presentGameStarted(Game game) {
        if (currentGame != game) {
            cardIds.clear();
            nextCardId = 1;
        }
        this.currentGame = game;
        publishGame("");
        refresh();
    }

    @Override
    public void presentMoveConfirmed(ConfirmMoveOutputData outputData) {
        publishGame("Moved " + coordinate(outputData.sourceX(), outputData.sourceY()) + " to "
                + coordinate(outputData.destinationX(), outputData.destinationY()) + ".");
        refresh();
    }

    @Override
    public void presentMoveFailure(String reason) {
        publishGame(reason);
    }

    @Override
    public void presentCardPlayed(PlayCardOutputData outputData) {
        publishGame((outputData.spellEquipment() ? "Equipped " : "Placed ") + outputData.cardName() + " at "
                + coordinate(outputData.destinationX(), outputData.destinationY()) + ".");
        refresh();
    }

    @Override
    public void presentPlayFailure(String reason) {
        publishGame(reason);
    }

    /** Call on the local UI event thread after relevant hand, board, turn, phase or action changes. */
    public void refreshGameView() {
        publishGame("");
    }

    private void publishGame(String feedback) {
        if (gameState == null || currentGame == null) {
            return;
        }
        List<TileViewData> tiles = new ArrayList<>();
        List<CardViewData> hand;
        boolean gameOver;
        boolean castPending;
        String status;
        int drawCount;
        List<CardViewData> discard;
        synchronized (currentGame) {
            for (int row = 0; row < GameViewModel.BOARD_SIZE; row++) {
                for (int column = 0; column < GameViewModel.BOARD_SIZE; column++) {
                    var tile = currentGame.getBoard().getTile(column, row);
                    Card occupant = tile.getCharacterCard() != null ? tile.getCharacterCard() : tile.getSorceryCard();
                    List<CardViewData> spells = tile.getSpells() == null ? List.of()
                            : tile.getSpells().stream().map(this::cardViewData).toList();
                    tiles.add(new TileViewData(occupant == null ? null : cardViewData(occupant), spells,
                            occupant != null && occupant.getOwner() != localPlayer));
                }
            }
            hand = currentGame.getHandCards(localPlayer).stream().map(this::cardViewData).toList();
            gameOver = currentGame.isGameOver();
            castPending = currentGame.getPendingCast() != null;
            status = gameOver ? "Game over" : currentGame.getCurrentPlayer().getName() + "'s turn";
            drawCount = currentGame.getDrawCount(localPlayer);
            discard = currentGame.getDiscard(localPlayer).stream().map(this::cardViewData).toList();
        }
        // Publish outside the game lock. Local composition serializes actions/publication on the EDT.
        GameViewModel previous = gameState.getState();
        GameViewModel snapshot = new GameViewModel(status, gameOver ? 0 : previous.remainingTurnSeconds(),
                tiles, hand, drawCount, discard.size(), discard.isEmpty() ? null : discard.getLast(),
                previous.movementRevision() + 1, feedback, gameOver, castPending);
        gameState.setState(snapshot);
    }

    private CardViewData cardViewData(Card card) {
        long cardId = cardIds.computeIfAbsent(card, ignored -> nextCardId++);
        if (card instanceof CharacterCard character) {
            return new CardViewData(card.getName(), CardType.CHARACTER,
                    "Character · Speed " + character.getSpeed(), character.getHP(), cardId);
        }
        if (card instanceof SpellCard spell) {
            return new CardViewData(card.getName(), CardType.SPELL,
                    "Spell · " + spell.getDamage() + " damage · Range " + spell.getRange(), null, cardId);
        }
        return new CardViewData(card.getName(), CardType.SORCERY, "Sorcery", null, cardId);
    }

    private String coordinate(int x, int y) {
        return String.valueOf((char) ('A' + x)) + (y + 1);
    }

    @Override
    public void presentSaveSuccess(String slotName) {
        System.out.println("[Presenter] Result saved to slot: " + slotName);
    }

    @Override
    public void presentSaveFailure(String slotName, String reason) {
        System.err.println("[Presenter] Save failed (" + slotName + "): " + reason);
    }

    @Override
    public void presentResultLoaded(SavedGameResult saved) {
        this.lastLoadedResult = saved;
        GameResult result = saved.result();
        System.out.println("[Presenter] Loaded result: "
                + result.getPlayer1Name() + " " + result.getPlayer1Score()
                + " vs "
                + result.getPlayer2Name() + " " + result.getPlayer2Score()
                + " | winner = "
                + (result.isDraw() ? "DRAW" : result.getWinnerName())
                + " | endedAt = " + result.getEndedAt());
        System.out.println("[Presenter] Final board:");
        for (int y = 0; y < 6; y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < 6; x++) {
                int tileX = x;
                int tileY = y;
                var tile = saved.tiles().stream()
                        .filter(t -> t.x() == tileX && t.y() == tileY)
                        .findFirst().orElse(null);
                String cell = ".";
                if (tile != null && tile.characterName() != null) {
                    cell = tile.characterName() + "(" + tile.characterOwnerName()
                            + ", HP " + tile.characterHp() + ")";
                } else if (tile != null && tile.sorceryName() != null) {
                    cell = tile.sorceryName();
                }
                if (tile != null && !tile.spellNames().isEmpty()) {
                    cell += tile.spellNames().toString();
                }
                row.append(String.format("%-24s", cell));
            }
            System.out.println(row);
        }
    }

    @Override
    public void presentLoadFailure(String slotName, String reason) {
        System.err.println("[Presenter] Load failed (" + slotName + "): " + reason);
    }

    @Override
    public void presentStartFailure(String reason) {
        System.err.println("[Presenter] Cannot start: " + reason);
    }

    private void refresh() { if (onGameChanged != null) onGameChanged.run(); }

    @Override
    public void presentRoomCreated(String roomCode, String hostName) {
        System.out.println("[Host] Room " + roomCode + " created by " + hostName);
    }
    private Consumer<String> onOpponentJoined;

    public void setOnOpponentJoined(Consumer<String> callback) { this.onOpponentJoined = callback; }

    @Override
    public void presentOpponentJoined(String opponentName) {
        System.out.println("[Host] Opponent joined: " + opponentName);
        if (onOpponentJoined != null) {
            onOpponentJoined.accept(opponentName);
        }
    }

    @Override
    public void presentHostFailure(String reason) {
        System.err.println("[Host] Failed: " + reason);
    }

    @Override
    public void presentHostCancelled() {
        System.out.println("[Host] Cancelled.");
    }

    @Override
    public void presentJoinedRoom(String roomCode, String hostName, String guestName) {
        System.out.println("[Join] " + guestName + " joined room " + roomCode);
    }

    @Override
    public void presentJoinFailure(String reason) {
        System.err.println("[Join] Failed: " + reason);
    }

    @Override
    public void presentGameEnded(GameResult result) {
        System.out.println("[EndGame] Result: " + result.getPlayer1Name()
                + " " + result.getPlayer1Score() + " vs "
                + result.getPlayer2Name() + " " + result.getPlayer2Score()
                + " | winner = "
                + (result.isDraw() ? "DRAW" : result.getWinnerName()));
        publishGame(result.isDraw() ? "Game over: draw." : "Game over: " + result.getWinnerName() + " wins.");
        refresh();
    }

    @Override
    public void presentEndFailure(String reason) {
        System.err.println("[EndGame] Failed: " + reason);
    }

    @Override
    public void presentTurnEnded(entity.Player nextPlayer, entity.GameResult standing) {
        System.out.println("[EndTurn] Now: " + nextPlayer.getName()
                + " | Standing: "
                + standing.getPlayer1Name() + " " + standing.getPlayer1Score()
                + " vs "
                + standing.getPlayer2Name() + " " + standing.getPlayer2Score());
        publishGame("Now " + nextPlayer.getName() + "'s turn.");
        refresh();
    }

    @Override
    public void presentEndTurnFailure(String reason) {
        System.err.println("[EndTurn] Failed: " + reason);
        publishGame(reason);
    }
}
