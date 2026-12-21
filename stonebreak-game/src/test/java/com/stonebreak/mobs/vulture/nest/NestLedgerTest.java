package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One nest per region, the same one whichever way its columns load, and never another. */
class NestLedgerTest {

    private static final long SEED = 77L;
    /** Region (-1, 0): columns x -6..-1, z 0..5. */
    private static final NestRegion REGION = new NestRegion(-1, 0);

    private static List<CubePos> columns() {
        List<CubePos> columns = new ArrayList<>();
        for (long cx = -6; cx < 0; cx++) {
            for (long cz = 0; cz < 6; cz++) {
                assertEquals(REGION, NestRegion.ofColumn(cx, cz));
                columns.add(new CubePos(cx, 0, cz));
            }
        }
        return columns;
    }

    private static BlockPos spotIn(CubePos column) {
        return new BlockPos((int) column.x() * 32 + 7, 150, (int) column.z() * 32 + 9);
    }

    @Test
    void everyCandidateColumnHasItsOwnRankAndTheMarginHasNone() {
        Set<Integer> ranks = new HashSet<>();
        int none = 0;
        for (CubePos c : columns()) {
            int rank = NestRegion.rank(SEED, c.x(), c.z());
            if (rank < 0) {
                none++;
            } else {
                assertTrue(rank < NestRegion.CANDIDATES && ranks.add(rank), "rank " + rank);
            }
        }
        assertEquals(NestRegion.CANDIDATES, ranks.size());
        assertEquals(36 - NestRegion.CANDIDATES, none);
        assertEquals(-1, NestRegion.rank(SEED, 1L << 40, 0), "beyond int coordinates");
    }

    @Test
    void theSiteIsTheSameInEveryLoadOrderAndOnlyOneIsEverGiven() {
        Random random = new Random(5);
        for (int terrain = 0; terrain < 20; terrain++) {
            Map<CubePos, BlockPos> spots = new HashMap<>();
            for (CubePos c : columns()) {
                spots.put(c, random.nextInt(4) == 0 ? spotIn(c) : null);
            }
            BlockPos expected = null;
            for (int order = 0; order < 20; order++) {
                List<CubePos> shuffled = columns();
                Collections.shuffle(shuffled, random);
                NestLedger ledger = new NestLedger(() -> SEED);
                List<BlockPos> sites = new ArrayList<>();
                for (CubePos c : shuffled) {
                    BlockPos site = ledger.judge(c.x(), c.z(), spots.get(c));
                    if (site != null) {
                        sites.add(site);
                    }
                }
                assertTrue(sites.size() <= 1, sites + " in one region");
                BlockPos site = sites.isEmpty() ? null : sites.get(0);
                if (order == 0) {
                    expected = site;
                }
                assertEquals(expected, site);
            }
        }
    }

    @Test
    void aGoodSpotWaitsForTheColumnsBeforeIt() {
        List<CubePos> ranked = ranked();
        NestLedger ledger = new NestLedger(() -> SEED);
        CubePos third = ranked.get(2);
        assertNull(ledger.judge(third.x(), third.z(), spotIn(third)));
        assertNull(ledger.siteIn(third.x(), third.z()));
        assertFalse(ledger.wants(ranked.get(3).x(), ranked.get(3).z()), "a later column cannot win any more");
        assertNull(ledger.judge(ranked.get(1).x(), ranked.get(1).z(), null));
        assertEquals(spotIn(third), ledger.judge(ranked.get(0).x(), ranked.get(0).z(), null));
        assertEquals(spotIn(third), ledger.siteIn(third.x(), third.z()));
    }

    @Test
    void aVerdictStandsHoweverTheGroundIsChangedLater() {
        CubePos first = ranked().get(0);
        NestLedger ledger = new NestLedger(() -> SEED);
        ledger.judge(first.x(), first.z(), null);
        assertFalse(ledger.wants(first.x(), first.z()));
        assertNull(ledger.judge(first.x(), first.z(), spotIn(first)), "flattened by a player since");
        assertNull(ledger.siteIn(first.x(), first.z()));
    }

    @Test
    void aSpentRegionStaysEmptyAcrossAReload(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("ledger.bin");
        CubePos first = ranked().get(0);
        NestLedger ledger = new NestLedger(() -> SEED);
        assertTrue(ledger.claimsSaved());
        BlockPos site = ledger.judge(first.x(), first.z(), spotIn(first));
        assertFalse(ledger.claimsSaved());
        ledger.save(file);
        assertTrue(ledger.claimsSaved());

        NestLedger again = new NestLedger(() -> SEED);
        again.load(file);
        assertEquals(site, again.siteIn(first.x(), first.z()));
        again.spend(site);
        again.save(file);

        NestLedger last = new NestLedger(() -> SEED);
        last.load(file);
        for (CubePos c : columns()) {
            assertFalse(last.wants(c.x(), c.z()));
            assertNull(last.siteIn(c.x(), c.z()));
        }
    }

    @Test
    void aNestFoundStandingSettlesItsRegion() {
        CubePos last = ranked().get(24);
        CubePos first = ranked().get(0);
        NestLedger ledger = new NestLedger(() -> SEED);
        ledger.claim(spotIn(last));
        assertFalse(ledger.wants(first.x(), first.z()));
        ledger.claim(spotIn(first));
        assertNull(ledger.siteIn(first.x(), first.z()), "the first claim holds");
        assertNotNull(ledger.siteIn(last.x(), last.z()));

        ledger.spendIn(new CubePos(last.x(), 0, last.z())); // another cube of that column
        assertNotNull(ledger.siteIn(last.x(), last.z()));
        BlockPos site = spotIn(last);
        ledger.spendIn(CubePos.ofBlock(site.x(), site.y(), site.z()));
        assertNull(ledger.siteIn(last.x(), last.z()));
    }

    @Test
    void damagedFilesAreAnIoException(@TempDir Path dir) throws IOException {
        NestLedger ledger = new NestLedger(() -> SEED);
        ledger.claim(new BlockPos(0, 100, 0));
        byte[] good = ledger.encode();
        for (int length = 0; length < good.length; length++) {
            byte[] cut = Arrays.copyOf(good, length);
            assertThrows(IOException.class, () -> new NestLedger(() -> SEED).decode(cut), "cut to " + length);
        }
        byte[] version = good.clone();
        version[0] = 9;
        assertThrows(IOException.class, () -> new NestLedger(() -> SEED).decode(version));
        assertFalse(Files.exists(dir.resolve("none.bin")));
        new NestLedger(() -> SEED).load(dir.resolve("none.bin")); // a world without one yet
    }

    /** The region's candidate columns in the order they are tried. */
    private static List<CubePos> ranked() {
        List<CubePos> ranked = new ArrayList<>(columns());
        ranked.removeIf(c -> NestRegion.rank(SEED, c.x(), c.z()) < 0);
        ranked.sort(java.util.Comparator.comparingInt(c -> NestRegion.rank(SEED, c.x(), c.z())));
        return ranked;
    }
}
