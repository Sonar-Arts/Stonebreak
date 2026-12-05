package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Arrow;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Draws arrow projectiles as the arrow item's voxelized SBO sprite, pointed along the arrow's
 * flight path (pitch included, so it noses over as it arcs).
 *
 * <p>Voxelized items draw with the world shader in the drop pass, so the arrow is queued on the
 * {@link SocketItemQueue} like a mob's held item. In that socket frame the sprite lies in the XY
 * plane, one unit across, and the arrow sprite's top-left-to-bottom-right diagonal (head to
 * fletching) lands on the X axis with the head at -X. Two copies are queued, rolled 90° about the
 * shaft, so the arrow never vanishes edge-on.
 */
final class ArrowRenderer {

    /** Socket units → blocks; the sprite's diagonal is ~1.2 units, so the arrow is ~0.6 blocks long. */
    private static final float SCALE = 0.5f;
    /** Below this |heading.y| the world up is a usable reference axis for the arrow's roll. */
    private static final float NEAR_VERTICAL = 0.999f;
    private static final Vector3f WORLD_UP = new Vector3f(0, 1, 0);
    private static final Vector3f WORLD_NORTH = new Vector3f(0, 0, -1);

    /**
     * The arrow item sprite in the canonical held frame to a projectile model: the arrow art is drawn head to
     * the top-left, so in the held frame (front -Z, handle-to-tip diagonal along +Y) its head lies on +X; a model's
     * front is -Z, so a quarter turn about +Y (JOML: +X onto -Z) makes the sprite a projectile model like any other.
     * The one sprite-art conversion; the flight path then aims the model's front like every model's.
     */
    static final Matrix4fc ARROW_SPRITE_TO_MODEL = new Matrix4f().rotationY((float) Math.toRadians(90.0));

    private final SocketItemQueue queue;
    private final Matrix4f flight = new Matrix4f();
    private final Matrix4f copy = new Matrix4f();
    private final Vector3f back = new Vector3f();

    ArrowRenderer(SocketItemQueue queue) {
        this.queue = queue;
    }

    void render(Arrow arrow) {
        org.joml.Vector3d pos = arrow.getPosition();
        RenderOrigin.modelAt(flight, pos.x, pos.y, pos.z).mul(flightFrame(arrow.heading(), back, copy));
        queue.add(ItemType.ARROW, null, flight);
        queue.add(ItemType.ARROW, null, crossPlane(flight, copy));
    }

    /**
     * The arrow's frame about its position (canonical held frame of its sprite to world axes): the model's front
     * (-Z) along the flight path - rotateTowards maps local +Z onto its direction, so it is handed the reverse of
     * the heading.
     */
    static Matrix4f flightFrame(Vector3fc heading, Vector3f scratch, Matrix4f dest) {
        Vector3f up = Math.abs(heading.y()) < NEAR_VERTICAL ? WORLD_UP : WORLD_NORTH;
        return dest.identity()
                .rotateTowards(scratch.set(heading).negate(), up)
                .mul(ARROW_SPRITE_TO_MODEL)
                .scale(SCALE);
    }

    /** The second, crossed plane of the arrow: its flight frame turned a quarter about the frame's X. */
    static Matrix4f crossPlane(Matrix4fc flightFrame, Matrix4f dest) {
        return dest.set(flightFrame).rotateX((float) Math.toRadians(-90.0));
    }
}
