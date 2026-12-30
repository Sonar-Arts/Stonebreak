package com.stonebreak.ui.characterCreation;

import com.stonebreak.ui.controls.Button;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.rpg.TalentSubTab;

/**
 * All mutable state for the character creation screen. Pure state plus its
 * buttons — no rendering, no input dispatch, no business actions.
 */
public final class CharacterCreationStateManager {

    private CharacterStats characterStats;
    /** The blank character creation started from: what right-click refunds stop at. */
    private CharacterStats.RpgSnapshot baseline;
    private CharacterCreationTab activeTab = CharacterCreationTab.BACKGROUND;

    private final Button backToWorldSelectButton;
    private final Button terrainMapperButton;
    private final Button undoButton;

    private float classScroll  = 0f;
    private float skillScroll  = 0f;
    private float featScroll   = 0f;

    private int selectedClassIndex = -1;

    /** The class tree: the node under the pointer, the last one clicked, and how far its grid overflows its clip. */
    private String classTreeHovered = null;
    private String classTreeSelected = null;
    private float classTreeOverflow = 0f;

    private TalentSubTab talentSubTab = TalentSubTab.CLASS_ABILITIES;
    /** The Skills pane's clip (General and Weapons sections, one scroll) height, as last laid out. */
    private float skillViewport = 320f;


    public CharacterCreationStateManager() {
        this.characterStats = new CharacterStats(null);
        this.baseline = characterStats.snapshotRpgState();
        this.backToWorldSelectButton = new Button("World Select");
        this.terrainMapperButton     = new Button("Terrain Mapper");
        this.undoButton              = new Button("Undo");
    }

    public CharacterStats getCharacterStats() { return characterStats; }
    public CharacterStats.RpgSnapshot getBaseline() { return baseline; }

    public CharacterCreationTab getActiveTab()              { return activeTab; }
    public void setActiveTab(CharacterCreationTab tab)      { this.activeTab = tab; }

    public Button getBackToWorldSelectButton() { return backToWorldSelectButton; }
    public Button getTerrainMapperButton()     { return terrainMapperButton; }
    public Button getUndoButton()              { return undoButton; }

    public float getClassScroll()           { return classScroll; }
    public void  setClassScroll(float v)    { this.classScroll = v; }

    public float getSkillScroll()           { return skillScroll; }
    public void  setSkillScroll(float v)    { this.skillScroll = v; }

    public float getFeatScroll()            { return featScroll; }
    public void  setFeatScroll(float v)     { this.featScroll = v; }

    public int  getSelectedClassIndex()     { return selectedClassIndex; }

    /** Shows class {@code i}: its tree back at the top, nothing hovered or clicked in it yet. */
    public void setSelectedClassIndex(int i) {
        this.selectedClassIndex = i;
        this.classScroll = 0f;
        this.classTreeHovered = null;
        this.classTreeSelected = null;
    }

    /** The pointer over a tree node ({@code key}), or off every node (null or empty). */
    public void setClassTreeHovered(String key) { this.classTreeHovered = key == null || key.isEmpty() ? null : key; }
    public void setClassTreeSelected(String key) { this.classTreeSelected = key; }

    /** The node the tree's detail panel describes: the hovered one, else the last one clicked; null: the passive. */
    public String getClassTreeFocus() { return classTreeHovered != null ? classTreeHovered : classTreeSelected; }

    /** How far the tree grid's content overflows its clip (the class scroll's extent), as last laid out. */
    public float getClassTreeOverflow()        { return classTreeOverflow; }
    public void  setClassTreeOverflow(float v) { this.classTreeOverflow = v; }

    public TalentSubTab getTalentSubTab()             { return talentSubTab; }
    public void         setTalentSubTab(TalentSubTab t) { this.talentSubTab = t; }

    public float getSkillViewport()        { return skillViewport; }
    public void  setSkillViewport(float v) { this.skillViewport = v; }


    /**
     * Appearance-only mode (#459): the screen was opened from a world to change the player's look - only the Looks
     * tab, and Back / Done return to the game. Null = normal character creation.
     */
    private com.stonebreak.core.GameState appearanceReturn;

    public boolean isAppearanceOnly() { return appearanceReturn != null; }

    /** Enters appearance-only mode; {@code returnTo} is where Back / Done go. */
    public void enterAppearance(com.stonebreak.core.GameState returnTo) {
        this.appearanceReturn = returnTo;
        this.activeTab = CharacterCreationTab.LOOKS;
    }

    /** Leaves appearance-only mode; where to go back to (null when not in it). */
    public com.stonebreak.core.GameState exitAppearance() {
        com.stonebreak.core.GameState r = appearanceReturn;
        appearanceReturn = null;
        return r;
    }

    /** Discards all progress and resets to the default blank-character state. */
    public void reset() {
        this.characterStats    = new CharacterStats(null);
        this.baseline          = characterStats.snapshotRpgState();
        this.activeTab         = CharacterCreationTab.BACKGROUND;
        this.classScroll       = 0f;
        this.skillScroll       = 0f;
        this.featScroll        = 0f;
        this.selectedClassIndex = -1;
        this.classTreeHovered   = null;
        this.classTreeSelected  = null;
        this.classTreeOverflow  = 0f;
        this.talentSubTab       = TalentSubTab.CLASS_ABILITIES;
    }
}
