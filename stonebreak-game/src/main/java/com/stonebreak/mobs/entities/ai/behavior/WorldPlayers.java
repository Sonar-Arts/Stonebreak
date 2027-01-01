package com.stonebreak.mobs.entities.ai.behavior;

import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.function.Consumer;

/** {@link PlayerLocator#ofWorld}: whoever a creature's world knows, asked anew each time. */
final class WorldPlayers implements PlayerLocator {

    private final Entity entity;

    WorldPlayers(Entity entity) {
        this.entity = entity;
    }

    /** Whether libstonebreak knows the players of that world by itself ({@code sbg_place_roster}): of every one but a stub. */
    boolean known() {
        World world = entity.getWorld();
        return world == null || world.handle() != null;
    }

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
}
