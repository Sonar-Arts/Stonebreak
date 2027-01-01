package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.*;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.waterSystem.WaterFlowPhysics;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * FrozenEntity representing a dropped block that can be picked up by the player.
 * Uses 3D block rendering through the DropRenderer system.
 */
public class FrozenBlockDrop extends FrozenEntity {
    /** Starting angle (radians) of this drop's hover: its spin and its bob both start here. */
    private final float hoverPhase = (float) (random().nextDouble() * Math.PI * 2.0);

    
    private final BlockType blockType;
    private float despawnTimer;
    private float pickupDelay;
    private static final float DESPAWN_TIME = 300.0f; // 5 minutes
    private static final float PICKUP_RANGE = 1.5f;
    /** Lock-out window after spawn before any pickup can fire. Stops the
     *  spawning player from instantly absorbing their own drop on the same
     *  tick it spawns — important in multiplayer because spawn + same-tick
     *  despawn arrive back-to-back at remote clients with no render frame
     *  between them, making the drop appear to never exist. */
    private static final float PICKUP_DELAY = 0.5f;
    
    // Nearby same-type drops merge into one (see mergeNearbyDrops)
    private static final float MERGE_RANGE = 2.0f;
    private int stackCount = 1; // How many items this drop holds
    
    // Physics constants for drops (reworked for moderately floaty effect)
    private static final float DROP_GRAVITY = 12.0f; // Moderate downward acceleration
    private static final float DROP_AIR_RESISTANCE = 0.995f; // Much less air resistance than default 0.98f
    private static final float DROP_FRICTION = 0.9f; // Less friction when on ground

    private final FrozenDropWorldCollision collision = new FrozenDropWorldCollision();
    
    /**
     * Creates a new block drop at the specified position.
     */
    public FrozenBlockDrop(World world, Vector3dc position, BlockType blockType) {
        super(world, position);
        this.blockType = blockType;
        this.despawnTimer = DESPAWN_TIME;
        this.pickupDelay = PICKUP_DELAY;
        
        // Set drop-specific properties from EntityType
        EntityType dropType = EntityType.BLOCK_DROP;
        this.health = dropType.getMaxHealth();
        this.maxHealth = dropType.getMaxHealth();
        this.width = dropType.getWidth();
        this.height = dropType.getHeight();
        this.length = dropType.getLength();
        
        // Add initial velocity for realistic drop behavior
        this.velocity.set(
            (float)(random().nextDouble() - 0.5) * 2.0f, // Random X velocity
            2.0f,                                  // Upward Y velocity
            (float)(random().nextDouble() - 0.5) * 2.0f   // Random Z velocity
        );
    }
    
    /**
     * Updates the block drop's physics, despawn timer, and pickup detection.
     */
    @Override
    public void update(float deltaTime) {
        if (!alive) return;

        // Update despawn timer
        despawnTimer -= deltaTime;
        if (despawnTimer <= 0) {
            alive = false;
            return;
        }

        if (pickupDelay > 0f) pickupDelay -= deltaTime;

        // Apply physics with drop-specific modifications
        applyDropPhysics(deltaTime);

        // Check for player pickup
        if (pickupDelay <= 0f) checkPlayerPickup();
        
        mergeNearbyDrops();
        
        // Prevent drops from falling into the void
        if (position.y < com.stonebreak.world.operations.WorldConfiguration.MIN_Y - 16) {
            alive = false;
        }
    }
    
    /**
     * Network shadows skip {@link #update} entirely, but the renderer's bob + spin
     * animation derives from {@link #getAge()} — advance it here so replicated drops
     * still hover and spin on clients.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        age += deltaTime;
    }

    /**
     * Applies physics specific to dropped items with custom floaty behavior.
     */
    private void applyDropPhysics(float deltaTime) {
        age += deltaTime;

        // Apply water flow forces if in water
        if (inWater) {
            WaterFlowPhysics.applyWaterFlowForce(world, position, velocity,
                deltaTime, width, height);
        }

        // Apply custom light gravity for extremely floaty effect
        if (!onGround && !inWater) {
            velocity.y -= DROP_GRAVITY * deltaTime;
        }

        // Apply minimal air resistance for floaty movement
        velocity.mul(DROP_AIR_RESISTANCE);

        // Swept through the world by the engine; lands, bounces and stops at walls
        collision.move(this, deltaTime, DROP_GRAVITY);

        // Apply reduced friction if on ground
        if (onGround) {
            velocity.x *= DROP_FRICTION;
            velocity.z *= DROP_FRICTION;

            // Stop very small movements (lower threshold for floaty effect)
            if (Math.abs(velocity.x) < 0.005f) velocity.x = 0;
            if (Math.abs(velocity.z) < 0.005f) velocity.z = 0;
        }
    }
    
    /**
     * Checks if the player is close enough to pick up this drop.
     */
    private void checkPlayerPickup() {
        if (world == null) return;
        // Drops are authoritative SERVER entities; the client holds only render shadows, which
        // must never self-collect. Pickup is server-authoritative: the nearest player in range
        // with room takes what fits — the local client adds it on receipt of GiveItemS2C — and
        // the rest stays here (#372); the drop despawns once it is empty.
        if (isNetworkShadow()) return;
        int taken = com.stonebreak.network.MultiplayerSession.tryServerPickup(position, PICKUP_RANGE,
                new com.stonebreak.network.packet.NetItemStack(blockType.getId(), stackCount));
        if (taken >= stackCount) {
            alive = false;
        } else if (taken > 0) {
            stackCount -= taken;
        }
    }
    
    @Override
    public EntityType getType() {
        return EntityType.BLOCK_DROP;
    }
    
    /**
     * Gets the block type that this drop represents.
     */
    public BlockType getBlockType() {
        return blockType;
    }
    
    public float getDespawnTimer() { return despawnTimer; }
    public void setDespawnTimer(float timer) { this.despawnTimer = timer; }
    
    
    /**
     * Factory method to create a block drop with initial physics.
     */
    public static FrozenBlockDrop createDrop(World world, Vector3dc position, BlockType blockType) {
        return new FrozenBlockDrop(world, position, blockType);
    }
    
    /**
     * Factory method to create a block drop with custom initial velocity.
     */
    public static FrozenBlockDrop createDropWithVelocity(World world, Vector3dc position, BlockType blockType, Vector3f initialVelocity) {
        FrozenBlockDrop drop = new FrozenBlockDrop(world, position, blockType);
        drop.velocity.set(initialVelocity);
        return drop;
    }

    /** Extend the pickup lock-out (a deliberate toss must not be instantly re-collected). */
    public void setPickupDelay(float seconds) {
        this.pickupDelay = seconds;
    }

    /**
     * Merges nearby same-type drops into this one (#372): the absorbed drop's count moves
     * here and the absorbed drop is removed, so every item lives in exactly one drop and can
     * be picked up once. (The old visual "compression" counted a hidden sibling into this
     * drop for one tick while the sibling stayed collectable — a pickup that tick took the
     * item twice.) Authoritative drops only; shadows never update, and are never absorbed.
     */
    private void mergeNearbyDrops() {
        if (world == null || !alive) return;

        // THIS world's entity manager, never the Game singleton: the singleton always
        // resolves to the client render world, so an authoritative server drop scanning
        // it would find (and absorb) its own replicated network shadow.
        FrozenEntityManager entityManager = FrozenEntityManager.of(world);
        if (entityManager == null) return;

        int maxStack = blockType.getMaxStackSize();
        for (FrozenEntity entity : entityManager.getAllEntities()) {
            if (stackCount >= maxStack) return;
            if (entity instanceof FrozenBlockDrop other && other != this && other.alive
                    && !other.isNetworkShadow() && other.blockType == this.blockType
                    && stackCount + other.stackCount <= maxStack
                    && position.distance(other.position) <= MERGE_RANGE) {
                stackCount += other.stackCount;
                // A fresh toss keeps its lock-out; the merged pile lives as long as either.
                pickupDelay = Math.max(pickupDelay, other.pickupDelay);
                despawnTimer = Math.max(despawnTimer, other.despawnTimer);
                other.alive = false;
            }
        }
    }

    /**
     * Gets how many items this drop holds.
     */
    public int getStackCount() {
        return stackCount;
    }

    /**
     * Sets the initial stack count for this drop.
     * Used when creating drops from inventory stacks with multiple items.
     */
    public void setStackCount(int count) {
        this.stackCount = Math.max(1, count);
    }

    public float getHoverPhase() {
        return hoverPhase;
    }
}
