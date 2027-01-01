package com.stonebreak.player.interaction;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_ray_hit;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ProjectileSweep;
import com.stonebreak.player.Camera;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3i;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.function.Predicate;

/**
 * Rays from the player's eye ({@code sbg_ray_*}), and what they meet: blocks by their shape, doors and torches by their models. They find the
 * block that is aimed at, with water ({@link #raycastIncludingWater}) or without, and say how far one sees and shoots.
 */
public class RaycastEngine {

    private final PhysicsState state;
    private final Camera camera;
    private World world;
    /** What the last ray for a block hit ({@code sbg_ray_hit}). */
    private final MemorySegment hit = Arena.ofAuto().allocate(sbg_ray_hit.BYTES, 8);

    public RaycastEngine(PhysicsState state, Camera camera, World world) {
        this.state = state;
        this.camera = camera;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    /** First solid (non-air, non-water) block hit; water is transparent. */
    public Vector3i raycast() {
        return raycast(PlayerAbi.SBG_REACH);
    }

    /** First solid block hit along the look ray within {@code maxDistance} (e.g. trap placement). */
    public Vector3i raycast(float maxDistance) {
        return blockOf(cast(PlayerAbi.SBG_RAY_PICK, maxDistance));
    }

    /** First non-air block hit (water is opaque). Used by bucket interactions. */
    public Vector3i raycastIncludingWater() {
        return blockOf(pickIncludingWater());
    }

    /** What {@link #raycast()} hits, a {@code sbg_ray_hit} until the next ray; null when that is no block. */
    public MemorySegment pick() {
        return cast(PlayerAbi.SBG_RAY_PICK, PlayerAbi.SBG_REACH);
    }

    /** The same of {@link #raycastIncludingWater()}. */
    public MemorySegment pickIncludingWater() {
        return cast(PlayerAbi.SBG_RAY_BUCKET, PlayerAbi.SBG_REACH);
    }

    private MemorySegment cast(int what, float maxDistance) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(PlayerAbi.sbg_ray_cast(physics(), s.point(eyeOrigin()), direction(s, camera.getFront()), maxDistance, what, hit));
        }
        return sbg_ray_hit.get_aimed(hit) == 0 ? null : hit;
    }

    private static Vector3i blockOf(MemorySegment hit) {
        return hit == null ? null : new Vector3i(sbg_ray_hit.get_block(hit, 0), sbg_ray_hit.get_block(hit, 1), sbg_ray_hit.get_block(hit, 2));
    }

    private MemorySegment physics() {
        return PhysicsState.physicsOf(world, true);
    }

    private static MemorySegment direction(Scratch s, Vector3fc d) {
        return s.floats(d.x(), d.y(), d.z());
    }

    public Vector3d eyeOrigin() {
        Vector3d p = state.getPosition();
        return new Vector3d(p.x, p.y + PlayerCharacter.get().eyeHeight(), p.z);
    }

    /**
     * Unit direction from {@link #eyeOrigin()} toward what the crosshair is on — the
     * direction projectiles leave the eyes in. In first person that is just the look
     * direction; the third-person camera sits behind and above the eyes, so a shot
     * parallel to its ray would land off the crosshair. Instead it aims at the point the
     * camera ray reaches (the first solid block, or {@code SBG_AIM_DISTANCE} out).
     */
    public Vector3f aimDirection() {
        return aimDirectionFrom(eyeOrigin());
    }

    /**
     * {@link #aimDirection()} for a projectile leaving {@code origin} instead of the eyes
     * (e.g. a staff head): the unit direction from it to the point the crosshair is on.
     */
    public Vector3f aimDirectionFrom(Vector3dc origin) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(12);
            PlayerAbi.sbg_ray_aim(camera.handle(), physics(), s.point(origin), out);
            return new Vector3f(out.get(ValueLayout.JAVA_FLOAT, 0), out.get(ValueLayout.JAVA_FLOAT, 4), out.get(ValueLayout.JAVA_FLOAT, 8));
        }
    }

    /**
     * Where a projectile drawn from {@code source} (a held item's tip) actually leaves: the
     * source itself, unless it is null or a solid block stands between it and the eyes — a
     * staff pushed into a wall must not cast from its far side — when it is the eyes.
     */
    public Vector3d launchOrigin(Vector3dc source) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24);
            PlayerAbi.sbg_ray_muzzle(physics(), s.point(eyeOrigin()), source == null ? MemorySegment.NULL : s.point(source), out);
            return new Vector3d(out.get(ValueLayout.JAVA_DOUBLE, 0), out.get(ValueLayout.JAVA_DOUBLE, 8), out.get(ValueLayout.JAVA_DOUBLE, 16));
        }
    }

    /** Puts the camera at the player's eyes, or behind them and as near as the land wants it. {@code eyeDrop}: how much lower they are (seated). */
    public void placeCamera(float eyeDrop, boolean fromBehind) {
        GameLibrary.check(PlayerAbi.sbg_player_see(state.push(), camera.handle(), fromBehind ? physics() : MemorySegment.NULL,
                PlayerCharacter.get().eyeHeight(), eyeDrop, fromBehind ? 1 : 0));
        camera.moved();
    }

    /** Melee reach from the eye to a target's box; the server's melee check derives from it. */
    public static final float ENTITY_ATTACK_RANGE = 4.0f;

    /**
     * Returns the closest living entity {@code targets} accepts along the player's look ray within melee
     * range, or null.
     */
    public LivingEntity raycastEntity(EntityManager entities, Predicate<LivingEntity> targets) {
        ProjectileSweep.Crossing hit = ProjectileSweep.firstWithin(entities, eyeOrigin(), camera.getFront(),
                ENTITY_ATTACK_RANGE, targets);
        return hit == null ? null : hit.entity();
    }

    /**
     * Returns the closest living entity {@code targets} accepts along an arbitrary ray within {@code maxRange}, or null
     * if no entity is hit or solid terrain blocks the ray before reaching it. Used by long-range
     * hitscan abilities (e.g. the Ranger's Culling Shot) whose direction is locked independently
     * of the current camera.
     */
    public LivingEntity raycastEntityAlong(Vector3dc origin, Vector3fc direction,
                                           EntityManager entities, Predicate<LivingEntity> targets, float maxRange) {
        ProjectileSweep.Crossing hit = ProjectileSweep.firstWithin(entities, origin, direction, maxRange, targets);
        if (hit == null) return null;
        return distanceThroughPlants(origin, direction, hit.t(), false) < hit.t() ? null : hit.entity();
    }

    /**
     * Distance along the ray to the first thing that blocks sight — a block (stairs and stalagmites
     * by their shape: the open part of a cell lets the ray through), a door panel, a torch or a scene
     * collider; water and open doorways are clear — or {@link Float#MAX_VALUE} if the ray is clear
     * out to {@code maxDistance}.
     */
    public float distanceToFirstSolid(Vector3dc origin, Vector3fc direction, float maxDistance) {
        return distanceToFirstSolid(origin, direction, maxDistance, false);
    }

    /**
     * {@link #distanceToFirstSolid(Vector3dc, Vector3fc, float)}, optionally looking through leaves —
     * for eyes that make a player out between the twigs, where a block-solid view would not.
     */
    public float distanceToFirstSolid(Vector3dc origin, Vector3fc direction, float maxDistance,
                                      boolean throughLeaves) {
        return length(origin, direction, maxDistance, PlayerAbi.SBG_RAY_SIGHT, throughLeaves);
    }

    /**
     * {@link #distanceToFirstSolid(Vector3dc, Vector3fc, float, boolean)}, but tall grass, flowers and
     * saplings do not block ({@link com.stonebreak.blocks.BlockType#passesProjectiles()}): how far a
     * shot flies, and how far a mob sees.
     */
    public float distanceThroughPlants(Vector3dc origin, Vector3fc direction, float maxDistance,
                                       boolean throughLeaves) {
        return length(origin, direction, maxDistance, PlayerAbi.SBG_RAY_SHOT, throughLeaves);
    }

    private float length(Vector3dc origin, Vector3fc direction, float maxDistance, int what, boolean throughLeaves) {
        try (Scratch s = Scratch.open()) {
            MemorySegment physics = physics(), from = s.point(origin), along = direction(s, direction);
            if (!throughLeaves || world == null) {
                return PlayerAbi.sbg_ray_length(MemorySegment.NULL, MemorySegment.NULL, physics, from, along, maxDistance, what, 0);
            }
            return WorldCells.of(world).lend(cells ->
                    PlayerAbi.sbg_ray_length(GameContent.handle(), cells, physics, from, along, maxDistance, what, 1));
        }
    }
}
