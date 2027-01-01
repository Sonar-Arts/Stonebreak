package com.stonebreak.mobs.entities;

import com.openmason.engine.entity.EntityWorld;
import com.openmason.engine.entity.model.EntityGeometry;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.Figures;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The extent of a mob's rendered model in its rest pose, in model space (unscaled, origin as
 * authored) — what a hitbox must cover for a hit to land wherever the player sees the mob.
 *
 * <p>Measured from the same geometry the renderer draws, so a model change moves the hitbox
 * with it. Only indexed vertices count, as for {@link EntityGeometry#restMinY()}.
 */
public record ModelBounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ) {

    /** Moves on whenever {@link #of(String, String)} may answer differently than before: the registry reloaded. */
    static int version() {
        return FiguresAbi.sbg_figures_version(Figures.content());
    }

    /** The bounds of the registered SBE model {@code objectId} in {@code variant}, or null without one. */
    public static ModelBounds of(String objectId, String variant) {
        if (objectId == null) {
            return null;
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment box = s.bytes(24);
            int found = GameLibrary.check(FiguresAbi.sbg_figure_box_of(Figures.content(), s.of(objectId), s.of(variant), box));
            return found == GameAbi.SBG_NONE ? null : of(box.toArray(ValueLayout.JAVA_FLOAT));
        }
    }

    /** The bounds of {@code geometry}'s rest pose. */
    public static ModelBounds of(EntityGeometry geometry) {
        return of(geometry.restBox());
    }

    private static ModelBounds of(float[] box) {
        return new ModelBounds(box[0], box[3], box[1], box[4], box[2], box[5]);
    }

    /**
     * The world box around the model as the renderer places it: scaled, turned by
     * {@code yawDegrees} about Y (as {@code SbePoseSolver} turns it), and with its feet on the
     * ground plane {@code feetY} (the ground-anchoring contract of {@code SbeRenderSupport}).
     * Turning a box makes it no longer axis-aligned, so this is the tightest axis-aligned box
     * around the turned one: exact at the four cardinal headings, a little loose between them.
     * The engine places it, by the rule its ray queries use ({@code ce_hit_box}).
     */
    public Entity.BoundingBox placed(double x, double feetY, double z, float yawDegrees,
                                     float scaleX, float scaleY, float scaleZ) {
        double[] box = EntityWorld.modelHitBox(x, feetY, z, minX, minY, minZ, maxX, maxY, maxZ,
                scaleX, scaleY, scaleZ, yawDegrees);
        return new Entity.BoundingBox(box[0], box[1], box[2], box[3], box[4], box[5]);
    }
}
