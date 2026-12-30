package com.stonebreak.input;

import java.util.Arrays;

import com.openmason.engine.input.ActionMap;

import static com.openmason.engine.input.InputCodes.KEY_1;
import static com.openmason.engine.input.InputCodes.KEY_A;
import static com.openmason.engine.input.InputCodes.KEY_B;
import static com.openmason.engine.input.InputCodes.KEY_C;
import static com.openmason.engine.input.InputCodes.KEY_D;
import static com.openmason.engine.input.InputCodes.KEY_E;
import static com.openmason.engine.input.InputCodes.KEY_ESCAPE;
import static com.openmason.engine.input.InputCodes.KEY_F;
import static com.openmason.engine.input.InputCodes.KEY_G;
import static com.openmason.engine.input.InputCodes.KEY_H;
import static com.openmason.engine.input.InputCodes.KEY_LEFT_ALT;
import static com.openmason.engine.input.InputCodes.KEY_LEFT_CONTROL;
import static com.openmason.engine.input.InputCodes.KEY_LEFT_SHIFT;
import static com.openmason.engine.input.InputCodes.KEY_Q;
import static com.openmason.engine.input.InputCodes.KEY_R;
import static com.openmason.engine.input.InputCodes.KEY_RIGHT_CONTROL;
import static com.openmason.engine.input.InputCodes.KEY_RIGHT_SHIFT;
import static com.openmason.engine.input.InputCodes.KEY_S;
import static com.openmason.engine.input.InputCodes.KEY_SPACE;
import static com.openmason.engine.input.InputCodes.KEY_T;
import static com.openmason.engine.input.InputCodes.KEY_V;
import static com.openmason.engine.input.InputCodes.KEY_W;
import static com.openmason.engine.input.InputCodes.KEY_X;
import static com.openmason.engine.input.InputCodes.KEY_Z;

/**
 * Stonebreak's polled gameplay actions (#96): the game declares the action set and its default keys,
 * the engine's {@link ActionMap} owns matching and the settings wire form. The defaults are exactly
 * the keys that used to be hard-coded in the handlers. Developer function keys (F1-F8) stay plain key
 * constants in {@link DebugKeyHandler}; UI navigation is the UI layer's {@code UiActionMap}.
 */
public enum GameplayAction {

    MOVE_FORWARD("move.forward", KEY_W),
    MOVE_BACK("move.back", KEY_S),
    MOVE_LEFT("move.left", KEY_A),
    MOVE_RIGHT("move.right", KEY_D),
    JUMP("move.jump", KEY_SPACE),
    /** Sprint on the ground, faster flight; also gets out of a seat. */
    SPRINT("move.sprint", KEY_LEFT_SHIFT, KEY_RIGHT_SHIFT),
    /** Crouch, flight descent, and the stealth toggle (on its press). */
    CROUCH("move.crouch", KEY_LEFT_CONTROL, KEY_RIGHT_CONTROL),
    DODGE("combat.dodge", KEY_LEFT_ALT),
    /** Rampage / Snare / Mirrored Deceit / Shadow Step, by class. */
    ABILITY_PRIMARY("combat.ability.primary", KEY_R),
    /** Skull Crusher / Culling Shot / Fracture / Caltrop Scatter, by class. */
    ABILITY_SECONDARY("combat.ability.secondary", KEY_F),
    /** Arcanist: cast spell slot 1-4. */
    SPELL_SLOT_1("combat.spell.1", KEY_Z),
    SPELL_SLOT_2("combat.spell.2", KEY_X),
    SPELL_SLOT_3("combat.spell.3", KEY_V),
    SPELL_SLOT_4("combat.spell.4", KEY_C),
    /** Arcanist: cast the chosen cantrip (mana only, never runes). */
    CAST_CANTRIP("combat.cantrip", KEY_G),
    /** Arcanist: open the Runes screen (spellings, cantrip, rest). */
    RUNE_POUCH("ui.runes", KEY_H),
    /** Close the topmost surface, else toggle the pause menu. */
    PAUSE("ui.pause", KEY_ESCAPE),
    INVENTORY("ui.inventory", KEY_E),
    CHARACTER("ui.character", KEY_B),
    CHAT("ui.chat", KEY_T),
    DROP_ITEM("item.drop", KEY_Q),
    HOTBAR_1("hotbar.1", KEY_1),
    HOTBAR_2("hotbar.2", KEY_1 + 1),
    HOTBAR_3("hotbar.3", KEY_1 + 2),
    HOTBAR_4("hotbar.4", KEY_1 + 3),
    HOTBAR_5("hotbar.5", KEY_1 + 4),
    HOTBAR_6("hotbar.6", KEY_1 + 5),
    HOTBAR_7("hotbar.7", KEY_1 + 6),
    HOTBAR_8("hotbar.8", KEY_1 + 7),
    HOTBAR_9("hotbar.9", KEY_1 + 8);

    /** Every action, by its wire id. */
    public static final ActionMap.ActionSet<GameplayAction> ACTIONS =
            ActionMap.ActionSet.ofEnum(GameplayAction.class, GameplayAction::id);

    private static final GameplayAction[] HOTBAR = {
        HOTBAR_1, HOTBAR_2, HOTBAR_3, HOTBAR_4, HOTBAR_5, HOTBAR_6, HOTBAR_7, HOTBAR_8, HOTBAR_9};

    private static final ActionMap<GameplayAction> DEFAULTS = createDefaults();

    private final String id;
    private final int[] defaultKeys;

    GameplayAction(String id, int... defaultKeys) {
        this.id = id;
        this.defaultKeys = defaultKeys;
    }

    /** Stable settings id ({@code "move.forward"}). */
    public String id() {
        return id;
    }

    private static final GameplayAction[] SPELL_SLOTS = {SPELL_SLOT_1, SPELL_SLOT_2, SPELL_SLOT_3, SPELL_SLOT_4};

    /** The cast action for spell slot {@code index} (0-based), or null past the last slot. */
    public static GameplayAction spellSlot(int index) {
        return index >= 0 && index < SPELL_SLOTS.length ? SPELL_SLOTS[index] : null;
    }

    /** The default key as a short label ("Z"), for HUD hints; the id for keys without one. */
    public String defaultKeyName() {
        int key = defaultKeys.length == 0 ? -1 : defaultKeys[0];
        if ((key >= KEY_A && key <= KEY_Z) || (key >= KEY_1 - 1 && key <= KEY_1 + 8)) {
            return String.valueOf((char) key);
        }
        return id;
    }

    /** The hotbar-slot action for slot {@code index} (0-based), or null past slot 9. */
    public static GameplayAction hotbar(int index) {
        return index >= 0 && index < HOTBAR.length ? HOTBAR[index] : null;
    }

    /** Today's keys: every action bound with any modifiers held. */
    public static ActionMap<GameplayAction> defaults() {
        return DEFAULTS;
    }

    private static ActionMap<GameplayAction> createDefaults() {
        ActionMap<GameplayAction> map = ActionMap.empty(ACTIONS);
        for (GameplayAction a : values()) {
            map = map.withAnyKeys(a, Arrays.copyOf(a.defaultKeys, a.defaultKeys.length));
        }
        return map;
    }
}
