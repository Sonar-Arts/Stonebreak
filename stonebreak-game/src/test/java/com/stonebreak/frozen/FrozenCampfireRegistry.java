package com.stonebreak.frozen;

import com.stonebreak.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Item;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * The authoritative world's campfires: cooking, and the goblin camps they anchor. Server-side only —
 * a client draws a fire from its block and state string and needs nothing more.
 *
 * <p>Like the furnace and crafting table, a fire's state lives in its cube's block states, so the
 * cube save captures it. The string is rewritten (and echoed to clients) only when what is on
 * the fire changes; cooking progress in between is flushed at save points and when the cube
 * unloads. A camp is kept by its {@link FrozenCampAnchor} in the cube's blob, told here when the cube
 * comes, goes and is saved.
 */
public class FrozenCampfireRegistry {

    /** Fired when a fire's state string changes, to echo it to clients. */
    @FunctionalInterface
    public interface StateChangeListener {
        void onCampfireStateChanged(BlockPos pos, String stateString);
    }

    private final Map<BlockPos, FrozenCampfireState> states = new ConcurrentSkipListMap<>(BlockPos.ORDER);
    private final FrozenSmeltingManager smelting;
    private volatile StateChangeListener stateChangeListener;
    private volatile FrozenCampAnchor anchor = FrozenCampAnchor.NONE;

    public FrozenCampfireRegistry(FrozenSmeltingManager smelting) {
        this.smelting = smelting;
    }

    public void setStateChangeListener(StateChangeListener listener) {
        this.stateChangeListener = listener;
    }

    public void setAnchor(FrozenCampAnchor anchor) {
        this.anchor = anchor != null ? anchor : FrozenCampAnchor.NONE;
    }

    public FrozenCampfireState get(BlockPos pos) {
        return states.get(pos);
    }

    /** Whether {@code item} would cook on a fire. */
    public boolean isCookable(Item item) {
        return FrozenCampfireState.isCookable(smelting, item);
    }

    /** Puts one {@code item} on the fire at {@code pos}; false when it is not a fire, full, or uncookable. */
    public boolean cook(FrozenKeeperWorld world, BlockPos pos, Item item) {
        FrozenCampfireState s = states.get(pos);
        if (s == null || !s.put(smelting, item)) {
            return false;
        }
        write(world, s);
        return true;
    }

    /* ── Lifecycle ───────────────────────────────────────────── */

    public void onBlockPlaced(FrozenKeeperWorld world, int x, int y, int z) {
        FrozenCampfireState s = new FrozenCampfireState(new BlockPos(x, y, z));
        FrozenCampfireState previous = states.put(s.pos(), s);
        if (previous != null) {
            anchor.extinguished(s.pos());
        }
        write(world, s);
    }

    /** The fire went out — broken or replaced. Spills what was cooking; any camp there disbands. */
    public void onBlockBroken(FrozenKeeperWorld world, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        FrozenCampfireState s = states.remove(pos);
        if (s == null) {
            return;
        }
        Vector3d at = new Vector3d(x + 0.5, y + 0.5, z + 0.5);
        for (FrozenItemStack item : s.contents()) {
            world.drop(at, item);
        }
        anchor.extinguished(pos);
    }

    /**
     * Discovers the fires of a cube that entered the world, and wakes the camps they anchor. A camp
     * an old save kept in its fire's state string goes over to the anchor; the string drops it at
     * the next write of the fire (the save point that also writes the camp the anchor's way).
     */
    public void onCubeInstalled(FrozenKeeperWorld.Piece cube) {
        List<FrozenCampfireState> legacy = new ArrayList<>();
        cube.forEachState((x, y, z, value) -> {
            if (!FrozenCampfireState.isCampfireState(value)) {
                return;
            }
            BlockPos pos = new BlockPos(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z));
            FrozenCampfireState s = FrozenCampfireState.parse(pos, value);
            states.put(pos, s);
            if (s.campData() != null) {
                legacy.add(s);
            }
        });
        anchor.cubeInstalled(cube);
        for (FrozenCampfireState s : legacy) {
            anchor.legacyCamp(s.pos(), s.campData());
            s.setCampData(null);
        }
    }

    /**
     * The cube is about to unload: every camp anchored in it freezes into it, and each fire's state
     * — cooking included — is written to the still-resident cube, ahead of its save.
     */
    public void freezeCamps(FrozenKeeperWorld world, FrozenKeeperWorld.Piece cube) {
        anchor.cubeUnloading(cube);
        for (FrozenCampfireState s : statesIn(cube)) {
            write(world, s);
        }
    }

    /**
     * A save point: writes every fire's current state (cooking progress) into the cube, and has
     * the camps it anchors write theirs.
     */
    public void flushToWorld(FrozenKeeperWorld world, FrozenKeeperWorld.Piece cube) {
        for (FrozenCampfireState s : statesIn(cube)) {
            BlockPos p = s.pos();
            if (FrozenCampfireState.isCampfireState(world.getBlockStateAt(p.x(), p.y(), p.z()))) {
                write(world, s);
            }
        }
        anchor.cubeSaving(cube);
    }

    /** Drops the cube's fires (their camps froze and their state was written in {@link #freezeCamps}). */
    public void onCubeUnloaded(FrozenKeeperWorld.Piece cube) {
        states.keySet().removeIf(p -> cube.contains(p.x(), p.y(), p.z()));
    }

    private List<FrozenCampfireState> statesIn(FrozenKeeperWorld.Piece cube) {
        List<FrozenCampfireState> in = new ArrayList<>();
        for (FrozenCampfireState s : states.values()) {
            BlockPos p = s.pos();
            if (cube.contains(p.x(), p.y(), p.z())) {
                in.add(s);
            }
        }
        return in;
    }

    /** Cooks, and lets go of any fire whose block is no longer a campfire. */
    public void tick(FrozenKeeperWorld world, float dt) {
        for (FrozenCampfireState s : states.values()) {
            BlockPos p = s.pos();
            if (!world.isLoaded(p.x(), p.y(), p.z())) {
                continue; // unloading — the cube hook saves it
            }
            if (world.getBlockAt(p.x(), p.y(), p.z()) != BlockType.CAMPFIRE) {
                onBlockBroken(world, p.x(), p.y(), p.z());
                continue;
            }
            List<FrozenItemStack> done = s.tick(smelting, dt);
            if (!done.isEmpty()) {
                // Cooked food hops off the fire, for a player — or a goblin — to pick up.
                Vector3d at = new Vector3d(p.x() + 0.5, p.y() + 0.6, p.z() + 0.5);
                for (FrozenItemStack item : done) {
                    world.drop(at, item);
                }
                write(world, s);
            }
        }
    }

    private void write(FrozenKeeperWorld world, FrozenCampfireState s) {
        if (world == null) {
            return;
        }
        BlockPos p = s.pos();
        String next = s.toStateString();
        String previous = world.getBlockStateAt(p.x(), p.y(), p.z());
        world.setBlockStateAt(p.x(), p.y(), p.z(), next);
        StateChangeListener l = stateChangeListener;
        if (l != null && !next.equals(previous)) {
            l.onCampfireStateChanged(p, next);
        }
    }
}
