package com.stonebreak.player.interaction;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_placement;
import com.stonebreak.abi.PlayerAbi.sbg_placer;
import com.stonebreak.abi.Scratch;
import com.stonebreak.audio.BlockSounds;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.items.BucketStacks;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Camera;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;

/**
 * Places the selected hotbar item. What a click does to which cell, and with which state, is libstonebreak's ({@code sbg_player_place}); here it is done,
 * sent, heard, seen and paid for.
 */
public class BlockPlacer {

    /** More than any state a block is placed with. */
    private static final int STATE_BYTES = 160;

    private final PhysicsState state;
    private final Camera camera;
    private final RaycastEngine raycastEngine;
    private final Inventory inventory;
    private World world;

    public BlockPlacer(PhysicsState state, Camera camera, RaycastEngine raycastEngine, Inventory inventory, World world) {
        this.state = state;
        this.camera = camera;
        this.raycastEngine = raycastEngine;
        this.inventory = inventory;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    public void placeBlock() {
        ItemStack selectedItem = inventory.getSelectedHotbarSlot();
        if (selectedItem == null || selectedItem.isEmpty()) return;

        if (selectedItem.isTool() && selectedItem.asItemType() == ItemType.WOODEN_BUCKET) {
            // The wooden bucket carries its full/empty status as an SBO
            // state (1.3+). Water-state buckets pick up water sources;
            // any other state (empty/default) places water.
            if (ItemType.BUCKET_STATE_WATER.equals(selectedItem.getState())) {
                handleWaterBucket(selectedItem);
            } else {
                handleEmptyBucket(selectedItem);
            }
            return;
        }

        MemorySegment hit = raycastEngine.pick();
        if (hit == null) return;

        try (Scratch s = Scratch.open()) {
            MemorySegment placement = s.bytes(sbg_placement.BYTES), text = s.bytes(STATE_BYTES);
            int what = GameLibrary.check(PlayerAbi.sbg_player_place(world.handle(), placer(s), hit, selectedItem.getItem().getId(), placement, text, STATE_BYTES));
            if (what == PlayerAbi.SBG_PLACE_NOTHING) return;
            int x = sbg_placement.get_at(placement, 0), y = sbg_placement.get_at(placement, 1), z = sbg_placement.get_at(placement, 2);
            BlockType block = BlockType.getById(sbg_placement.get_block(placement));
            String placed = text.getString(0);
            boolean done = switch (what) {
                case PlayerAbi.SBG_PLACE_HALF -> fillHalf(block, x, y, z);
                case PlayerAbi.SBG_PLACE_LAYER -> addLayer(x, y, z, sbg_placement.get_layers(placement));
                case PlayerAbi.SBG_PLACE_SOURCE -> {
                    makeSource(x, y, z);
                    inventory.removeItem(selectedItem.getItem(), 1);
                    yield false; // water makes no sound of its own here
                }
                // The placement state is written with the block and rides along
                // in the block-change intent; the authoritative server validates it and
                // echoes the final state via BlockStateS2C.
                default -> world.setBlockAt(x, y, z, block, true, placed.isEmpty() ? null : placed);
            };
            if (!done) return;
            if (what == PlayerAbi.SBG_PLACE_BLOCK || what == PlayerAbi.SBG_PLACE_HALF) markPlaced();
            if (what == PlayerAbi.SBG_PLACE_SNOW) world.getSnowLayerManager().setSnowLayers(x, y, z, 1);
            inventory.removeItem(selectedItem.getItem(), 1);
            BlockSounds.playPlace(block, x, y, z);
            com.stonebreak.fx.bindings.BlockFx.placeAt(block, x, y, z);
            if (what == PlayerAbi.SBG_PLACE_BLOCK) begin(block, x, y, z);
        }
    }

    /** Who places: the {@code sbg_placer}. */
    private MemorySegment placer(Scratch s) {
        MemorySegment out = s.bytes(sbg_placer.BYTES);
        Vector3d feet = state.getPosition(), eye = raycastEngine.eyeOrigin();
        Vector3f look = camera.getFront();
        for (int i = 0; i < 3; i++) {
            sbg_placer.set_feet(out, i, feet.get(i));
            sbg_placer.set_eye(out, i, eye.get(i));
            sbg_placer.set_look(out, i, look.get(i));
        }
        sbg_placer.set_on_ground(out, state.isOnGround() ? 1 : 0);
        return out;
    }

    private static void markPlaced() {
        com.stonebreak.player.Player placer = com.stonebreak.core.Game.getPlayer();
        if (placer != null) placer.markAction(com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_PLACE);
    }

    /** What a block that holds something begins with. */
    private void begin(BlockType block, int x, int y, int z) {
        if (block == BlockType.SNOW) {
            world.getSnowLayerManager().setSnowLayers(x, y, z, 1);
        }
        if (block == BlockType.FURNACE) {
            com.stonebreak.blocks.furnace.FurnaceStateRegistry fr = com.stonebreak.core.Game.getInstance().getFurnaceRegistry();
            if (fr != null) fr.onBlockPlaced(world, x, y, z, block);
        }
        if (block == BlockType.CHEST) {
            world.getChestRegistry().onBlockPlaced(world, x, y, z);
        }
        if (block == BlockType.MEAT_RACK) {
            world.getMeatRackRegistry().onBlockPlaced(world, x, y, z);
        }
    }

    /** Puts a slab or wall in the open half of a cell that holds another. */
    private boolean fillHalf(BlockType block, int x, int y, int z) {
        HalfCell before = HalfCell.at(world, x, y, z);
        HalfCell after = before.filledBy(block);
        if (!after.write(world, x, y, z)) return false;
        MultiplayerSession.onLocalBlockChange(x, y, z, after.block(), before.block(), new HalfEdit(before, after).toString());
        return true;
    }

    private boolean addLayer(int x, int y, int z, int layers) {
        world.getSnowLayerManager().addSnowLayer(x, y, z);
        // Layer increment changes no block id, so BlockChangeC2S never fires — send the
        // dedicated snow intent (optimistic apply above; server echo self-corrects).
        MultiplayerSession.sendSnowLayer(x, y, z, layers);
        return true;
    }

    /**
     * Break-then-place resets a flowing cell to a source: setting AIR clears the water-layer entry, and a WATER block with no entry IS a source.
     * World.setBlockAt feeds the sim on both writes.
     */
    private void makeSource(int x, int y, int z) {
        world.setBlockAt(x, y, z, BlockType.AIR, true);
        world.setBlockAt(x, y, z, BlockType.WATER, true);
    }

    private void handleEmptyBucket(ItemStack selectedItem) {
        MemorySegment hit = raycastEngine.pickIncludingWater();
        if (hit == null || GameLibrary.check(PlayerAbi.sbg_place_scoop(world.handle(), hit)) == 0) return;
        if (!BucketStacks.canConvertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_WATER)) return;
        world.setBlockAt(PlayerAbi.sbg_ray_hit.get_block(hit, 0), PlayerAbi.sbg_ray_hit.get_block(hit, 1), PlayerAbi.sbg_ray_hit.get_block(hit, 2),
                BlockType.AIR, true);
        BucketStacks.convertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_WATER);
    }

    private void handleWaterBucket(ItemStack selectedItem) {
        MemorySegment hit = raycastEngine.pickIncludingWater();
        if (hit == null) return;
        try (Scratch s = Scratch.open()) {
            MemorySegment placement = s.bytes(sbg_placement.BYTES);
            int what = GameLibrary.check(PlayerAbi.sbg_place_water(world.handle(), placer(s), hit, placement));
            if (what == PlayerAbi.SBG_PLACE_NOTHING) return;
            if (!BucketStacks.canConvertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_EMPTY)) return;
            int x = sbg_placement.get_at(placement, 0), y = sbg_placement.get_at(placement, 1), z = sbg_placement.get_at(placement, 2);
            if (what == PlayerAbi.SBG_PLACE_SOURCE) {
                makeSource(x, y, z);
            } else if (!world.setBlockAt(x, y, z, BlockType.WATER, true)) {
                return;
            }
            BucketStacks.convertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_EMPTY);
        }
    }
}
