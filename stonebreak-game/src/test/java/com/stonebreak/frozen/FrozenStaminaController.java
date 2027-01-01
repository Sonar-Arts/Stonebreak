package com.stonebreak.frozen;

import static com.stonebreak.player.PlayerConstants.STAMINA_DRAIN_RATE;
import static com.stonebreak.player.PlayerConstants.STAMINA_REGEN_RATE;

/**
 * Tracks player stamina. Drains while sprinting, regenerates otherwise.
 * Max stamina is driven by DEX score via Player.updateDerivedStats().
 */
public class FrozenStaminaController {

    private float stamina;
    private float maxStamina;
    private boolean sprinting;
    /** /infinite stamina (cheats): nothing drains it and the pool stays full. Never saved. */
    private boolean infinite;

    public FrozenStaminaController(float maxStamina) {
        this.maxStamina = maxStamina;
        this.stamina = maxStamina;
    }

    public void setSprinting(boolean sprinting) {
        this.sprinting = sprinting;
    }

    public void update(float dt) {
        if (infinite) {
            stamina = maxStamina;
        } else if (sprinting) {
            stamina = Math.max(0, stamina - STAMINA_DRAIN_RATE * dt);
        } else {
            stamina = Math.min(maxStamina, stamina + STAMINA_REGEN_RATE * dt);
        }
    }

    public boolean isInfinite() { return infinite; }

    /** Turning it on also fills the pool. */
    public void setInfinite(boolean infinite) {
        this.infinite = infinite;
        if (infinite) stamina = maxStamina;
    }

    /** True when at least {@code amount} stamina is available to spend. */
    public boolean canAfford(float amount) { return infinite || stamina >= amount; }

    /** Spends {@code amount} stamina if affordable; returns true on success. */
    public boolean consume(float amount) {
        if (infinite) return true;
        if (stamina < amount) return false;
        stamina = Math.max(0f, stamina - amount);
        return true;
    }

    public boolean hasStamina()  { return infinite || stamina > 0; }
    public boolean isSprinting() { return sprinting; }
    public float getStamina()   { return stamina; }
    public float getMaxStamina() { return maxStamina; }

    public void setMaxStamina(float newMax) {
        float diff = newMax - this.maxStamina;
        this.maxStamina = newMax;
        if (diff > 0) stamina = Math.min(maxStamina, stamina + diff);
        else          stamina = Math.min(stamina, maxStamina);
    }
}
