package com.stonebreak.player.combat;

import com.stonebreak.util.SimClock;
import com.stonebreak.audio.EntitySounds;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.player.Player;
import org.joml.Vector3d;

/**
 * The local player held in a Dire Vulture's talons: what they may not do (swing, switch or use
 * anything, cast anything but an area spell) and the cue shown when they try. Whether they are held
 * is {@link com.stonebreak.vehicles.PlayerRiding#isCaptive()}'s to say; the server refuses the same
 * things on its own account.
 */
public final class ConstrainedGuard {

    /** The struggle heard on a refusal, bound by the vulture's SBE. */
    public static final String EVENT_STRUGGLE = "struggle";

    /** Refusals closer together than this are one: a held key asks every frame. */
    static final long REFUSAL_GAP_NANOS = 350_000_000L;

    private long lastRefusalNanos;
    private int refusals;

    /** Whether {@code player} is held. */
    public static boolean isConstrained(Player player) {
        return player != null && player.getRiding().isCaptive();
    }

    /**
     * Asked before anything a held player may not do: false when {@code player} is free, else true,
     * and the struggle shows and sounds.
     */
    public boolean refuses(Player player) {
        if (!isConstrained(player)) {
            return false;
        }
        if (noteRefusal(SimClock.nanoTime())) {
            Vector3d at = player.getPosition();
            EntitySounds.playAt(EntityType.DIRE_VULTURE, EVENT_STRUGGLE, at.x, at.y + 1.0, at.z);
        }
        return true;
    }

    /** The talons just closed on {@code player}: whatever they were in the middle of is broken off. */
    public void onSeized(Player player) {
        player.getBowController().cancel();
        player.getArcanistAbilities().interrupt(player);
        player.getBerserkerAbilities().interrupt();
        player.getRangerAbilities().interrupt();
        player.getDodge().interrupt();
        player.stopBreakingBlock();
        player.setActiveBobber(null);
        player.getStaminaController().setSprinting(false);
        closeItemScreens();
    }

    /** Closes a container, inventory or runes screen; the pause menu and chat stay. */
    private static void closeItemScreens() {
        Game game = Game.getInstance();
        GameState state = game != null ? game.getState() : null;
        if (state == null) {
            return;
        }
        switch (state) {
            // The death hook does just this: held stacks go back, no "save changes?" stands in the way.
            case INVENTORY_UI, CHARACTER_SHEET_UI, FURNACE_UI, CHEST_UI, RUNES_UI ->
                    game.getStateController().onPlayerDied();
            default -> { }
        }
    }

    /** Counts a refusal at {@code now}; false when it belongs to the last one. */
    boolean noteRefusal(long now) {
        if (refusals > 0 && now - lastRefusalNanos < REFUSAL_GAP_NANOS) {
            return false;
        }
        lastRefusalNanos = now;
        refusals++;
        return true;
    }

    /** How many attempts were refused so far; the HUD shakes the hotbar each time it goes up. */
    public int refusals() {
        return refusals;
    }
}
