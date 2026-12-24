package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.RigJoint;
import com.stonebreak.mobs.sbe.BodyMounts;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the skinned garments a player-shaped body wears ({@link BodyMounts#garments()}) in the pose the body draws:
 * a garment is its own model over a copy of the wearer's skeleton, so its joints are matched to the body's by bone id
 * (then name) once per (garment, body) pair, and each draw fills a garment palette from the body's palette through
 * that map (the skin matrices {@code base·W_pose·W_rest⁻¹} carry over unchanged: both models share the rest pose).
 * Every pass that draws the body calls the matching method here, so garments follow the figure, the first-person
 * view, the shadow casters and the wireframe exactly. Garments are masked like the body: the worn garments' covered
 * groups ({@link BodyMounts#hiddenGroups()}) are hidden on every garment too, so a garment that lies under another
 * carries that garment's {@code covered_<name>} group (the undershirt's {@code covered_jacket}: the shirt under the
 * jacket is not drawn while the jacket is worn, so it can follow the skin without coming through the jacket).
 * GL thread only.
 */
final class GarmentRenderer {

    private final SbeEntityRenderer sbeEntityRenderer;
    /** garment asset -> body asset -> garment joint -> body joint. */
    private final Map<EntityAsset, Map<EntityAsset, int[]>> jointMaps = new IdentityHashMap<>();
    private final JointPalette garmentPalette = new JointPalette();
    /** The worn garments' covered groups, hidden on every garment drawn (same as the body's). */
    private final ModelAppearance garmentAppearance = new ModelAppearance();
    private final Matrix4f skin = new Matrix4f();
    private final Matrix4f world = new Matrix4f();

    GarmentRenderer(SbeEntityRenderer sbeEntityRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
    }

    /** Forgets how garments map onto bodies (models were replaced). */
    void modelsReloaded() {
        jointMaps.clear();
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

    /** Flat-coloured draws (the shadow casters' depth-only route). */
    void renderColored(PosedPlayerBody body, Matrix4f view, Matrix4f projection, Vector4f color) {
        ModelAppearance appearance = appearanceOf(body);
        for (BodyMounts.Garment g : garmentsOf(body)) {
            JointPalette palette = paletteFor(g, body);
            if (palette != null) {
                sbeEntityRenderer.renderColoredPosed(g.asset(), g.variant(), palette, body.base(), view, projection,
                        color, appearance);
            }
        }
    }

    /** Wireframe draws (debug overlay). */
    void renderWireframe(PosedPlayerBody body, Matrix4f view, Matrix4f projection, Vector4f color) {
        ModelAppearance appearance = appearanceOf(body);
        for (BodyMounts.Garment g : garmentsOf(body)) {
            JointPalette palette = paletteFor(g, body);
            if (palette != null) {
                sbeEntityRenderer.renderWireframePosed(g.asset(), g.variant(), palette, body.base(), view, projection,
                        color, appearance);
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
        int[] map = jointMaps.computeIfAbsent(g.asset(), k -> new IdentityHashMap<>())
                .computeIfAbsent(body.asset(), k -> {
                    int[] m = jointMap(g.asset(), g.variant(), body.asset());
                    return m != null ? m : new int[0];   // a misfit is remembered (logged once), never drawn
                });
        JointPalette bodyPalette = body.palette();
        if (map == null || map.length == 0 || bodyPalette == null) return null;
        garmentPalette.ensureCapacity(map.length);
        for (int i = 0; i < map.length; i++) {
            int j = map[i];
            if (j >= bodyPalette.count()) return null;
            garmentPalette.set(i, bodyPalette.skinMatrix(j, skin), bodyPalette.worldMatrix(j, world));
        }
        garmentPalette.nativeWritten(map.length);
        return garmentPalette;
    }

    /**
     * Garment joint -> body joint: each garment bone by id, else by name; a garment PART joint (the mesh's own,
     * unweighted) by name, else the body's first root part. Null (logged once per pair) when a garment bone has no
     * counterpart: that garment was not cut from this body's skeleton.
     */
    static int[] jointMap(EntityAsset garment, String variant, EntityAsset body) {
        Rig g = rigOf(garment, variant);
        Rig b = rigOf(body, EntityAsset.DEFAULT_VARIANT);
        if (g == null || b == null) return null;
        int rootPart = -1;
        List<RigJoint> bodyJoints = b.joints();
        for (int i = 0; i < bodyJoints.size(); i++) {
            RigJoint j = bodyJoints.get(i);
            if (j.kind() == RigJoint.Kind.PART && j.parent() < 0) {
                rootPart = i;
                break;
            }
        }
        List<RigJoint> joints = g.joints();
        int[] map = new int[joints.size()];
        for (int i = 0; i < joints.size(); i++) {
            RigJoint j = joints.get(i);
            int k = j.kind() == RigJoint.Kind.BONE ? b.find(j.id()) : -1;
            if (k < 0) k = b.find(j.name());
            if (k < 0 && j.kind() == RigJoint.Kind.PART) k = Math.max(rootPart, 0);
            if (k < 0) {
                System.err.println("[GARMENT] " + garment.objectId() + ": bone '" + j.name()
                        + "' is not in the wearer's skeleton (" + body.objectId() + "); not drawn");
                return null;
            }
            map[i] = k;
        }
        return map;
    }

    private static Rig rigOf(EntityAsset asset, String variant) {
        EntityGeometry geometry = asset == null ? null : asset.geometryFor(variant);
        return geometry == null || geometry.rig() == null ? null : geometry.rig().rig();
    }
}
