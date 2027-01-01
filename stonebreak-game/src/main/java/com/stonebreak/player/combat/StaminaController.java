package com.stonebreak.player.combat;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_pool;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Tracks player stamina: libstonebreak's {@code sbg_pool}. Drains while sprinting, regenerates otherwise.
 * Max stamina is driven by DEX score via Player.updateDerivedStats().
 */
public class StaminaController {

    private final MemorySegment stamina = sbg_pool.allocate(Arena.ofAuto());

    public StaminaController(float maxStamina) {
        CharacterAbi.sbg_pool_init(stamina, maxStamina, 0);
    }

    public void setSprinting(boolean sprinting) {
        sbg_pool.set_sprinting(stamina, sprinting ? 1 : 0);
    }

    public void update(float dt) {
        CharacterAbi.sbg_stamina_tick(stamina, dt);
    }

    public boolean isInfinite() { return sbg_pool.get_infinite(stamina) != 0; }

    /** /infinite stamina (cheats): nothing drains it and the pool stays full. Never saved. */
    public void setInfinite(boolean infinite) {
        CharacterAbi.sbg_pool_infinite(stamina, infinite ? 1 : 0);
    }

    /** True when at least {@code amount} stamina is available to spend. */
    public boolean canAfford(float amount) { return CharacterAbi.sbg_pool_has(stamina, amount) == 1; }

    /** Spends {@code amount} stamina if affordable; returns true on success. */
    public boolean consume(float amount) {
        return CharacterAbi.sbg_pool_spend(stamina, amount) == 1;
    }

    public boolean hasStamina()  { return isInfinite() || getStamina() > 0; }
    public boolean isSprinting() { return sbg_pool.get_sprinting(stamina) != 0; }
    public float getStamina()   { return sbg_pool.get_now(stamina); }
    public float getMaxStamina() { return sbg_pool.get_most(stamina); }

    public void setMaxStamina(float newMax) {
        CharacterAbi.sbg_pool_most(stamina, newMax);
    }
}
