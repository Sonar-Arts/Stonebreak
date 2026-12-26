package com.stonebreak.mobs.entities;

import com.openmason.engine.physics.PhysicsBody;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.DropSpawnResolver;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * An item or block drop's body in the engine physics (issue #442): one swept move per tick through
 * {@link WorldPhysics#move}, then the drops' own bounce and rest rule. One instance per drop.
 *
 * <p><b>The solver's part.</b> The body is anchored at the drop's centre and meets
 * {@link WorldPhysics#DROP_MASK}, the same rule {@link DropSpawnResolver} spawns with: it falls through
 * flowers, wildgrass, placed torches and water, rests on a snow layer or stair tread at its real height,
 * treats an animated block's cell (a door, a chest) as that block's box, and stops at walls and ceilings.
 * Sliding along the ground it climbs treads and partial shapes, as the player does; in the air it does
 * not mantle, so a drop thrown at a ledge falls down in front of it. A swept body never enters a block,
 * whatever its speed.
 *
 * <p><b>This class' part.</b> The bounce, and {@link #free}: a block placed onto a drop, or a spawn point
 * inside one, leaves it in a cell that became solid around it, which no sweep can undo.
 *
 * <p>Gravity, air resistance, friction and the push of flowing water stay with the drops.
 */
final class DropWorldCollision {

    private static final float BOUNCE = 0.4f;
    /** A bounce slower than this ends: the drop is at rest (see also {@link #restSpeed}). */
    private static final float REST_SPEED = 0.2f;

    private final PhysicsBody body = new PhysicsBody();

    DropWorldCollision() {
        body.mask = WorldPhysics.DROP_MASK;
        body.steps(WorldPhysics.PLAYER_STEP, WorldPhysics.PLAYER_PARTIAL_STEP);
    }

    /**
     * Moves {@code drop} by its velocity for one tick; sets its position, velocity, footing and in-water state.
     *
     * @param gravity the pull the drop adds to its fall each second (the bounce needs it to end)
     */
    void move(Entity drop, float deltaTime, float gravity) {
        World world = drop.world;
        if (world == null) {
            drop.position.fma(deltaTime, drop.velocity);
            drop.onGround = false;
            drop.inWater = false;
            return;
        }
        WorldPhysics physics = WorldPhysics.of(world);
        Vector3d before = new Vector3d(drop.position);
        float fallSpeed = -drop.velocity.y;

        body.box(drop.width / 2f, drop.length / 2f, drop.height / 2f, drop.height / 2f)
            .position(before.x, before.y, before.z)
            .velocity(drop.velocity.x, drop.velocity.y, drop.velocity.z);
        body.setOnGround(drop.onGround);
        physics.move(body, deltaTime);

        drop.position.set(body.x, body.y, body.z);
        drop.velocity.set(body.vx, body.vy, body.vz);
        drop.onGround = body.onGround();
        if (body.hasContact(PhysicsBody.CONTACT_GROUND) && fallSpeed > 0f) {
            float bounce = fallSpeed * BOUNCE;
            drop.velocity.y = bounce < restSpeed(gravity * deltaTime) ? 0f : bounce;
        }
        if (overlaps(physics, drop)) {
            free(world, physics, drop, before);
        }
        // Where the drop ended up: the flag gates its gravity and the push of the current next tick.
        drop.inWater = world.getBlockAt(cell(drop.position.x), cell(drop.position.y), cell(drop.position.z))
            == BlockType.WATER;
    }

    /**
     * The slowest bounce worth making. A drop that leaves the ground at {@code v} lands again at up to
     * {@code v + tickGravity}, because the tick it lands in adds its whole gravity, so bounces shrink only
     * towards {@code BOUNCE * tickGravity / (1 - BOUNCE)} and a drop would hop there forever (0.4 blocks/s
     * at the server's 20 Hz: the ~2 cm jitter of issue #265). At or below it, the drop is at rest.
     */
    private static float restSpeed(float tickGravity) {
        return Math.max(REST_SPEED, BOUNCE * tickGravity / (1f - BOUNCE));
    }

    private static boolean overlaps(WorldPhysics physics, Entity drop) {
        Vector3dc p = drop.position;
        double halfW = drop.width / 2.0, halfH = drop.height / 2.0, halfL = drop.length / 2.0;
        return physics.overlaps(p.x() - halfW, p.y() - halfH, p.z() - halfL,
            p.x() + halfW, p.y() + halfH, p.z() + halfL, WorldPhysics.DROP_MASK);
    }

    /**
     * Gets a drop out of the block it is inside of. The cell its centre is in decides:
     * <ul>
     *   <li>open: only an edge is in a neighbour, so the drop is nudged back inside its own cell;</li>
     *   <li>lower than a full block under the drop (snow, a tread, a chest): it is put on top;</li>
     *   <li>a full block: it leaves through the open side nearest to where it came from
     *       ({@link DropSpawnResolver#resolveEscape}, issue #225), at rest. Fully enclosed, it stays.</li>
     * </ul>
     */
    private static void free(World world, WorldPhysics physics, Entity drop, Vector3dc before) {
        Vector3d p = drop.position;
        long x = cell(p.x), y = cell(p.y), z = cell(p.z);
        double halfW = drop.width / 2.0, halfH = drop.height / 2.0, halfL = drop.length / 2.0;
        if (!DropSpawnResolver.isEmbedded(world, x, y, z)) {
            p.set(Math.clamp(p.x, x + halfW, x + 1 - halfW),
                Math.clamp(p.y, y + halfH, y + 1 - halfH),
                Math.clamp(p.z, z + halfL, z + 1 - halfL));
            return;
        }
        float top = physics.cellTop(x, y, z, p.x - halfW, p.z - halfL, p.x + halfW, p.z + halfL,
            WorldPhysics.DROP_MASK);
        if (top < 1f) {
            p.y = Math.max(p.y, y + top + halfH);
            drop.velocity.y = 0f;
            drop.onGround = true;
            return;
        }
        Vector3d escape = DropSpawnResolver.resolveEscape(world, x, y, z, before);
        if (escape != null) {
            p.set(escape);
            drop.velocity.zero();
            drop.onGround = false;
        }
    }

    private static long cell(double v) {
        return (long) Math.floor(v);
    }
}
