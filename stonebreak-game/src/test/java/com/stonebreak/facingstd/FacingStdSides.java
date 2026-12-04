package com.stonebreak.facingstd;

import com.openmason.engine.format.mesh.ParsedFaceMapping;
import com.openmason.engine.format.mesh.ParsedMaterialData;
import com.openmason.engine.format.mesh.ParsedMeshData;
import com.openmason.engine.format.omo.OMOReader;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which material a cube-shaped model shows on each world side ({@code +X,-X,+Y,-Y,+Z,-Z}) after a turn of
 * {@code turns} quarter turns about +Y (JOML {@code rotateY}: one turn takes +Z to +X). Read from the model's own face
 * mappings, so it says what a player sees where - the furnace's mouth, say - independent of atlas slots.
 */
final class FacingStdSides {

    private FacingStdSides() {
    }

    static Map<String, String> of(OMOReader.ReadResult omo, int turns) {
        return of(omo.meshData(), omo.faceMappings(), omo.materials(), turns);
    }

    static Map<String, String> of(ParsedMeshData mesh, List<ParsedFaceMapping> mappings,
                                  List<ParsedMaterialData> materials, int turns) {
        Map<String, String> out = new TreeMap<>();
        if (mesh == null || mappings == null) return out;
        float[] v = mesh.vertices();
        int[] idx = mesh.indices();
        int[] t2f = mesh.triangleToFaceId();
        for (ParsedFaceMapping fm : mappings) {
            int tri = -1;
            for (int t = 0; t < t2f.length; t++) {
                if (t2f[t] == fm.faceId()) {
                    tri = t;
                    break;
                }
            }
            if (tri < 0) continue;
            float[] c = new float[3];
            for (int k = 0; k < 3; k++) {
                int vi = idx[tri * 3 + k];
                for (int a = 0; a < 3; a++) c[a] += v[vi * 3 + a] / 3f;
            }
            // Turn the face centre like the stamp: rotateY by turns quarter turns.
            float x = c[0], z = c[2];
            for (int i = 0; i < Math.floorMod(turns, 4); i++) {
                float nx = z, nz = -x;
                x = nx;
                z = nz;
            }
            float[] p = {x, c[1], z};
            int axis = 0;
            for (int a = 1; a < 3; a++) if (Math.abs(p[a]) > Math.abs(p[axis])) axis = a;
            String side = (p[axis] > 0 ? "+" : "-") + "XYZ".charAt(axis);
            String name = "?";
            for (ParsedMaterialData m : materials) {
                if (m.materialId() == fm.materialId()) {
                    name = m.name();
                    break;
                }
            }
            out.put(side, name);
        }
        return out;
    }
}
