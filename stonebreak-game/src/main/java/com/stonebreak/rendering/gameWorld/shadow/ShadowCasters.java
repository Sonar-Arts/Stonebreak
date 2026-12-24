package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.voxel.terrain.ShadowPass;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * What casts a shadow this frame, for the sun's cascades and the torches alike. The engine's {@link ShadowPass} finds out
 * which casters a view sees and draws them; a caster is posed only once one does, and one pose serves every view.
 */
public final class ShadowCasters implements AutoCloseable {

    /** Texture unit the block texture array lives on. */
    private static final int BLOCK_TEXTURE_UNIT = 1;

    /** Gives {@code pass} the posed models of {@code caster}. */
    @FunctionalInterface
    public interface Poser {
        void pose(ShadowPass pass, int caster);
    }

    private final ShadowPass pass = ShadowPass.create(BLOCK_TEXTURE_UNIT);
    private final List<Poser> posers = new ArrayList<>();
    private final Map<Object, Integer> byKey = new IdentityHashMap<>();

    /** A new frame: nothing casts yet. */
    public void begin() {
        pass.clearCasters();
        posers.clear();
        byKey.clear();
    }

    /**
     * Adds a caster: a sphere around it in any pose, at a world position. One that is nowhere (not finite) casts nothing.
     *
     * @param key       what {@link #indexOf} finds it by, or null
     * @param sunMargin see {@link ShadowPass#addCaster}
     * @param passes    {@link ShadowPass#SUN} | {@link ShadowPass#POINT}
     * @return its index, or -1 when it casts nothing
     */
    public int add(Object key, double x, double y, double z, float radius, float sunMargin, int passes, Poser poser) {
        if (!Double.isFinite(x + y + z) || !Float.isFinite(radius)) return -1;
        int index = pass.addCaster(x, y, z, radius, sunMargin, passes);
        posers.add(poser);
        if (key != null) byKey.put(key, index);
        return index;
    }

    /** The caster added for {@code key}, or -1. */
    public int indexOf(Object key) {
        return key == null ? -1 : byKey.getOrDefault(key, -1);
    }

    /** Poses what the views planned last see, but for what was posed before. */
    void poseWanted() {
        for (int caster = pass.wanted(); caster >= 0; caster = pass.wanted()) {
            posers.get(caster).pose(pass, caster);
        }
    }

    ShadowPass pass() {
        return pass;
    }

    /** What the last frame's draws did (tests, overlays). */
    public ShadowPass.Stats stats() {
        return pass.stats();
    }

    @Override
    public void close() {
        pass.close();
    }
}
