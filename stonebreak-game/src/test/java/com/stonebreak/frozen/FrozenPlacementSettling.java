package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.world.World;

/**
 * What {@code ServerBlockHandler.applyAccepted} made of a placed block's state, as it was in Java: the part of that method between the containers and
 * the torches, word for word. Around it stands only what it called: the edit, its player, and what it did to the outgoing packets as two flags.
 */
public final class FrozenPlacementSettling {

    public boolean refused;
    public boolean echoed;

    public record Edit(int x, int y, int z, String placementState) {
        boolean hasPlacementState() {
            return !placementState.isEmpty();
        }
    }

    public record Placer(double x, double z, float yaw) {
    }

    public boolean settle(Placer sp, Edit c, BlockType incoming, BlockType prev, World world) {
        Object ctx = null, debit = null;
        // Door placement: initialize the authoritative state (closed, panel on the placer's
        // edge) and echo it so every client — the placer included — agrees on the facing.
        // The echo is QUEUED, not broadcast immediately: block changes flush in per-tick
        // batches, and a state packet overtaking its block change would be wiped when the
        // late-arriving block apply clears the cell's state entry.
        if (incoming == BlockType.OAK_DOOR) {
            // The placer's proposed facing (any edge is legitimate — it is where they stood);
            // a door is always placed closed. No proposal: derive it from their position.
            com.stonebreak.blocks.door.DoorState placed = c.hasPlacementState()
                    && com.stonebreak.blocks.door.DoorState.isDoorState(c.placementState())
                    ? new com.stonebreak.blocks.door.DoorState(com.stonebreak.blocks.door.DoorState.CLOSED,
                            com.stonebreak.blocks.door.DoorState.parse(c.placementState()).facing())
                    : com.stonebreak.blocks.door.DoorState.placed(sp.x(), sp.z(), c.x(), c.z());
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed.toStateString());
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Spiked-wall placement: the lean is authoritative like a stair's facing. The placer's
        // proposal (any of the four is legitimate); none: away from them along their yaw.
        if (incoming == BlockType.PALISADE) {
            String placed = (c.hasPlacementState()
                    && com.stonebreak.blocks.palisade.PalisadeState.isPalisadeState(c.placementState())
                    ? com.stonebreak.blocks.palisade.PalisadeState.parse(c.placementState())
                    : new com.stonebreak.blocks.palisade.PalisadeState(
                            com.openmason.engine.model.Facing.fromCameraYaw(sp.yaw()))).toStateString();
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed);
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Generic facing (SBO gameProperties.facing - stairs, chests): the block meta's facing is
        // authoritative - it turns the mesh every client draws and the model box / step profile every
        // body collides with. The placer's proposal
        // (any of the four is legitimate); none: toward them along their yaw. Written through
        // World.setBlockFacing, whose block-meta listener echoes it on the queued path (after the block
        // batches, so the echo never overtakes the block it belongs to).
        if (incoming != null && prev != incoming && com.stonebreak.blocks.SboFacing.enabled(incoming)) {
            com.openmason.engine.model.Facing proposed = c.hasPlacementState()
                    ? com.stonebreak.blocks.BlockMeta.facing(c.placementState()) : null;
            world.setBlockFacing(c.x(), c.y(), c.z(), proposed != null
                    ? proposed : com.stonebreak.blocks.SboFacing.placedFacing(incoming, sp.yaw()));
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Slab placement: which half of the cell it goes in is the placer's aim, proposed like a facing.
        if (incoming != null && incoming.isSlab() && prev != incoming && HalfCell.UPPER_ONLY.equals(c.placementState())) {
            world.setBlockStateAt(c.x(), c.y(), c.z(), HalfCell.UPPER_ONLY);
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Leaf placement: a leaf the player placed never decays. Only this server world
        // runs decay and the marker draws nothing, so there's no echo. Worldgen and
        // sapling growth never come through here, so their leaves stay natural.
        if (incoming != null && incoming.isLeaves() && prev != incoming) {
            world.setBlockStateAt(c.x(), c.y(), c.z(), com.stonebreak.blocks.leaves.LeafState.PLACED);
        }
        // Torch placement: Ground/Side + facing depend on which FACE the placer
        // clicked, which only the client knows — it proposes the state in the
        // packet and the server validates it against its own world (the support
        // must be able to hold a torch — canHoldTorch, full-cube solids; foliage
        // and the door's swinging panel are ruled out — issue #247; the underside
        // of a block is never accepted).
        // Rejected proposals revert the cell for the placer and refund the torch the
        // placement debited (issue #334).
        if (com.stonebreak.blocks.torch.TorchBlock.isTorch(incoming)) {
            // Never into water: the client's BlockPlacer refuses that, and a torch the sim
            // then washes out would drop a free torch item.
            com.stonebreak.blocks.torch.TorchState placed = c.hasPlacementState() && prev != BlockType.WATER
                    ? com.stonebreak.blocks.torch.TorchBlock.validatePlacement(
                            world, c.x(), c.y(), c.z(), c.placementState())
                    : null;
            if (placed == null) {
                // Restore the server's own cell (water may have been there — writing AIR
                // left the server dry while every other client still showed the water),
                // and queue it like any edit so every view converges.
                BlockType restore = prev == null ? BlockType.AIR : prev;
                world.setBlockAt(c.x(), c.y(), c.z(), restore, false);
                queueOutgoing(c.x(), c.y(), c.z(), (short) restore.getId());
                sendRevert(sp, c.x(), c.y(), c.z(), ctx);
                refund(sp, debit, ctx);
                return false; // refused: no edit noise or sound
            }
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed.toStateString());
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Blueberry bush placement: only on top of grass, never into water (mirrors the client's
        // BlockPlacer/BlockPlacementValidator). A refusal restores the cell, reverts the placer
        // and refunds the berry, like a refused torch. An accepted bush is already a Sprout: the
        // World.setBlockAt funnel started it there, and the growth system echoes that stage.
        if (incoming == BlockType.BLUEBERRY_BUSH && (prev == BlockType.WATER
                || !com.stonebreak.blocks.blueberrybush.BlueberryBushPlanting.canPlantOn(
                        world.getBlockAt(c.x(), c.y() - 1, c.z())))) {
            BlockType restore = prev == null ? BlockType.AIR : prev;
            world.setBlockAt(c.x(), c.y(), c.z(), restore, false);
            queueOutgoing(c.x(), c.y(), c.z(), (short) restore.getId());
            sendRevert(sp, c.x(), c.y(), c.z(), ctx);
            refund(sp, debit, ctx);
            return false; // refused: no edit noise or sound
        }
        // Stalagmite placement: hanging and facing come from the client's proposal (only it knows
        // which face was clicked); a missing or unreadable one stands upright facing the placer's
        // yaw. A placed stalagmite is always size 1 — it grows with water, never by proposal.
        if (incoming == BlockType.LIMESTONE_STALAGMITE) {
            com.stonebreak.blocks.stalagmite.StalagmiteState placed = c.hasPlacementState()
                    && c.placementState().startsWith(com.stonebreak.blocks.stalagmite.StalagmiteState.STATE_PREFIX)
                    ? com.stonebreak.blocks.stalagmite.StalagmiteState.parse(c.placementState()).withSize(1)
                    : new com.stonebreak.blocks.stalagmite.StalagmiteState(1, false,
                            com.openmason.engine.model.Facing.fromCameraYaw(sp.yaw()));
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed.toStateString());
            queueStateEcho(c.x(), c.y(), c.z());
        }
        return true;
    }

    private void queueStateEcho(int x, int y, int z) {
        echoed = true;
    }

    private void queueOutgoing(int x, int y, int z, short id) {
    }

    private void sendRevert(Placer sp, int x, int y, int z, Object ctx) {
        refused = true;
    }

    private void refund(Placer sp, Object debit, Object ctx) {
    }
}
