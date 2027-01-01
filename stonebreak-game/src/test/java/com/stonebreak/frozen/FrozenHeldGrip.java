package com.stonebreak.frozen;



import com.stonebreak.gameplay.SboGameplay;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenHeldGrip(String socket, Matrix4fc local, Map<String, Matrix4fc> points) {

    public FrozenHeldGrip {
        local = new Matrix4f(local);
        LinkedHashMap<String, Matrix4fc> copy = new LinkedHashMap<>();
        if (points != null) points.forEach((k, v) -> copy.put(k, new Matrix4f(v)));
        points = Collections.unmodifiableMap(copy);
    }

    /** The grip an SBO {@code held} record (or a defaults-file entry) describes. */
    public static FrozenHeldGrip of(SboGameplay.HeldData data) {
        LinkedHashMap<String, Matrix4fc> points = new LinkedHashMap<>();
        data.points().forEach((name, p) -> points.put(name, trs(p.position(), p.rotation(), 1f)));
        return new FrozenHeldGrip(data.socket(), trs(data.position(), data.rotation(), data.scale()), points);
    }

    /** {@code T(pos) · Rxyz(rot degrees) · S(scale)}. */
    public static Matrix4f trs(SboGameplay.Vec3 pos, SboGameplay.Vec3 rot, float scale) {
        return new Matrix4f()
                .translate(pos.x(), pos.y(), pos.z())
                .rotateXYZ((float) Math.toRadians(rot.x()), (float) Math.toRadians(rot.y()),
                        (float) Math.toRadians(rot.z()))
                .scale(scale);
    }
}
