package com.stonebreak.frozen;

import com.stonebreak.audio.BlockSounds;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.core.Game;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ToolMiningRules;
import com.stonebreak.player.combat.AttackController;
import com.stonebreak.world.World;
import org.joml.Vector3i;

/**
 * Tracks block-breaking progress for the currently targeted block. Per-frame progress
 * advances based on block hardness and tool efficiency — the held tool's SBO
 * mining data against the block's SBO material (see {@link ToolMiningRules}). Breaking completes when progress reaches 1.0;
 * instant-break blocks complete on press.
 *
 * <p><b>Held, not latched (#454).</b> Progress only advances while gameplay input keeps asking for it:
 * {@link #startBreaking()} is called every frame the break button is held in {@code PLAYING}, and
 * {@link #update()} cancels the break on the first update without such a call since the last one. Any path
 * that stops polling the world actions (an in-game screen, the pause menu, open chat) therefore cancels
 * the break instead of letting it complete behind the UI under the frozen crosshair.
 */
public class FrozenBlockBreaker {

    /** Seconds between "hit" sounds while a block is being demolished. */
    private static final float HIT_SOUND_INTERVAL = 0.25f;

    private final FrozenRaycastEngine raycastEngine;
    private final Inventory inventory;
    private final AttackController attack;
    private World world;

    private Vector3i breakingBlock;
    /** Of two different slabs or walls in the cell, the one in its high half ({@link HalfCell}) is being broken. */
    private boolean breakingHighHalf;
    private float breakingProgress;
    private float breakingTime;
    private float hitSoundTimer;
    /** {@link #startBreaking()} ran since the last {@link #update()}: the break button is still held. */
    private boolean heldSinceUpdate;

    public FrozenBlockBreaker(FrozenRaycastEngine raycastEngine, Inventory inventory, AttackController attack, World world) {
        this.raycastEngine = raycastEngine;
        this.inventory = inventory;
        this.attack = attack;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    public void update() {
        boolean held = heldSinceUpdate;
        heldSinceUpdate = false;
        if (breakingBlock == null) return;
        if (!held) {
            // Nobody is holding the break any more (a screen opened, chat, pause): cancel, never complete.
            reset();
            return;
        }

        Vector3i currentTarget = raycastEngine.raycast();
        if (currentTarget == null || !currentTarget.equals(breakingBlock)
                || aimsAtHighHalf(currentTarget) != breakingHighHalf) {
            reset();
            return;
        }

        BlockType blockType = blockBeingBroken(breakingBlock, breakingHighHalf);
        if (!blockType.isBreakable() || blockType == BlockType.AIR) {
            reset();
            return;
        }

        float effectiveHardness = effectiveHardness(blockType);
        if (effectiveHardness <= 0 || effectiveHardness == Float.POSITIVE_INFINITY) return;

        breakingTime += Game.getDeltaTime();
        breakingProgress = Math.min(breakingTime / effectiveHardness, 1.0f);

        hitSoundTimer += Game.getDeltaTime();
        if (hitSoundTimer >= HIT_SOUND_INTERVAL && breakingProgress < 1.0f) {
            BlockSounds.playHit(blockType, breakingBlock.x, breakingBlock.y, breakingBlock.z);
            com.stonebreak.fx.bindings.BlockFx.hitAt(blockType, breakingBlock.x, breakingBlock.y, breakingBlock.z);
            hitSoundTimer = 0.0f;
        }

        if (breakingProgress >= 1.0f) {
            completeBreak(breakingBlock, blockType, breakingHighHalf);
            reset();
        }
    }

    public void startBreaking() {
        heldSinceUpdate = true;
        Vector3i blockPos = raycastEngine.raycast();
        if (blockPos == null) return;

        boolean highHalf = aimsAtHighHalf(blockPos);
        BlockType blockType = blockBeingBroken(blockPos, highHalf);
        if (!blockType.isBreakable() || blockType == BlockType.AIR) return;

        if (breakingBlock == null || !breakingBlock.equals(blockPos) || breakingHighHalf != highHalf) {
            breakingBlock = new Vector3i(blockPos);
            breakingHighHalf = highHalf;
            breakingProgress = 0.0f;
            breakingTime = 0.0f;
            hitSoundTimer = 0.0f;
            if (blockType.getHardness() > 0.0f) {
                BlockSounds.playHit(blockType, blockPos.x, blockPos.y, blockPos.z);
                com.stonebreak.fx.bindings.BlockFx.hitAt(blockType, blockPos.x, blockPos.y, blockPos.z);
                // The server times the break from this start (issue #333); our progress
                // restarted, so its clock does too.
                com.stonebreak.network.MultiplayerSession.sendBreakStart(blockPos.x, blockPos.y, blockPos.z);
            }
        }

        attack.beginAttackForBreak();

        if (blockType.getHardness() <= 0.0f) {
            completeBreak(blockPos, blockType, highHalf);
            reset();
        }
    }

    public void stopBreaking() {
        heldSinceUpdate = false;
        reset();
    }

    public void reset() {
        breakingBlock = null;
        breakingHighHalf = false;
        breakingProgress = 0.0f;
        breakingTime = 0.0f;
        hitSoundTimer = 0.0f;
    }

    public Vector3i getBreakingBlock() { return breakingBlock; }
    public boolean isBreakingHighHalf() { return breakingHighHalf; }
    public float getBreakingProgress() { return breakingProgress; }

    /** True when the raycast that just answered {@code pos} hit the high one of two different slabs or walls there. */
    private boolean aimsAtHighHalf(Vector3i pos) {
        HalfCell halves = HalfCell.at(world, pos.x, pos.y, pos.z);
        return halves != null && !halves.breaksWhole() && raycastEngine.hitHighHalf(halves.axis());
    }

    private BlockType blockBeingBroken(Vector3i pos, boolean highHalf) {
        HalfCell halves = HalfCell.at(world, pos.x, pos.y, pos.z);
        return halves == null ? world.getBlockAt(pos.x, pos.y, pos.z) : halves.nearest(highHalf);
    }

    private float effectiveHardness(BlockType blockType) {
        return ToolMiningRules.breakSeconds(inventory.getSelectedHotbarSlot(), blockType);
    }

    private void completeBreak(Vector3i pos, BlockType blockType, boolean highHalf) {
        if (blockType == BlockType.SNOW) {
            world.getSnowLayerManager().removeSnowLayers(pos.x, pos.y, pos.z);
        }
        // Drops and per-block-break side effects (furnace cleanup, item drops) are
        // server-authoritative. The setBlockAt(..., true) below forwards this edit to the
        // server via MultiplayerSession.onLocalBlockChange; ServerBlockHandler.handleBlockChange
        // then runs DropUtil + furnace cleanup on the server world, and broadcasts the resulting
        // drops as entities. This applies uniformly to host and client — the host is its
        // own server's LocalChannel client. Running DropUtil here too would create a duplicate
        // local drop (in the client EM) alongside the server-spawned shadow.
        HalfCell halves = HalfCell.at(world, pos.x, pos.y, pos.z);
        HalfCell left = halves == null ? null : halves.broken(highHalf);
        if (left == null || left.isEmpty()) {
            world.setBlockAt(pos.x, pos.y, pos.z, BlockType.AIR, true);
        } else if (left.write(world, pos.x, pos.y, pos.z)) {
            com.stonebreak.network.MultiplayerSession.onLocalBlockChange(pos.x, pos.y, pos.z,
                    left.block(), halves.block(), new HalfEdit(halves, left).toString());
        }
        BlockSounds.playBreak(blockType, pos.x, pos.y, pos.z);
        com.stonebreak.fx.bindings.BlockFx.breakAt(blockType, pos.x, pos.y, pos.z);
    }
}
