package com.stonebreak.mobs.entities.ai.behavior;

import org.joml.Vector3dc;

/**
 * Closing in on something to fight ({@code sbg_mind_close_in}): walk toward it until within a working distance, then plant
 * feet and keep facing it while the attack behaviour cuts in. Shared by every chase — the player
 * ({@link PursuePlayerBehavior}) and a goblin's prey alike. One per behaviour: it remembers whether
 * it is holding, so the path is stopped once rather than every tick.
 */
public final class CloseIn {

    private boolean holding;

    /**
     * @param holdDistance stop closing in once this near, and just face the target
     * @return whether the mob is holding (in position) rather than still closing in
     */
    public boolean toward(AiContext context, Vector3dc point, float holdDistance, float speedMultiplier) {
        holding = context.closeIn(point, holdDistance, speedMultiplier, holding);
        return holding;
    }

    public boolean holding() {
        return holding;
    }

    public void reset() {
        holding = false;
    }
}
