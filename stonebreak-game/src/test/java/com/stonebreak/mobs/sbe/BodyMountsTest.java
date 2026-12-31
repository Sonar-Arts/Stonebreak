package com.stonebreak.mobs.sbe;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigPoser;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.player.PlayerCharacter;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * #459: cosmetics hang on the host through native mounts. A hat on SB_Player's {@code Hatzone} lands exactly where
 * the old Java lookup put it (K(host) · T·R·S of the OMO attachment point, frozen below), on the model-space palette
 * with the base as {@code pre}; the player's sockets carry both its OMO points and its {@code .omchar} sockets; a
 * mount on a missing socket is skipped; a model worn by its own {@code mount} point is placed so that point sits on
 * the socket.
 */
class BodyMountsTest {

    @BeforeAll
    static void native_() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
    }

    /**
     * The socket frame computed by hand: base . skin(host joint) . its rest-model-space T.R.S. The player's sockets
     * live in its character (#462: skinned parts cannot host OMO points); for an OMO point this is also what the old
     * part-hosted lookup gave (#459 parity).
     */
    static Matrix4f expected(SocketSet sockets, JointPalette modelSpace, Matrix4f base, String name) {
        int i = sockets.find(name);
        if (i < 0) throw new AssertionError("no " + name);
        SocketSet.Info info = sockets.info(i);
        return new Matrix4f(base).mul(modelSpace.skinMatrix(info.joint(), new Matrix4f())).mul(info.local());
    }

    @Test
    void aHatSitsOnItsSocketFrame() {
        EntityAsset player = PlayerCharacter.get().asset();
        EntityGeometry g = player.geometryFor(EntityAsset.DEFAULT_VARIANT);
        SocketSet sockets = HostSockets.of(player, null);
        for (String name : List.of("Hatzone", "Hair", "Earring", "grip_r", "grip_l", "eyes", "back")) {
            assertTrue(sockets.find(name) >= 0, "player socket " + name);
        }

        float[] locals = new float[g.rig().jointCount() * 9];
        JointPalette rest = new JointPalette();
        RigPoser.local().poseLocals(g.rig(), null, null, rest);
        for (int j = 0; j < g.rig().jointCount(); j++) {
            var joint = g.rig().joints().get(j);
            for (int c = 0; c < 3; c++) {
                locals[j * 9 + c] = joint.pos().get(c);
                locals[j * 9 + 3 + c] = joint.rotDeg().get(c) + (c == 1 ? 20f : 0f);  // a yaw on every joint
                locals[j * 9 + 6 + c] = joint.scale().get(c);
            }
        }
        JointPalette posed = new JointPalette();
        RigPoser.local().poseLocals(g.rig(), locals, null, posed);
        Matrix4f base = new Matrix4f().translate(4f, 70f, -9f).rotateY(0.8f);

        BodyMounts mounts = new BodyMounts();
        mounts.put(new BodyMounts.Mount("hat", "Hatzone", null, null, null, null));
        mounts.put(new BodyMounts.Mount("nothing", "no_such_socket", null, null, null, null));
        List<BodyMounts.Mount> resolved = mounts.resolve(sockets, posed, base, base);
        assertEquals(2, resolved.size());
        Matrix4f hat = mounts.frame(mounts.indexOf("hat"), new Matrix4f());
        assertNotNull(hat);
        assertTrue(hat.equals(expected(sockets, posed, base, "Hatzone"), 2e-5f), "hat frame == base . skin . socket");
        assertNull(mounts.frame(mounts.indexOf("nothing"), new Matrix4f()), "a missing socket never resolves");

        // Worn by its own attach point: that point lands on the socket.
        Matrix4f attach = new Matrix4f().translate(0f, -0.2f, 0.05f).rotateY(0.3f);
        mounts.put(new BodyMounts.Mount("hat", "Hatzone", null, null, attach, null));
        mounts.resolve(sockets, posed, base, base);
        Matrix4f worn = mounts.frame(mounts.indexOf("hat"), new Matrix4f());
        assertTrue(worn.mul(attach, new Matrix4f()).equals(expected(sockets, posed, base, "Hatzone"), 2e-5f));
        Vector3f unused = new Vector3f();
        assertNull(mounts.pointPosition(mounts.indexOf("hat"), "tip", unused), "no such point");
    }
}
