package com.stonebreak.util;

import com.stonebreak.abi.Dice;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_falling;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.player.Player;
import com.stonebreak.player.Camera;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;

/**
 * Puts drops into a world: of broken blocks, dead creatures, emptied chests, and what a player throws away. What a block leaves, where each thing of it
 * begins and how fast is libstonebreak's ({@code things/drops.cpp}).
 */
public class DropUtil {
    /** The stream of {@link WorldRandom} that drops roll on. */
    private static final String STREAM = "drops";
    /** More than a block leaves. */
    private static final int MOST = 512;

    /**
     * Creates a block drop at the specified position.
     * Used when blocks are broken by mining.
     */
    public static void createBlockDrop(World world, Vector3dc position, BlockType blockType) {
        createBlockDrop(world, position, blockType, null);
    }

    /**
     * Full overload: with {@code preferencePoint} (usually the breaker's position, issue
     * #225) the drop spawns into the adjacent passable cell nearest the breaker and spits
     * out toward it. Without one (mob deaths, inventory spills, furnace contents) the
     * legacy scatter + random pop is kept — the resolved path is a break-drop rule.
     */
    public static void createBlockDrop(World world, Vector3dc position, BlockType blockType, Vector3dc preferencePoint) {
        if (blockType == null || blockType == BlockType.AIR || world == null) {
            return;
        }

        try (Scratch s = Scratch.open()) {
            add(world, block(world, thrown(s, world, position, preferencePoint), 0, blockType));
        }
    }

    /**
     * Full overload: {@code preferencePoint} biases the spawn cell (see
     * {@link #createBlockDrop(World, Vector3dc, BlockType, Vector3dc)}).
     */
    public static void createBlockDrops(World world, Vector3dc position, BlockType blockType, int count,
                                        Vector3dc preferencePoint) {
        for (int i = 0; i < count; i++) {
            createBlockDrop(world, position, blockType, preferencePoint);
        }
    }

    /** A {@code sbg_falling} with a place and a speed for something that comes out of a cell. */
    private static MemorySegment thrown(Scratch s, World world, Vector3dc position, Vector3dc preferencePoint) {
        MemorySegment out = s.bytes(sbg_falling.BYTES), at = s.point(position), near = preferencePoint == null ? MemorySegment.NULL : s.point(preferencePoint);
        Dice.lend(WorldRandom.of(world).stream(STREAM), dice -> GameLibrary.check(ThingsAbi.sbg_drop_thrown(physics(world), at, near, dice, out)));
        return out;
    }

    private static MemorySegment physics(World world) {
        return WorldPhysics.of(world).engine().nativeHandle();
    }

    private static BlockDrop block(World world, MemorySegment falling, long at, BlockType type) {
        return BlockDrop.createDropWithVelocity(world, place(falling, at), type, speed(falling, at));
    }

    private static ItemDrop item(World world, MemorySegment falling, long at, ItemStack stack) {
        return ItemDrop.createDropWithVelocity(world, place(falling, at), stack, speed(falling, at));
    }

    private static Vector3d place(MemorySegment falling, long at) {
        return new Vector3d(sbg_falling.get_x(falling, at), sbg_falling.get_y(falling, at), sbg_falling.get_z(falling, at));
    }

    private static Vector3f speed(MemorySegment falling, long at) {
        return new Vector3f(sbg_falling.get_vx(falling, at), sbg_falling.get_vy(falling, at), sbg_falling.get_vz(falling, at));
    }

    /** Into the list of its own world, a server's on the server's thread: from there every client near it is told. */
    private static void add(World world, Entity drop) {
        EntityManager entityManager = world.getEntityManager();
        if (entityManager != null) entityManager.addEntity(drop);
    }

    /**
     * Creates an item drop at the specified position.
     * Used when items are dropped from inventory or other sources.
     */
    public static void createItemDrop(World world, Vector3dc position, ItemStack itemStack) {
        createItemDrop(world, position, itemStack, null);
    }

    /**
     * Full overload: same rule as block drops — with {@code preferencePoint} (issue #225)
     * the drop spawns into the adjacent passable cell nearest the breaker; without one the
     * legacy scatter + random pop is kept.
     */
    public static void createItemDrop(World world, Vector3dc position, ItemStack itemStack, Vector3dc preferencePoint) {
        if (itemStack == null || itemStack.isEmpty() || world == null) {
            return;
        }

        try (Scratch s = Scratch.open()) {
            add(world, item(world, thrown(s, world, position, preferencePoint), 0, itemStack));
        }
    }

    /**
     * Full overload: {@code preferencePoint} biases the spawn cell (see
     * {@link #createBlockDrop(World, Vector3dc, BlockType, Vector3dc)}).
     */
    public static void createItemDrop(World world, Vector3dc position, ItemType itemType, int count,
                                      Vector3dc preferencePoint) {
        if (itemType == null || count <= 0) {
            return;
        }

        ItemStack itemStack = new ItemStack(itemType, count);
        createItemDrop(world, position, itemStack, preferencePoint);
    }
    
    /**
     * Drops an item from the player's current position.
     * Used when player presses Q to drop selected item.
     */
    public static void dropItemFromPlayer(Player player, ItemStack itemStack) {
        if (player == null || itemStack == null || itemStack.isEmpty()) {
            return;
        }

        // Drops are server-authoritative: send the toss intent so the SERVER spawns the drop
        // and replicates it to every client (including us, as a normal shadow). Spawning
        // locally here would create a client-only drop no other player can see —
        // Game.getEntityManager() is the render world's manager in the two-world model.
        if (com.stonebreak.network.MultiplayerSession.sendDropItem(itemStack)) {
            return;
        }

        // Fallback (no live session — shouldn't happen in-world): legacy local spawn.
        // Access world through Game since Player doesn't have getWorld method
        World world = Game.getWorld();
        if (world == null) {
            return;
        }

        // Calculate drop position safely in front of player
        Vector3d playerPosition = player.getPosition();
        // Get player's forward direction from camera
        Vector3f playerForward = player.getCamera().getFront();
        
        Vector3d dropPosition = new Vector3d(playerPosition)
            .add(new Vector3f(playerForward).mul(2.0f)) // Drop 2 blocks in front to avoid player collision
            .add(0, 1.0f, 0); // 1 block above ground for better visibility
        
        // Give the drop some forward velocity
        Vector3f dropVelocity = new Vector3f(playerForward)
            .mul(2.0f) // Reduced forward speed since drop starts further away
            .add(0, 1.0f, 0); // Upward component
        
        // Create appropriate drop type based on item stack content
        if (itemStack.isPlaceable()) {
            BlockType blockType = itemStack.asBlockType();
            if (blockType != null) {
                BlockDrop drop = BlockDrop.createDropWithVelocity(world, dropPosition, blockType, dropVelocity);
                drop.setStackCount(itemStack.getCount()); // Set the actual stack count from the ItemStack
                EntityManager entityManager = Game.getEntityManager();
                if (entityManager != null) {
                    entityManager.addEntity(drop);
                }
            }
        } else {
            ItemDrop drop = ItemDrop.createDropWithVelocity(world, dropPosition, itemStack.copy(), dropVelocity);
            EntityManager entityManager = Game.getEntityManager();
            if (entityManager != null) {
                entityManager.addEntity(drop);
            }
        }
    }
    
    /**
     * Drops a single item from the player's selected hotbar slot.
     * Decrements the stack by 1 and drops it.
     */
    public static void dropSingleItemFromPlayer(Player player) {
        if (player == null) {
            return;
        }
        
        com.stonebreak.items.Inventory inventory = player.getInventory();
        if (inventory == null) {
            return;
        }
        
        ItemStack selectedSlot = inventory.getSelectedHotbarSlot();
        if (selectedSlot == null || selectedSlot.isEmpty()) {
            return;
        }
        
        // Create a copy with count 1 for dropping (preserve SBO state, e.g. filled bucket)
        ItemStack dropStack = selectedSlot.copy();
        dropStack.setCount(1);
        if (!selectedSlot.isPlaceable() && selectedSlot.asItemType() == null) {
            return; // Can't drop unknown item type
        }
        
        // Drop the item
        dropItemFromPlayer(player, dropStack);
        
        // Decrement the inventory slot
        selectedSlot.decrementCount(1);
        
        // Clear slot if empty
        if (selectedSlot.getCount() <= 0) {
            selectedSlot.clear();
        }
    }
    
    /**
     * Handles block breaking and creates appropriate drops.
     */
    public static void handleBlockBroken(World world, Vector3dc position, BlockType brokenBlock) {
        handleBlockBroken(world, position, brokenBlock, null, 0);
    }

    /**
     * Handles block breaking and creates appropriate drops.
     * @param toolItem the item type used to break the block (may be null)
     * @param snowLayers the number of snow layers when breaking snow (0 when not snow or unknown)
     */
    public static void handleBlockBroken(World world, Vector3dc position, BlockType brokenBlock, ItemType toolItem, int snowLayers) {
        handleBlockBroken(world, position, brokenBlock, toolItem, snowLayers, null);
    }

    /**
     * Full overload: {@code preferencePoint} (usually the breaker's position) biases which
     * adjacent passable cell the drops spawn into (issue #225).
     * @param toolItem the item type used to break the block (may be null)
     * @param snowLayers the number of snow layers when breaking snow (0 when not snow or unknown)
     * @param preferencePoint the position drops should spawn nearest to (may be null)
     */
    public static void handleBlockBroken(World world, Vector3dc position, BlockType brokenBlock, ItemType toolItem,
                                         int snowLayers, Vector3dc preferencePoint) {
        handleBlockBroken(world, position, brokenBlock, null, toolItem, snowLayers, preferencePoint);
    }

    /**
     * State-aware overload: {@code brokenState} is the block's state string from just before
     * the break ({@code null} when it had none). What drops is the block's drop table or the game's rule for it:
     * a blueberry bush gives nothing before it is ripe, for one.
     */
    public static void handleBlockBroken(World world, Vector3dc position, BlockType brokenBlock, String brokenState,
                                         ItemType toolItem, int snowLayers, Vector3dc preferencePoint) {
        if (world == null || brokenBlock == null || brokenBlock == BlockType.AIR) {
            return;
        }
        if (brokenBlock == BlockType.SNOW && snowLayers <= 0) {
            snowLayers = world.getSnowLayers(
                    (long) Math.floor(position.x()), (long) Math.floor(position.y()), (long) Math.floor(position.z()));
        }
        int layers = snowLayers;
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(MOST * sbg_falling.BYTES), at = s.point(position), state = s.of(brokenState);
            MemorySegment near = preferencePoint == null ? MemorySegment.NULL : s.point(preferencePoint);
            int count = Math.min(MOST, Dice.lend(WorldRandom.of(world).stream(STREAM), dice -> GameLibrary.check(ThingsAbi.sbg_drops_broken(GameContent.handle(),
                physics(world), at, brokenBlock.getId(), state, toolItem == null ? 0 : toolItem.getId(), layers, near, dice, all, MOST))));
            for (int i = 0; i < count; i++) {
                long row = i * sbg_falling.BYTES;
                int id = sbg_falling.get_item(all, row);
                add(world, sbg_falling.get_block(all, row) != 0 ? block(world, all, row, BlockType.getById(id))
                    : item(world, all, row, new ItemStack(ItemType.getById(id), sbg_falling.get_count(all, row))));
            }
        }
    }
}
