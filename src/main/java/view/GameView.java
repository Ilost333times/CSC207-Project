package view;

import adapters.controller.CastController;
import adapters.controller.CastDeliveryException;
import adapters.controller.CastResponseController;
import adapters.controller.ResolveCastController;
import adapters.viewmodel.CastReactionViewModel;
import adapters.viewmodel.CastControlsViewModel;
import adapters.viewmodel.CastViewModel;
import adapters.controller.ConfirmMoveController;
import adapters.controller.PlayCardController;
import adapters.viewmodel.GameViewModel;
import adapters.viewmodel.GameViewModel.CardViewData;
import adapters.viewmodel.GameViewModel.TileViewData;
import adapters.viewmodel.ViewState;
import entity.board.BoardPosition;
import entity.board.Direction;
import usecase.resolvecast.ResolveCastResult;
import view.GameArtwork.Portrait;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import adapters.controller.MenuActions;
import javax.swing.JOptionPane;

/** Swing match screen. Create and update it on the Swing event dispatch thread. */
public final class GameView extends JPanel implements PropertyChangeListener {
    private static final int CARD_BUTTON_PADDING = 12;
    private static final int SCROLLBAR_SPACE = 16;
    private static final int REACTION_CARD_HEIGHT = 64;

    private final GameArtwork artwork = new GameArtwork();
    private final BufferedImage background = GameArtwork.screenBackground("Game");
    private final JLabel gameStatus = GameViewStyle.label("");
    private final JButton pass = GameViewStyle.passButton();
    private final JButton confirmResponse = new JButton("Place Mirror");
    private final JComboBox<Direction> responseDirection = new JComboBox<>(Direction.values());
    private final JLabel responsePrompt = GameViewStyle.label("");
    private final JComboBox<DeflectChoice> deflectTarget = new JComboBox<>();
    private final JPanel redirects = new JPanel();
    private final java.util.Map<Integer, JComponent> reactionCards = new java.util.HashMap<>();
    private CastReactionViewModel.Reaction hoveredDeflect;
    private final JPanel deflects = new JPanel();
    private final JPanel responseControls = new JPanel(new FlowLayout(FlowLayout.LEFT));
    private CastResponseController castResponseController;
    private ResolveCastController resolveCastController;
    private CastReactionViewModel reaction;
    private int responseHandIndex = -1;
    private Point mirrorTile;
    private Timer resolutionTimer;
    private final JLabel castStatus = GameViewStyle.label("");
    private final CastControlsPanel castControls = new CastControlsPanel();
    private final JLabel timer = GameViewStyle.label("");
    private final BoardPanel boardPanel = new BoardPanel((position, spellIndex) ->
            inspect(new TileInspection(position, spellIndex)), this::selectBoardTile);
    private final ConfirmMoveController moveController;
    private final PlayCardController playController;
    private MenuActions menuActions;
    private final JButton endTurnButton = GameViewStyle.button("End Turn");
    private final JButton endGameButton = GameViewStyle.button("End Game");
    private final JButton saveButton = GameViewStyle.button("Save");
    private final JButton loadButton = GameViewStyle.button("Load");
    private final JButton confirmMove = GameViewStyle.movementButton("Confirm Move", true);
    private final JButton cancelMove = GameViewStyle.movementButton("Cancel Move", false);
    private final JLabel moveFeedback = GameViewStyle.label("");
    private Point selectedSource;
    private Point selectedDestination;
    private Set<BoardPosition> validDestinations = Set.of();
    private boolean submittingAction;
    private InteractionMode mode = InteractionMode.NONE;
    private int selectedHandIndex = -1;
    private GameViewModel selectedHandSnapshot;
    private volatile GameViewModel latestSnapshot;
    private Portrait previewPortrait;
    private final JLabel cardPreview = new JLabel() {
        @Override
        protected void paintComponent(Graphics graphics) {
            if (previewPortrait != null) {
                previewPortrait.paint(graphics, 0, 0, getWidth(), getHeight());
            }
        }
    };
    private final JPanel relatedCards = new JPanel(new FlowLayout(FlowLayout.CENTER, GameViewStyle.CARD_GAP, 0));
    private final JScrollPane relatedScroll = horizontalScroll(relatedCards);
    private final JPanel handCards = new JPanel();
    private final List<JButton> handButtons = new ArrayList<>();
    private final JScrollPane handScroll = horizontalScroll(handCards);
    private final JButton drawPile = cardButton();
    private final JButton discardPile = cardButton();
    private final JLabel drawTotal = GameViewStyle.label("");
    private final JLabel discardTotal = GameViewStyle.label("");
    private GameViewModel model;
    private Inspection inspection;

    public GameView() {
        this(null, null);
    }

    /** Local synchronous movement controller; the no-argument preview remains supported. */
    public GameView(ConfirmMoveController moveController) {
        this(moveController, null);
    }

    public GameView(ConfirmMoveController moveController, PlayCardController playController) {
        super(new BorderLayout(0, GameViewStyle.GAP));
        this.moveController = moveController;
        this.playController = playController;
        confirmMove.setName("confirm-move");
        cancelMove.setName("cancel-move");
        moveFeedback.setName("move-feedback");
        cardPreview.setName("card-preview");
        gameStatus.setName("game-status");
        confirmMove.setEnabled(false);
        cancelMove.setEnabled(false);
        confirmMove.addActionListener(event -> confirmSelectedAction());
        cancelMove.addActionListener(event -> {
            if (!submittingAction) {
                String action = isHandMode() ? "Play" : "Move";
                clearSelection();
                moveFeedback.setText(action + " canceled.");
            }
        });
        endTurnButton.setName("end-turn");
        endGameButton.setName("end-game");
        saveButton.setName("save-game");
        loadButton.setName("load-game");
        endTurnButton.setEnabled(false);
        endGameButton.setEnabled(false);
        saveButton.setEnabled(false);
        loadButton.setEnabled(false);
        endTurnButton.addActionListener(event -> {
            if (menuActions != null && !submittingAction && canEndTurn()) {
                clearSelection();
                menuActions.endTurn();
            }
        });
        endGameButton.addActionListener(event -> {
            if (menuActions != null && !submittingAction && !gameEnded()) {
                clearSelection();
                menuActions.endGame();
            }
        });
        saveButton.addActionListener(event -> {
            if (menuActions != null && !submittingAction) {
                String slot = JOptionPane.showInputDialog(this, "Save name:");
                if (slot != null && !slot.isBlank()) {
                    menuActions.saveGame(slot.trim());
                }
            }
        });
        loadButton.addActionListener(event -> {
            if (menuActions != null && !submittingAction) {
                String slot = JOptionPane.showInputDialog(this, "Load name:");
                if (slot != null && !slot.isBlank()) {
                    menuActions.loadSave(slot.trim());
                }
            }
        });
        setBackground(GameViewStyle.BACKGROUND);
        int padding = GameViewStyle.PAGE_PADDING;
        setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));

        add(createPlayArea(), BorderLayout.CENTER);
        add(createFooter(), BorderLayout.SOUTH);
        render(GameViewModel.empty());
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        GameArtwork.paintBackground(graphics, background, new Rectangle(0, 0, getWidth(), getHeight()));
    }

    public void bindCastController(CastController controller) {
        castControls.setController(controller);
        castControls.setVisible(true);
        boardPanel.setOnTileSelected((position, spellIndex) -> {
            if (gameEnded()) return;
            controller.selectCharacter(position.x, position.y);
            if (spellIndex >= 0) controller.selectSpell(spellIndex);
        });
    }

    public void bindMenuActions(MenuActions menuActions) {
        this.menuActions = menuActions;
        endTurnButton.setEnabled(menuActions != null && canEndTurn());
        endGameButton.setEnabled(menuActions != null && !gameEnded());
        saveButton.setEnabled(menuActions != null);
        loadButton.setEnabled(menuActions != null);
    }

    public void renderCastControls(CastControlsViewModel snapshot) {
        castControls.render(gameEnded() ? new CastControlsViewModel(List.of(), null, List.of(), null,
                snapshot.direction(), false, false, "The game has ended.") : snapshot);
    }

    private boolean gameEnded() {
        return model != null && model.gameOver() || latestSnapshot != null && latestSnapshot.gameOver();
    }

    private boolean canEndTurn() {
        return !gameEnded() && model != null && !model.castPending()
                && (latestSnapshot == null || !latestSnapshot.castPending());
    }

    @Override
    public void propertyChange(PropertyChangeEvent event) {
        if (!ViewState.STATE_PROPERTY.equals(event.getPropertyName())) {
            return;
        }

        Object snapshot = event.getNewValue();
        if (snapshot instanceof GameViewModel gameSnapshot) {
            // Remember even a queued refresh so an old hand selection cannot submit first.
            latestSnapshot = gameSnapshot;
        }
        Runnable update = () -> {
            if (snapshot instanceof GameViewModel gameSnapshot) {
                renderSnapshot(gameSnapshot);
            } else if (snapshot instanceof CastViewModel castSnapshot) {
                renderCast(castSnapshot);
            } else if (snapshot instanceof CastControlsViewModel controlsSnapshot) {
                renderCastControls(controlsSnapshot);
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    /** Renders a presentation snapshot on the Swing event dispatch thread. */
    public void render(GameViewModel snapshot) {
        latestSnapshot = Objects.requireNonNull(snapshot);
        renderSnapshot(snapshot);
    }

    private void renderSnapshot(GameViewModel snapshot) {
        GameViewModel previous = model;
        model = Objects.requireNonNull(snapshot);
        gameStatus.setText(model.gameStatus());
        int remaining = Math.max(0, model.remainingTurnSeconds());
        timer.setText(String.format(Locale.ROOT, "%02d:%02d", remaining / 60, remaining % 60));

        boolean boardChanged = previous == null || !previous.board().equals(model.board());
        boolean handChanged = previous == null || !previous.hand().equals(model.hand());
        boolean movementChanged = previous != null && (boardChanged || handChanged
                || previous.movementRevision() != model.movementRevision()
                || !previous.gameStatus().equals(model.gameStatus()));
        if (movementChanged) {
            clearSelection();
        }
        if (previous == null || movementChanged || !previous.moveFeedback().equals(model.moveFeedback())) {
            moveFeedback.setText(model.moveFeedback());
        }
        if (boardChanged) {
            boardPanel.showBoard(model, artwork);
        }
        if (handChanged) {
            showHand(model.hand());
        }
        if ((boardChanged && inspection instanceof TileInspection)
                || (handChanged && inspection instanceof HandInspection)) {
            refreshInspection();
        }
        if (previous == null || previous.drawCount() != model.drawCount()
                || previous.discardCount() != model.discardCount()
                || !Objects.equals(previous.topDiscard(), model.topDiscard())) {
            showPiles(model.drawCount(), model.discardCount(), model.topDiscard());
        }
        endTurnButton.setEnabled(menuActions != null && canEndTurn());
        endGameButton.setEnabled(menuActions != null && !gameEnded());
        if (gameEnded()) {
            clearSelection();
            clearCastReaction();
            renderCastControls(CastControlsViewModel.empty());
        }
    }

    /** Renders cast status on the Swing event dispatch thread. */
    public void renderCast(CastViewModel snapshot) {
        String message = snapshot.statusMessage();

        castStatus.setText(message);
        castStatus.setVisible(!message.isBlank());

        revalidate();
        repaint();
    }

    public void bindCastReaction(CastResponseController response, ResolveCastController resolve) {
        castResponseController = response;
        resolveCastController = resolve;
    }

    public void renderCastReaction(CastReactionViewModel next) {
        if (gameEnded()) {
            clearCastReaction();
            return;
        }
        reaction = next;
        boardPanel.effects().showDirections(next.arrows());
        resetResponseSelection();
        showReactionCards(next.reactions());
        pass.setEnabled(next.canRespond());
        if (!next.status().isBlank()) {
            castStatus.setText(next.status());
            castStatus.setVisible(true);
        }
    }

    public void clearCastReaction() {
        if (resolutionTimer != null) {
            resolutionTimer.stop();
            resolutionTimer = null;
        }
        reaction = null;
        pass.setEnabled(false);
        boardPanel.effects().showDirections(List.of());
        showReactionCards(List.of());
        resetResponseSelection();
    }

    private record DeflectChoice(int id, String label) {
        @Override public String toString() { return label; }
    }

    private void showReactionCards(List<CastReactionViewModel.Reaction> entries) {
        hoveredDeflect = null;
        reactionCards.clear();
        redirects.removeAll();
        deflects.removeAll();
        var negatedTiles = new ArrayList<Point>();
        for (var entry : entries) {
            if (entry.tile() != null) {
                reactionCards.put(entry.id(), boardPanel.tileComponent(entry.tile().x(), entry.tile().y()));
                if (entry.negated()) negatedTiles.add(new Point(entry.tile().x(), entry.tile().y()));
                continue;
            }
            var card = cardButton(REACTION_CARD_HEIGHT);
            card.setName("reaction-" + entry.id());
            card.setIcon(artwork.card(new CardViewData(entry.name(), GameViewModel.CardType.SORCERY,
                    reactionLabel(entry))).icon(REACTION_CARD_HEIGHT));
            reactionCards.put(entry.id(), card);
            card.setEnabled(!entry.negated());
            if (entry.target() != null) {
                card.addMouseListener(new java.awt.event.MouseAdapter() {
                    @Override public void mouseEntered(java.awt.event.MouseEvent event) {
                        hoveredDeflect = entry;
                        repaint();
                    }

                    @Override public void mouseExited(java.awt.event.MouseEvent event) {
                        hoveredDeflect = null;
                        repaint();
                    }
                });
            }
            card.setToolTipText(reactionLabel(entry) + (entry.negated() ? " · Negated" : ""));
            (entry.name().equals("Redirect") ? redirects : deflects).add(card);
        }
        boardPanel.effects().shadeTiles(negatedTiles);
        redirects.setVisible(redirects.getComponentCount() > 0);
        deflects.setVisible(deflects.getComponentCount() > 0);
        revalidate();
        repaint();
    }

    @Override
    protected void paintChildren(Graphics graphics) {
        super.paintChildren(graphics);
        if (hoveredDeflect == null) return;
        JComponent source = reactionCards.get(hoveredDeflect.id());
        JComponent target = reactionCards.get(hoveredDeflect.target());
        if (source == null || target == null) return;
        Point from = SwingUtilities.convertPoint(source, source.getWidth() / 2, source.getHeight() / 2, this);
        Point to = SwingUtilities.convertPoint(target, target.getWidth() / 2, target.getHeight() / 2, this);
        var painter = (java.awt.Graphics2D) graphics.create();
        BoardEffects.paintArrow(painter, from, to);
        painter.dispose();
    }

    private String reactionLabel(CastReactionViewModel.Reaction entry) {
        String detail = entry.tile() != null ? " at " + coordinate(new Point(entry.tile().x(), entry.tile().y()))
                : entry.direction() != null ? " · " + entry.direction()
                : entry.target() != null ? " · counters #" + (entry.target() + 1) : "";
        return "#" + (entry.id() + 1) + " " + entry.name() + detail + " · " + entry.owner();
    }

    private void resetResponseSelection() {
        if (responseHandIndex >= 0) setHighlightedTiles(List.of());
        responseHandIndex = -1;
        mirrorTile = null;
        responseControls.setVisible(false);
        confirmResponse.setEnabled(false);
    }

    private void submitReaction(Runnable action) {
        if (gameEnded()) return;
        pass.setEnabled(false);
        resetResponseSelection();
        try {
            action.run();
        } catch (CastDeliveryException failure) {
            clearCastReaction();
            castStatus.setText("Could not send your response. Reopen the client to reconnect.");
            castStatus.setVisible(true);
        }
    }

    public void animateCastResolution(ResolveCastResult result, Runnable finished) {
        // Keep placed cards visible, but hide intent arrows during flight.
        clearCastReaction();
        castStatus.setText("Resolving spell…");
        castStatus.setVisible(true);
        if (result.steps().isEmpty()) {
            finished.run();
            return;
        }
        int duration = Math.min(125, Math.max(30, 2400 / result.steps().size()));
        var steps = result.steps().iterator();
        Point origin = new Point(result.origin().x(), result.origin().y());
        final class Flight {
            Point from = origin;
            ResolveCastResult.Step arriving;

            void advance() {
                if (arriving != null && arriving.hit()) flashTiles(List.of(from));
                if (steps.hasNext()) {
                    arriving = steps.next();
                    var to = new Point(arriving.position().x(), arriving.position().y());
                    animateTrajectory(from, to, duration);
                    from = to;
                } else {
                    resolutionTimer.stop();
                    if (result.loop()) {
                        var knockouts = result.loopKnockouts().stream().map(p -> new Point(p.x(), p.y())).toList();
                        flashTiles(knockouts.isEmpty() ? List.of(from) : knockouts);
                    }
                    // Let the last impact flash finish before enabling ordinary actions.
                    resolutionTimer = new Timer(GameViewStyle.HIT_FLASH_MILLIS, event -> {
                        resolutionTimer = null;
                        finished.run();
                    });
                    resolutionTimer.setRepeats(false);
                    resolutionTimer.start();
                }
            }
        }
        Flight flight = new Flight();
        resolutionTimer = new Timer(duration, event -> flight.advance());
        flight.advance();
        resolutionTimer.start();
    }

    private void selectBoardTile(Point position) {
        if (gameEnded()) return;
        if (responseHandIndex >= 0 && reaction.mirrorHandIndices().contains(responseHandIndex)) {
            if (reaction.mirrorDestinations().contains(new BoardPosition(position.x, position.y))) {
                mirrorTile = new Point(position);
                confirmResponse.setEnabled(true);
                setHighlightedTiles(List.of(mirrorTile));
            }
            return;
        }
        if (submittingAction) {
            return;
        }
        if (isHandMode() && validDestinations.contains(new BoardPosition(position.x, position.y))) {
            selectedDestination = new Point(position);
            confirmMove.setEnabled(true);
            moveFeedback.setText((mode == InteractionMode.EQUIP ? "Equip" : "Place")
                    + " hand card " + (selectedHandIndex + 1) + " at " + coordinate(position)
                    + "? Press Confirm Play.");
            return;
        }
        // Equipment owns board clicks until canceled: excluded characters are not move requests.
        if (mode == InteractionMode.EQUIP) {
            return;
        }
        selectMovementTile(position);
    }

    private void selectMovementTile(Point position) {
        if (moveController == null || submittingAction) {
            return;
        }
        if (position.equals(selectedSource)) {
            clearSelection();
            moveFeedback.setText("Move canceled.");
            return;
        }
        if (mode == InteractionMode.MOVE
                && validDestinations.contains(new BoardPosition(position.x, position.y))) {
            selectedDestination = new Point(position);
            confirmMove.setEnabled(true);
            moveFeedback.setText("Move " + coordinate(selectedSource) + " to " + coordinate(position) + "? Press Confirm Move.");
            return;
        }
        var card = model.tileAt(position.x, position.y).occupant();
        // Card type is presentation data; actual eligibility comes only from the use case.
        if (card == null || card.type() != GameViewModel.CardType.CHARACTER) {
            return;
        }
        Set<BoardPosition> destinations = moveController.getValidDestinations(position.x, position.y);
        if (destinations.isEmpty()) {
            if (mode != InteractionMode.PLACE) {
                moveFeedback.setText("No movement destinations available for this character.");
            }
            return;
        }
        clearSelection();
        mode = InteractionMode.MOVE;
        selectedSource = new Point(position);
        selectedDestination = null;
        validDestinations = Set.copyOf(destinations);
        setHighlightedTiles(validDestinations.stream().map(tile -> new Point(tile.x(), tile.y())).toList());
        confirmMove.setEnabled(false);
        cancelMove.setEnabled(true);
        moveFeedback.setText("Select a highlighted destination for " + coordinate(position) + ".");
    }

    private void selectHandCard(int handIndex) {
        if (gameEnded()) return;
        if (pass.isEnabled() && reaction != null) {
            boolean mirror = reaction.mirrorHandIndices().contains(handIndex);
            boolean redirect = reaction.redirectHandIndices().contains(handIndex);
            boolean deflect = reaction.deflectHandIndices().contains(handIndex);
            if (mirror || redirect || deflect) {
                boolean sameSelection = responseHandIndex == handIndex;
                resetResponseSelection();
                if (sameSelection) return;
                responseHandIndex = handIndex;
                responseControls.setVisible(true);
                responseDirection.setVisible(!deflect);
                deflectTarget.setVisible(deflect);
                responsePrompt.setText(mirror ? "Select an empty tile · Mirror faces"
                        : redirect ? "Redirect toward" : "Deflect");
                confirmResponse.setText(mirror ? "Place Mirror" : redirect ? "Play Redirect" : "Play Deflect");
                confirmResponse.setEnabled(!mirror);
                if (mirror) {
                    setHighlightedTiles(reaction.mirrorDestinations().stream()
                            .map(p -> new Point(p.x(), p.y())).toList());
                }
                if (deflect) {
                    deflectTarget.removeAllItems();
                    reaction.reactions().stream().filter(entry -> !entry.negated()).forEach(entry ->
                            deflectTarget.addItem(new DeflectChoice(entry.id(), reactionLabel(entry))));
                }
                return;
            }
        }
        if (playController == null || submittingAction || handIndex < 0 || handIndex >= model.hand().size()) {
            return;
        }
        if (isHandMode() && selectedHandIndex == handIndex) {
            clearSelection();
            moveFeedback.setText("Play canceled.");
            return;
        }
        GameViewModel snapshot = model;
        CardViewData card = snapshot.hand().get(handIndex);
        clearSelection();
        if (card.type() != GameViewModel.CardType.CHARACTER && card.type() != GameViewModel.CardType.SPELL) {
            moveFeedback.setText("Sorcery Cards and defensive responses are not available in Play Card.");
            return;
        }
        Set<BoardPosition> destinations = playController.getValidDestinations(handIndex);
        if (!matchesCurrentSnapshot(snapshot)) {
            rejectStaleSelection();
            return;
        }
        mode = card.type() == GameViewModel.CardType.SPELL ? InteractionMode.EQUIP : InteractionMode.PLACE;
        selectedHandIndex = handIndex;
        selectedHandSnapshot = snapshot;
        validDestinations = Set.copyOf(destinations);
        confirmMove.setText("Confirm Play");
        cancelMove.setText("Cancel Play");
        cancelMove.setEnabled(true);
        updateHandSelection();
        setHighlightedTiles(validDestinations.stream().map(tile -> new Point(tile.x(), tile.y())).toList());
        moveFeedback.setText(destinations.isEmpty()
                ? (mode == InteractionMode.EQUIP ? "No eligible equipment targets for this spell."
                : "No valid placement destinations for this character.")
                : "Select a highlighted " + (mode == InteractionMode.EQUIP ? "character" : "tile")
                + " for hand card " + (handIndex + 1) + " (" + card.name() + ").");
    }

    private void confirmSelectedAction() {
        if (gameEnded() || submittingAction || selectedDestination == null) {
            return;
        }
        if (isHandMode() && !matchesCurrentSnapshot(selectedHandSnapshot)) {
            rejectStaleSelection();
            return;
        }
        InteractionMode action = mode;
        int handIndex = selectedHandIndex;
        Point source = selectedSource;
        Point destination = selectedDestination;
        submittingAction = true;
        confirmMove.setEnabled(false);
        cancelMove.setEnabled(false);
        try {
            // Final validation always runs in the interactor against the current game.
            if (action == InteractionMode.PLACE || action == InteractionMode.EQUIP) {
                playController.onPlayCardClicked(handIndex, destination.x, destination.y);
            } else {
                moveController.onConfirmMoveClicked(source.x, source.y, destination.x, destination.y);
            }
        } finally {
            submittingAction = false;
            clearSelection();
        }
    }

    private void clearSelection() {
        if (mode != InteractionMode.NONE) {
            clearHighlights();
        }
        mode = InteractionMode.NONE;
        selectedHandIndex = -1;
        selectedHandSnapshot = null;
        selectedSource = null;
        selectedDestination = null;
        validDestinations = Set.of();
        confirmMove.setEnabled(false);
        cancelMove.setEnabled(false);
        confirmMove.setText("Confirm Move");
        cancelMove.setText("Cancel Move");
        updateHandSelection();
    }

    private void updateHandSelection() {
        for (int index = 0; index < handButtons.size(); index++) {
            JButton button = handButtons.get(index);
            boolean selected = isHandMode() && selectedHandIndex == index;
            button.setSelected(selected);
            button.setBorderPainted(selected);
            button.setBorder(selected ? BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(GameViewStyle.RANGE_OUTLINE, 2),
                    BorderFactory.createEmptyBorder(4, 4, 4, 4)) : BorderFactory.createEmptyBorder(6, 6, 6, 6));
        }
    }

    private boolean isHandMode() {
        return mode == InteractionMode.PLACE || mode == InteractionMode.EQUIP;
    }

    private boolean matchesCurrentSnapshot(GameViewModel expected) {
        return sameInteractionSnapshot(expected, model) && sameInteractionSnapshot(expected, latestSnapshot);
    }

    /** Presentation consistency only; authoritative game validation remains in the use case. */
    private boolean sameInteractionSnapshot(GameViewModel expected, GameViewModel current) {
        return expected != null && current != null
                && expected.movementRevision() == current.movementRevision()
                && expected.hand().equals(current.hand())
                && expected.board().equals(current.board())
                && expected.gameStatus().equals(current.gameStatus());
    }

    private void rejectStaleSelection() {
        clearSelection();
        moveFeedback.setText("Selection changed. Select the card and target again.");
    }

    private String coordinate(Point position) {
        return String.valueOf((char) ('A' + position.x)) + (position.y + 1);
    }

    /** Displays an image across the board. Pass null to use the plain grid. */
    public void setBoardBackground(BufferedImage image) {
        boardPanel.setArtwork(image);
    }

    /** Replaces the range or movement highlights. Points use zero-based column and row. */
    public void setHighlightedTiles(Collection<Point> tiles) {
        boardPanel.setHighlightedTiles(tiles);
    }

    /** Clears the range or movement highlights. */
    public void clearHighlights() {
        setHighlightedTiles(List.of());
    }

    /** Draws a persistent arrow between two tile centers. Points use zero-based column and row. */
    public void drawArrow(Point from, Point to) {
        boardPanel.effects().drawArrow(from, to);
    }

    /** Clears every persistent arrow. */
    public void clearArrows() {
        boardPanel.effects().clearArrows();
    }

    /** Animates a projectile between two tile centers using the default duration. */
    public void animateTrajectory(Point from, Point to) {
        animateTrajectory(from, to, GameViewStyle.TRAJECTORY_MILLIS);
    }

    /** Animates a projectile between two tile centers over a positive duration in milliseconds. */
    public void animateTrajectory(Point from, Point to, int durationMillis) {
        boardPanel.effects().animateTrajectory(from, to, durationMillis);
    }

    /** Flashes the given tiles using the default duration. Points use zero-based column and row. */
    public void flashTiles(Collection<Point> tiles) {
        flashTiles(tiles, GameViewStyle.HIT_FLASH_MILLIS);
    }

    /** Flashes the given tiles and fades over a positive duration in milliseconds. */
    public void flashTiles(Collection<Point> tiles, int durationMillis) {
        boardPanel.effects().flashTiles(tiles, durationMillis);
    }

    private JPanel createPlayArea() {
        JPanel playArea = new JPanel(new BorderLayout(GameViewStyle.GAP, 0));
        playArea.setOpaque(false);

        JPanel boardFrame = GameViewStyle.section(new BorderLayout(0, GameViewStyle.CARD_GAP));
        JPanel statusDisplay = new JPanel();
        statusDisplay.setOpaque(false);
        statusDisplay.setLayout(new BoxLayout(statusDisplay, BoxLayout.X_AXIS));
        gameStatus.setMinimumSize(new Dimension(0, 0));
        statusDisplay.add(gameStatus);
        statusDisplay.add(Box.createHorizontalStrut(GameViewStyle.GAP));
        statusDisplay.add(timer);
        statusDisplay.add(Box.createHorizontalGlue());
        boardFrame.add(statusDisplay, BorderLayout.NORTH);
        boardFrame.add(boardPanel, BorderLayout.CENTER);
        castStatus.setVisible(false);
        boardFrame.add(castStatus, BorderLayout.SOUTH);
        playArea.add(boardFrame, BorderLayout.CENTER);
        redirects.setOpaque(false);
        redirects.setLayout(new BoxLayout(redirects, BoxLayout.Y_AXIS));
        redirects.setVisible(false);
        playArea.add(redirects, BorderLayout.WEST);

        JPanel preview = GameViewStyle.section(new BorderLayout(0, GameViewStyle.GAP));
        preview.getAccessibleContext().setAccessibleName("Card inspection");
        preview.setPreferredSize(new Dimension(GameViewStyle.PREVIEW_WIDTH, 0));
        preview.add(cardPreview, BorderLayout.CENTER);
        relatedCards.setOpaque(false);
        relatedScroll.setPreferredSize(new Dimension(0, GameViewStyle.SPELL_PREVIEW_HEIGHT + SCROLLBAR_SPACE));
        relatedScroll.setVisible(false);
        preview.add(relatedScroll, BorderLayout.SOUTH);
        deflects.setOpaque(false);
        deflects.setLayout(new BoxLayout(deflects, BoxLayout.Y_AXIS));
        deflects.setVisible(false);
        var right = new JPanel(new BorderLayout(GameViewStyle.GAP, 0));
        right.setOpaque(false);
        right.add(deflects, BorderLayout.WEST);
        right.add(preview, BorderLayout.CENTER);
        playArea.add(right, BorderLayout.EAST);

        return playArea;
    }

    private JPanel createFooter() {
        JPanel footer = GameViewStyle.section(new BorderLayout(GameViewStyle.GAP, 0));
        JPanel cards = new JPanel(new BorderLayout(GameViewStyle.GAP, 0));
        cards.setOpaque(false);

        handCards.setOpaque(false);
        handCards.setLayout(new BoxLayout(handCards, BoxLayout.X_AXIS));
        handScroll.setPreferredSize(new Dimension(0, drawPile.getPreferredSize().height + SCROLLBAR_SPACE));
        handScroll.getAccessibleContext().setAccessibleName("Your hand");
        cards.add(handScroll, BorderLayout.CENTER);

        JPanel piles = new JPanel(new FlowLayout(FlowLayout.LEFT, GameViewStyle.CARD_GAP, 0));
        piles.setOpaque(false);
        piles.add(pileSlot(drawPile, drawTotal));
        piles.add(pileSlot(discardPile, discardTotal));
        drawPile.addActionListener(event -> {
            // TODO: Route draw-pile clicks if the draw use case allows manual draws.
        });
        discardPile.addActionListener(event -> {
            // TODO: Open the discard-pile view when the discard controller is available.
        });
        cards.add(piles, BorderLayout.EAST);
        footer.add(cards, BorderLayout.CENTER);

        pass.setName("cast-pass");
        confirmResponse.setName("place-mirror");
        responseDirection.setName("mirror-facing");
        pass.setPreferredSize(new Dimension(88, 36));
        pass.setEnabled(false);
        pass.addActionListener(event -> submitReaction(() -> resolveCastController.pass(reaction.revision())));
        responseControls.setOpaque(false);
        responseControls.add(responsePrompt);
        responseControls.add(responseDirection);
        responseControls.add(deflectTarget);
        deflectTarget.setName("deflect-target");
        responseControls.add(confirmResponse);
        responseControls.setVisible(false);
        confirmResponse.addActionListener(event -> {
            int index = responseHandIndex;
            Point tile = mirrorTile;
            Direction facing = (Direction) responseDirection.getSelectedItem();
            if (reaction.redirectHandIndices().contains(index)) {
                submitReaction(() -> castResponseController.redirect(index, facing, reaction.revision()));
            } else if (reaction.deflectHandIndices().contains(index)) {
                var target = (DeflectChoice) deflectTarget.getSelectedItem();
                submitReaction(() -> castResponseController.deflect(index, target.id(), reaction.revision()));
            } else {
                submitReaction(() -> castResponseController.playMirror(index, tile.x, tile.y, facing, reaction.revision()));
            }
        });
        JPanel actions = new JPanel(new BorderLayout());
        actions.setOpaque(false);
        JPanel movement = new JPanel();
        movement.setOpaque(false);
        movement.setLayout(new BoxLayout(movement, BoxLayout.Y_AXIS));
        movement.add(confirmMove);
        movement.add(Box.createVerticalStrut(GameViewStyle.CARD_GAP));
        movement.add(cancelMove);
        actions.add(movement, BorderLayout.NORTH);
        JPanel menu = new JPanel();
        menu.setOpaque(false);
        menu.setLayout(new BoxLayout(menu, BoxLayout.Y_AXIS));
        menu.add(endTurnButton);
        menu.add(Box.createVerticalStrut(GameViewStyle.CARD_GAP));
        menu.add(endGameButton);
        menu.add(Box.createVerticalStrut(GameViewStyle.CARD_GAP));
        menu.add(saveButton);
        menu.add(Box.createVerticalStrut(GameViewStyle.CARD_GAP));
        menu.add(loadButton);
        actions.add(menu, BorderLayout.CENTER);
        actions.add(pass, BorderLayout.SOUTH);
        footer.add(actions, BorderLayout.EAST);
        JPanel feedback = new JPanel(new BorderLayout());
        feedback.setOpaque(false);
        castControls.setVisible(false);
        feedback.add(castControls, BorderLayout.NORTH);
        feedback.add(moveFeedback, BorderLayout.CENTER);
        feedback.add(responseControls, BorderLayout.SOUTH);
        footer.add(feedback, BorderLayout.NORTH);

        return footer;
    }

    private void showHand(List<CardViewData> cards) {
        while (handButtons.size() > cards.size()) {
            handCards.remove(handButtons.removeLast());
            if (!handButtons.isEmpty()) {
                handCards.remove(handCards.getComponentCount() - 1);
            }
        }
        for (int index = 0; index < cards.size(); index++) {
            JButton button = index < handButtons.size() ? handButtons.get(index) : addHandButton(index);
            CardViewData card = cards.get(index);
            Portrait portrait = artwork.card(card);
            button.setIcon(portrait.icon(GameViewStyle.HAND_CARD_HEIGHT));
            describeCard(button, card, portrait);
            button.putClientProperty("card-id", card.cardId());
            String description = "Hand card " + (index + 1) + " of " + cards.size()
                    + " · " + card.accessibleDescription();
            button.getAccessibleContext().setAccessibleName(description);
            button.setToolTipText(description);
        }
        updateHandSelection();
        handCards.revalidate();
        handCards.repaint();
    }

    private JButton addHandButton(int handIndex) {
        JButton button = cardButton();
        button.setName("hand-card-" + handIndex);
        GameViewStyle.inspectOnHover(button, () -> inspect(new HandInspection(handIndex)));
        button.addActionListener(event -> {
            selectHandCard(handIndex);
        });
        if (!handButtons.isEmpty()) {
            handCards.add(Box.createHorizontalStrut(GameViewStyle.CARD_GAP));
        }
        handButtons.add(button);
        handCards.add(button);
        return button;
    }

    private void showPiles(int drawCount, int discardCount, CardViewData topDiscard) {
        Portrait draw = drawCount > 0 ? artwork.cardBack() : artwork.emptyPile();
        updatePile(drawPile, drawTotal, "Draw pile", drawCount, draw);
        Portrait discard = topDiscard == null ? artwork.emptyPile() : artwork.card(topDiscard);
        updatePile(discardPile, discardTotal, "Discard pile", discardCount, discard);
        if (topDiscard != null) {
            String description = discardPile.getAccessibleContext().getAccessibleName()
                    + " · " + topDiscard.accessibleDescription();
            discardPile.getAccessibleContext().setAccessibleName(description);
            if (discard.image() == null) {
                discardPile.setToolTipText(description);
            }
        }
    }

    private void inspect(Inspection target) {
        if (Objects.equals(inspection, target)) {
            return;
        }
        inspection = target;
        relatedScroll.getHorizontalScrollBar().setValue(0);
        refreshInspection();
    }

    private void refreshInspection() {
        switch (inspection) {
            case TileInspection(var position, var spellIndex) -> showTileInspection(position, spellIndex);
            case HandInspection(var index) -> {
                if (index < model.hand().size()) {
                    showInspection(model.hand().get(index), List.of());
                } else {
                    inspect(null);
                }
            }
            case null -> showInspection(null, List.of());
        }
    }

    private void showTileInspection(Point position, int previousSpell) {
        TileViewData tile = model.tileAt(position.x, position.y);
        int spellIndex = boardPanel.spellUnderPointer(position).orElse(previousSpell);
        if (spellIndex >= tile.spells().size()) {
            spellIndex = BoardPanel.NO_HOVERED_SPELL;
        }
        if (spellIndex != previousSpell) {
            inspection = new TileInspection(position, spellIndex);
            relatedScroll.getHorizontalScrollBar().setValue(0);
        }
        if (spellIndex == BoardPanel.NO_HOVERED_SPELL) {
            showInspection(tile.occupant(), tile.spells());
            return;
        }

        List<CardViewData> related = new ArrayList<>(tile.spells());
        CardViewData hovered = related.remove(spellIndex);
        if (tile.occupant() != null) {
            related.addFirst(tile.occupant());
        }
        showInspection(hovered, related);
    }

    private void showInspection(CardViewData card, List<CardViewData> related) {
        previewPortrait = card == null ? null : artwork.card(card);
        if (card == null) {
            cardPreview.getAccessibleContext().setAccessibleName(null);
            cardPreview.setToolTipText(null);
        } else {
            describeCard(cardPreview, card, previewPortrait);
        }

        relatedCards.removeAll();
        for (CardViewData relatedCard : related) {
            Portrait portrait = artwork.card(relatedCard);
            JLabel relatedPreview = new JLabel(portrait.icon(GameViewStyle.SPELL_PREVIEW_HEIGHT));
            describeCard(relatedPreview, relatedCard, portrait);
            relatedCards.add(relatedPreview);
        }
        relatedScroll.setVisible(!related.isEmpty());
        relatedCards.revalidate();
        relatedCards.repaint();
        cardPreview.repaint();
    }

    private static void describeCard(JComponent component, CardViewData card, Portrait portrait) {
        String description = card.accessibleDescription();
        component.getAccessibleContext().setAccessibleName(description);
        component.setToolTipText(portrait.image() == null ? description : null);
    }

    private static JPanel pileSlot(JButton button, JLabel count) {
        JPanel slot = new JPanel(new BorderLayout(0, 2));
        slot.setOpaque(false);
        count.setHorizontalAlignment(SwingConstants.CENTER);
        slot.add(button, BorderLayout.CENTER);
        slot.add(count, BorderLayout.SOUTH);
        return slot;
    }

    private static void updatePile(JButton button, JLabel count, String name, int total, Portrait portrait) {
        String description = name + " · " + total + (total == 1 ? " card" : " cards");
        button.setIcon(portrait.icon(GameViewStyle.HAND_CARD_HEIGHT));
        button.getAccessibleContext().setAccessibleName(description);
        button.setToolTipText(description);
        count.setText(Integer.toString(total));
    }

    private static JScrollPane horizontalScroll(JPanel content) {
        return GameViewStyle.scroll(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    }

    private static JButton cardButton() {
        return cardButton(GameViewStyle.HAND_CARD_HEIGHT);
    }

    private static JButton cardButton(int height) {
        JButton button = GameViewStyle.button("");
        button.setAlignmentY(Component.TOP_ALIGNMENT);
        Dimension size = new Dimension(Portrait.cardWidth(height) + CARD_BUTTON_PADDING, height + CARD_BUTTON_PADDING);
        button.setPreferredSize(size);
        button.setMinimumSize(size);
        button.setMaximumSize(size);
        return button;
    }

    private sealed interface Inspection permits TileInspection, HandInspection {
    }

    private enum InteractionMode { NONE, MOVE, PLACE, EQUIP }

    private record TileInspection(Point position, int spellIndex) implements Inspection {
    }

    private record HandInspection(int index) implements Inspection {
    }
}
