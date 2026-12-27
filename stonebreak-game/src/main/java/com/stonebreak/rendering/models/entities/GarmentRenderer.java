package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.debug.DebugDraw;
import com.openmason.engine.rendering.debug.DebugStyle;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.PaletteRemap;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.Rig;
import com.stonebreak.mobs.sbe.BodyMounts;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Draws the skinned garments a player-shaped body wears ({@link BodyMounts#garments()}) in the pose the body draws:
 * a garment is its own model over a copy of the wearer's skeleton, so the engine matches its joints to the body's once
 * per (garment, body) pair ({@link PaletteRemap}), and each draw takes the garment's pose from the body's through that
 * (the skin matrices {@code base·W_pose·W_rest⁻¹} carry over unchanged: both models share the rest pose).
 * Every pass that draws the body calls the matching method here, so garments follow the figure, the first-person
 * view, the shadow casters and the wireframe exactly. Garments are masked like the body: the worn garments' covered
 * groups ({@link BodyMounts#hiddenGroups()}) are hidden on every garment too, so a garment that lies under another
 * carries that garment's {@code covered_<name>} group (the undershirt's {@code covered_jacket}: the shirt under the
 * jacket is not drawn while the jacket is worn, so it can follow the skin without coming through the jacket).
 * GL thread only.
 */
final class GarmentRenderer {

    private final SbeEntityRenderer sbeEntityRenderer;
    /** garment asset -> body asset -> how the body's pose carries over; empty = the two do not fit. */
    private final Map<EntityAsset, Map<EntityAsset, Optional<PaletteRemap>>> remaps = new IdentityHashMap<>();
    private final JointPalette garmentPalette = new JointPalette();
    /** The worn garments' covered groups, hidden on every garment drawn (same as the body's). */
    private final ModelAppearance garmentAppearance = new ModelAppearance();

    GarmentRenderer(SbeEntityRenderer sbeEntityRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
    }

    /** Forgets how garments map onto bodies (models were replaced). */
    void modelsReloaded() {
        remaps.clear();
    }

    /** Textured (or {@code tint}-coloured, for an untextured garment) draws of the body's garments. */
    void render(PosedPlayerBody body, Vector4f tint, Matrix4f view, Matrix4f projection,
                com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        ModelAppearance appearance = appearanceOf(body);
        for (BodyMounts.Garment g : garmentsOf(body)) {
            JointPalette palette = paletteFor(g, body);
            if (palette == null) continue;
            if (SbeRenderSupport.isTextured(g.asset())) {
                sbeEntityRenderer.renderPosed(g.asset(), g.variant(), palette, body.base(), view, projection,
                        world, cameraPos, appearance);
            } else {
                sbeEntityRenderer.renderColoredPosed(g.asset(), g.variant(), palette, body.base(), view, projection,
                        tint, appearance);
            }
        }
    }

    /** Gives a shadow caster the body's garments. */
    void cast(com.openmason.engine.voxel.terrain.ShadowPass pass, int caster, PosedPlayerBody body) {
        ModelAppearance appearance = appearanceOf(body);
        for (BodyMounts.Garment g : garmentsOf(body)) {
            JointPalette palette = paletteFor(g, body);
            if (palette != null) {
                sbeEntityRenderer.castPosed(pass, caster, g.asset(), g.variant(), palette, body.base(), appearance);
            }
        }
    }

    /** The garments' edges among {@code debug}'s shapes. */
    void wireframe(DebugDraw debug, PosedPlayerBody body, DebugStyle style) {
        ModelAppearance appearance = appearanceOf(body);
        for (BodyMounts.Garment g : garmentsOf(body)) {
            JointPalette palette = paletteFor(g, body);
            if (palette != null) {
                sbeEntityRenderer.wireframePosed(debug, g.asset(), g.variant(), palette, body.base(), appearance, style);
            }
        }
    }

    /** The garment appearance for this body's draw: its worn garments' covered groups hidden. */
    private ModelAppearance appearanceOf(PosedPlayerBody body) {
        return garmentAppearance.setHiddenGroups(hiddenGroups(body));
    }

    /** The groups hidden on {@code body}'s garments: the same as on the body (none without mounts). */
    static java.util.Set<String> hiddenGroups(PosedPlayerBody body) {
        return body == null || body.mounts() == null ? java.util.Set.of() : body.mounts().hiddenGroups();
    }

    private static List<BodyMounts.Garment> garmentsOf(PosedPlayerBody body) {
        return body == null || body.mounts() == null ? List.of() : body.mounts().garments();
    }

    /** The garment's palette in the body's pose this draw, or null when the two skeletons do not fit. */
    private JointPalette paletteFor(BodyMounts.Garment g, PosedPlayerBody body) {
        JointPalette posed = body.palette();
        Optional<PaletteRemap> remap = remaps.computeIfAbsent(g.asset(), k -> new IdentityHashMap<>())
                .computeIfAbsent(body.asset(), k -> remap(g.asset(), g.variant(), body.asset()));
        return posed != null && remap.isPresent() && remap.get().apply(posed, garmentPalette) ? garmentPalette : null;
    }

    /**
     * How {@code body}'s pose carries over to the garment; empty (logged: once per pair, it is remembered) when a garment
     * bone has no counterpart: that garment was not cut from this body's skeleton.
     */
    static Optional<PaletteRemap> remap(EntityAsset garment, String variant, EntityAsset body) {
        Rig g = rigOf(garment, variant);
        Rig b = rigOf(body, EntityAsset.DEFAULT_VARIANT);
        if (g == null || b == null) return Optional.empty();
        try {
            return Optional.of(PaletteRemap.between(g, b));
        } catch (IllegalArgumentException e) {
            System.err.println("[GARMENT] " + garment.objectId() + " on " + body.objectId() + ": " + e.getMessage()
                    + "; not drawn");
            return Optional.empty();
        }
    }

    private static Rig rigOf(EntityAsset asset, String variant) {
        EntityGeometry geometry = asset == null ? null : asset.geometryFor(variant);
        return geometry == null || geometry.rig() == null ? null : geometry.rig().rig();
    }
}
