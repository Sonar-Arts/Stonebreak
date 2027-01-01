package com.stonebreak.player.interaction;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_break;
import com.stonebreak.assets.GameContent;
import com.stonebreak.audio.BlockSounds;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.core.Game;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.player.combat.AttackController;
import com.stonebreak.world.World;
import org.joml.Vector3i;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.ToIntFunction;

/**
 * The block the player is breaking ({@code sbg_break}): libstonebreak keeps the time, by the block and the tool in hand; here it is heard, seen,
 * sent and taken out of the world.
 *
 * <p><b>Held, not latched (#454).</b> Progress only advances while gameplay input keeps asking for it:
 * {@link #startBreaking()} is called every frame the break button is held in {@code PLAYING}, and
 * {@link #update()} cancels the break on the first update without such a call since the last one. Any path
 * that stops polling the world actions (an in-game screen, the pause menu, open chat) therefore cancels
 * the break instead of letting it complete behind the UI under the frozen crosshair.
 */
public class BlockBreaker {

    private final RaycastEngine raycastEngine;
    private final Inventory inventory;
    private final AttackController attack;
    private World world;

    private final MemorySegment now = Arena.ofAuto().allocate(sbg_break.BYTES, 8);
    /** Its place, as long as there is one. */
    private Vector3i breakingBlock;

    public BlockBreaker(RaycastEngine raycastEngine, Inventory inventory, AttackController attack, World world) {
        this.raycastEngine = raycastEngine;
        this.inventory = inventory;
        this.attack = attack;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    public void update() {
        if (breakingBlock == null) {
            sbg_break.set_held(now, 0);
            return;
        }
        MemorySegment hit = sbg_break.get_held(now) == 0 ? MemorySegment.NULL : aim();
        ItemStack tool = inventory.getSelectedHotbarSlot();
        int item = tool == null || tool.isEmpty() ? 0 : tool.getItem().getId();
        follow(ask(cells -> PlayerAbi.sbg_break_step(now, GameContent.handle(), cells, hit, item, Game.getDeltaTime())));
    }

    public void startBreaking() {
        MemorySegment hit = aim();
        follow(ask(cells -> PlayerAbi.sbg_break_hold(now, GameContent.handle(), cells, hit)));
    }

    private MemorySegment aim() {
        MemorySegment hit = raycastEngine.pick();
        return hit == null ? MemorySegment.NULL : hit;
    }

    private int ask(ToIntFunction<MemorySegment> call) {
        return WorldCells.of(world).lend(cells -> GameLibrary.check(call.applyAsInt(cells)));
    }

    private void follow(int happened) {
        readPlace();
        if (happened == 0) return;
        Vector3i at = breakingBlock;
        BlockType block = BlockType.getById(sbg_break.get_block(now));
        if ((happened & PlayerAbi.SBG_BREAK_SOUND) != 0) {
            BlockSounds.playHit(block, at.x, at.y, at.z);
            com.stonebreak.fx.bindings.BlockFx.hitAt(block, at.x, at.y, at.z);
        }
        if ((happened & PlayerAbi.SBG_BREAK_BEGAN) != 0) {
            // The server times the break from this start (issue #333); our progress
            // restarted, so its clock does too.
            com.stonebreak.network.MultiplayerSession.sendBreakStart(at.x, at.y, at.z);
        }
        if ((happened & PlayerAbi.SBG_BREAK_STRIKE) != 0) attack.beginAttackForBreak();
        if ((happened & PlayerAbi.SBG_BREAK_DONE) != 0) {
            completeBreak(at, block, isBreakingHighHalf());
            reset();
        }
    }

    private void readPlace() {
        if (sbg_break.get_active(now) == 0) {
            breakingBlock = null;
            return;
        }
        int x = sbg_break.get_at(now, 0), y = sbg_break.get_at(now, 1), z = sbg_break.get_at(now, 2);
        if (breakingBlock == null || !breakingBlock.equals(x, y, z)) breakingBlock = new Vector3i(x, y, z);
    }

    public void stopBreaking() {
        reset();
    }

    public void reset() {
        now.fill((byte) 0);
        breakingBlock = null;
    }

    public Vector3i getBreakingBlock() { return breakingBlock; }
    /** Of two different slabs or walls in the cell, the one in its high half ({@link HalfCell}) is being broken. */
    public boolean isBreakingHighHalf() { return sbg_break.get_high(now) != 0; }
    public float getBreakingProgress() { return sbg_break.get_progress(now); }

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
