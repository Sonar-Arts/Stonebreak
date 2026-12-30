package com.stonebreak.ui.characterCreation;

import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.rendering.UI.backend.skija.SkijaUIBackend;
import com.openmason.engine.ui.masonry.MasonryUI;

/**
 * Facade for the character creation screen. Builds the modular components
 * (state → handlers) and wires the button callbacks. The shipped document
 * {@value #DOCUMENT_ID} presents it and reaches it through the seams below (#301).
 */
public final class CharacterCreationScreen {

    private final CharacterCreationStateManager state;
    private final CharacterCreationActionHandler actionHandler;
    private final CharacterCreationMouseHandler  mouseHandler;
    /** Measures the tab labels with the game font. */
    private final MasonryUI ui;
    private final CharacterCreationLayout layout;

    public CharacterCreationScreen(SkijaUIBackend skijaBackend) {
        this.layout       = new CharacterCreationLayout();
        this.state        = new CharacterCreationStateManager();
        this.actionHandler= new CharacterCreationActionHandler(state);
        this.mouseHandler = new CharacterCreationMouseHandler(state);
        this.ui           = new MasonryUI(skijaBackend);

        wireCallbacks();
    }

    private void wireCallbacks() {
        state.getBackToWorldSelectButton().setOnClick(actionHandler::goBackToWorldSelect);
        state.getTerrainMapperButton().setOnClick(actionHandler::goToTerrainMapper);
        state.getUndoButton().setOnClick(() -> state.getCharacterStats().undoLastAllocation());
    }

    // ─────────────────────────────────────────────── Lifecycle

    /** Update navigation button labels for JOIN mode. */
    public void updateLabelsForMode() {
        if (state.isAppearanceOnly()) {
            state.getBackToWorldSelectButton().setText("Back");
            state.getTerrainMapperButton().setText("Done");
        } else if (MultiplayerSession.isInMode(MultiplayerSession.Mode.JOIN)) {
            state.getBackToWorldSelectButton().setText("Main Menu");
            state.getTerrainMapperButton().setText("Enter World");
        } else {
            state.getBackToWorldSelectButton().setText("World Select");
            state.getTerrainMapperButton().setText("Terrain Mapper");
        }
    }

    public void reset() {
        state.reset();
    }

    /**
     * Opens the screen from a world to change the player's look (#459): the Looks tab only; every choice goes to the
     * server at once ({@code PlayerLooks}); Back and Done return to the game.
     */
    public void openAppearance() {
        state.enterAppearance(com.stonebreak.core.GameState.PLAYING);
        com.stonebreak.player.PlayerLooks.applyCurrentToPreview();
        com.stonebreak.core.Game.getInstance().setState(com.stonebreak.core.GameState.CHARACTER_CREATION);
    }

    public CharacterStats getCharacterStats() {
        return state.getCharacterStats();
    }

    // ─────────────────────────────────────────────── The document's seams (#301)

    /** The Skills pane's column, as the document lays it out: header, row (40 + 2 gap), gap above Weapons, hint. */
    private static final float SECTION_HEADER_H = 30f;
    private static final float SKILL_ROW_H = 40f + 2f;
    private static final float SECTION_GAP = 10f;
    private static final float WTP_HINT_H = 31.32f;

    /** The shipped document: {@code screens/character_creation.omui}. */
    public static final String DOCUMENT_ID = "character_creation";

    public CharacterCreationStateManager state() { return state; }

    public CharacterCreationActionHandler actions() { return actionHandler; }

    public CharacterCreationMouseHandler mouse() { return mouseHandler; }

    public CharacterCreationLayout layout() { return layout; }

    /** The tab strip in a {@code w}x{@code h} window, measured with this screen's fonts. */
    public CharacterCreationLayout.TabMetric[] tabMetrics(int w, int h) {
        return CharacterCreationLayout.tabMetrics(ui, layout.tabBar(layout.rightPanel(w, h)));
    }

    /** Clamps the three list scrolls to their lists' overflow (once a frame, by the UI host). */
    public void clampScrolls() {
        int i = state.getSelectedClassIndex();
        // with no class the tree is not drawn, so its scroll is left as it is
        if (i >= 0 && i < com.stonebreak.rpg.classes.ClassRegistry.ALL.size()) {
            state.setClassScroll(clamp(state.getClassScroll(), state.getClassTreeOverflow()));
        }
        state.setSkillScroll(clamp(state.getSkillScroll(), skillContentHeight() - state.getSkillViewport()));
        state.setFeatScroll(clamp(state.getFeatScroll(),
                com.stonebreak.rpg.feats.FeatRegistry.ALL.size() * (54f + 4f) - 320f));
    }

    /**
     * The Skills pane's scrolled column (the document's {@code skill-scroll}): the General header, a row per skill,
     * the Weapons header, a row per weapon group, the WTP hint.
     */
    private float skillContentHeight() {
        int weapons = com.stonebreak.rpg.proficiency.WeaponTraining.rows(state.getCharacterStats()).size();
        return SECTION_HEADER_H + (com.stonebreak.rpg.skills.SkillRegistry.ALL.size() + weapons) * SKILL_ROW_H
                + SECTION_GAP + SECTION_HEADER_H + WTP_HINT_H;
    }

    private static float clamp(float v, float overflow) {
        return Math.clamp(v, 0f, Math.max(0f, overflow));
    }

    public void dispose() {
        ui.dispose();
    }

}
