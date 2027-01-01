package com.stonebreak.frozen;

/**
 * Tracks player mana. Regenerates continuously at a rate driven by WIS score
 * via Player.updateDerivedStats(). Spent by Arcanist spell casts.
 */
public class FrozenManaController {

    private float mana;
    private float maxMana;
    private float regenRate;
    /** /infinite mana (cheats): spends are free and the pool stays full. Never saved. */
    private boolean infinite;

    public FrozenManaController(float maxMana, float regenRate) {
        this.maxMana = maxMana;
        this.regenRate = regenRate;
        this.mana = maxMana;
    }

    public void update(float dt) {
        mana = infinite ? maxMana : Math.min(maxMana, mana + regenRate * dt);
    }

    public float getMana()    { return mana; }
    public float getMaxMana() { return maxMana; }

    public boolean isInfinite() { return infinite; }

    /** Turning it on also fills the pool. */
    public void setInfinite(boolean infinite) {
        this.infinite = infinite;
        if (infinite) mana = maxMana;
    }

    /** Deducts the cost if affordable. Returns false (and deducts nothing) otherwise. */
    public boolean trySpend(float cost) {
        if (infinite) return true;
        if (mana < cost) return false;
        mana -= cost;
        return true;
    }

    /** Returns previously spent mana (e.g. when a cast fails after payment), clamped to max. */
    public void refund(float amount) {
        mana = Math.min(maxMana, mana + amount);
    }

    public void setMaxMana(float newMax) {
        float diff = newMax - this.maxMana;
        this.maxMana = newMax;
        if (diff > 0) mana = Math.min(maxMana, mana + diff);
        else          mana = Math.min(mana, maxMana);
    }

    public void setRegenRate(float regenRate) {
        this.regenRate = regenRate;
    }
}
