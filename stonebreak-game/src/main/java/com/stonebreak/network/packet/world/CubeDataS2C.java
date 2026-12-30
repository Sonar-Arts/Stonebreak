package com.stonebreak.network.packet.world;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;

import java.util.ArrayList;
import java.util.List;

/**
 * Server → client: a batch of cube terrain for the client's REMOTE stream (cubic voxel runtime, #447).
 *
 * <ul>
 *   <li>{@link Column}s: {@code CubeWorld.encodeColumn} records (surface tracker + generated runs) — they come
 *       FIRST, because a REMOTE world has no generator surface callback: the column record is what tells the
 *       client which cells are KNOWN AIR (above the column's top) and where the surface band is.</li>
 *   <li>{@link CubeRecord}s: {@code CubeWorld.encode(PARTS_NETWORK)} bytes (blocks + every NETWORK layer: water,
 *       block-state ids, snow; no blob) plus the cube's PAYLOAD states (furnace contents, crafting grids — the
 *       full strings the state layer only holds a variant id for). State ids in the bytes are the SERVER's
 *       {@code BlockStateRegistry} ids, mirrored by {@link BlockStateNamesS2C} before any cube that uses them.</li>
 * </ul>
 *
 * <p>Over TCP the whole body is one compressed blob (when the client's handshake says it reads those;
 * raw when small - a uniform air or stone cube is ~30 bytes and is sent as is). A LOCAL (singleplayer) channel
 * passes the packet object and never encodes it.
 */
public record CubeDataS2C(List<Column> columns, List<CubeRecord> cubes) implements Packet {

    /** Most raw body bytes one batch may carry (the server targets far less, see ServerChunkHandler). */
    public static final int MAX_RAW_BYTES = 4 * 1024 * 1024;
    public static final int MAX_COLUMNS = 4096;
    public static final int MAX_CUBES = 4096;
    /** One cube record: blocks (8 x 8 KiB direct) + 8 layers at most; far above any real record. */
    public static final int MAX_RECORD_BYTES = 1024 * 1024;
    public static final int MAX_STATES = 32 * 32 * 32;
    public static final int MAX_STATE_CHARS = 4096;

    /** A column record of column cube (cx, cz). */
    public record Column(long cx, long cz, byte[] bytes) {
    }

    /** One cube: engine network bytes + payload states ({@code stateCells[i]} = cube cell index). */
    public record CubeRecord(long cx, long cy, long cz, byte[] bytes, int[] stateCells, String[] stateValues) {
        public CubeRecord {
            if (stateCells.length != stateValues.length) {
                throw new IllegalArgumentException("state cells/values differ in length");
            }
        }

        public int payloadBytes() {
            int n = bytes.length + 32;
            for (String s : stateValues) {
                n += s.length() + 4;
            }
            return n;
        }
    }

    public CubeDataS2C {
        columns = List.copyOf(columns);
        cubes = List.copyOf(cubes);
    }

    /** Approximate raw body size (pacing). */
    public int rawSize() {
        int n = 8;
        for (Column c : columns) n += c.bytes().length + 24;
        for (CubeRecord r : cubes) n += r.payloadBytes();
        return n;
    }

    public static final PacketCodec<CubeDataS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, CubeDataS2C p) {
            out.writeBlob(body(p), MAX_RAW_BYTES);
        }

        @Override
        public CubeDataS2C decode(PacketBuffer in) {
            PacketBuffer b = in.readBlob(MAX_RAW_BYTES);
            CubeDataS2C p = parse(b);
            if (b.isReadable()) {
                throw new IllegalArgumentException("Trailing bytes in cube batch");
            }
            return p;
        }
    };

    private static PacketBuffer body(CubeDataS2C p) {
        PacketBuffer b = new PacketBuffer(p.rawSize());
        NetCoords.writeCount(b, p.columns().size());
        for (Column c : p.columns()) {
            NetCoords.writeVarLong(b, c.cx());
            NetCoords.writeVarLong(b, c.cz());
            b.writeByteArray(c.bytes(), MAX_RECORD_BYTES);
        }
        NetCoords.writeCount(b, p.cubes().size());
        for (CubeRecord r : p.cubes()) {
            NetCoords.writeBlock(b, r.cx(), r.cy(), r.cz());
            b.writeByteArray(r.bytes(), MAX_RECORD_BYTES);
            NetCoords.writeCount(b, r.stateCells().length);
            for (int i = 0; i < r.stateCells().length; i++) {
                NetCoords.writeCount(b, r.stateCells()[i]);
                b.writeString(r.stateValues()[i], MAX_STATE_CHARS);
            }
        }
        return b;
    }

    static CubeDataS2C parse(PacketBuffer b) {
        int nc = NetCoords.readCount(b, MAX_COLUMNS, "column");
        List<Column> columns = new ArrayList<>(nc);
        for (int i = 0; i < nc; i++) {
            long cx = NetCoords.readVarLong(b);
            long cz = NetCoords.readVarLong(b);
            columns.add(new Column(cx, cz, b.readByteArray(MAX_RECORD_BYTES)));
        }
        int n = NetCoords.readCount(b, MAX_CUBES, "cube");
        List<CubeRecord> cubes = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            long cx = NetCoords.readVarLong(b);
            long cy = NetCoords.readVarLong(b);
            long cz = NetCoords.readVarLong(b);
            byte[] bytes = b.readByteArray(MAX_RECORD_BYTES);
            int ns = NetCoords.readCount(b, MAX_STATES, "payload state");
            int[] cells = new int[ns];
            String[] values = new String[ns];
            for (int k = 0; k < ns; k++) {
                cells[k] = NetCoords.readCount(b, MAX_STATES - 1, "state cell");
                values[k] = b.readString(MAX_STATE_CHARS);
            }
            cubes.add(new CubeRecord(cx, cy, cz, bytes, cells, values));
        }
        return new CubeDataS2C(columns, cubes);
    }
}
