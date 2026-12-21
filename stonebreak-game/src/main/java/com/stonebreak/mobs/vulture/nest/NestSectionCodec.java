package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.world.chunk.Cube;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The vulture nests whose middle blocks stand in one cube, as that cube's blob section {@value #SECTION}.
 * It never goes to clients.
 *
 * <p>Layout (version 1):
 * <pre>
 * u8 version | u16 nests | nests x (
 *   u16 middle cell (Cube#cellOf) | u8 flags (bit 0: adult alive, bit 1: destroyed)
 *   u8 chicks | u8 brood | i64 tick of the last loss, -1 for none )
 * </pre>
 */
final class NestSectionCodec {

    static final String SECTION = "vulture.nests";
    static final int VERSION = 1;

    private static final int ADULT = 1;
    private static final int DESTROYED = 1 << 1;
    private static final int NEST_BYTES = 2 + 1 + 1 + 1 + 8;

    private NestSectionCodec() {
    }

    /** The section bytes for {@code nests}, every one with its middle block in {@code cube}. */
    static byte[] encode(CubePos cube, List<NestRecord> nests) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(3 + nests.size() * NEST_BYTES);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(VERSION);
            out.writeShort(nests.size());
            for (NestRecord nest : nests) {
                BlockPos c = nest.centre();
                if (!cube.equals(CubePos.ofBlock(c.x(), c.y(), c.z()))) {
                    throw new IllegalArgumentException("nest " + c + " is not in cube " + cube);
                }
                out.writeShort(Cube.cellOf(c.x(), c.y(), c.z()));
                out.writeByte((nest.adult() ? ADULT : 0) | (nest.destroyed() ? DESTROYED : 0));
                out.writeByte(nest.chicks());
                out.writeByte(nest.brood());
                out.writeLong(nest.lastLoss());
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e); // a byte array does not fail
        }
    }

    /** The nests in {@code bytes}, a section of {@code cube}. */
    static List<NestRecord> decode(CubePos cube, byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IOException("unknown vulture nest section version " + version);
        }
        int count = in.readUnsignedShort();
        if (in.available() != count * NEST_BYTES) {
            throw new IOException(count + " nests in " + in.available() + " bytes");
        }
        List<NestRecord> nests = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int cell = in.readUnsignedShort();
            BlockPos centre = new BlockPos(
                    Math.toIntExact(cube.minBlockX() + Cube.localX(cell)),
                    Math.toIntExact(cube.minBlockY() + Cube.localY(cell)),
                    Math.toIntExact(cube.minBlockZ() + Cube.localZ(cell)));
            int flags = in.readUnsignedByte();
            int chicks = in.readUnsignedByte();
            int brood = in.readUnsignedByte();
            long lastLoss = in.readLong();
            try {
                nests.add(new NestRecord(centre, (flags & ADULT) != 0, chicks, brood, lastLoss, (flags & DESTROYED) != 0));
            } catch (IllegalArgumentException e) {
                throw new IOException("damaged vulture nest: " + e.getMessage(), e);
            }
        }
        return nests;
    }
}
