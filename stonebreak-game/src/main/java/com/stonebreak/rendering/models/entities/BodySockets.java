package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.HostSockets;
import com.stonebreak.player.Player;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Where a character socket of a player-shaped body is in the world: the same socket frames the held-item pass hangs
 * objects on ({@link HeldItemFrames}), read bare, for effects that come out of a hand with nothing in it (a cast's
 * gust over the open palm). The local player is read the way it is seen: on the first-person pose while it is drawn
 * (where the hand really is), else on its body.
 */
public final class BodySockets {

    /** The left palm (the left hand's grip). */
    public static final String PALM_LEFT = "grip_l";

    private BodySockets() {
    }

    /** {@code socket}'s world position on the local player as seen, or null (no pose yet, no such socket). */
    public static Vector3d viewedPoint(Player player, String socket, Vector3d dest) {
        if (player == null) return null;
        com.stonebreak.player.animation.FirstPersonPose pose = player.activeFirstPersonPose();
        if (pose != null) {
            // The palette carries the placement, so the base is identity (as HeldItemFrames' first-person body).
            return point(new PosedPlayerBody(pose.set().asset(), pose.truePalette(), new Matrix4f(), null, null),
                    socket, dest);
        }
        return point(PosedPlayerBody.of(player), socket, dest);
    }

    /** {@code socket}'s world position on a remote player's or decoy's body, or null. */
    public static Vector3d point(RemotePlayer rp, String socket, Vector3d dest) {
        return rp == null ? null : point(PosedPlayerBody.of(rp), socket, dest);
    }

    static Vector3d point(PosedPlayerBody body, String socket, Vector3d dest) {
        if (body == null) return null;
        SocketSet sockets = HostSockets.of(body.asset(), EntityAsset.DEFAULT_VARIANT);
        int index = sockets == null ? -1 : sockets.find(socket);
        if (index < 0) return null;
        Matrix4f frame = sockets.frame(index, body.palette(), body.base(), body.base(), new Matrix4f());
        return frame == null ? null : RenderOrigin.toWorld(frame.getTranslation(new Vector3f()), dest);
    }
}
