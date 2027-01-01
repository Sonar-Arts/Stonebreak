package com.stonebreak.frozen;

import com.stonebreak.util.BlockPos;
import com.stonebreak.blocks.BlockType;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * The world's chests; see {@link FrozenSlotGridRegistry}.
 *
 * <p>The lid is the chest's animation state ({@code World.setBlockAnimState}, SBO states
 * {@link #LID_OPEN} / {@link #LID_CLOSED}): on the authoritative world it is up while anyone has the
 * chest open - the server counts viewers from {@code ContainerViewC2S} - and every client draws what
 * the server set. The client's own screen also raises its lid at once ({@link #setLidOpen}, a
 * render-side prediction only) so opening never waits for the round trip.
 */
public class FrozenChestRegistry extends FrozenSlotGridRegistry<FrozenChestState> {

    /** SBO state names of {@code SB_Chest.sbo}. */
    public static final String LID_OPEN = "Open";
    public static final String LID_CLOSED = "Closed";

    /** Client: chests whose screen the local player has open (render prediction). */
    private final Set<BlockPos> openLids = ConcurrentHashMap.newKeySet();
    /** Server: who has each chest open (player ids). Tick thread only. */
    private final Map<BlockPos, Set<Integer>> viewers = new TreeMap<>(BlockPos.ORDER);

    public FrozenChestRegistry() {
        super(FrozenChestState::new, FrozenChestState::isChestState);
    }

    // ---- client prediction -----------------------------------------------------------------------

    public void setLidOpen(BlockPos pos, boolean open) {
        if (pos == null) return;
        if (open) openLids.add(pos);
        else openLids.remove(pos);
    }

    public boolean isLidOpen(BlockPos pos) {
        return openLids.contains(pos);
    }

    // ---- server: viewers drive the lid -----------------------------------------------------------

    /**
     * Player {@code playerId} opened ({@code open}) or closed the chest at {@code pos}. The first viewer raises
     * the lid, the last one to leave lowers it. Ignored when no chest stands there.
     */
    public void setViewing(FrozenKeeperWorld world, BlockPos pos, int playerId, boolean open) {
        if (world == null || pos == null || world.getBlockAt(pos.x(), pos.y(), pos.z()) != BlockType.CHEST) {
            return;
        }
        Set<Integer> who = viewers.get(pos);
        if (open) {
            if (who == null) {
                viewers.put(pos, who = new HashSet<>());
            }
            if (who.add(playerId) && who.size() == 1) {
                world.setBlockAnimState(pos.x(), pos.y(), pos.z(), LID_OPEN);
            }
        } else if (who != null && who.remove(playerId) && who.isEmpty()) {
            viewers.remove(pos);
            world.setBlockAnimState(pos.x(), pos.y(), pos.z(), LID_CLOSED);
        }
    }

    /** The player left (disconnected, or their session was taken over): they stop looking into every chest. */
    public void stopViewingAll(FrozenKeeperWorld world, int playerId) {
        for (Iterator<Map.Entry<BlockPos, Set<Integer>>> it = viewers.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<BlockPos, Set<Integer>> e = it.next();
            BlockPos p = e.getKey(); // read first: a TreeMap may put another key into the entry it removes (this was a HashMap until the day it was ported)
            if (e.getValue().remove(playerId) && e.getValue().isEmpty()) {
                it.remove();
                if (world != null && world.getBlockAt(p.x(), p.y(), p.z()) == BlockType.CHEST) {
                    world.setBlockAnimState(p.x(), p.y(), p.z(), LID_CLOSED);
                }
            }
        }
    }

    /** How many players have the chest at {@code pos} open (server). */
    public int viewerCount(BlockPos pos) {
        Set<Integer> who = viewers.get(pos);
        return who == null ? 0 : who.size();
    }

    @Override
    public void onBlockPlaced(FrozenKeeperWorld world, int x, int y, int z) {
        viewers.remove(new BlockPos(x, y, z)); // a new chest: nobody is looking into it yet
        super.onBlockPlaced(world, x, y, z);
    }

    @Override
    public void onBlockBroken(FrozenKeeperWorld world, int x, int y, int z, org.joml.Vector3dc breaker) {
        viewers.remove(new BlockPos(x, y, z));
        super.onBlockBroken(world, x, y, z, breaker);
    }

    /**
     * Discovers the cube's chests; on the authoritative world a lid saved up (the server stopped while someone
     * had it open) comes back down - nobody is looking into a chest that just loaded.
     */
    @Override
    public void onCubeInstalled(FrozenKeeperWorld.Piece cube) {
        super.onCubeInstalled(cube);
        FrozenKeeperWorld world = cube.world();
        if (world == null || !world.isAuthoritative()) {
            return;
        }
        java.util.List<long[]> raised = new java.util.ArrayList<>(); // written after the scan, not during it
        cube.forEachRawState((x, y, z, raw) -> {
            if (LID_OPEN.equals(com.stonebreak.blocks.BlockMeta.anim(raw))
                    && world.getBlockAt(x, y, z) == BlockType.CHEST
                    && viewerCount(new BlockPos(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z))) == 0) {
                raised.add(new long[]{x, y, z});
            }
        });
        for (long[] p : raised) {
            world.setBlockAnimState(p[0], p[1], p[2], LID_CLOSED);
        }
    }
}
