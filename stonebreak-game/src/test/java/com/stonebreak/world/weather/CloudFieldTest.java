package com.stonebreak.world.weather;

import com.stonebreak.abi.WeatherAbi;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The cloud field is the one place every client and the server learn where
 * clouds are, so it must be a pure function of seed, position and weather time,
 * and the weather modes must actually move the sky where their names say.
 */
class CloudFieldTest {

    private static final long SEED = 987654321L;
    private static final int SPAN = 400;

    @Test
    void shearPivotsAtTheCumulusBase() {
        // The 2D columns rain and its fog hang from are the drawn cloud at the pivot: keep it at the cumulus base.
        assertEquals(CloudType.CUMULUS.baseY, CloudField.SHEAR_PIVOT_Y, 0f);
        assertEquals(1.0, Math.hypot(CloudField.windDirX(), CloudField.windDirZ()), 1e-6);
        assertTrue(CloudField.windDirX() * WeatherAbi.SBG_WIND_X > 0 && CloudField.windDirZ() * WeatherAbi.SBG_WIND_Z > 0,
                "the lean points downwind");
    }

    @Test
    void stratusNeverSitsAboveTheCumulusBase() {
        // Fair-weather cloud rims blend into stratus (drier than their hearts): a higher stratus base curled every
        // rim up into a paper-thin sheet.
        assertTrue(CloudType.STRATUS.baseY <= CloudType.CUMULUS.baseY);
    }

    @Test
    void sameSeedAndPositionAnswerIdentically() {
        CloudField a = new CloudField(SEED);
        CloudField b = new CloudField(SEED);
        for (int i = -50; i < 50; i++) {
            assertEquals(raw(a, i * 7, i * -3), raw(b, i * 7, i * -3));
        }
    }

    /** The two maps' texels of a cell. */
    private static List<Integer> raw(CloudField field, int cellX, int cellZ) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment channels = arena.allocate(ValueLayout.JAVA_INT), life = arena.allocate(ValueLayout.JAVA_INT);
            field.rows(cellX, cellZ, 1, 1, channels, life);
            return List.of(channels.get(ValueLayout.JAVA_INT, 0), life.get(ValueLayout.JAVA_INT, 0));
        }
    }

    /**
     * Clouds ride the wind while they form and dissolve. Once every size of cloud noise has turned
     * a whole number of times ({@link CloudField.Life}) the same sky is back, carried downwind;
     * half a cloud turn in, it is a different one.
     */
    @Test
    void driftCarriesThePatternDownwindWhileCloudsLiveAndDie() {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = WeatherMode.CLOUDY.fixedBias();
        double whole = 1_591_540.0; // the least common multiple of the three turns
        for (double turn : new double[]{WeatherAbi.SBG_CLOUD_HEAP_TURN, WeatherAbi.SBG_CLOUD_CLOUD_TURN,
                WeatherAbi.SBG_CLOUD_PUFF_TURN}) {
            assertEquals(0.0, whole % turn, "every size has turned whole");
        }
        double part = WeatherAbi.SBG_CLOUD_CLOUD_TURN / 2;
        int changed = 0;
        for (int x = 0; x < 200; x += 8) {
            CloudColumn now = field.columnAt(x, 40, 0.0, bias);
            assertEquals(now, downwind(field, x, 40, whole, bias));
            if (!now.equals(downwind(field, x, 40, part, bias))) changed++;
        }
        assertTrue(changed > 0, "clouds live and die on the way");
    }

    /** The column that stood over ({@code x}, {@code z}) at the start of the clock, where the wind has it by now. */
    private static CloudColumn downwind(CloudField field, double x, double z, double seconds, WeatherBias bias) {
        return field.columnAt(x + CloudField.driftX(seconds), z + CloudField.driftZ(seconds), seconds, bias);
    }

    @Test
    void clearModeEmptiesTheSky() {
        assertTrue(coverage(WeatherMode.CLEAR) == 0.0, "CLEAR should leave no cloud");
    }

    @Test
    void modesOrderByCoverage() {
        double cloudy = coverage(WeatherMode.CLOUDY);
        double rain = coverage(WeatherMode.RAIN);
        double storm = coverage(WeatherMode.STORM);
        assertTrue(cloudy > 0.15 && cloudy < 0.6, "CLOUDY coverage " + cloudy);
        assertTrue(rain > cloudy, "RAIN " + rain + " vs CLOUDY " + cloudy);
        assertTrue(storm > rain, "STORM " + storm + " vs RAIN " + rain);
    }

    @Test
    void cloudyRarelyRainsAndStormDoes() {
        // Localized showers are fine under CLOUDY; widespread rain is not.
        assertTrue(fractionOf(WeatherMode.CLOUDY, true) < 0.10, "CLOUDY should rarely precipitate");
        assertTrue(fractionOf(WeatherMode.STORM, true) > 0.2, "STORM should mostly precipitate");
        assertTrue(stormFraction(WeatherMode.STORM) > 0.05, "STORM needs cumulonimbus cells");
    }

    @Test
    void columnsStayInsideTheSlabOnVoxelBoundaries() {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = WeatherMode.STORM.fixedBias();
        for (int x = 0; x < SPAN; x++) {
            CloudColumn col = columnOf(field, x, x / 2, bias);
            if (col.isClear()) continue;
            assertTrue(col.baseY() >= CloudType.slabBottom() && col.topY() <= CloudType.slabTop());
            assertEquals(0, col.baseY() % CloudField.VOXEL);
            assertEquals(0, col.topY() % CloudField.VOXEL);
            assertTrue(col.topY() > col.baseY());
        }
    }

    @Test
    void autoBiasIsDeterministicAndWanders() {
        CloudField a = new CloudField(SEED);
        CloudField b = new CloudField(SEED);
        float min = 1f, max = -1f;
        for (int s = 0; s < 200_000; s += 500) {
            WeatherBias ba = a.bias(WeatherMode.AUTO, 100, -300, s);
            assertEquals(ba, b.bias(WeatherMode.AUTO, 100, -300, s));
            min = Math.min(min, ba.coverage());
            max = Math.max(max, ba.coverage());
        }
        assertTrue(max - min > 0.8f, "AUTO coverage should swing, got " + min + ".." + max);
    }

    @Test
    void autoWeatherIsRegional() {
        // At one moment, places a few weather systems apart see different skies.
        CloudField field = new CloudField(SEED);
        float min = 1f, max = -1f;
        for (int x = -30_000; x <= 30_000; x += 1500) {
            float c = field.bias(WeatherMode.AUTO, x, 7_000, 5000).coverage();
            min = Math.min(min, c);
            max = Math.max(max, c);
        }
        assertTrue(max - min > 0.8f, "AUTO coverage across the land should vary, got " + min + ".." + max);
    }

    @Test
    void zonesHoldTheirWeatherAndFadeAtTheEdge() {
        CloudField field = new CloudField(SEED);
        var zones = java.util.List.of(new WeatherZone(1000, 2000, 1500f, WeatherMode.STORM));
        // As if the zone's mode, or the world's, held everywhere (its instability wanders with place and time).
        assertEquals(field.bias(WeatherMode.STORM, 1000, 2000, 50), field.bias(WeatherMode.CLEAR, zones, 1000, 2000, 50));
        assertEquals(field.bias(WeatherMode.CLEAR, 1000, 3600, 50), field.bias(WeatherMode.CLEAR, zones, 1000, 3600, 50));
        float edge = field.bias(WeatherMode.CLEAR, zones, 1000, 2000 + 1250, 50).coverage();
        assertTrue(edge > WeatherMode.CLEAR.fixedBias().coverage() && edge < WeatherMode.STORM.fixedBias().coverage(),
                "the edge blends, got " + edge);
    }

    /**
     * AUTO is calibrated to continental mid-latitude climatology: sky cover
     * seen from a point (cloudy share within 1500 blocks) is clear (under 2/8),
     * broken or overcast (over 7/8) about a third of the time each; rain falls
     * on a point about 10% of the time, and thunderstorms are overhead 1-2%.
     * The weather is regional, so each cell takes the bias where it is. Inversions
     * count too: their decks overcast some skies, and their open cells clear parts.
     */
    @Test
    void autoMatchesClimatology() {
        CloudField field = new CloudField(SEED);
        int radius = 1500 / CloudField.CELL, stride = 5;
        int clear = 0, overcast = 0, samples = 0;
        long cells = 0, rain = 0, storm = 0;
        for (double t = 0; t < 2_000_000; t += 2500) {
            int ox = (int) (t / 7);
            int cloudy = 0, total = 0;
            for (int i = -radius; i <= radius; i += stride) {
                for (int j = -radius; j <= radius; j += stride) {
                    if (i * i + j * j > radius * radius) continue;
                    WeatherBias bias = field.bias(WeatherMode.AUTO, (ox + i + 0.5) * CloudField.CELL
                            + CloudField.driftX(t), (j + 0.5) * CloudField.CELL + CloudField.driftZ(t), t);
                    CloudColumn col = CloudField.resolve(field.channelsAt(ox + i, j, t, bias.instability()), bias);
                    total++;
                    if (col.isClear()) continue;
                    cloudy++;
                    if (col.precipitation() > 0f) rain++;
                    if (col.type().storm) storm++;
                }
            }
            cells += total;
            double cover = cloudy / (double) total;
            if (cover < 0.25) clear++;
            else if (cover > 0.875) overcast++;
            samples++;
        }
        double clearShare = clear / (double) samples, overcastShare = overcast / (double) samples;
        double rainShare = rain / (double) cells, stormShare = storm / (double) cells;
        String report = String.format("clear %.2f overcast %.2f rain %.3f storm %.4f",
                clearShare, overcastShare, rainShare, stormShare);
        assertTrue(clearShare > 0.25 && clearShare < 0.45, report);
        assertTrue(overcastShare > 0.2 && overcastShare < 0.4, report);
        assertTrue(1 - clearShare - overcastShare > 0.25, report);
        assertTrue(rainShare > 0.06 && rainShare < 0.14, report);
        assertTrue(stormShare > 0.005 && stormShare < 0.025, report);
    }

    /**
     * Where a storm system is organised, its towers merge into one supercell
     * instead of a scatter of small storm cells; where it is not, scattered
     * cells remain. Measured on the tall columns, the towers that are seen.
     */
    @Test
    void organisedStormsMergeIntoSupercells() {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = WeatherMode.STORM.fixedBias();
        int n = 768;
        boolean[] tower = new boolean[n * n];
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++) {
                CloudColumn col = columnOf(field, x, z, bias);
                tower[z * n + x] = col.topY() - col.baseY() >= TOWER_HEIGHT;
            }
        int[] sizes = componentSizes(tower, n);
        long total = 0, inGiants = 0;
        int largest = 0, small = 0;
        for (int size : sizes) {
            total += size;
            largest = Math.max(largest, size);
            if (size >= GIANT_CELLS) inGiants += size;
            if (size < 100) small++;
        }
        assertTrue(total > 0, "STORM grows towers");
        assertTrue(largest >= 4 * GIANT_CELLS, "largest storm only " + largest + " cells");
        assertTrue(inGiants > 0.6 * total, "only " + inGiants + " of " + total + " tower cells are in supercells");
        assertTrue(small > 0, "scattered storm cells should still occur");
    }

    /** A column at least this tall (blocks) is a tower. */
    private static final int TOWER_HEIGHT = 72;
    /** A tower patch of at least this many cells (about 380 blocks across) is a supercell. */
    private static final int GIANT_CELLS = 1000;

    /** Sizes of the 4-connected patches of {@code set} cells in an {@code n}² grid. */
    private static int[] componentSizes(boolean[] set, int n) {
        boolean[] seen = new boolean[set.length];
        int[] stack = new int[set.length];
        java.util.List<Integer> sizes = new java.util.ArrayList<>();
        for (int start = 0; start < set.length; start++) {
            if (!set[start] || seen[start]) continue;
            int sp = 0, size = 0;
            stack[sp++] = start;
            seen[start] = true;
            while (sp > 0) {
                int k = stack[--sp];
                size++;
                int x = k % n, z = k / n;
                if (x > 0 && set[k - 1] && !seen[k - 1]) { seen[k - 1] = true; stack[sp++] = k - 1; }
                if (x < n - 1 && set[k + 1] && !seen[k + 1]) { seen[k + 1] = true; stack[sp++] = k + 1; }
                if (z > 0 && set[k - n] && !seen[k - n]) { seen[k - n] = true; stack[sp++] = k - n; }
                if (z < n - 1 && set[k + n] && !seen[k + n]) { seen[k + n] = true; stack[sp++] = k + n; }
            }
            sizes.add(size);
        }
        return sizes.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Rain follows the cloud block by block: the smooth field changes only a
     * little between neighbouring blocks (the old cell lookup jumped every
     * {@link CloudField#CELL} blocks), and somewhere it does rain.
     */
    @Test
    void rainChangesSmoothlyBetweenBlocks() {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = WeatherMode.RAIN.fixedBias();
        float worst = 0f, most = 0f;
        for (int z = 0; z < 4000; z += 97) {
            float prev = field.columnAt(0, z, 0.0, bias).precipitation();
            for (int x = 1; x < 4000; x++) {
                float p = field.columnAt(x, z, 0.0, bias).precipitation();
                worst = Math.max(worst, Math.abs(p - prev));
                most = Math.max(most, p);
                prev = p;
            }
        }
        assertTrue(most > 0.5f, "it rains somewhere: " + most);
        assertTrue(worst < 0.12f, "rain jumps by " + worst + " between neighbouring blocks");
    }

    @Test
    void smallCloudsRainLighterThanBigOnes() {
        // Same type and density, different growth.
        CloudColumn small = new CloudColumn(1f, CloudType.NIMBOSTRATUS, 160, 168, 0.05f, 0.8f);
        CloudColumn big = new CloudColumn(1f, CloudType.NIMBOSTRATUS, 160, 208, 1f, 0.8f);
        assertTrue(small.precipitation() > 0f);
        assertTrue(small.precipitation() < 0.5f * big.precipitation(),
                small.precipitation() + " vs " + big.precipitation());
    }

    /**
     * Whether a cloud rides over a mountain or is steered aside changes slowly
     * across the sky, so a cloud is never torn between the two: even at the
     * full {@code SBG_FLOW_REACH} the steering would move by under a
     * block per block (the baked shift is far smaller, and sheared at most
     * {@code MAX_SHEAR} in relief.cpp, so the two together never fold the map).
     */
    @Test
    void massChangesSlowlyAcrossTheSky() {
        CloudField field = new CloudField(SEED);
        float worst = 0f;
        for (WeatherMode mode : new WeatherMode[]{WeatherMode.CLOUDY, WeatherMode.RAIN, WeatherMode.STORM}) {
            WeatherBias bias = mode.fixedBias();
            for (int z = 0; z < 3000; z += 211) {
                float prev = hold(field.sample(0, z, 0.0, bias.instability()), bias);
                for (int x = 4; x < 6000; x += 4) {
                    float h = hold(field.sample(x, z, 0.0, bias.instability()), bias);
                    worst = Math.max(worst, Math.abs(h - prev) / 4f * WeatherAbi.SBG_FLOW_REACH);
                    prev = h;
                }
            }
        }
        assertTrue(worst < 1f, "steering shifts by " + worst + " blocks per block as mass changes");
    }

    /**
     * Columns without an inversion on an ordinary day, as one hash per weather (every field, to
     * the last bit), so work on inversions cannot change them unnoticed. Last taken when clouds
     * began to live and die (2026-12-22). If these fail because the field
     * was retuned on purpose, take the new values from the failure message.
     */
    @Test
    void withoutAnInversionEveryColumnIsUnchanged() {
        long[][] golden = {
                {9031229708639035301L, 2074578495794240545L, 3966117541903907948L},
                {-3575432518578907074L, -852945512498514307L, -125509854640548823L}};
        float[][][] weather = {
                {{-1f, -0.4f}, {0.25f, -0.2f}, {0.55f, 0.05f}},
                {{0.75f, 0.3f}, {0f, 0f}, {1f, 0.5f}}};
        for (int i = 0; i < golden.length; i++) {
            for (int j = 0; j < golden[i].length; j++) {
                float coverage = weather[i][j][0], wetness = weather[i][j][1];
                assertEquals(golden[i][j], hash(new WeatherBias(coverage, wetness, 0f)),
                        "coverage " + coverage + ", wetness " + wetness);
            }
        }
    }

    @Test
    void theFixedModesLookAsTheyDidWithoutInversions() {
        for (WeatherMode mode : WeatherMode.values()) {
            WeatherBias bias = mode.fixedBias();
            assertTrue(bias.inversion() >= 0f && bias.inversion() < Inversion.ONSET, mode + " makes no deck");
            assertEquals(hash(new WeatherBias(bias.coverage(), bias.wetness(), 0f, bias.instability())), hash(bias),
                    mode.name());
        }
        assertEquals(0f, WeatherMode.CLEAR.fixedBias().inversion());
        assertTrue(WeatherMode.CLOUDY.fixedBias().inversion() > WeatherMode.RAIN.fixedBias().inversion()
                && WeatherMode.CLOUDY.fixedBias().inversion() > WeatherMode.STORM.fixedBias().inversion(),
                "convection breaks the cap in rain and storms");
    }

    private static long hash(WeatherBias bias) {
        CloudField field = new CloudField(SEED);
        long h = 1125899906842597L;
        for (int z = 0; z < 120; z++) {
            for (int x = 0; x < 120; x++) {
                CloudColumn c = CloudField.resolve(field.sample(x * 37.3, z * 41.7, 0.0, bias.instability()), bias);
                h = 31 * h + Float.floatToIntBits(c.density());
                h = 31 * h + (c.type() == null ? -1 : c.type().ordinal());
                h = 31 * h + c.baseY();
                h = 31 * h + c.topY();
                h = 31 * h + Float.floatToIntBits(c.build());
                h = 31 * h + Float.floatToIntBits(c.wet());
            }
        }
        return h;
    }

    /** Closed cells: one unbroken deck, its top level with the lid but for the cells' relief. */
    @Test
    void aStrongInversionMakesALevelUnbrokenDeck() {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = new WeatherBias(0.25f, -0.2f, 1f);
        int columns = 0, lowest = Integer.MAX_VALUE, highest = 0;
        for (int z = 0; z < 4000; z += 53) {
            for (int x = 0; x < 4000; x += 47) {
                CloudField.Channels ch = field.sample(x, z, 0.0, bias.instability());
                if (Inversion.deck(ch, bias) < 1f) continue;
                CloudColumn col = CloudField.resolve(ch, bias);
                columns++;
                assertEquals(1f, col.density(), 0f, "the deck is unbroken at " + x + ", " + z);
                assertTrue(col.topY() <= Inversion.CAP_Y, "a top at " + col.topY() + " is through the lid");
                assertEquals(0, col.topY() % CloudField.VOXEL);
                lowest = Math.min(lowest, col.topY());
                highest = Math.max(highest, col.topY());
            }
        }
        assertTrue(columns > 1000, "most of a dry sky is deck: " + columns);
        assertEquals(Inversion.CAP_Y, highest, "the cells' hearts reach the lid");
        assertTrue(lowest >= Inversion.CAP_Y - Inversion.RELIEF - CloudField.VOXEL, "tops are level, the lowest " + lowest);
        assertTrue(lowest < highest, "but lumpy");
    }

    /** Open cells: the hearts clear, the rings between them stay. */
    @Test
    void aWeakerInversionWithLessCloudOpensTheCells() {
        WeatherBias open = new WeatherBias(0.25f, -0.2f, 0.75f);
        WeatherBias closedByCloud = new WeatherBias(1f, -0.2f, 0.75f);
        WeatherBias closedByLid = new WeatherBias(0.25f, -0.2f, 1f);
        CloudField.Channels heart = new CloudField.Channels(0.5f, 0.4f, 0.5f, 0.5f, 1f);
        CloudField.Channels ring = new CloudField.Channels(0.5f, 0.4f, 0.5f, 0.5f, 0f);
        assertTrue(CloudField.resolve(heart, open).isClear(), "an open cell's heart is clear");
        assertEquals(1f, CloudField.resolve(ring, open).density(), 0f, "its ring is cloud");
        assertEquals(Inversion.CAP_Y, CloudField.resolve(ring, open).topY(), "and stands up to the lid");
        for (WeatherBias closed : new WeatherBias[]{closedByCloud, closedByLid}) {
            assertEquals(1f, CloudField.resolve(heart, closed).density(), 0f, closed + " keeps its cells closed");
            assertTrue(CloudField.resolve(heart, closed).topY() > CloudField.resolve(ring, closed).topY(),
                    "a closed cell is highest over its heart");
        }
    }

    @Test
    void convectionBreaksTheLid() {
        WeatherBias capped = new WeatherBias(0.75f, 0.3f, 1f), free = new WeatherBias(0.75f, 0.3f, 0f);
        for (float wetness : new float[]{0.4f, 0.6f, 0.9f}) {
            for (float cell : new float[]{0f, 1f}) {
                CloudField.Channels ch = new CloudField.Channels(0.8f, wetness, 0.5f, 0.7f, cell);
                assertEquals(CloudField.resolve(ch, free), CloudField.resolve(ch, capped),
                        "moisture " + (wetness + 0.3f) + " rains, so the inversion changes nothing");
            }
        }
    }

    /**
     * A half-formed deck (large-scale moisture between {@link Inversion#DRY} and rain) still
     * leaves alone a column whose own wetness rains: no extra cover for it, no lid over it.
     */
    @Test
    void aColumnThatRainsBreaksAHalfFormedDeck() {
        WeatherBias capped = new WeatherBias(0.3f, 0.3f, 1f), free = new WeatherBias(0.3f, 0.3f, 0f);
        // Large-scale moisture 0.28 + 0.3 = 0.58, short of rain; unorganised, so the
        // cumulus noise lifts or lowers each column's own wetness.
        CloudField.Channels dry = new CloudField.Channels(0.2f, 0.28f, 0.5f, 0.3f, 0.5f);
        assertTrue(Inversion.deck(dry, capped) > 0.25f, "the deck is half formed: " + Inversion.deck(dry, capped));
        for (float cumulus : new float[]{0.8f, 0.9f, 1f}) {
            for (float cell : new float[]{0f, 0.5f, 1f}) {
                CloudField.Channels ch = new CloudField.Channels(cumulus, 0.28f, 0.5f, 0.3f, cell);
                assertTrue(CloudField.wetness(ch, capped) >= CloudType.NIMBOSTRATUS_MIN_WETNESS, "this column rains");
                assertEquals(0f, Inversion.deck(ch, capped), 0f);
                assertEquals(CloudField.resolve(ch, free), CloudField.resolve(ch, capped),
                        "cumulus " + cumulus + " rains, so the inversion changes nothing");
            }
        }
    }

    @Test
    void wetnessIsTheColumnsOwn() {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = new WeatherBias(0.5f, 0.2f, 0f);
        for (int x = 0; x < 3000; x += 97) {
            CloudField.Channels ch = field.sample(x, 0.37 * x, 0.0, bias.instability());
            CloudColumn col = CloudField.resolve(ch, bias);
            if (!col.isClear()) assertEquals(col.wet(), CloudField.wetness(ch, bias), 0f);
        }
    }

    @Test
    void theLidIsWhereColumnsCanReachIt() {
        assertEquals(0, Inversion.CAP_Y % CloudField.VOXEL, "or snapping would lift tops through it");
        assertTrue(Inversion.CAP_Y >= 200 && Inversion.CAP_Y <= 210);
        assertTrue(Inversion.CAP_Y - Inversion.RELIEF > CloudType.CUMULUS.baseY, "the deck has some depth everywhere");
        // cloud_shape.glsl draws no cloud thinner than MIN_THICKNESS (12).
        float thinnestRim = (Inversion.CAP_Y - Inversion.RELIEF - CloudType.CUMULUS.baseY) * Inversion.EDGE_RISE;
        assertTrue(thinnestRim >= 12f - 1e-4f, "a rim of " + thinnestRim + " would be drawn taller than it is");
        assertTrue(0.5f <= Inversion.HOLE_LO, "an average place is never in a hole");
    }

    @Test
    void theDevSwitchForcesOnlyTheInversion() {
        assertTrue(Float.isNaN(Inversion.forced(null)));
        assertTrue(Float.isNaN(Inversion.forced("lots")), "nonsense is ignored");
        assertEquals(0.75f, Inversion.forced("0.75"));
        assertEquals(1f, Inversion.forced("7"), "out of range is clamped");
        CloudField free = new CloudField(SEED, Float.NaN), held = new CloudField(SEED, 0.75f);
        for (WeatherMode mode : WeatherMode.values()) {
            WeatherBias bias = free.bias(mode, 4000, -900, 700);
            assertEquals(new WeatherBias(bias.coverage(), bias.wetness(), 0.75f, bias.instability()), held.bias(mode, 4000, -900, 700));
        }
    }

    @Test
    void autoInversionsWanderAndComeOnlyWithDryCloud() {
        CloudField field = new CloudField(SEED);
        int decks = 0, samples = 0;
        for (int s = 0; s < 400_000; s += 400) {
            WeatherBias b = field.bias(WeatherMode.AUTO, 100, -300, s);
            assertTrue(b.inversion() >= 0f && b.inversion() <= 1f, "inversion " + b.inversion());
            if (b.inversion() > 0f) {
                assertTrue(b.coverage() > 0f, "a clear sky has nothing to cap: " + b);
                assertTrue(b.wetness() < 0.15f, "moist air breaks it: " + b);
            }
            if (b.inversion() > Inversion.FULL) decks++;
            samples++;
        }
        double share = decks / (double) samples;
        assertTrue(share > 0.03 && share < 0.3, "decks come and go, " + share + " of the time");
    }

    private static float hold(CloudField.Channels ch, WeatherBias bias) {
        // Of a place that steers a shift of 1.
        return TerrainFlow.around(new TerrainRelief.Sample(0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f), CloudField.mass(ch, bias)).shiftX();
    }

    /** The column in the middle of a cloud-space cell at the start of the weather clock. */
    private static CloudColumn columnOf(CloudField field, int cellX, int cellZ, WeatherBias bias) {
        return CloudField.resolve(field.channelsAt(cellX, cellZ, 0.0, bias.instability()), bias);
    }

    private static double coverage(WeatherMode mode) {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = mode.fixedBias();
        int cloudy = 0;
        for (int x = 0; x < SPAN; x++)
            for (int z = 0; z < SPAN; z++)
                if (!columnOf(field, x, z, bias).isClear()) cloudy++;
        return cloudy / (double) (SPAN * SPAN);
    }

    private static double fractionOf(WeatherMode mode, boolean precipitating) {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = mode.fixedBias();
        int hits = 0, cloudy = 0;
        for (int x = 0; x < SPAN; x++)
            for (int z = 0; z < SPAN; z++) {
                CloudColumn col = columnOf(field, x, z, bias);
                if (col.isClear()) continue;
                cloudy++;
                if (col.type().precipitates == precipitating) hits++;
            }
        return cloudy == 0 ? 0 : hits / (double) cloudy;
    }

    private static double stormFraction(WeatherMode mode) {
        CloudField field = new CloudField(SEED);
        WeatherBias bias = mode.fixedBias();
        int storm = 0, cloudy = 0;
        for (int x = 0; x < SPAN; x++)
            for (int z = 0; z < SPAN; z++) {
                CloudColumn col = columnOf(field, x, z, bias);
                if (col.isClear()) continue;
                cloudy++;
                if (col.type().storm) storm++;
            }
        return cloudy == 0 ? 0 : storm / (double) cloudy;
    }
}
