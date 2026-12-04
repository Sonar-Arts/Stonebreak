package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.world.chunk.Cube;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The camps whose fires stand in one cube, as that cube's blob section {@value #SECTION}. Binary,
 * versioned and small: a camp of a dozen goblins is a few hundred bytes. It is written only at save
 * points and when the cube unloads, and {@link Cube#putBlobSection} leaves the cube clean when the
 * bytes did not change. It never goes to clients: they draw a fire from its block state alone.
 *
 * <p>Layout (version 1). {@code varint} is unsigned LEB128; {@code zigzag} is a signed varint.
 * <pre>
 * u8 version | varint camps | camps x (
 *   u16 fire cell (Cube#cellOf)
 *   varint stamp + 1                      (0 = no stamp)
 *   varint repairWait seconds (rounded)
 *   u8 flags (bit 0: chest)
 *   [zigzag dx, dy, dz chest - fire]
 *   varint goblins | goblins x (
 *     utf loadout (GoblinLoadout#encode)
 *     u8 flags (bit 0: spot, bit 1: wounded)
 *     [zigzag dx, dy, dz (spot - fire) in 1/16 blocks | u8 yaw in 1/256 turns]
 *     [f32 health] )
 *   varint stacks | stacks x (varint item, varint count) )
 * </pre>
 * Spots are kept to a sixteenth of a block: plenty to bring a goblin back where it stood, and a
 * goblin that only shuffles in place does not re-save its cube.
 */
public final class CampSectionCodec {

    /** The cube blob section holding the camps whose fires stand in it. */
    public static final String SECTION = "goblin.camps";
    static final int VERSION = 1;
    /** Spot steps per block. */
    static final int SPOT_STEPS = 16;

    // Sanity caps against a damaged section asking for huge allocations.
    private static final int MAX_CAMPS = 4096;
    private static final int MAX_GOBLINS = 1024;
    private static final int MAX_STACKS = 1024;

    private static final int CAMP_CHEST = 1;
    private static final int GOBLIN_SPOT = 1;
    private static final int GOBLIN_WOUNDED = 1 << 1;

    private CampSectionCodec() {
    }

    /**
     * The section bytes for {@code camps}, every one with its fire in {@code cube}; {@code null} when
     * there are none (removes the section).
     */
    public static byte[] encode(CubePos cube, List<CampRecord> camps) {
        if (camps.isEmpty()) {
            return null;
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + camps.size() * 256);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(VERSION);
            writeVarLong(out, camps.size());
            for (CampRecord camp : camps) {
                writeCamp(out, cube, camp);
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e); // a byte array does not fail
        }
    }

    /** The camps in {@code bytes}, a section of {@code cube}. */
    public static List<CampRecord> decode(CubePos cube, byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IOException("unknown goblin camp section version " + version);
        }
        int count = readCount(in, MAX_CAMPS);
        List<CampRecord> camps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            camps.add(readCamp(in, cube));
        }
        if (in.available() > 0) {
            throw new IOException(in.available() + " stray bytes after the camps");
        }
        return camps;
    }

    private static void writeCamp(DataOutputStream out, CubePos cube, CampRecord camp) throws IOException {
        BlockPos fire = camp.fire();
        if ((fire.x() >> 5) != cube.x() || (fire.y() >> 5) != cube.y() || (fire.z() >> 5) != cube.z()) {
            throw new IllegalArgumentException("camp fire " + fire + " is not in cube " + cube);
        }
        out.writeShort(Cube.cellOf(fire.x(), fire.y(), fire.z()));
        writeVarLong(out, camp.stamp() + 1L);
        writeVarLong(out, Math.round(camp.repairWait()));
        BlockPos chest = camp.chest();
        out.writeByte(chest != null ? CAMP_CHEST : 0);
        if (chest != null) {
            writeZigZag(out, (long) chest.x() - fire.x());
            writeZigZag(out, (long) chest.y() - fire.y());
            writeZigZag(out, (long) chest.z() - fire.z());
        }
        writeVarLong(out, camp.goblins().size());
        for (GoblinRecord g : camp.goblins()) {
            out.writeUTF(g.loadout().encode());
            int flags = (g.hasSpot() ? GOBLIN_SPOT : 0) | (g.wounded() ? GOBLIN_WOUNDED : 0);
            out.writeByte(flags);
            if (g.hasSpot()) {
                writeZigZag(out, Math.round((g.x() - fire.x()) * SPOT_STEPS));
                writeZigZag(out, Math.round((g.y() - fire.y()) * SPOT_STEPS));
                writeZigZag(out, Math.round((g.z() - fire.z()) * SPOT_STEPS));
                out.writeByte(Math.round(g.yaw() / 360.0f * 256.0f) & 0xFF);
            }
            if (g.wounded()) {
                out.writeFloat(g.health());
            }
        }
        writeVarLong(out, camp.pouch().size());
        for (CampRecord.Stack s : camp.pouch()) {
            writeVarLong(out, s.item());
            writeVarLong(out, s.count());
        }
    }

    private static CampRecord readCamp(DataInputStream in, CubePos cube) throws IOException {
        int cell = in.readUnsignedShort();
        BlockPos fire = new BlockPos(
                Math.toIntExact(cube.minBlockX() + Cube.localX(cell)),
                Math.toIntExact(cube.minBlockY() + Cube.localY(cell)),
                Math.toIntExact(cube.minBlockZ() + Cube.localZ(cell)));
        long stamp = readVarLong(in) - 1L;
        float repairWait = readVarLong(in);
        int flags = in.readUnsignedByte();
        BlockPos chest = null;
        if ((flags & CAMP_CHEST) != 0) {
            chest = new BlockPos(
                    Math.toIntExact(fire.x() + readZigZag(in)),
                    Math.toIntExact(fire.y() + readZigZag(in)),
                    Math.toIntExact(fire.z() + readZigZag(in)));
        }
        int goblinCount = readCount(in, MAX_GOBLINS);
        List<GoblinRecord> goblins = new ArrayList<>(goblinCount);
        for (int i = 0; i < goblinCount; i++) {
            GoblinLoadout loadout = GoblinLoadout.decode(in.readUTF());
            int goblinFlags = in.readUnsignedByte();
            double x = Double.NaN;
            double y = Double.NaN;
            double z = Double.NaN;
            float yaw = 0.0f;
            if ((goblinFlags & GOBLIN_SPOT) != 0) {
                x = fire.x() + (double) readZigZag(in) / SPOT_STEPS;
                y = fire.y() + (double) readZigZag(in) / SPOT_STEPS;
                z = fire.z() + (double) readZigZag(in) / SPOT_STEPS;
                yaw = in.readUnsignedByte() * 360.0f / 256.0f;
            }
            float health = (goblinFlags & GOBLIN_WOUNDED) != 0 ? in.readFloat() : Float.NaN;
            goblins.add(new GoblinRecord(loadout, x, y, z, yaw, health));
        }
        int stackCount = readCount(in, MAX_STACKS);
        List<CampRecord.Stack> pouch = new ArrayList<>(stackCount);
        for (int i = 0; i < stackCount; i++) {
            pouch.add(new CampRecord.Stack(Math.toIntExact(readVarLong(in)), Math.toIntExact(readVarLong(in))));
        }
        return new CampRecord(fire, chest, repairWait, stamp, goblins, pouch);
    }

    /* ── varints ─────────────────────────────────────────────── */

    private static int readCount(DataInputStream in, int max) throws IOException {
        long n = readVarLong(in);
        if (n > max) {
            throw new IOException("count " + n + " over " + max);
        }
        return (int) n;
    }

    static void writeVarLong(DataOutputStream out, long value) throws IOException {
        while ((value & ~0x7FL) != 0) {
            out.writeByte((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.writeByte((int) value);
    }

    static long readVarLong(DataInputStream in) throws IOException {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new IOException("varint too long");
    }

    private static void writeZigZag(DataOutputStream out, long value) throws IOException {
        writeVarLong(out, (value << 1) ^ (value >> 63));
    }

    private static long readZigZag(DataInputStream in) throws IOException {
        long raw = readVarLong(in);
        return (raw >>> 1) ^ -(raw & 1);
    }
}
