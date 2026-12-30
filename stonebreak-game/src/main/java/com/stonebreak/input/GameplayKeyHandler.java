package com.stonebreak.input;

import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.player.Player;

import com.openmason.engine.input.ActionKeys;
import com.openmason.engine.input.InputCodes;
import com.openmason.engine.input.MouseButtons;


/**
 * Per-frame gameplay input while in the PLAYING state: movement, flight,
 * dodge/stealth, class ability casts, continuous block breaking, and hotbar
 * slot keys. Every key is a {@link GameplayAction} (#96); the defaults are WASD,
 * Space, Shift, Ctrl, Left Alt, R, F and 1–9.
 */
final class GameplayKeyHandler {

    private final ActionKeys<GameplayAction> keys;
    private final MouseButtons mouse;
    private final HotbarSelector hotbar;

    // Stealth toggles on the crouch action going down while either of its keys is
    // held (held state, not a per-key edge), so that state is tracked here directly.
    private boolean stealthKeyHeld;
    /** Whether the player was held in talons last frame. */
    private boolean wasCaptive;

    GameplayKeyHandler(ActionKeys<GameplayAction> keys, MouseButtons mouse, HotbarSelector hotbar) {
        this.keys = keys;
        this.mouse = mouse;
        this.hotbar = hotbar;
    }

    /**
     * Class ability casts on shared keys: R = Rampage (Berserker) / Snare (Ranger) /
     * Mirrored Deceit (Illusionist) / Shadow Step (Rogue), F = Skull Crusher / Culling Shot /
     * Fracture / Caltrop Scatter; the Arcanist casts its spell slots on their own keys
     * (Z/X/V/C by default) and its cantrip on G. Every controller self-gates on the selected class and unlock, so
     * each press acts through at most one class and is harmless for the others.
     */
    void pollClassAbilityKeys(Player player) {
        if (Game.getInstance().getState() != GameState.PLAYING) {
            // Forget held state outside gameplay so a key held across the
            // transition back into PLAYING still casts immediately.
            keys.reset(GameplayAction.ABILITY_PRIMARY);
            keys.reset(GameplayAction.ABILITY_SECONDARY);
            for (int i = 0; GameplayAction.spellSlot(i) != null; i++) {
                keys.reset(GameplayAction.spellSlot(i));
            }
            keys.reset(GameplayAction.CAST_CANTRIP);
            player.getArcanistAbilities().releaseHeldKeys(); // a menu opened mid-flame puts it out
            return;
        }

        if (keys.pressedOnce(GameplayAction.ABILITY_PRIMARY) && !player.getConstrained().refuses(player)) {
            player.getBerserkerAbilities().tryCastRampage(player);
            player.getRangerAbilities().tryCastSnare(player);
            player.getIllusionistAbilities().tryCastMirroredDeceit(player);
            player.getRogueAbilities().tryCastShadowStep(player);
        }

        if (keys.pressedOnce(GameplayAction.ABILITY_SECONDARY) && !player.getConstrained().refuses(player)) {
            player.getBerserkerAbilities().tryCastSkullCrusher(player, player.getRaycastEngine());
            player.getRangerAbilities().tryCastCullingShot(player);
            player.getIllusionistAbilities().tryCastFracture(player);
            player.getRogueAbilities().tryCastCaltropScatter(player);
        }

        for (int i = 0; GameplayAction.spellSlot(i) != null; i++) {
            if (keys.pressedOnce(GameplayAction.spellSlot(i))) {
                player.getArcanistAbilities().tryCastSlot(player, i);
            }
            // A held spell lasts while its slot's key stays down.
            player.getArcanistAbilities().setSlotHeld(i, keys.held(GameplayAction.spellSlot(i)));
        }
        if (keys.pressedOnce(GameplayAction.CAST_CANTRIP)) {
            player.getArcanistAbilities().tryCastCantrip(player);
        }
        // A channelled cantrip (Ember's flame) burns while the key stays down.
        player.getArcanistAbilities().setCantripHeld(keys.held(GameplayAction.CAST_CANTRIP)
                || com.stonebreak.core.dev.AutoGust.holdingCantrip());
    }

    /** Runs the PLAYING-state per-frame input: movement, flight, breaking, hotbar keys. */
    void processPlaying(Player player) {
        boolean moveForward = keys.held(GameplayAction.MOVE_FORWARD);
        boolean moveBackward = keys.held(GameplayAction.MOVE_BACK);
        boolean moveLeft = keys.held(GameplayAction.MOVE_LEFT);
        boolean moveRight = keys.held(GameplayAction.MOVE_RIGHT);
        boolean jump = keys.held(GameplayAction.JUMP);
        boolean shift = keys.held(GameplayAction.SPRINT);
        boolean crouch = keys.held(GameplayAction.CROUCH);

        // Held in talons: walking keys do nothing; getting out, dodging, sneaking and swinging are refused.
        if (player.getRiding().isCaptive()) {
            boolean crouchPressed = crouch && !stealthKeyHeld;
            stealthKeyHeld = crouch;
            // Every edge is read, so a key still down when they are let go is not a new press then.
            boolean struggles = keys.pressedOnce(GameplayAction.SPRINT) | keys.pressedOnce(GameplayAction.DODGE)
                    | crouchPressed | mouse.isDown(InputCodes.MOUSE_BUTTON_LEFT);
            // What was already down as the talons closed (running away, say) is no attempt to get out.
            if (struggles && wasCaptive) {
                player.getConstrained().refuses(player);
            }
            wasCaptive = true;
            player.stopBreakingBlock();
            hotbar.pollNumberKeys(keys);
            return;
        }
        wasCaptive = false;

        // Seated in a vehicle: WASD pulls the oars (in the rower's seat), Shift gets out. No
        // walking, dodging, stealth or flight from a seat.
        if (player.getRiding().isRiding()) {
            player.getRiding().setKeys(moveForward, moveBackward, moveLeft, moveRight);
            if (keys.pressedOnce(GameplayAction.SPRINT)) {
                player.getRiding().requestDismount(player);
            }
            processWorldActions(player);
            return;
        }

        // Universal dodge (all classes): edge-triggered dash (Left Alt by default). Read here, after
        // the WASD state is captured this frame, so the dash follows live input rather than
        // residual momentum. Fires independent of the movement-lock guard below.
        if (keys.pressedOnce(GameplayAction.DODGE)) {
            player.tryDodge(moveForward, moveBackward, moveLeft, moveRight);
        }

        // Universal stealth toggle (all classes): edge-triggered on crouch (either Ctrl by default). Not while
        // flying (Ctrl also drives flight descent), where stealth has no meaning.
        if (crouch && !stealthKeyHeld) {
            stealthKeyHeld = true;
            if (!player.isFlying()) {
                player.getStealth().toggle(player);
            }
        } else if (!crouch) {
            stealthKeyHeld = false;
        }

        // Movement is suppressed mid-Rampage / mid-Skull-Crusher-windup / mid-Culling-
        // Shot-dash, which drive the player directly and would otherwise fight with
        // normal input-driven movement.
        if (!player.isAbilityMovementLocked()) {
            player.processMovement(moveForward, moveBackward, moveLeft, moveRight, jump, shift, crouch);
        }

        // Flight controls: Space for ascent, Ctrl for descent.
        if (player.isFlying()) {
            if (jump) {
                player.processFlightAscent(shift);
            }
            if (crouch) {
                player.processFlightDescent(shift);
            }
        }

        processWorldActions(player);
    }

    /** Continuous block breaking while the left button is held, and the hotbar number keys. */
    private void processWorldActions(Player player) {
        if (mouse.isDown(InputCodes.MOUSE_BUTTON_LEFT)) {
            player.startBreakingBlock();
        } else {
            player.stopBreakingBlock();
        }

        hotbar.pollNumberKeys(keys);
    }
}
