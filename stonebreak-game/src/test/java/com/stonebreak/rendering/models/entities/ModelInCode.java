package com.stonebreak.rendering.models.entities;

import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityModelLoader;
import org.joml.Vector3f;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Small models for tests, written as the {@code .omo} every model is; and their clips. */
public final class ModelInCode {

    /** A part of one triangle; {@code parent} is an id or null. */
    public record Part(String id, String name, String parent, Vector3f restOrigin, Vector3f restPos, Vector3f restRot) {
        public Part(String id, String name, String parent, Vector3f restOrigin) {
            this(id, name, parent, restOrigin, new Vector3f(), new Vector3f());
        }
    }

    public record Socket(String name, String partId, String partName, Vector3f pos, Vector3f rotDeg, Vector3f scale) {
        public Socket(String name, String partId, String partName, Vector3f pos, Vector3f rotDeg) {
            this(name, partId, partName, pos, rotDeg, new Vector3f(1));
        }
    }

    private ModelInCode() {
    }

    public static EntityGeometry of(List<Part> parts, List<Socket> sockets) {
        int n = parts.size();
        return load("""
            "mesh": {"vertices": [%s], "indices": %s, "triangleToFaceId": %s}, "parts": [%s], "attachmentPoints": [%s]
            """.formatted(String.join(",", java.util.Collections.nCopies(n, "0,0,0, 1,0,0, 0,1,0")),
            IntStream.range(0, n * 3).boxed().toList(), IntStream.range(0, n).boxed().toList(),
            IntStream.range(0, n).mapToObj(i -> part(parts.get(i), i)).collect(Collectors.joining(",")),
            sockets.stream().map(ModelInCode::socket).collect(Collectors.joining(","))));
    }

    private static String part(Part p, int i) {
        return """
            {"id": %s, "name": %s, "parentId": %s, %s, %s, %s, "vertexStart": %d, "vertexCount": 3, "faceStart": %d, "faceCount": 1}
            """.formatted(text(p.id), text(p.name), text(p.parent), xyz("origin", p.restOrigin), xyz("pos", p.restPos),
            xyz("rot", p.restRot), i * 3, i);
    }

    private static String socket(Socket s) {
        return """
            {"id": %s, "name": %s, "parentPartId": %s, "parentPartName": %s, %s, %s, %s}
            """.formatted(text("id-" + s.name), text(s.name), text(s.partId), text(s.partName), xyz("pos", s.pos), xyz("rot", s.rotDeg),
            xyz("scale", s.scale));
    }

    private static String text(String s) {
        return s == null ? "null" : '"' + s + '"';
    }

    private static String xyz(String name, Vector3f v) {
        return String.format(Locale.ROOT, "\"%1$sX\": %2$s, \"%1$sY\": %3$s, \"%1$sZ\": %4$s", name, v.x, v.y, v.z);
    }

    /** The model a manifest with these sections describes. */
    public static EntityGeometry load(String sections) {
        try {
            return EntityModelLoader.geometry(omo(sections));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** @param entries further archive entries: name, bytes, name, ... */
    public static byte[] omo(String sections, Object... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write("""
                {"version": "1.10", "objectName": "in code", "modelType": "custom", "textureFile": "texture.omt",
                 "geometry": {"width": 1, "height": 1, "depth": 1, "position": {"x": 0, "y": 0, "z": 0}}, %s}
                """.formatted(sections).getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry((String) entries[i]));
                zip.write((byte[]) entries[i + 1]);
            }
        }
        return out.toByteArray();
    }

    /** A clip of one second without a track yet. */
    public static AnimClipDocument clip(boolean loop) {
        AnimClipDocument doc = AnimClipDocument.create();
        doc.setHeader(new AnimClipDocument.Header(24f, 1f, loop, false, 0f, 0f, 0));
        return doc;
    }

    public static AnimClipDocument.Key key(float time, Vector3f pos, Vector3f rotDeg) {
        return new AnimClipDocument.Key(time, new Vector3f(pos), new Vector3f(rotDeg), new Vector3f(1));
    }

    public static AnimClipDocument.Track track(String partId, String partName, AnimClipDocument.Key... keys) {
        return new AnimClipDocument.Track(partId, partName, null, false, List.of(keys));
    }
}
