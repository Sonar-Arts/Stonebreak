package com.stonebreak.assets;

import java.util.stream.Collectors;
import com.openmason.engine.rig.RigClip;
import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityAttachmentPoint;
import com.openmason.engine.entity.model.EntityFace;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityPart;
import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.rendering.model.draw.ClipLayers;
import com.openmason.engine.rendering.model.draw.ModelPoseSolver;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigJoint;
import org.joml.Matrix4f;
import org.joml.Vector3fc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.TreeMap;
import java.util.zip.CRC32;

/** What the engine says about a model and its clips, as a few lines of numbers and digests that a change of it moves. */
final class ModelText {

    private static final class Digest {
        private final CRC32 crc = new CRC32();

        Digest add(int value) {
            for (int s = 0; s < 32; s += 8) crc.update(value >>> s);
            return this;
        }

        Digest add(float... values) {
            for (float v : values) add(Float.floatToRawIntBits(v));
            return this;
        }

        Digest add(int[] values) {
            for (int v : values) add(v);
            return this;
        }

        Digest add(short[] values) {
            for (short v : values) add((int) v);
            return this;
        }

        Digest add(String text) {
            crc.update(String.valueOf(text).getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            return this;
        }

        Digest add(Vector3fc v) {
            return add(v.x(), v.y(), v.z());
        }

        Digest add(byte[] bytes) {
            crc.update(bytes);
            return this;
        }

        @Override
        public String toString() {
            return String.format("%08x", crc.getValue());
        }
    }

    private ModelText() {
    }

    static void describe(StringBuilder out, String id, EntityAsset asset) {
        for (var variant : new TreeMap<>(asset.variants()).entrySet()) {
            out.append(id).append(' ').append(variant.getKey()).append(": ");
            geometry(out, variant.getValue());
        }
        EntityGeometry body = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        for (var clip : new TreeMap<>(asset.clips()).entrySet()) {
            clip(out, id + " " + clip.getKey(), body, clip.getValue());
        }
    }

    static void geometry(StringBuilder out, EntityGeometry g) {
        float[] vertices = g.vertices();
        int[] indices = g.indices();
        short[] normals = g.normals();
        out.append(vertices.length / 3).append(" vertices ").append(new Digest().add(vertices))
            .append(", uv ").append(new Digest().add(g.texCoords()))
            .append(", ").append(indices.length).append(" indices ").append(new Digest().add(indices))
            .append(", normals ").append(normals == null ? "flat" : new Digest().add(normals).toString());

        Digest parts = new Digest(), faces = new Digest();
        int faceCount = 0;
        for (int i = 0; i < g.parts().size(); i++) {
            EntityPart p = g.parts().get(i);
            parts.add(p.id()).add(p.name()).add(p.visible() ? 1 : 0).add(p.restOrigin()).add(p.restPos()).add(p.restRot())
                .add(p.restScale());
            for (EntityFace f : g.faces(i)) {
                faces.add(new int[]{f.faceId(), f.materialId(), f.indexStart(), f.indexCount()});
                faceCount++;
            }
        }
        out.append(", ").append(g.parts().size()).append(" parts ").append(parts)
            .append(", ").append(faceCount).append(" faces ").append(faces);

        Digest joints = new Digest();
        List<RigJoint> rig = g.rig().joints();
        for (RigJoint j : rig) {
            joints.add(j.id()).add(j.name()).add(j.kind().ordinal()).add(j.parent()).add(j.hasGeometry() ? 1 : 0)
                .add(j.hidden() ? 1 : 0).add(j.origin()).add(j.pos()).add(j.rotDeg()).add(j.scale()).add(j.endpoint());
        }
        out.append(", ").append(rig.size()).append(" joints ").append(joints);
        out.append(", ").append(g.rig().morphCount()).append(" keys");

        out.append(", sockets");
        for (EntityAttachmentPoint s : g.attachmentPoints()) {
            out.append(' ').append(s.name()).append('=').append(new Digest().add(s.id()).add(s.parentPartId())
                .add(s.parentPartName()).add(s.localPos()).add(s.localRotDeg()).add(s.localScale()));
        }
        out.append(", materials");
        for (var m : new TreeMap<>(g.materials()).entrySet()) {
            MaterialImage image = m.getValue();
            Digest look = new Digest().add(image.rgba());
            if (image.baseColor() != null) look.add(image.baseColor());
            out.append(' ').append(m.getKey()).append('=').append(image.width()).append('x').append(image.height()).append(':')
                .append(look);
        }
        out.append(", feet ").append(g.restMinY()).append(", rest ");
        text(out, g.restBox());
        out.append('\n');
    }

    /** Its header, then how the model stands in it at a few times: the tracks, their easing and the skin show in that. */
    static void clip(StringBuilder out, String id, EntityGeometry body, RigClip clip) {
        out.append(id).append(": clip '").append(clip.name()).append("' ").append(clip.fps()).append(" fps ")
            .append(clip.duration()).append(clip.loop() ? " s loop, " : " s once, ").append(clip.layer())
            .append(", keys ").append(new Digest().add(clip.document().tracks().stream().map(AnimClipDocument.Track::partId)
                .collect(Collectors.joining("|"))));
        JointPalette palette = new JointPalette();
        for (float at : new float[]{0f, 0.31f, 0.77f, 1f, 1.6f}) {
            float time = clip.duration() * at;
            Digest pose = new Digest();
            ClipLayers alone = ClipLayers.single(clip, time);
            for (ClipLayers layers : List.of(alone,
                    new ClipLayers(null, 0f, List.of(new ClipLayers.Overlay(clip, time, 0.6f))))) {
                ModelPoseSolver.pose(body, layers, new Matrix4f(), 0f, 0f, null, palette);
                Matrix4f m = new Matrix4f();
                for (int j = 0; j < palette.count(); j++) pose.add(palette.skinMatrix(j, m).get(new float[16]));
                float[] weights = ModelPoseSolver.morphWeights(body, layers, null);
                if (weights != null) pose.add(weights);
            }
            out.append(' ').append(pose);
            ModelPoseSolver.pose(body, alone, new Matrix4f(), 0f, 0f, null, palette);
            if (at == 0.77f) text(out.append(' '), body.posedBox(palette));
        }
        out.append('\n');
    }

    private static void text(StringBuilder out, float[] box) {
        out.append('[');
        for (int i = 0; i < 6; i++) out.append(i == 0 ? "" : " ").append(box[i]);
        out.append(']');
    }
}
