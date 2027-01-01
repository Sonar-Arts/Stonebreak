package com.stonebreak.rendering.models.entities;

import com.stonebreak.rendering.models.entities.ModelInCode.Socket;
import com.stonebreak.rendering.models.entities.ModelInCode.Part;
import com.openmason.engine.rig.RigClip;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.anim.AnimClipDocument;
import com.stonebreak.mobs.sbe.AnimState;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-math tests for {@link SbePoseSolver}: part world matrices, socket
 * world frames (rest pose, animated, head turn), and host-part resolution
 * (id, name fallback, missing-parent skip).
 */
class SbePoseSolverTest {

    private static final float EPS = 1e-5f;

    private static Part part(String id, String name, Vector3f origin) {
        return new Part(id, name, null, origin);
    }

    private static EntityAsset asset(EntityGeometry geometry, Map<String, RigClip> clips) {
        return new EntityAsset("test:asset", Map.of(EntityAsset.DEFAULT_VARIANT, geometry), clips);
    }

    /** A clip that holds each part of its tracks in one pose. */
    private static RigClip constantClip(AnimClipDocument.Track... tracks) {
        AnimClipDocument doc = ModelInCode.clip(true);
        for (AnimClipDocument.Track t : tracks) doc.setTrack(t);
        return RigClip.of(doc);
    }

    private static AnimClipDocument.Track held(String partId, String partName, Vector3f pos, Vector3f rotDeg) {
        return ModelInCode.track(partId, partName, ModelInCode.key(0f, pos, rotDeg), ModelInCode.key(1f, pos, rotDeg));
    }

    /** Each part's matrix by its id. */
    private static Map<String, Matrix4f> solve(EntityGeometry g, EntityAsset a, AnimState anim, Matrix4f base, float yaw, float pitch) {
        JointPalette pose = SbePoseSolver.pose(g, a, anim, base, yaw, pitch, null, new JointPalette());
        Map<String, Matrix4f> out = new HashMap<>();
        for (int i = 0; i < g.parts().size(); i++) out.put(g.parts().get(i).id(), pose.skinMatrix(i, new Matrix4f()));
        return out;
    }

    /** {@code T(pos) · T(origin) · R_xyz(rotDeg) · T(-origin)} onto {@code dest} (unit scale). */
    private static Matrix4f applyPartTransform(Matrix4f dest, Vector3f pos, Vector3f rotDeg,
                                               Vector3f origin) {
        return dest.translate(pos).translate(origin)
                .rotateXYZ((float) Math.toRadians(rotDeg.x),
                        (float) Math.toRadians(rotDeg.y),
                        (float) Math.toRadians(rotDeg.z))
                .translate(-origin.x, -origin.y, -origin.z);
    }

    private static Matrix4f applySocketLocal(Matrix4f dest, Vector3f pos, Vector3f rotDeg) {
        return dest.translate(pos)
                .rotateXYZ((float) Math.toRadians(rotDeg.x),
                        (float) Math.toRadians(rotDeg.y),
                        (float) Math.toRadians(rotDeg.z));
    }

    private static void assertMatrixEquals(Matrix4f expected, Matrix4f actual) {
        assertTrue(expected.equals(actual, EPS),
                "expected:\n" + expected + "\nactual:\n" + actual);
    }

    @Test
    void unanimatedPartMatrixEqualsBase() {
        EntityGeometry g = ModelInCode.of(List.of(part("p1", "body", new Vector3f())), List.of());
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(3, 4, 5), 90f, new Vector3f(2, 2, 2));

        solve(g, a, null, base, 0f, 0f).values().forEach(m -> assertMatrixEquals(base, m));
    }

    @Test
    void socketOnUnanimatedPartIsBaseTimesLocalOffset() {
        Vector3f localPos = new Vector3f(0f, 1.5f, 0.25f);
        Vector3f localRot = new Vector3f(0f, 180f, 0f);
        EntityGeometry g = ModelInCode.of(
                List.of(part("p1", "body", new Vector3f())),
                List.of(new Socket("face", "p1", "body", localPos, localRot)));
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(10, 64, -3), 45f, new Vector3f(1, 1, 1));

        Matrix4f actual = SbePoseSolver.socketWorldMatrix(a, null, null, base, 0f, 0f,
                "face", new Matrix4f());
        assertNotNull(actual);
        Matrix4f expected = applySocketLocal(new Matrix4f(base), localPos, localRot);
        assertMatrixEquals(expected, actual);
    }

    @Test
    void socketNameLookupIsCaseInsensitive() {
        EntityGeometry g = ModelInCode.of(
                List.of(part("p1", "body", new Vector3f())),
                List.of(new Socket("Face", "p1", "body",
                        new Vector3f(), new Vector3f())));
        EntityAsset a = asset(g, Map.of());

        assertNotNull(SbePoseSolver.socketWorldMatrix(a, null, null, new Matrix4f(),
                0f, 0f, "FACE", new Matrix4f()));
    }

    @Test
    void socketFollowsAnimatedHostPart() {
        Vector3f origin = new Vector3f(1f, 2f, 3f);
        Vector3f animPos = new Vector3f(0.5f, 0f, 0f);
        Vector3f animRot = new Vector3f(0f, 90f, 0f);
        Vector3f localPos = new Vector3f(0f, 0.5f, 1f);
        Vector3f localRot = new Vector3f(15f, 0f, 0f);

        // Identity rest pose (restPos 0, restRot 0, restScale 1) => M_rest = I,
        // so partMatrix = base · M_anim.
        EntityGeometry g = ModelInCode.of(
                List.of(part("p1", "body", origin)),
                List.of(new Socket("saddle", "p1", "body", localPos, localRot)));
        EntityAsset a = asset(g, Map.of("Walk", constantClip(held("p1", "body", animPos, animRot))));
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(2, 0, -7), 30f, new Vector3f(1, 1, 1));

        Matrix4f actual = SbePoseSolver.socketWorldMatrix(a, null,
                AnimState.single("Walk", 0.25f), base, 0f, 0f, "saddle", new Matrix4f());
        assertNotNull(actual);

        Matrix4f expected = applyPartTransform(new Matrix4f(base), animPos, animRot, origin);
        applySocketLocal(expected, localPos, localRot);
        assertMatrixEquals(expected, actual);
    }

    @Test
    void socketScaleIsAppliedToTheAttachedFrame() {
        Vector3f localPos = new Vector3f(0f, 1f, 0f);
        Vector3f localRot = new Vector3f(0f, 90f, 0f);
        Vector3f localScale = new Vector3f(0.5f, 2f, 0.5f);
        EntityGeometry g = ModelInCode.of(
                List.of(part("p1", "head", new Vector3f())),
                List.of(new Socket("hat", "p1", "head",
                        localPos, localRot, localScale)));
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(4, 5, 6), 30f, new Vector3f(1, 1, 1));

        Matrix4f actual = SbePoseSolver.socketWorldMatrix(a, null, null, base, 0f, 0f,
                "hat", new Matrix4f());
        assertNotNull(actual);
        Matrix4f expected = applySocketLocal(new Matrix4f(base), localPos, localRot)
                .scale(localScale);
        assertMatrixEquals(expected, actual);
    }

    @Test
    void hostPartResolvesByNameWhenIdMisses() {
        EntityGeometry g = ModelInCode.of(
                List.of(part("fresh-uuid", "head", new Vector3f())),
                List.of(new Socket("hat", "stale-uuid", "head",
                        new Vector3f(0, 1, 0), new Vector3f())));
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = new Matrix4f();

        Matrix4f actual = SbePoseSolver.socketWorldMatrix(a, null, null, base, 0f, 0f,
                "hat", new Matrix4f());
        assertNotNull(actual);
        assertMatrixEquals(new Matrix4f().translate(0, 1, 0), actual);
    }

    @Test
    void unknownSocketReturnsNull() {
        EntityGeometry g = ModelInCode.of(List.of(part("p1", "body", new Vector3f())), List.of());
        EntityAsset a = asset(g, Map.of());
        assertNull(SbePoseSolver.socketWorldMatrix(a, null, null, new Matrix4f(),
                0f, 0f, "nope", new Matrix4f()));
    }

    @Test
    void missingSpecifiedParentReturnsNullInsteadOfRootFallback() {
        EntityGeometry g = ModelInCode.of(
                List.of(part("p1", "body", new Vector3f())),
                List.of(new Socket("orphan", "gone-id", "gone-name",
                        new Vector3f(), new Vector3f())));
        EntityAsset a = asset(g, Map.of());
        assertNull(SbePoseSolver.socketWorldMatrix(a, null, null, new Matrix4f(),
                0f, 0f, "orphan", new Matrix4f()));
    }

    @Test
    void modelRootSocketUsesBaseFrame() {
        Vector3f localPos = new Vector3f(1f, 2f, 3f);
        EntityGeometry g = ModelInCode.of(
                List.of(part("p1", "body", new Vector3f())),
                List.of(new Socket("flag", null, null,
                        localPos, new Vector3f(0, 90, 0))));
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(5, 6, 7), 120f, new Vector3f(2, 2, 2));

        Matrix4f actual = SbePoseSolver.socketWorldMatrix(a, null, null, base, 0f, 0f,
                "flag", new Matrix4f());
        assertNotNull(actual);
        Matrix4f expected = applySocketLocal(new Matrix4f(base), localPos, new Vector3f(0, 90, 0));
        assertMatrixEquals(expected, actual);
    }

    @Test
    void socketOnHeadPartPicksUpHeadTurn() {
        // Head part with a rest pos + origin so the neck pivot is off-origin.
        Vector3f restPos = new Vector3f(0f, 1f, 0f);
        Vector3f restOrigin = new Vector3f(0f, 0.25f, 0f);
        Part head = new Part("h1", "head", null, restOrigin,
                restPos, new Vector3f());
        Vector3f localPos = new Vector3f(0f, 1.4f, 0.3f);
        EntityGeometry g = ModelInCode.of(
                List.of(head),
                List.of(new Socket("face", "h1", "head",
                        localPos, new Vector3f())));
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(1, 2, 3), 10f, new Vector3f(1, 1, 1));

        float headYaw = 40f, headPitch = -20f;
        Matrix4f actual = SbePoseSolver.socketWorldMatrix(a, null, null, base,
                headYaw, headPitch, "face", new Matrix4f());
        assertNotNull(actual);

        // parent = base · T(pivot) · Ry(headYaw) · Rx(headPitch) · T(-pivot);
        // un-animated head => partMatrix = parent; socket = parent · T(localPos).
        float px = restPos.x + restOrigin.x, py = restPos.y + restOrigin.y,
                pz = restPos.z + restOrigin.z;
        Matrix4f expected = new Matrix4f(base)
                .translate(px, py, pz)
                .rotateY((float) Math.toRadians(headYaw))
                .rotateX((float) Math.toRadians(headPitch))
                .translate(-px, -py, -pz)
                .translate(localPos);
        assertMatrixEquals(expected, actual);
    }

    @Test
    void headTurnMovesFacialChildrenAndGrandchildrenButNotBody() {
        Vector3f neck = new Vector3f(0, 1.5f, 0);
        Part body = part("body", "torso", new Vector3f());
        Part head = new Part("head", "head", "body", new Vector3f(),
                neck, new Vector3f());
        Part eye = new Part("eye", "eye", "head", new Vector3f(),
                new Vector3f(0.1f, 0.2f, 0.2f), new Vector3f());
        Part pupil = new Part("pupil", "pupil", "eye", new Vector3f(),
                new Vector3f(0, 0, 0.01f), new Vector3f());
        // Children first: inheritance must not depend on serialized part order.
        EntityGeometry g = ModelInCode.of(List.of(pupil, eye, head, body), List.of());
        EntityAsset a = asset(g, Map.of());
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(3, 2, 1), 25, new Vector3f(2));
        Map<String, Matrix4f> matrices = solve(g, a, null, base, 45, -20);

        Matrix4f expected = new Matrix4f(base).translate(neck)
                .rotateY((float) Math.toRadians(45)).rotateX((float) Math.toRadians(-20))
                .translate(0, -1.5f, 0);
        assertMatrixEquals(expected, matrices.get("head"));
        assertMatrixEquals(expected, matrices.get("eye"));
        assertMatrixEquals(expected, matrices.get("pupil"));
        assertMatrixEquals(base, matrices.get("body"));
    }

    @Test
    void headTurnFollowsAnimatedNeckAndPreservesChildAnimationAndSockets() {
        Part body = new Part("body", "torso", null, new Vector3f(),
                new Vector3f(1, 0, 0), new Vector3f(0, 15, 0));
        Part head = new Part("head", "head", "body", new Vector3f(0, 0.1f, 0),
                new Vector3f(0, 1.5f, 0), new Vector3f(5, 0, 0));
        Part jaw = new Part("jaw", "jaw", "head", new Vector3f(),
                new Vector3f(0, 0.1f, 0.2f), new Vector3f());
        Vector3f socketPos = new Vector3f(1, 1.7f, 0.3f);
        EntityGeometry g = ModelInCode.of(List.of(jaw, head, body), List.of(
                new Socket("mouth", "jaw", "jaw", socketPos, new Vector3f())));
        Vector3f bodyPos = new Vector3f(1.2f, 0.4f, -0.1f);
        Vector3f bodyRot = new Vector3f(0, 35, 20);
        Vector3f headPos = new Vector3f(0.1f, 1.6f, 0);
        Vector3f headRot = new Vector3f(10, 5, -5);
        Vector3f jawRot = new Vector3f(20, 0, 0);
        RigClip clip = constantClip(held("body", "torso", bodyPos, bodyRot), held("head", "head", headPos, headRot),
                held("jaw", "jaw", jaw.restPos(), jawRot));
        EntityAsset a = asset(g, Map.of("Walk", clip));
        AnimState anim = AnimState.single("Walk", 0.5f);
        Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(3, 2, 1), 25, new Vector3f(1));
        Map<String, Matrix4f> matrices = solve(g, a, anim, base, 40, -15);

        // Compare transformed rest-space geometry with a directly posed hierarchy.
        Matrix4f restBody = applyPartTransform(new Matrix4f(), body.restPos(), body.restRot(), body.restOrigin());
        Matrix4f restHead = applyPartTransform(new Matrix4f(restBody), head.restPos(), head.restRot(), head.restOrigin());
        Matrix4f restJaw = applyPartTransform(new Matrix4f(restHead), jaw.restPos(), jaw.restRot(), jaw.restOrigin());
        Matrix4f posedBody = applyPartTransform(new Matrix4f(base), bodyPos, bodyRot, body.restOrigin());
        Matrix4f posedHead = new Matrix4f(posedBody).translate(headPos).translate(head.restOrigin())
                .rotateY((float) Math.toRadians(40)).rotateX((float) Math.toRadians(-15))
                .rotateXYZ((float) Math.toRadians(10), (float) Math.toRadians(5), (float) Math.toRadians(-5))
                .translate(0, -0.1f, 0);
        Matrix4f posedJaw = applyPartTransform(new Matrix4f(posedHead), jaw.restPos(), jawRot, jaw.restOrigin());
        Matrix4f expectedJawDelta = new Matrix4f(posedJaw).mul(new Matrix4f(restJaw).invert());
        assertMatrixEquals(posedBody, new Matrix4f(matrices.get("body")).mul(restBody));
        assertMatrixEquals(posedHead, new Matrix4f(matrices.get("head")).mul(restHead));
        assertMatrixEquals(posedJaw, new Matrix4f(matrices.get("jaw")).mul(restJaw));
        Matrix4f socket = SbePoseSolver.socketWorldMatrix(a, null, anim, base, 40, -15, "mouth", new Matrix4f());
        assertNotNull(socket);
        assertMatrixEquals(expectedJawDelta.translate(socketPos), socket);
    }
}
