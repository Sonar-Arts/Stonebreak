package com.stonebreak.mobs.entities.ai.behavior;

import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.ai.perception.Loudness;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.function.Consumer;

/**
 * Where the nearest player is, as far as a behaviour is concerned.
 *
 * <p>A seam rather than a direct {@code Game.getPlayer()} call, for two reasons: behaviours become
 * testable without booting the game, and mob AI runs on the server tick thread, where the client's
 * player is both the wrong answer (it is only the host) and another thread's state. The
 * authoritative world is handed a locator over the connected roster by the integrated server
 * ({@code network.server.ServerPlayerLocator}); mobs reach it through {@link #ofWorld}.
 */
public interface PlayerLocator {

    /**
     * Writes the position of the player nearest {@code from} into {@code out}.
     *
     * @return {@code out} when a player was found, {@code null} when there is nobody to find
     */
    Vector3d nearestPlayer(Vector3dc from, Vector3d out);

    /**
     * Whether the player nearest {@code from} is sprinting. Skittish mobs notice a running player
     * from further away than a walking one.
     */
    default boolean nearestPlayerSprinting(Vector3dc from) {
        return false;
    }

    /**
     * Whether nothing solid stands between {@code eye} and the body of the player nearest
     * {@code from}. Open by default, so stubs and tests need not model terrain.
     */
    default boolean canSeeNearestPlayer(Vector3dc from, Vector3dc eye) {
        return true;
    }

    /**
     * Hurts the player nearest {@code from} and shoves them horizontally away from it. The seam a
     * hostile behaviour lands its blow through, so attack timing stays testable without a player.
     *
     * @param knockback horizontal push speed in blocks per second; 0 for none
     * @return whether a player was there to take the hit
     */
    default boolean hurtNearestPlayer(Vector3dc from, float amount, float knockback) {
        return false;
    }

    /**
     * Hurts the player whose body {@code point} is inside (grown by {@code margin}) — a
     * projectile's hit (issue #343). No knockback: an arrow stings, it does not shove. A player's
     * own shot never hits them, and hits another player only where the world allows PvP.
     *
     * @param ownerPlayerId the player who shot it, or -1 for a mob's shot
     * @return whether a player took the hit (the projectile is spent)
     */
    default boolean hitPlayerAt(Vector3dc point, float margin, DamageRoll roll, int ownerPlayerId) {
        return false;
    }

    /**
     * How loud the nearest player's movement is right now, on the {@link Loudness} scale, for
     * stealth awareness. The default knows only whether the player sprints; the server's roster
     * also knows stealth, pace and dodges from the replicated movement flags.
     */
    default float nearestPlayerLoudness(Vector3dc from) {
        return nearestPlayerSprinting(from) ? Loudness.SPRINT : 0.0f;
    }

    /** Whether the nearest player is fully stealthed — a smaller shape for mobs to pick out. */
    default boolean nearestPlayerStealthed(Vector3dc from) {
        return false;
    }

    /**
     * One player as a mob's senses take them in (#321). {@code id} names them to the targeted calls
     * ({@link #playerPosition}, {@link #canSeePlayer}, {@link #hurtPlayer}); {@code position} is a
     * fresh vector the receiver may keep.
     *
     * @param loudness     movement loudness on the {@link Loudness} scale, Stealth skill included
     * @param stealthed    fully stealthed: a smaller shape to pick out
     * @param stealthSkill Stealth skill points, which slow detection
     */
    record SensedPlayer(int id, Vector3d position, float loudness, boolean stealthed, float stealthSkill) {}

    /** The id a locator that cannot tell players apart gives its one player: "whoever is nearest". */
    int NEAREST = -1;

    /**
     * Hands every player within {@code radius} of {@code from} to {@code sink}, so a mob perceives
     * each of them and not just the nearest — a quiet player close by must not hide a loud one
     * further off. The default knows only the nearest player, as {@link #NEAREST}.
     */
    default void forEachPlayer(Vector3dc from, float radius, Consumer<SensedPlayer> sink) {
        Vector3d position = nearestPlayer(from, new Vector3d());
        if (position != null && position.distance(from) <= radius) {
            sink.accept(new SensedPlayer(NEAREST, position, nearestPlayerLoudness(from),
                    nearestPlayerStealthed(from), 0f));
        }
    }

    /**
     * Writes where player {@code id} is into {@code out}.
     *
     * @return {@code out}, or {@code null} once that player is gone; the default ignores the id and
     *         answers for the nearest player
     */
    default Vector3d playerPosition(int id, Vector3dc from, Vector3d out) {
        return nearestPlayer(from, out);
    }

    /** Whether nothing solid stands between {@code eye} and player {@code id}'s body. */
    default boolean canSeePlayer(int id, Vector3dc from, Vector3dc eye) {
        return canSeeNearestPlayer(from, eye);
    }

    /**
     * {@link #canSeePlayer}, but leaves do not block the view — for a mob at home in the canopy
     * that makes its victim out through the foliage.
     */
    default boolean canSeePlayerThroughLeaves(int id, Vector3dc from, Vector3dc eye) {
        return canSeePlayer(id, from, eye);
    }

    /** Hurts player {@code id}, shoved away from {@code from}; see {@link #hurtNearestPlayer}. */
    default boolean hurtPlayer(int id, Vector3dc from, float amount, float knockback) {
        return hurtNearestPlayer(from, amount, knockback);
    }

    /**
     * Writes the unit direction player {@code id} is looking in into {@code out} — what a mob that
     * must not be seen (the Vestige) reads to know when it is being watched.
     *
     * @return {@code out}, or {@code null} when the locator does not know (the default) or the
     *         player is gone
     */
    default Vector3f playerLook(int id, Vector3dc from, Vector3f out) {
        return null;
    }

    /**
     * Sets the player whose body {@code point} is inside (grown by {@code margin}) burning for
     * {@code seconds} at {@code damagePerSecond}; a projectile's lingering fire. Refreshes, never
     * stacks.
     *
     * @return whether a player was there to catch fire
     */
    default boolean ignitePlayerAt(Vector3dc point, float margin, float seconds, float damagePerSecond) {
        return false;
    }

    /** Whether any part of player {@code id} is in the water; not of one sitting in a boat. */
    default boolean isInWater(int id) {
        return false;
    }

    /**
     * Whether player {@code id} could be carried off now: alive, not flying or spectating, not asleep,
     * not in a boat, not already held. False by default: nobody to hold.
     */
    default boolean canSeizePlayer(int id) {
        return false;
    }

    /** Player {@code id}'s dexterity saving throw: 1d20 + DEX modifier against {@code dc}. */
    default boolean playerSaves(int id, int dc) {
        return true;
    }

    /**
     * Holds player {@code id} in {@code captor} (a {@linkplain com.stonebreak.vehicles.Rideable#isCaptor
     * captor}, whose replicated seat must name them from now on): they are constrained until
     * {@link #releasePlayer}, or until the captor is gone.
     *
     * @return whether they are held
     */
    default boolean seizePlayer(int id, com.stonebreak.vehicles.Rideable captor) {
        return false;
    }

    /** Whether {@code captor} still holds player {@code id} (they have not died or left). */
    default boolean holdsPlayer(int id, com.stonebreak.vehicles.Rideable captor) {
        return false;
    }

    /** Lets player {@code id} go; nothing when {@code captor} does not hold them. */
    default void releasePlayer(int id, com.stonebreak.vehicles.Rideable captor) {
    }

    /** Height above a player's feet that ranged attackers aim at and sight on. */
    float CHEST_HEIGHT = 1.1f;

    /** Height above a player's feet that they see from: the player character's eye height (#456). */
    static float eyeHeight() {
        return com.stonebreak.player.PlayerCharacter.get().eyeHeight();
    }

    /** Nobody to react to; for tests and for worlds with no players. */
    PlayerLocator NONE = (from, out) -> null;

    /**
     * Whoever the entity's own world says is around, resolved on every call: the connected roster
     * on the authoritative server world, nobody anywhere else. Resolved lazily because a mob is
     * built before its world is wired to a server, and because the world is the one thing that
     * knows which players share it.
     */
    static PlayerLocator ofWorld(Entity entity) {
        return new PlayerLocator() {
            @Override
            public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
                return players().nearestPlayer(from, out);
            }

            @Override
            public boolean nearestPlayerSprinting(Vector3dc from) {
                return players().nearestPlayerSprinting(from);
            }

            @Override
            public float nearestPlayerLoudness(Vector3dc from) {
                return players().nearestPlayerLoudness(from);
            }

            @Override
            public boolean nearestPlayerStealthed(Vector3dc from) {
                return players().nearestPlayerStealthed(from);
            }

            @Override
            public boolean canSeeNearestPlayer(Vector3dc from, Vector3dc eye) {
                return players().canSeeNearestPlayer(from, eye);
            }

            @Override
            public boolean hurtNearestPlayer(Vector3dc from, float amount, float knockback) {
                return players().hurtNearestPlayer(from, amount, knockback);
            }

            @Override
            public void forEachPlayer(Vector3dc from, float radius, Consumer<SensedPlayer> sink) {
                players().forEachPlayer(from, radius, sink);
            }

            @Override
            public Vector3d playerPosition(int id, Vector3dc from, Vector3d out) {
                return players().playerPosition(id, from, out);
            }

            @Override
            public boolean canSeePlayer(int id, Vector3dc from, Vector3dc eye) {
                return players().canSeePlayer(id, from, eye);
            }

            @Override
            public boolean canSeePlayerThroughLeaves(int id, Vector3dc from, Vector3dc eye) {
                return players().canSeePlayerThroughLeaves(id, from, eye);
            }

            @Override
            public boolean hurtPlayer(int id, Vector3dc from, float amount, float knockback) {
                return players().hurtPlayer(id, from, amount, knockback);
            }

            @Override
            public boolean hitPlayerAt(Vector3dc point, float margin, DamageRoll roll, int ownerPlayerId) {
                return players().hitPlayerAt(point, margin, roll, ownerPlayerId);
            }

            @Override
            public Vector3f playerLook(int id, Vector3dc from, Vector3f out) {
                return players().playerLook(id, from, out);
            }

            @Override
            public boolean ignitePlayerAt(Vector3dc point, float margin, float seconds, float damagePerSecond) {
                return players().ignitePlayerAt(point, margin, seconds, damagePerSecond);
            }

            @Override
            public boolean isInWater(int id) {
                return players().isInWater(id);
            }

            @Override
            public boolean canSeizePlayer(int id) {
                return players().canSeizePlayer(id);
            }

            @Override
            public boolean playerSaves(int id, int dc) {
                return players().playerSaves(id, dc);
            }

            @Override
            public boolean seizePlayer(int id, com.stonebreak.vehicles.Rideable captor) {
                return players().seizePlayer(id, captor);
            }

            @Override
            public boolean holdsPlayer(int id, com.stonebreak.vehicles.Rideable captor) {
                return players().holdsPlayer(id, captor);
            }

            @Override
            public void releasePlayer(int id, com.stonebreak.vehicles.Rideable captor) {
                players().releasePlayer(id, captor);
            }

            private PlayerLocator players() {
                World world = entity.getWorld();
                PlayerLocator players = world != null ? world.getPlayerLocator() : null;
                return players != null ? players : NONE;
            }
        };
    }
}
