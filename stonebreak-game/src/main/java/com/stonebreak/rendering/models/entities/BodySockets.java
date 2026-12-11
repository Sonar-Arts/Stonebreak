package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.RigJoint;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.HostSockets;
import com.stonebreak.player.Player;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Where a character socket of a player-shaped body is in the world: the same socket frames the held-item pass hangs
 * objects on ({@link HeldItemFrames}), read bare, for effects that come out of a hand with nothing in it (a cast's
 * gust over the open palm). The local player is read the way it is seen: on the first-person pose while it is drawn
 * (where the hand really is), else on its body.
 */
public final class BodySockets {

    /** The left palm (the left hand's grip). */
    public static final String PALM_LEFT = "grip_l";

    /*
     * The open left palm in the PALM_LEFT socket's frame (rest model axes, offsets from the socket), measured on
     * SB_PlayerBody: the grip sits in the closed hand, ~2 cm behind the open palm, so things ON the palm (a cast's gust)
     * are placed from the middle of the palm's surface and the way it faces (the side the thumb and fingertips curl to).
     */
    private static final Vector3fc PALM_LEFT_CENTRE = new Vector3f(0.055f, 0.0f, 0.035f);
    private static final Vector3fc PALM_LEFT_FACING = new Vector3f(0.878f, -0.478f, 0.0f);

    /** The left index finger's last bone: its tail is the fingertip (a finger gun's muzzle). */
    public static final String INDEX_TIP_LEFT = "index_distal_l";

    /** The left arm's bones, from the shoulder down (their heads are the shoulder, the elbow and the wrist). */
    public static final String UPPER_ARM_LEFT = "upper_arm_l", LOWER_ARM_LEFT = "lower_arm_l", HAND_LEFT = "hand_l";
    /** Per rig, every joint's rest head frame (model space). */
    private static final Map<Rig, Matrix4f[]> REST_HEADS = Collections.synchronizedMap(new WeakHashMap<>());

    /** Per rig, joint {@value #INDEX_TIP_LEFT}'s rest tail frame (model space), or null when the rig has no such bone. */
    private static final Map<Rig, Matrix4f> INDEX_TIP_REST = Collections.synchronizedMap(new WeakHashMap<>());
    /** Marks a rig without the bone in {@link #INDEX_TIP_REST} (the map holds no nulls it can tell from "not read"). */
    private static final Matrix4f NO_TIP = new Matrix4f();

    private BodySockets() {
    }

    /** {@code socket}'s world position on the local player as seen, or null (no pose yet, no such socket). */
    public static Vector3d viewedPoint(Player player, String socket, Vector3d dest) {
        return point(viewedBody(player), socket, dest);
    }

    /**
     * The point {@code lift} blocks off the middle of the local player's open left palm, along the way the palm faces,
     * on the body as seen (see {@link #viewedPoint}), or null. In first person this is where the hand really is: draw
     * what sits there through {@link com.stonebreak.player.animation.FirstPersonPose#trueToDrawn} to land on the drawn
     * hand.
     */
    public static Vector3d leftPalm(Player player, double lift, Vector3d dest) {
        return palm(viewedBody(player), lift, dest);
    }

    /** {@link #leftPalm(Player, double, Vector3d)} on a remote player's or decoy's body. */
    public static Vector3d leftPalm(RemotePlayer rp, double lift, Vector3d dest) {
        return rp == null ? null : palm(PosedPlayerBody.of(rp), lift, dest);
    }

    /**
     * A point in the local player's left hand as seen, {@code reach} of the way from the open palm ({@code palmLift}
     * off it, {@link #leftPalm}) to the index fingertip ({@code tipLift} past it, {@link #leftIndexTip}); the palm
     * point alone when the reach is 0 or the body has no finger bone; null when not known.
     */
    public static Vector3d leftHand(Player player, double reach, double palmLift, double tipLift, Vector3d dest) {
        return palmToTip(viewedBody(player), reach, palmLift, tipLift, dest);
    }

    /** {@link #leftHand(Player, double, double, double, Vector3d)} on a remote player's or decoy's body. */
    public static Vector3d leftHand(RemotePlayer rp, double reach, double palmLift, double tipLift, Vector3d dest) {
        return rp == null ? null : palmToTip(PosedPlayerBody.of(rp), reach, palmLift, tipLift, dest);
    }

    private static Vector3d palmToTip(PosedPlayerBody body, double reach, double palmLift, double tipLift,
                                      Vector3d dest) {
        Vector3d palm = palm(body, palmLift, dest);
        if (palm == null || reach <= 0) return palm;
        Vector3d tip = indexTip(body, tipLift, new Vector3d());
        return tip == null ? palm : palm.lerp(tip, Math.min(reach, 1.0));
    }

    /**
     * The point {@code lift} blocks past the tip of the local player's left index finger (along the finger) on the
     * body as seen (see {@link #viewedPoint}), or null (no pose, or a body without the finger bone).
     */
    public static Vector3d leftIndexTip(Player player, double lift, Vector3d dest) {
        return indexTip(viewedBody(player), lift, dest);
    }

    /**
     * The local player's left arm as seen (see {@link #viewedPoint}): shoulder, elbow, wrist and index fingertip, or
     * null when not known (no pose, a rig without those bones). What climbs the arm (the Glint cantrip's rune) follows
     * it.
     */
    public static LeftArm leftArm(Player player) {
        return arm(viewedBody(player));
    }

    /** {@link #leftArm(Player)} on a remote player's or decoy's body. */
    public static LeftArm leftArm(RemotePlayer rp) {
        return rp == null ? null : arm(PosedPlayerBody.of(rp));
    }

    /** The left arm's joints, world: the heads of the upper arm, forearm and hand bones, and the index fingertip. */
    public record LeftArm(Vector3d shoulder, Vector3d elbow, Vector3d wrist, Vector3d tip) {
    }

    private static LeftArm arm(PosedPlayerBody body) {
        Vector3d shoulder = jointHead(body, UPPER_ARM_LEFT, new Vector3d());
        Vector3d elbow = jointHead(body, LOWER_ARM_LEFT, new Vector3d());
        Vector3d wrist = jointHead(body, HAND_LEFT, new Vector3d());
        Vector3d tip = indexTip(body, 0.0, new Vector3d());
        return shoulder == null || elbow == null || wrist == null || tip == null ? null
                : new LeftArm(shoulder, elbow, wrist, tip);
    }

    /**
     * Joint {@code name}'s head on {@code body} (where the bone starts: a shoulder, an elbow, a wrist): its rest head
     * carried by its skin matrix and the body's base, as {@link #indexTip} carries the fingertip; null when unknown.
     */
    static Vector3d jointHead(PosedPlayerBody body, String name, Vector3d dest) {
        if (body == null) return null;
        SocketSet sockets = HostSockets.of(body.asset(), EntityAsset.DEFAULT_VARIANT);
        Rig rig = sockets == null ? null : sockets.rig();
        if (rig == null) return null;
        int joint = rig.find(name);
        if (joint < 0 || joint >= body.palette().count()) return null;
        Matrix4f[] heads = REST_HEADS.computeIfAbsent(rig, r -> {
            Matrix4f[] world = new Matrix4f[r.jointCount()];
            r.restWorld(world, null);
            return world;
        });
        if (joint >= heads.length || heads[joint] == null) return null;
        Vector3f p = heads[joint].getTranslation(new Vector3f());
        body.palette().skinMatrix(joint, new Matrix4f()).transformPosition(p);
        body.base().transformPosition(p);
        return RenderOrigin.toWorld(p, dest);
    }

    /** The local player's body as seen: the first-person pose while it is drawn (the palette places it), else the body. */
    private static PosedPlayerBody viewedBody(Player player) {
        if (player == null) return null;
        com.stonebreak.player.animation.FirstPersonPose pose = player.activeFirstPersonPose();
        if (pose != null) {
            // The palette carries the placement, so the base is identity (as HeldItemFrames' first-person body).
            return new PosedPlayerBody(pose.set().asset(), pose.truePalette(), new Matrix4f(), null, null);
        }
        return PosedPlayerBody.of(player);
    }

    /** {@code socket}'s world position on a remote player's or decoy's body, or null. */
    public static Vector3d point(RemotePlayer rp, String socket, Vector3d dest) {
        return rp == null ? null : point(PosedPlayerBody.of(rp), socket, dest);
    }

    static Vector3d point(PosedPlayerBody body, String socket, Vector3d dest) {
        Matrix4f frame = frame(body, socket);
        return frame == null ? null : RenderOrigin.toWorld(frame.getTranslation(new Vector3f()), dest);
    }

    static Vector3d palm(PosedPlayerBody body, double lift, Vector3d dest) {
        Matrix4f frame = frame(body, PALM_LEFT);
        if (frame == null) return null;
        float l = (float) lift;
        Vector3f p = new Vector3f(PALM_LEFT_CENTRE).fma(l, PALM_LEFT_FACING);
        return RenderOrigin.toWorld(frame.transformPosition(p), dest);
    }

    /**
     * The left index fingertip on {@code body}: the {@value #INDEX_TIP_LEFT} bone's rest tail, {@code lift} further
     * along the finger, carried by the bone's skin matrix (the same matrices the mesh is skinned with) and the body's
     * base.
     */
    static Vector3d indexTip(PosedPlayerBody body, double lift, Vector3d dest) {
        if (body == null) return null;
        SocketSet sockets = HostSockets.of(body.asset(), EntityAsset.DEFAULT_VARIANT);
        Rig rig = sockets == null ? null : sockets.rig();
        if (rig == null) return null;
        int joint = rig.find(INDEX_TIP_LEFT);
        if (joint < 0 || joint >= body.palette().count()) return null;
        Matrix4f tail = INDEX_TIP_REST.computeIfAbsent(rig, r -> restTail(r, joint));
        if (tail == NO_TIP) return null;
        Vector3f p = tail.transformPosition(new Vector3f(0f, (float) lift, 0f));
        body.palette().skinMatrix(joint, new Matrix4f()).transformPosition(p);
        body.base().transformPosition(p);
        return RenderOrigin.toWorld(p, dest);
    }

    /** {@code joint}'s rest tail frame on {@code rig} (a bone's: its children's frame), or {@link #NO_TIP}. */
    private static Matrix4f restTail(Rig rig, int joint) {
        if (rig.joints().get(joint).kind() != RigJoint.Kind.BONE) return NO_TIP;
        Matrix4f[] tails = new Matrix4f[rig.jointCount()];
        rig.restWorld(null, tails);
        return tails[joint] != null ? tails[joint] : NO_TIP;
    }

    /** {@code socket}'s frame on {@code body} (render space; its axes are the rest model's), or null. */
    private static Matrix4f frame(PosedPlayerBody body, String socket) {
        if (body == null) return null;
        SocketSet sockets = HostSockets.of(body.asset(), EntityAsset.DEFAULT_VARIANT);
        int index = sockets == null ? -1 : sockets.find(socket);
        if (index < 0) return null;
        return sockets.frame(index, body.palette(), body.base(), body.base(), new Matrix4f());
    }
}
