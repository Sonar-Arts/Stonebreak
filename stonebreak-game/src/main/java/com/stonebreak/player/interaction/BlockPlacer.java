package com.stonebreak.player.interaction;

import com.stonebreak.audio.BlockSounds;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.blueberrybush.BlueberryBushPlanting;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.items.BucketStacks;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.player.BlockPlacementValidator;
import com.stonebreak.player.IBlockPlacementService;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3i;

/**
 * Handles placing the currently-selected hotbar item. Special-cases buckets
 * (pickup/empty into water), snow-layer stacking, water-source vs. flow conversion,
 * and player-intersection checks. Face selection uses {@link RaycastEngine}'s
 * ray/plane intersection against the six faces of the targeted block.
 */
public class BlockPlacer {

    private final PhysicsState state;
    private final RaycastEngine raycastEngine;
    private final Inventory inventory;
    private final IBlockPlacementService placementService;
    private World world;

    public BlockPlacer(PhysicsState state, RaycastEngine raycastEngine, Inventory inventory,
                       IBlockPlacementService placementService, World world) {
        this.state = state;
        this.raycastEngine = raycastEngine;
        this.inventory = inventory;
        this.placementService = placementService;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    public void placeBlock() {
        ItemStack selectedItem = inventory.getSelectedHotbarSlot();
        if (selectedItem == null || selectedItem.isEmpty()) return;

        if (selectedItem.isTool()) {
            ItemType itemType = selectedItem.asItemType();
            if (itemType == ItemType.WOODEN_BUCKET) {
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
        }

        // Items that place a block they are not themselves: the torch item
        // places the torch block (with a state derived from the clicked face),
        // a blueberry plants a blueberry bush, and wheat seeds plant wheat.
        boolean placingTorch = com.stonebreak.blocks.torch.TorchBlock.isTorchItem(selectedItem.getItem());
        boolean plantingBerry = BlueberryBushPlanting.isBerryItem(selectedItem.getItem());

        boolean plantingWheat = selectedItem.getItem() == ItemType.WHEAT_SEEDS;

        if (!placingTorch && !plantingBerry && !plantingWheat && !selectedItem.isPlaceable()) return;

        BlockType selectedBlockType = placingTorch
                ? com.stonebreak.blocks.torch.TorchBlock.block()
                : plantingBerry ? BlockType.BLUEBERRY_BUSH
                : plantingWheat ? BlockType.WHEAT_CROP : selectedItem.asBlockType();
        if (selectedBlockType == null) return;

        Vector3i hitBlockPos = raycastEngine.raycastForPlacement();
        Vector3i placePos;
        if (hitBlockPos != null) {
            BlockType hitBlockType = world.getBlockAt(hitBlockPos.x, hitBlockPos.y, hitBlockPos.z);
            Vector3i openHalf = openHalfFor(selectedBlockType, hitBlockPos);
            if (openHalf != null) {
                fillHalf(selectedItem, selectedBlockType, openHalf);
                return;
            }
            if (selectedBlockType == BlockType.SNOW && hitBlockType == BlockType.SNOW) {
                placePos = new Vector3i(hitBlockPos);
            } else {
                placePos = findPlacePosition(hitBlockPos);
            }
        } else {
            placePos = null;
        }

        if (placePos == null) return;

        BlockType blockAtPos = world.getBlockAt(placePos.x, placePos.y, placePos.z);

        if (selectedBlockType == BlockType.SNOW && blockAtPos == BlockType.SNOW) {
            handleSnowStacking(selectedItem, placePos);
            return;
        }

        if (blockAtPos != BlockType.AIR && blockAtPos != BlockType.WATER) return;

        // Torch: on top of a solid block → Ground; against its side → Side
        // hanging from that wall; the underside of a block is refused. Never
        // into water either — water washes torches away.
        String placementState = null;
        if (placingTorch) {
            if (blockAtPos == BlockType.WATER) return;
            com.stonebreak.blocks.torch.TorchState torch =
                    com.stonebreak.blocks.torch.TorchBlock.placementState(world, hitBlockPos, placePos);
            if (torch == null) return;
            placementState = torch.toStateString();
        }
        // Slab: against a block's side it goes in the half of the cell that was aimed at, against its underside in
        // the upper one.
        if (selectedBlockType.isSlab() && (placePos.y < hitBlockPos.y
                || (placePos.y == hitBlockPos.y && raycastEngine.hitHighHalf(HalfCell.Axis.Y)))) {
            placementState = HalfCell.UPPER_ONLY;
        }
        // Blueberry bush: never into water (BlockPlacementValidator holds it to grass), and it
        // always starts as a Sprout.
        if (selectedBlockType == BlockType.BLUEBERRY_BUSH) {
            if (blockAtPos == BlockType.WATER) return;
            placementState = BlueberryBushPlanting.PLANTED_STATE;
        }
        // Wheat: shows its first stage at once; the server's growth system starts it there too.
        if (selectedBlockType == BlockType.WHEAT_CROP) {
            placementState = com.stonebreak.blocks.farming.WheatStage.SPROUT.toStateString();
        }
        // Stalagmite: clicking the underside of a block hangs it from that ceiling; either way
        // it faces the way the placer looks. Proposed in the packet like the torch's state,
        // and settled by the server (see ServerBlockHandler).
        if (selectedBlockType == BlockType.LIMESTONE_STALAGMITE) {
            Vector3f look = raycastEngine.eyeDirection();
            boolean hanging = hitBlockPos != null && placePos.y == hitBlockPos.y - 1;
            placementState = com.stonebreak.blocks.stalagmite.StalagmiteState
                    .placed(hanging, look.x, look.z).toStateString();
        }

        // Facings (doors, the spiked wall, and every SBO-facing block below - stairs included) come
        // from how the placer looks/stands right NOW. They are proposed in the packet (as torches do)
        // rather than re-derived by the server from a position/yaw sample up to a tick old — a quick
        // turn while placing used to flip the block when the server's echo arrived.
        // Spiked wall: the stakes lean away from the placer, the way they look, unless that would
        // lean a stretch to a wall it joins against the way that wall leans it.
        if (selectedBlockType == BlockType.PALISADE) {
            Vector3f look = raycastEngine.eyeDirection();
            final Vector3i at = placePos;
            placementState = com.stonebreak.blocks.palisade.PalisadeState
                    .placedBeside(look.x, look.z, (dx, dz) -> world.getBlockAt(at.x + dx, at.y, at.z + dz) == BlockType.PALISADE
                            ? com.stonebreak.blocks.palisade.PalisadeState.parse(
                                    world.getBlockStateAt(at.x + dx, at.y, at.z + dz)).facing()
                            : null)
                    .toStateString();
        }
        // Generic facing (the SBO's gameProperties.facing): the block's front turns toward the placer.
        // Proposed as block meta beside any state above, like every other facing.
        if (com.stonebreak.blocks.SboFacing.enabled(selectedBlockType)) {
            Vector3f look = raycastEngine.eyeDirection();
            placementState = com.stonebreak.blocks.SboFacing.propose(placementState,
                    com.stonebreak.blocks.SboFacing.placedFacing(selectedBlockType, look.x, look.z));
        }
        if (selectedBlockType == BlockType.OAK_DOOR) {
            Vector3d playerPos = state.getPosition();
            placementState = com.stonebreak.blocks.door.DoorState
                    .placed(playerPos.x, playerPos.z, placePos.x, placePos.z).toStateString();
        }

        BlockPlacementValidator.PlacementValidationResult validationResult =
                placementService.validatePlacement(placePos, state.getPosition(), selectedBlockType, state.isOnGround());
        if (!validationResult.canPlace()) return;

        if (blockAtPos == BlockType.WATER && selectedBlockType == BlockType.WATER) {
            if (!world.isWaterSourceAt(placePos.x, placePos.y, placePos.z)) {
                // Break-then-place resets a flowing cell to a source: setting AIR
                // clears the water-layer entry, and a WATER block with no entry
                // IS a source. World.setBlockAt feeds the sim on both writes.
                world.setBlockAt(placePos.x, placePos.y, placePos.z, BlockType.AIR, true);
                world.setBlockAt(placePos.x, placePos.y, placePos.z, BlockType.WATER, true);
                inventory.removeItem(selectedItem.getItem(), 1);
            }
            return;
        }

        // The placement state (torch) is written with the block and rides along
        // in the block-change intent; the authoritative server validates it and
        // echoes the final state via BlockStateS2C.
        if (world.setBlockAt(placePos.x, placePos.y, placePos.z, selectedBlockType, true, placementState)) {
            com.stonebreak.player.Player placer = com.stonebreak.core.Game.getPlayer();
            if (placer != null) placer.markAction(com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_PLACE);
            inventory.removeItem(selectedItem.getItem(), 1);
            BlockSounds.playPlace(selectedBlockType, placePos.x, placePos.y, placePos.z);
            com.stonebreak.fx.bindings.BlockFx.placeAt(selectedBlockType, placePos.x, placePos.y, placePos.z);
            if (selectedBlockType == BlockType.SNOW) {
                world.getSnowLayerManager().setSnowLayers(placePos.x, placePos.y, placePos.z, 1);
            }
            if (selectedBlockType == BlockType.FURNACE) {
                com.stonebreak.blocks.furnace.FurnaceStateRegistry fr = com.stonebreak.core.Game.getInstance().getFurnaceRegistry();
                if (fr != null) fr.onBlockPlaced(world, placePos.x, placePos.y, placePos.z, selectedBlockType);
            }
            if (selectedBlockType == BlockType.WORKBENCH) {
                // Predictive: a new table starts empty, even where a broken one held items.
                world.getWorkbenchRegistry().onBlockPlaced(world, placePos.x, placePos.y, placePos.z);
            }
            if (selectedBlockType == BlockType.CHEST) {
                world.getChestRegistry().onBlockPlaced(world, placePos.x, placePos.y, placePos.z);
            }
            if (selectedBlockType == BlockType.MEAT_RACK) {
                world.getMeatRackRegistry().onBlockPlaced(world, placePos.x, placePos.y, placePos.z);
            }
        }
    }

    private void handleEmptyBucket(ItemStack selectedItem) {
        Vector3i targetBlock = raycastEngine.raycastIncludingWater();
        if (targetBlock == null) return;
        BlockType blockType = world.getBlockAt(targetBlock.x, targetBlock.y, targetBlock.z);
        if (blockType != BlockType.WATER) return;
        if (!world.isWaterSourceAt(targetBlock.x, targetBlock.y, targetBlock.z)) return;
        if (!BucketStacks.canConvertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_WATER)) return;

        world.setBlockAt(targetBlock.x, targetBlock.y, targetBlock.z, BlockType.AIR, true);
        BucketStacks.convertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_WATER);
    }

    private void handleWaterBucket(ItemStack selectedItem) {
        Vector3i targetBlock = raycastEngine.raycastIncludingWater();
        Vector3i placePos = null;
        if (targetBlock != null) {
            BlockType targetBlockType = world.getBlockAt(targetBlock.x, targetBlock.y, targetBlock.z);
            placePos = (targetBlockType == BlockType.WATER) ? targetBlock : findPlacePosition(targetBlock);
        }
        if (placePos == null) return;

        BlockType blockAtPos = world.getBlockAt(placePos.x, placePos.y, placePos.z);
        if (blockAtPos != BlockType.AIR && blockAtPos != BlockType.WATER) return;
        if (!BucketStacks.canConvertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_EMPTY)) return;

        if (blockAtPos == BlockType.WATER) {
            if (world.isWaterSourceAt(placePos.x, placePos.y, placePos.z)) return;
            world.setBlockAt(placePos.x, placePos.y, placePos.z, BlockType.AIR, true);
            world.setBlockAt(placePos.x, placePos.y, placePos.z, BlockType.WATER, true);
        } else {
            if (!world.setBlockAt(placePos.x, placePos.y, placePos.z, BlockType.WATER, true)) return;
        }

        BucketStacks.convertHeld(inventory, selectedItem, ItemType.BUCKET_STATE_EMPTY);
    }

    /**
     * The half-filled cell a click with {@code block} on {@code hitBlock} fills up, or null: the clicked cell itself when
     * its slab or wall was clicked on the side that faces the open half, else the cell beside the clicked surface —
     * so the open half can be filled from whichever block around it is in view.
     */
    private Vector3i openHalfFor(BlockType block, Vector3i hitBlock) {
        if (!block.fillsHalf()) return null;
        HalfCell clicked = HalfCell.at(world, hitBlock.x, hitBlock.y, hitBlock.z);
        if (clicked != null && raycastEngine.hitOpenSide(clicked) && clicked.filledBy(block) != null) return hitBlock;
        Vector3i beside = besideClickedSurface(hitBlock);
        HalfCell next = beside == null ? null : HalfCell.at(world, beside.x, beside.y, beside.z);
        return next != null && next.filledBy(block) != null ? beside : null;
    }

    /** Puts a slab or wall in the open half of a cell that holds another. */
    private void fillHalf(ItemStack selectedItem, BlockType block, Vector3i pos) {
        if (placementService.wouldIntersectWithPlayer(pos, state.getPosition(), block, state.isOnGround())) return;
        HalfCell before = HalfCell.at(world, pos.x, pos.y, pos.z);
        HalfCell after = before.filledBy(block);
        if (!after.write(world, pos.x, pos.y, pos.z)) return;
        com.stonebreak.network.MultiplayerSession.onLocalBlockChange(pos.x, pos.y, pos.z,
                after.block(), before.block(), new HalfEdit(before, after).toString());
        com.stonebreak.player.Player placer = com.stonebreak.core.Game.getPlayer();
        if (placer != null) placer.markAction(com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_PLACE);
        inventory.removeItem(selectedItem.getItem(), 1);
        BlockSounds.playPlace(block, pos.x, pos.y, pos.z);
        com.stonebreak.fx.bindings.BlockFx.placeAt(block, pos.x, pos.y, pos.z);
    }

    private void handleSnowStacking(ItemStack selectedItem, Vector3i placePos) {
        int currentLayers = world.getSnowLayers(placePos.x, placePos.y, placePos.z);
        if (currentLayers < 8) {
            world.getSnowLayerManager().addSnowLayer(placePos.x, placePos.y, placePos.z);
            // Layer increment changes no block id, so BlockChangeC2S never fires — send the
            // dedicated snow intent (optimistic apply above; server echo self-corrects).
            com.stonebreak.network.MultiplayerSession.sendSnowLayer(
                placePos.x, placePos.y, placePos.z, currentLayers + 1);
            inventory.removeItem(selectedItem.getItem(), 1);
            world.triggerChunkRebuild(placePos.x, placePos.y, placePos.z);
            BlockSounds.playPlace(BlockType.SNOW, placePos.x, placePos.y, placePos.z);
            com.stonebreak.fx.bindings.BlockFx.placeAt(BlockType.SNOW, placePos.x, placePos.y, placePos.z);
            return;
        }

        Vector3i abovePos = new Vector3i(placePos.x, placePos.y + 1, placePos.z);
        BlockType blockAbove = world.getBlockAt(abovePos.x, abovePos.y, abovePos.z);
        if (blockAbove != BlockType.AIR) return;
        if (placementService.wouldIntersectWithPlayer(abovePos, state.getPosition(), BlockType.SNOW, state.isOnGround())) return;
        if (!world.setBlockAt(abovePos.x, abovePos.y, abovePos.z, BlockType.SNOW, true)) return;
        world.getSnowLayerManager().setSnowLayers(abovePos.x, abovePos.y, abovePos.z, 1);
        inventory.removeItem(selectedItem.getItem(), 1);
        BlockSounds.playPlace(BlockType.SNOW, abovePos.x, abovePos.y, abovePos.z);
        com.stonebreak.fx.bindings.BlockFx.placeAt(BlockType.SNOW, abovePos.x, abovePos.y, abovePos.z);
    }

    private Vector3i findPlacePosition(Vector3i hitBlock) {
        Vector3i beside = besideClickedSurface(hitBlock);
        return beside == null ? null : openPlacePosition(beside);
    }

    /** The cell on the other side of the surface the player clicked, whatever it holds. */
    private Vector3i besideClickedSurface(Vector3i hitBlock) {
        // A slab's, wall's or tilled dirt's surface can lie inside its cell: take the side the ray really hit, not the
        // side of the whole cell it entered through.
        BlockType hitType = world.getBlockAt(hitBlock.x, hitBlock.y, hitBlock.z);
        if (hitType.isPartialBlock() || hitType == BlockType.TILLED_DIRT) {
            Vector3i beside = raycastEngine.cellBesideHitSurface();
            if (beside != null) return beside;
        }
        Vector3d rayOrigin = raycastEngine.eyeOrigin();
        Vector3f rayDirection = raycastEngine.eyeDirection();

        float minDist = Float.MAX_VALUE;
        Vector3i placePos = null;

        // Top
        float d = RaycastEngine.rayIntersectsPlane(rayOrigin, rayDirection,
                new Vector3d(hitBlock.x + 0.5f, hitBlock.y + 1, hitBlock.z + 0.5f),
                new Vector3f(0, 1, 0));
        if (d > 0 && d < minDist && faceHitInBoundsXZ(rayOrigin, rayDirection, d, hitBlock)) {
            placePos = new Vector3i(hitBlock.x, hitBlock.y + 1, hitBlock.z);
            minDist = d;
        }
        // Bottom
        d = RaycastEngine.rayIntersectsPlane(rayOrigin, rayDirection,
                new Vector3d(hitBlock.x + 0.5f, hitBlock.y, hitBlock.z + 0.5f),
                new Vector3f(0, -1, 0));
        if (d > 0 && d < minDist && faceHitInBoundsXZ(rayOrigin, rayDirection, d, hitBlock)) {
            placePos = new Vector3i(hitBlock.x, hitBlock.y - 1, hitBlock.z);
            minDist = d;
        }
        // Front (+z)
        d = RaycastEngine.rayIntersectsPlane(rayOrigin, rayDirection,
                new Vector3d(hitBlock.x + 0.5f, hitBlock.y + 0.5f, hitBlock.z + 1),
                new Vector3f(0, 0, 1));
        if (d > 0 && d < minDist && faceHitInBoundsXY(rayOrigin, rayDirection, d, hitBlock)) {
            placePos = new Vector3i(hitBlock.x, hitBlock.y, hitBlock.z + 1);
            minDist = d;
        }
        // Back (-z)
        d = RaycastEngine.rayIntersectsPlane(rayOrigin, rayDirection,
                new Vector3d(hitBlock.x + 0.5f, hitBlock.y + 0.5f, hitBlock.z),
                new Vector3f(0, 0, -1));
        if (d > 0 && d < minDist && faceHitInBoundsXY(rayOrigin, rayDirection, d, hitBlock)) {
            placePos = new Vector3i(hitBlock.x, hitBlock.y, hitBlock.z - 1);
            minDist = d;
        }
        // Right (+x)
        d = RaycastEngine.rayIntersectsPlane(rayOrigin, rayDirection,
                new Vector3d(hitBlock.x + 1, hitBlock.y + 0.5f, hitBlock.z + 0.5f),
                new Vector3f(1, 0, 0));
        if (d > 0 && d < minDist && faceHitInBoundsYZ(rayOrigin, rayDirection, d, hitBlock)) {
            placePos = new Vector3i(hitBlock.x + 1, hitBlock.y, hitBlock.z);
            minDist = d;
        }
        // Left (-x)
        d = RaycastEngine.rayIntersectsPlane(rayOrigin, rayDirection,
                new Vector3d(hitBlock.x, hitBlock.y + 0.5f, hitBlock.z + 0.5f),
                new Vector3f(-1, 0, 0));
        if (d > 0 && d < minDist && faceHitInBoundsYZ(rayOrigin, rayDirection, d, hitBlock)) {
            placePos = new Vector3i(hitBlock.x - 1, hitBlock.y, hitBlock.z);
        }

        return placePos;
    }

    /** {@code placePos} when a block can go there (air or water, not in the player), else null. */
    private Vector3i openPlacePosition(Vector3i placePos) {
        BlockType blockAtPos = world.getBlockAt(placePos.x, placePos.y, placePos.z);
        if (blockAtPos != BlockType.AIR && blockAtPos != BlockType.WATER) return null;
        if (placementService.wouldIntersectWithPlayer(placePos, state.getPosition(), null, state.isOnGround())) return null;
        return placePos;
    }

    private static boolean faceHitInBoundsXZ(Vector3dc o, Vector3fc dir, float dist, Vector3i b) {
        Vector3d h = new Vector3d(o).fma(dist, dir);
        return h.x >= b.x && h.x <= b.x + 1.0f && h.z >= b.z && h.z <= b.z + 1.0f;
    }

    private static boolean faceHitInBoundsXY(Vector3dc o, Vector3fc dir, float dist, Vector3i b) {
        Vector3d h = new Vector3d(o).fma(dist, dir);
        return h.x >= b.x && h.x <= b.x + 1.0f && h.y >= b.y && h.y <= b.y + 1.0f;
    }

    private static boolean faceHitInBoundsYZ(Vector3dc o, Vector3fc dir, float dist, Vector3i b) {
        Vector3d h = new Vector3d(o).fma(dist, dir);
        return h.y >= b.y && h.y <= b.y + 1.0f && h.z >= b.z && h.z <= b.z + 1.0f;
    }
}
