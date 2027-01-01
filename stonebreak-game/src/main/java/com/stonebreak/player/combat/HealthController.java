package com.stonebreak.player.combat;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_health;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Owns player health, death flag, and spawn-protection window: libstonebreak's {@code sbg_health} ({@code stonebreak/character.h}). Damage requests from
 * other subsystems (fall damage, combat) funnel through damage(); death is a terminal
 * state cleared only by {@link DeathHandler#respawn()}.
 *
 * <p>In a session the server owns the health (issue #343): this becomes its mirror, set by
 * {@link #applyServerState}, and the local damage sources stand down
 * ({@code MultiplayerSession.serverOwnsPlayerHealth}).
 */
public class HealthController {

    private final MemorySegment health = sbg_health.allocate(Arena.ofAuto());

    public HealthController() {
        CharacterAbi.sbg_health_init(health);
    }

    public void updateSpawnProtection(float deltaTime, boolean onGround) {
        int ended = CharacterAbi.sbg_health_tick(health, deltaTime, onGround ? 1 : 0);
        if ((ended & CharacterAbi.SBG_PROTECTION_OVER) != 0) {
            System.out.println("Spawn protection ended - fall damage now active");
        }
        if ((ended & CharacterAbi.SBG_PROTECTION_LANDED) != 0) {
            System.out.println("Spawn protection ended early - player safely on ground");
        }
    }

    public void damage(float amount) {
        if (isDead()) return;
        System.out.println("DEBUG: Player took " + amount + " damage. Health: " + getHealth() + " -> " + (getHealth() - amount));
        if (CharacterAbi.sbg_health_hurt(health, amount) == 1) {
            System.out.println("DEBUG: Health <= 0, triggering death");
        }
    }

    public void heal(float amount) {
        CharacterAbi.sbg_health_heal(health, amount);
    }

    public float getHealth() { return sbg_health.get_now(health); }
    public float getMaxHealth() { return sbg_health.get_most(health); }
    public boolean isDead() { return sbg_health.get_dead(health) != 0; }
    public int getHearts() { return CharacterAbi.sbg_health_hearts(health); }

    public void setHealth(float health) { sbg_health.set_now(this.health, health); }

    /** A raised maximum adds the difference, a lowered one only clamps. */
    public void applyNewMaxHealth(float newMax) {
        CharacterAbi.sbg_health_most(health, newMax);
    }

    public void enableSpawnProtection() {
        CharacterAbi.sbg_health_protect(health);
    }

    public boolean hasSpawnProtection() { return sbg_health.get_is_protected(health) != 0; }

    public void restoreFullHealth() {
        CharacterAbi.sbg_health_fill(health);
    }

    /**
     * The server's word on this player's health (#343): health and maximum outright, and a
     * death the server decided ({@link DeathHandler} runs its side effects next frame). A
     * respawn is the caller's business — it needs the death handler's reset.
     */
    public void applyServerState(float health, float maxHealth, boolean dead) {
        CharacterAbi.sbg_health_mirror(this.health, health, maxHealth, dead ? 1 : 0);
    }
}
