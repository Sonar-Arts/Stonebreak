package com.stonebreak.blocks.anim;

import com.stonebreak.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.chunk.Cube;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-{@link com.stonebreak.world.World} index of block positions whose SBO
 * embeds animation clips (1.6+, e.g. the oak door). These blocks are excluded
 * from the baked chunk mesh and drawn per-frame by the AnimatedBlockRenderer,
 * which needs a cheap way to find them — this registry is that index.
 *
 * <p>Follows the {@code FurnaceStateRegistry} lifecycle pattern: positions are
 * discovered from each chunk's per-block state map on chunk load (every
 * animated block writes a state string at placement), maintained live through
 * {@code World.setBlockAt}'s change hook, and dropped on chunk unload.
 *
 * <p>Purely an index — animation timing (clip start times) is renderer-local.
 * Thread-safe: chunk hooks and block changes may run off the render thread.
 */
public final class AnimatedBlockRegistry {

    private final Set<BlockPos> positions = ConcurrentHashMap.newKeySet();
    /** Bumped on every change that can move a model box (physics resyncs on it). */
    private volatile int version;

    /** True when this block type's SBO declares per-state animation clips. */
    public static boolean isAnimatedType(BlockType type) {
        return type != null && type.hasClips();
    }

    /** Changes whenever a tracked block appears, leaves or changes state. */
    public int version() {
        return version;
    }

    /** Hot reload: the models of tracked blocks, and so their boxes, may have changed. */
    public void modelsReloaded() {
        version++;
    }

    /** A block state changed: if it is a tracked animated block, its pose (and model box) may have. */
    public void onStateChanged(int x, int y, int z) {
        if (positions.contains(new BlockPos(x, y, z))) {
            version++;
        }
    }

    /** All tracked animated-block positions (live concurrent view). */
    public Set<BlockPos> positions() {
        return positions;
    }

    /** Hook from {@code World.setBlockAt} — covers placement, breaking and
     *  network-applied changes on every world. */
    public void onBlockChanged(int x, int y, int z, BlockType previous, BlockType now) {
        if (isAnimatedType(previous) && !isAnimatedType(now)) {
            positions.remove(new BlockPos(x, y, z));
            version++;
        } else if (isAnimatedType(now)) {
            positions.add(new BlockPos(x, y, z));
            version++;
        }
    }

    /**
     * Discover animated blocks in a cube that entered the world from its block states (every animated
     * block writes its state at placement).
     */
    public void onCubeInstalled(Cube cube) {
        cube.forEachRawState((x, y, z, state) -> { // raw: a plain facing block may carry block meta only
            if (isAnimatedType(cube.world().getBlockAt(x, y, z))) {
                positions.add(new BlockPos(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z)));
            }
        });
        version++;
    }

    public void onCubeUnloaded(Cube cube) {
        positions.removeIf(p -> cube.contains(p.x(), p.y(), p.z()));
        version++;
    }
}
