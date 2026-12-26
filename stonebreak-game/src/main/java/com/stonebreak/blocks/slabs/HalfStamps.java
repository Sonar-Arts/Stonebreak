package com.stonebreak.blocks.slabs;

import com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.FaceStamp;
import com.openmason.engine.voxel.stamp.StampRotator;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.stamp.render.StampFaceConventions;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell.Axis;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * The stamps of full {@link HalfCell}s — every pair of slabs, every pair of walls along either axis — and of a slab
 * alone in the upper half, made from the blocks' own models and registered under the state the cell stores. The
 * model moved to the other half has its texture continued there, not repeated, so two of one kind look like the
 * block they are made of.
 */
public final class HalfStamps {

    private static final int FACES = StampFaceConventions.FACE_COUNT;
    private static final FaceStamp EMPTY = new FaceStamp(new float[0], new float[0], new float[0], new float[0], 0);

    private HalfStamps() {
    }

    public static void registerAll(StampCache cache, Collection<BlockType> types) {
        List<BlockType> slabs = types.stream().filter(t -> t.isSlab() && cache.get(t) != null).toList();
        for (BlockType upper : slabs) {
            BlockStamp raised = moved(cache.get(upper), Axis.Y, HalfCell.MIDDLE); // a slab's model is the lower half
            put(cache, HalfCell.slabs(null, upper), raised);
            for (BlockType lower : slabs) {
                put(cache, HalfCell.slabs(lower, upper), joined(cache.get(lower), raised));
            }
        }
        List<BlockType> walls = types.stream().filter(t -> t.fillsHalf() && t.isWall() && cache.get(t) != null).toList();
        for (BlockType low : walls) {
            BlockStamp north = moved(cache.get(low), Axis.Z, -HalfCell.MIDDLE); // a wall's model is the south half
            for (BlockType high : walls) {
                BlockStamp pair = joined(cache.get(high), north);
                put(cache, new HalfCell(Axis.Z, low, high), pair);
                // One quarter turn takes south to east. Two of one kind stay as the whole block, which never turns.
                put(cache, new HalfCell(Axis.X, low, high), low == high ? pair : StampRotator.rotateY(pair, 1));
            }
        }
    }

    private static void put(StampCache cache, HalfCell cell, BlockStamp stamp) {
        cache.put(cell.block(), BlockRenderState.meshVariantKey(cell.state()), stamp);
    }

    /**
     * {@code half} in the other half of its cell, {@code by} along {@code axis}: the face it turned to that half
     * now lies on the cell's boundary, and the one on the opposite boundary lies inside.
     */
    private static BlockStamp moved(BlockStamp half, Axis axis, float by) {
        int toward = face(axis, by > 0);
        int away = StampFaceConventions.opposite(toward);
        FaceStamp[] faces = new FaceStamp[FACES];
        FaceStamp[] interior = emptyFaces();
        for (int face = 0; face < FACES; face++) {
            faces[face] = face == away ? EMPTY
                    : move(face == toward ? half.interior()[face] : half.faces()[face], axis.ordinal(), by);
        }
        interior[away] = move(half.faces()[away], axis.ordinal(), by);
        boolean[] occludes = new boolean[FACES];
        occludes[toward] = true;
        return new BlockStamp(faces, interior, occludes);
    }

    private static int face(Axis axis, boolean positive) {
        return switch (axis) {
            case X -> positive ? StampFaceConventions.MMS_EAST : StampFaceConventions.MMS_WEST;
            case Y -> positive ? StampFaceConventions.MMS_TOP : StampFaceConventions.MMS_BOTTOM;
            case Z -> positive ? StampFaceConventions.MMS_SOUTH : StampFaceConventions.MMS_NORTH;
        };
    }

    /** Both halves in one cell, without the two faces that touch. */
    private static BlockStamp joined(BlockStamp half, BlockStamp moved) {
        FaceStamp[] faces = new FaceStamp[FACES];
        for (int face = 0; face < FACES; face++) {
            faces[face] = join(half.faces()[face], moved.faces()[face]);
        }
        boolean[] occludes = new boolean[FACES];
        Arrays.fill(occludes, true);
        return new BlockStamp(faces, emptyFaces(), occludes);
    }

    /** {@code face} moved {@code by} along {@code axis}, each triangle's texture mapping continued to where it now is. */
    private static FaceStamp move(FaceStamp face, int axis, float by) {
        float[] positions = face.positions().clone();
        float[] uvs = face.atlasUVs().clone();
        for (int tri = 0; tri < face.vertexCount() / 3; tri++) {
            float[] slope = textureSlope(face, tri, axis);
            for (int v = tri * 3; v < tri * 3 + 3; v++) {
                positions[v * 3 + axis] += by;
                uvs[v * 2] += slope[0] * by;
                uvs[v * 2 + 1] += slope[1] * by;
            }
        }
        return new FaceStamp(positions, face.normals(), uvs, face.layers(), face.vertexCount());
    }

    /** How the texture coordinates of a flat triangle change per block along {@code axis}; 0 for one lying across it. */
    private static float[] textureSlope(FaceStamp face, int tri, int axis) {
        float[] p = face.positions(), t = face.atlasUVs();
        int a = tri * 9, u = tri * 6;
        double e1e1 = 0, e1e2 = 0, e2e2 = 0;
        for (int i = 0; i < 3; i++) {
            double e1 = p[a + 3 + i] - p[a + i], e2 = p[a + 6 + i] - p[a + i];
            e1e1 += e1 * e1;
            e1e2 += e1 * e2;
            e2e2 += e2 * e2;
        }
        // The axis as a * edge1 + b * edge2, projected into the triangle's plane.
        double d1 = p[a + 3 + axis] - p[a + axis], d2 = p[a + 6 + axis] - p[a + axis];
        double det = e1e1 * e2e2 - e1e2 * e1e2;
        double along1 = (d1 * e2e2 - d2 * e1e2) / det, along2 = (d2 * e1e1 - d1 * e1e2) / det;
        return new float[]{
                (float) (along1 * (t[u + 2] - t[u]) + along2 * (t[u + 4] - t[u])),
                (float) (along1 * (t[u + 3] - t[u + 1]) + along2 * (t[u + 5] - t[u + 1]))};
    }

    private static FaceStamp join(FaceStamp a, FaceStamp b) {
        return new FaceStamp(join(a.positions(), b.positions()), join(a.normals(), b.normals()),
                join(a.atlasUVs(), b.atlasUVs()), join(a.layers(), b.layers()), a.vertexCount() + b.vertexCount());
    }

    private static float[] join(float[] a, float[] b) {
        float[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static FaceStamp[] emptyFaces() {
        FaceStamp[] faces = new FaceStamp[FACES];
        Arrays.fill(faces, EMPTY);
        return faces;
    }
}
