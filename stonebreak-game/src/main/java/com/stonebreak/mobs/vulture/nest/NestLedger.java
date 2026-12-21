package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.world.save.io.AtomicFiles;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * What a world remembers of every {@link NestRegion} anyone has been to, in one small file beside its
 * cubes: which candidate columns were judged, and the one site they left. It is what makes a second
 * nest impossible while the first one's cube is not loaded.
 *
 * <p>A region's nest goes to the first column, in the region's own order, with a good spot. A good spot
 * therefore waits until every column before it has been judged, which makes the site the same whichever
 * way the players came. Each column is judged once, ever: a verdict is never taken back, however the
 * ground is changed later. Once settled, a region's site never moves, and once its nest is destroyed
 * the site is spent.
 *
 * <p>The file is written before a nest is built ({@link #claimsSaved}), so a crash can lose a nest
 * (it is built again, at the same site) but never the memory of one. Safe for the tick thread and the
 * save threads together.
 */
final class NestLedger {

    private static final int VERSION = 1;
    /** Bytes of one region in the file. */
    private static final int ENTRY_BYTES = 4 * 6 + 2;
    private static final int HAS_SITE = 1;
    private static final int SPENT = 1 << 1;

    private static final class Entry {
        /** Bit r: the column of rank r was judged. */
        int judged;
        /** The first good spot so far and its column's rank. */
        BlockPos site;
        int rank = NestRegion.CANDIDATES;
        boolean spent;

        boolean settled() {
            int before = (1 << rank) - 1;
            return site != null && (judged & before) == before;
        }
    }

    private final LongSupplier seed;
    private final Map<NestRegion, Entry> regions = new HashMap<>();
    private final Object fileLock = new Object();
    /** Counts changes; the last one that settled or spent a site; the last one on disk. */
    private long revision;
    private long claimRevision;
    private long savedRevision;

    NestLedger(LongSupplier seed) {
        this.seed = seed;
    }

    /** Whether a verdict on column cube (cx, cz) could still decide its region. */
    synchronized boolean wants(long cx, long cz) {
        int rank = NestRegion.rank(seed.getAsLong(), cx, cz);
        if (rank < 0) {
            return false;
        }
        Entry e = regions.get(NestRegion.ofColumn(cx, cz));
        return e == null || (!e.settled() && rank < e.rank && (e.judged & 1 << rank) == 0);
    }

    /**
     * The verdict on column cube (cx, cz): its nest spot, or null for none.
     *
     * @return the region's site when this settled it, else null
     */
    synchronized BlockPos judge(long cx, long cz, BlockPos spot) {
        if (!wants(cx, cz)) {
            return null;
        }
        int rank = NestRegion.rank(seed.getAsLong(), cx, cz);
        Entry e = regions.computeIfAbsent(NestRegion.ofColumn(cx, cz), r -> new Entry());
        e.judged |= 1 << rank;
        if (spot != null) {
            e.site = spot;
            e.rank = rank;
        }
        revision++;
        if (!e.settled()) {
            return null;
        }
        claimRevision = revision;
        return e.site;
    }

    /** A nest stands at {@code centre}: it is its region's, unless that is settled already. */
    synchronized void claim(BlockPos centre) {
        Entry e = regions.computeIfAbsent(regionOf(centre), r -> new Entry());
        if (!e.settled()) {
            e.site = centre;
            e.rank = 0;
            claimRevision = ++revision;
        }
    }

    /** The nest at {@code centre} is gone for good: nothing is built there again, nor elsewhere in its region. */
    synchronized void spend(BlockPos centre) {
        Entry e = regions.get(regionOf(centre));
        if (e != null && centre.equals(e.site) && !e.spent) {
            e.spent = true;
            claimRevision = ++revision;
        }
    }

    /** The nests of {@code cube} can no longer be read: a site in it is spent. */
    synchronized void spendIn(CubePos cube) {
        Entry e = regions.get(NestRegion.ofColumn(cube.x(), cube.z()));
        if (e != null && e.site != null && cube.equals(CubePos.ofBlock(e.site.x(), e.site.y(), e.site.z()))) {
            spend(e.site);
        }
    }

    /** The settled, unspent site standing in column cube (cx, cz), or null. */
    synchronized BlockPos siteIn(long cx, long cz) {
        Entry e = regions.get(NestRegion.ofColumn(cx, cz));
        return e != null && !e.spent && e.settled() && e.site.x() >> 5 == cx && e.site.z() >> 5 == cz ? e.site : null;
    }

    private static NestRegion regionOf(BlockPos centre) {
        return NestRegion.ofColumn(centre.x() >> 5, centre.z() >> 5);
    }

    /* ── The file ────────────────────────────────────────────── */

    /** Whether every site settled or spent so far is on disk. */
    synchronized boolean claimsSaved() {
        return claimRevision <= savedRevision;
    }

    /** Reads {@code file} into this (new) ledger; nothing when there is none. */
    synchronized void load(Path file) throws IOException {
        if (Files.exists(file)) {
            decode(Files.readAllBytes(file));
        }
    }

    /** Writes the ledger durably, when it changed since the last write. Blocks on the disk. */
    void save(Path file) throws IOException {
        synchronized (fileLock) {
            byte[] bytes;
            long at;
            synchronized (this) {
                if (revision == savedRevision) {
                    return;
                }
                bytes = encode();
                at = revision;
            }
            AtomicFiles.writeDurable(file, bytes);
            synchronized (this) {
                savedRevision = at;
            }
        }
    }

    synchronized byte[] encode() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(5 + regions.size() * ENTRY_BYTES);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(VERSION);
            out.writeInt(regions.size());
            for (Map.Entry<NestRegion, Entry> r : regions.entrySet()) {
                Entry e = r.getValue();
                BlockPos site = e.site != null ? e.site : new BlockPos(0, 0, 0);
                out.writeInt(r.getKey().x());
                out.writeInt(r.getKey().z());
                out.writeInt(e.judged);
                out.writeByte(e.rank);
                out.writeByte((e.site != null ? HAS_SITE : 0) | (e.spent ? SPENT : 0));
                out.writeInt(site.x());
                out.writeInt(site.y());
                out.writeInt(site.z());
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e); // a byte array does not fail
        }
    }

    synchronized void decode(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IOException("unknown nest ledger version " + version);
        }
        int count = in.readInt();
        if (count < 0 || in.available() != (long) count * ENTRY_BYTES) {
            throw new IOException(count + " regions in " + in.available() + " bytes");
        }
        Map<NestRegion, Entry> read = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            NestRegion region = new NestRegion(in.readInt(), in.readInt());
            Entry e = new Entry();
            e.judged = in.readInt();
            e.rank = in.readUnsignedByte();
            int flags = in.readUnsignedByte();
            BlockPos site = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            e.site = (flags & HAS_SITE) != 0 ? site : null;
            e.spent = (flags & SPENT) != 0;
            if (e.rank > NestRegion.CANDIDATES) {
                throw new IOException("rank " + e.rank);
            }
            read.put(region, e);
        }
        regions.putAll(read);
    }
}
