package com.stonebreak.player.combat;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_pool;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Tracks player mana: libstonebreak's {@code sbg_pool}. Regenerates continuously at a rate driven by WIS score
 * via Player.updateDerivedStats(). Spent by Arcanist spell casts.
 */
public class ManaController {

    private final MemorySegment mana = sbg_pool.allocate(Arena.ofAuto());

    public ManaController(float maxMana, float regenRate) {
        CharacterAbi.sbg_pool_init(mana, maxMana, regenRate);
    }

    public void update(float dt) {
        CharacterAbi.sbg_mana_tick(mana, dt);
    }

    public float getMana()    { return sbg_pool.get_now(mana); }
    public float getMaxMana() { return sbg_pool.get_most(mana); }

    public boolean isInfinite() { return sbg_pool.get_infinite(mana) != 0; }

    /** /infinite mana (cheats): spends are free and the pool stays full. Never saved. */
    public void setInfinite(boolean infinite) {
        CharacterAbi.sbg_pool_infinite(mana, infinite ? 1 : 0);
    }

    /** Deducts the cost if affordable. Returns false (and deducts nothing) otherwise. */
    public boolean trySpend(float cost) {
        return CharacterAbi.sbg_pool_spend(mana, cost) == 1;
    }

    /** Returns previously spent mana (e.g. when a cast fails after payment), clamped to max. */
    public void refund(float amount) {
        CharacterAbi.sbg_pool_refund(mana, amount);
    }

    public void setMaxMana(float newMax) {
        CharacterAbi.sbg_pool_most(mana, newMax);
    }

    public void setRegenRate(float regenRate) {
        sbg_pool.set_regen(mana, regenRate);
    }
}
