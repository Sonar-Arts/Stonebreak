package com.stonebreak.blocks.torch;

import com.openmason.engine.model.Facing;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockStatic;

/**
 * Torch support rules and the issue #247 pop, over a detached {@link World}, with {@code DropUtil} statically mocked so that
 * drops are only counted:
 *
 * <ul>
 *   <li>{@link BlockType#canHoldTorch()} — full-cube solids only; foliage and the
 *       door's swinging panel are ruled out as torch supports at placement</li>
 *   <li>{@link TorchBlock#findUnsupported} — the five-neighbour scan (ground above,
 *       side torches on four faces), foreign-support torches ignored, solid-cell
 *       early-return, and the {@code treatCellAsNonSupport} override for state-only
 *       changes (a door toggled open keeps its solid type)</li>
 *   <li>{@link TorchBlock#popUnsupported} — item drop + funnel AIR write + replication
 *       sink report per popped torch, idempotent after the funnel sweep, and a no-op
 *       when the world has no block sink</li>
 * </ul>
 */
class TorchPopTest {

    /** The changed cell every scan is anchored to. */
    private static final Vector3i C = new Vector3i(5, 5, 5);

    private List<Vector3d> dropPositions;
    private List<String> sinkReports;
    private World world;

    @AfterEach
    void close() {
        if (world != null) world.cleanup();
    }

    private static String key(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    private World world(boolean withBlockSink) {
        dropPositions = new ArrayList<>();
        sinkReports = new ArrayList<>();
        world = World.createDetached(new WorldConfiguration(4, 1), 1L);
        if (withBlockSink) {
            world.serverSinks().setBlockSink((x, y, z, type) -> {
                if (type == BlockType.AIR) {
                    sinkReports.add(key(x, y, z));
                }
            });
        }
        return world;
    }

    /** A block that is simply there: nobody hears of it, so nothing falls yet. */
    private void put(int x, int y, int z, BlockType type) {
        world.setBlockRaw(x, y, z, type);
    }

    /** A torch with the state that makes its support IS the given cell. */
    private void placeTorch(int tx, int ty, int tz, String stateString) {
        put(tx, ty, tz, BlockType.TORCH_PLACED);
        world.setBlockStateAt(tx, ty, tz, stateString);
    }

    private List<Vector3d> recordDrops(Runnable scan) {
        try (MockedStatic<DropUtil> dropUtil = mockStatic(DropUtil.class)) {
            dropUtil.when(() -> DropUtil.handleBlockBroken(any(World.class), any(Vector3dc.class), eq(BlockType.TORCH_PLACED), isNull(), isNull(), eq(0),
                            isNull()))
                    .thenAnswer(inv -> {
                        dropPositions.add(new Vector3d(inv.getArgument(1, Vector3dc.class)));
                        return null;
                    });
            scan.run();
        }
        return dropPositions;
    }

    @Test
    void canHoldTorchRules() {
        assertFalse(BlockType.LEAVES.canHoldTorch(), "foliage decays away");
        assertFalse(BlockType.PINE_LEAVES.canHoldTorch());
        assertFalse(BlockType.ELM_LEAVES.canHoldTorch());
        assertFalse(BlockType.OAK_DOOR.canHoldTorch(), "the panel swings on toggle");
        assertFalse(BlockType.TORCH_PLACED.canHoldTorch(), "a torch is not solid");
        assertFalse(BlockType.WATER.canHoldTorch());
        assertFalse(BlockType.AIR.canHoldTorch());
        assertTrue(BlockType.STONE.canHoldTorch());
        assertTrue(BlockType.WOOD.canHoldTorch());
        assertTrue(BlockType.PINE.canHoldTorch());
        assertTrue(BlockType.ELM_WOOD_LOG.canHoldTorch());
    }

    @Test
    void placementRejectsLeavesAndDoors() {
        World w = world(true);
        put(C.x, C.y, C.z, BlockType.LEAVES);
        // Top of a leaf block: the support cannot hold a torch (issue #247).
        assertNull(TorchBlock.placementState(w, C, new Vector3i(5, 6, 5)), "leaves refused");
        // Against the side of a leaf block: refused too.
        assertNull(TorchBlock.placementState(w, C, new Vector3i(6, 5, 5)), "side of leaves refused");
        // Against the door's swinging panel: refused.
        put(C.x, C.y, C.z, BlockType.OAK_DOOR);
        assertNull(TorchBlock.placementState(w, C, new Vector3i(5, 6, 5)), "door refused");
        // On a full-cube solid: accepted as a ground torch.
        put(C.x, C.y, C.z, BlockType.STONE);
        TorchState placed = TorchBlock.placementState(w, C, new Vector3i(5, 6, 5));
        assertTrue(placed != null && !placed.isSide(), "stone holds a ground torch");
        // On a torch (not solid): refused.
        put(C.x, C.y, C.z, BlockType.TORCH_PLACED);
        assertNull(TorchBlock.placementState(w, C, new Vector3i(5, 6, 5)), "torch refused");
        // The underside of a block is never accepted.
        put(C.x, C.y, C.z, BlockType.STONE);
        assertNull(TorchBlock.placementState(w, C, new Vector3i(5, 4, 5)), "underside refused");
    }

    @Test
    void isSupportedUsesCanHoldTorch() {
        World w = world(true);
        // Ground torch above a leaf: unsupported (issue #247).
        put(5, 5, 5, BlockType.LEAVES);
        placeTorch(5, 6, 5, TorchState.ground().toStateString());
        assertFalse(TorchBlock.isSupported(w, 5, 6, 5, TorchState.ground()));
        // Same torch above stone: supported.
        put(5, 5, 5, BlockType.STONE);
        assertTrue(TorchBlock.isSupported(w, 5, 6, 5, TorchState.ground()));
        // Side torch hanging from a door: unsupported (its wall cell is the door).
        placeTorch(6, 5, 5, TorchState.side(Facing.EAST).toStateString());
        put(5, 5, 5, BlockType.OAK_DOOR);
        assertFalse(TorchBlock.isSupported(w, 6, 5, 5, TorchState.side(Facing.EAST)));
        // Hanging from stone: supported.
        put(5, 5, 5, BlockType.STONE);
        assertTrue(TorchBlock.isSupported(w, 6, 5, 5, TorchState.side(Facing.EAST)));
        // validatePlacement follows isSupported: leaf support → null.
        put(5, 5, 5, BlockType.LEAVES);
        assertNull(TorchBlock.validatePlacement(w, 6, 5, 5,
                TorchState.side(Facing.EAST).toStateString()));
    }

    @Test
    void findUnsupportedScansTheFiveNeighbours() {
        World w = world(true);
        // The changed cell is air: the five-neighbour scan runs.
        // Ground torch above, support IS C.
        placeTorch(5, 6, 5, TorchState.ground().toStateString());
        // Side torches on all four faces, each hanging from C.
        placeTorch(6, 5, 5, TorchState.side(Facing.EAST).toStateString());
        placeTorch(4, 5, 5, TorchState.side(Facing.WEST).toStateString());
        placeTorch(5, 5, 6, TorchState.side(Facing.SOUTH).toStateString());
        placeTorch(5, 5, 4, TorchState.side(Facing.NORTH).toStateString());
        // A foreign-support torch adjacent to C: its support ISN'T C → ignored.
        placeTorch(6, 6, 5, TorchState.ground().toStateString()); // support (6,5,5)
        assertEquals(List.of(new Vector3i(5, 6, 5), new Vector3i(6, 5, 5), new Vector3i(4, 5, 5),
                        new Vector3i(5, 5, 6), new Vector3i(5, 5, 4)),
                TorchBlock.findUnsupported(w, C.x, C.y, C.z));
        // The changed cell still holds things up (stone): early return.
        put(C.x, C.y, C.z, BlockType.STONE);
        assertEquals(List.of(), TorchBlock.findUnsupported(w, C.x, C.y, C.z));
    }

    @Test
    void findUnsupportedTreatCellAsNonSupport() {
        World w = world(true);
        // A door occupies the changed cell: solid type → the raw-solid early-return
        // fires, even though door-mounted torches hang off it.
        put(C.x, C.y, C.z, BlockType.OAK_DOOR);
        placeTorch(5, 6, 5, TorchState.ground().toStateString());
        placeTorch(6, 5, 5, TorchState.side(Facing.EAST).toStateString());
        assertEquals(List.of(), TorchBlock.findUnsupported(w, C.x, C.y, C.z));
        // treatCellAsNonSupport asserts the swung-away door no longer holds things up.
        assertEquals(List.of(new Vector3i(5, 6, 5), new Vector3i(6, 5, 5)),
                TorchBlock.findUnsupported(w, C.x, C.y, C.z, true));
    }

    @Test
    void popUnsupportedDropsRemovesAndReports() {
        World w = world(true);
        placeTorch(5, 6, 5, TorchState.ground().toStateString());
        put(C.x, C.y, C.z, BlockType.AIR); // the support just vanished

        List<Vector3d> drops = recordDrops(() -> {
            List<Vector3i> popped = TorchBlock.popUnsupported(w, C.x, C.y, C.z);
            assertEquals(List.of(new Vector3i(5, 6, 5)), popped);
        });

        // One item drop at the torch's cell center.
        assertEquals(1, drops.size());
        assertEquals(new Vector3d(5.5, 6.5, 5.5), drops.get(0));
        // The torch block removed through the funnel AIR write...
        assertEquals(BlockType.AIR, w.getBlockAt(5, 6, 5));
        // ...and reported through the replication sink for remote clients.
        assertTrue(sinkReports.contains(key(5, 6, 5)));
    }

    @Test
    void popUnsupportedIsIdempotentAfterTheFunnelSweep() {
        World w = world(true);
        // The funnel sweep already removed the torch: nothing left to pop.
        put(C.x, C.y, C.z, BlockType.AIR);

        List<Vector3d> drops = recordDrops(() ->
                assertEquals(List.of(), TorchBlock.popUnsupported(w, C.x, C.y, C.z)));

        assertEquals(0, drops.size(), "no second drop");
        assertTrue(sinkReports.isEmpty(), "no redundant sink report");
    }

    @Test
    void popUnsupportedWithoutSink() {
        World w = world(false);
        placeTorch(5, 6, 5, TorchState.ground().toStateString());
        put(C.x, C.y, C.z, BlockType.AIR);

        List<Vector3d> drops = recordDrops(() -> {
            List<Vector3i> popped = TorchBlock.popUnsupported(w, C.x, C.y, C.z);
            assertEquals(List.of(new Vector3i(5, 6, 5)), popped);
        });

        // The drop and the funnel AIR write still happen (single-player / host world);
        // only the sink report is skipped — no exception.
        assertEquals(1, drops.size());
        assertEquals(BlockType.AIR, w.getBlockAt(5, 6, 5));
        assertTrue(sinkReports.isEmpty());
    }

    @Test
    void popUnsupportedMultipleTorches() {
        World w = world(true);
        placeTorch(5, 6, 5, TorchState.ground().toStateString());
        placeTorch(6, 5, 5, TorchState.side(Facing.EAST).toStateString());
        placeTorch(5, 5, 6, TorchState.side(Facing.SOUTH).toStateString());
        put(C.x, C.y, C.z, BlockType.AIR);

        List<Vector3d> drops = recordDrops(() ->
                assertEquals(3, TorchBlock.popUnsupported(w, C.x, C.y, C.z).size()));

        assertEquals(3, drops.size(), "one item drop per popped torch");
        assertEquals(3, sinkReports.size(), "one sink report per popped torch");
        for (Vector3i t : List.of(new Vector3i(5, 6, 5), new Vector3i(6, 5, 5), new Vector3i(5, 5, 6))) assertEquals(BlockType.AIR, w.getBlockAt(t.x, t.y, t.z), "no torch left");
    }
}
