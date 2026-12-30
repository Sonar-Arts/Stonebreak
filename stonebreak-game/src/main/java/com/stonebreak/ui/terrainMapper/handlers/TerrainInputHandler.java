package com.stonebreak.ui.terrainMapper.handlers;

import com.openmason.engine.ui.masonry.MClipboard;
import com.stonebreak.ui.terrainMapper.managers.TerrainMapperStateManager;

import static com.openmason.engine.input.InputCodes.KEY_BACKSPACE;
import static com.openmason.engine.input.InputCodes.KEY_ENTER;
import static com.openmason.engine.input.InputCodes.KEY_ESCAPE;
import static com.openmason.engine.input.InputCodes.KEY_T;
import static com.openmason.engine.input.InputCodes.KEY_TAB;
import static com.openmason.engine.input.InputCodes.KEY_V;
import static com.openmason.engine.input.InputCodes.MOD_CONTROL;
import static com.openmason.engine.input.InputCodes.PRESS;
import static com.openmason.engine.input.InputCodes.REPEAT;

/**
 * Keyboard and character input for the terrain mapper, from the GLFW key and
 * character callbacks, so Tab / Enter / Escape fire exactly once per press.
 * Character input is straight passthrough to the active text field via
 * {@link TerrainMapperStateManager}.
 */
public final class TerrainInputHandler {

    private final TerrainMapperStateManager state;
    private final TerrainActionHandler actions;

    public TerrainInputHandler(TerrainMapperStateManager state, TerrainActionHandler actions) {
        this.state = state;
        this.actions = actions;
    }

    public void handleCharacterInput(char character) {
        state.appendToActiveField(character);
    }

    public void handleKeyInput(int key, int action, int mods) {
        if (action != PRESS && action != REPEAT) return;
        boolean ctrl = (mods & MOD_CONTROL) != 0;
        switch (key) {
            case KEY_BACKSPACE -> state.backspaceActiveField();
            case KEY_TAB       -> state.toggleActiveField();
            case KEY_ENTER     -> actions.createWorld();
            case KEY_ESCAPE    -> actions.goBack();
            // GLFW emits no character event for control combos, so paste lands here.
            case KEY_V         -> { if (ctrl) state.appendToActiveField(MClipboard.read()); }
            // Terrain scale (1:4 / 1:2) for the new world until the document has its own control.
            case KEY_T         -> { if (ctrl) state.cycleScale(); }
            default                 -> { /* ignore */ }
        }
    }
}
