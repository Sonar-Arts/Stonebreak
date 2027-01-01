package com.stonebreak.rendering.lighting;

import com.openmason.engine.model.Facing;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.lighting.MasonLights;
import com.stonebreak.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.furnace.FurnaceState;
import com.stonebreak.blocks.furnace.FurnaceStateRegistry;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.config.Settings;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.LightOrb;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.player.Camera;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Parity of the engine's light selection (OpenMason #131: {@code mlt_select} behind {@link DynamicLights#update})
 * with the Java walk it replaced: {@link FrozenNearestLightSources} plus the old tier walk of
 * {@code DynamicLights.update}, reproduced in {@link FrozenTierWalk} from
 * {@code git show HEAD:stonebreak-game/src/main/java/com/stonebreak/rendering/lighting/DynamicLights.java} at the port.
 * Over randomized torch / campfire / furnace layouts, lights remembered in unloaded cubes, torches other players carry,
 * orbs of light, with and without a held torch, the new update must pick the same near lights in the same order
 * (position, key, pulse, block, holder) and the same far tier, and pack the same light block the old uniforms held.
 */
class DynamicLightsParityTest {

    private static final int SCENARIOS = 400;
    /** What the old walk drew at most: 16 near and 64 far lights. */
    private static final int OLD_FAR = 64, OLD_LIGHTS = 16 + OLD_FAR;
    private static final float RADIUS = PointLightGlsl.RADIUS;

    private final List<LightOrb> orbs = new ArrayList<>();
    private Set<LightOrb> litOrbs;
    private final int savedMaxLights = Settings.getInstance().getMaxLightSources();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void requireNativeLights() throws ReflectiveOperationException {
        Settings.getInstance().setMaxLightSources(OLD_LIGHTS);
        assumeTrue(MasonLights.isAvailable(), () -> "native lights unavailable: " + MasonLights.unavailableReason());
        Field lit = LightOrb.class.getDeclaredField("LIT");
        lit.setAccessible(true);
        litOrbs = (Set<LightOrb>) lit.get(null);
    }

    @AfterEach
    void reset() {
        Settings.getInstance().setMaxLightSources(savedMaxLights);
        if (litOrbs != null) orbs.forEach(litOrbs::remove);
        orbs.clear();
        DynamicLights.update(null, null, null, 0f);
    }

    @Test
    void randomizedLayoutsSelectTheSameLightsAsTheJavaWalk() throws ReflectiveOperationException {
        Random random = new Random(0x131_2026L);
        int sawFar = 0, sawFullFar = 0, sawHeld = 0, sawCarried = 0, sawRemembered = 0, sawTruncatedNear = 0;
        int sawOrbs = 0, sawRemotes = 0, sawTies = 0;
        for (int s = 0; s < SCENARIOS; s++) {
            Scenario scenario = Scenario.random(random, this);
            Result expected = FrozenTierWalk.run(scenario.world, scenario.player, scenario.camera, scenario.time,
                    scenario.remotes);
            DynamicLights.update(scenario.world, scenario.player, scenario.camera, scenario.time, scenario.remotes);
            assertParity(expected, "scenario " + s + " " + scenario);
            if (expected.farCount > 0) sawFar++;
            if (expected.farCount == OLD_FAR) sawFullFar++;
            if (expected.held) sawHeld++;
            if (expected.count == PointLightGlsl.MAX_LIGHTS) sawTruncatedNear++;
            sawOrbs += expected.orbs;
            sawRemotes += expected.remotes;
            sawTies += expected.ties;
            for (int i = 0; i < expected.count; i++) {
                if (expected.holders[i] != null || expected.keys[i] < 0) sawCarried++;
                if (expected.blocks[i] == null && expected.keys[i] >= 0 && !(expected.held && i == 0)) sawRemembered++;
            }
            orbs.forEach(litOrbs::remove);
            orbs.clear();
        }
        // The layouts must reach every branch, or the parity proves less than it claims.
        assertTrue(sawFar > SCENARIOS / 4, "far tier used: " + sawFar);
        assertTrue(sawFullFar > 10, "far tier full: " + sawFullFar);
        assertTrue(sawHeld > SCENARIOS / 4, "held torch: " + sawHeld);
        assertTrue(sawTruncatedNear > SCENARIOS / 4, "near tier full: " + sawTruncatedNear);
        assertTrue(sawCarried > 50, "carried lights in the near tier: " + sawCarried);
        assertTrue(sawRemembered > 20, "remembered lights in the near tier: " + sawRemembered);
        assertTrue(sawOrbs > 50, "orbs selected: " + sawOrbs);
        assertTrue(sawRemotes > 50, "remote torches selected: " + sawRemotes);
        assertTrue(sawTies > 100, "equal-distance neighbours: " + sawTies);
    }

    /**
     * Equal distances everywhere: a block-centred eye amid a symmetric grid of torches, orbs at exactly a torch's
     * distance (blocks win the tie, then orbs by identity), with and without a held torch.
     */
    @Test
    void tiesBreakTheSameWay() throws ReflectiveOperationException {
        int ties = 0, mixedTies = 0;
        for (int variant = 0; variant < 8; variant++) {
            Scenario scenario = new Scenario();
            Random random = new Random(variant);
            scenario.camera.set(0.5, 64.5, 0.5);
            int r = 2 + variant % 3;
            for (int x = -r; x <= r; x++) for (int y = -1; y <= 1; y++) for (int z = -r; z <= r; z++) {
                if (x == 0 && y == 0 && z == 0) continue;
                scenario.torch(x, 64 + y, z, random);
            }
            // Orbs at a torch cell centre's exact distance: the centre of (x, 63, z) mirrored through the eye.
            for (int i = 0; i < 4; i++) {
                int x = random.nextInt(2 * r + 1) - r, z = random.nextInt(2 * r + 1) - r;
                scenario.orb(this, new Vector3d(0.5 - x, 65.5, 0.5 - z),
                        0.5f + random.nextFloat() * 0.5f, random.nextInt(1000));
            }
            if (variant % 2 == 1) scenario.holdTorch(random);
            scenario.time = variant * 3.7f;
            Result expected = FrozenTierWalk.run(scenario.world, scenario.player, scenario.camera, scenario.time,
                    scenario.remotes);
            DynamicLights.update(scenario.world, scenario.player, scenario.camera, scenario.time, scenario.remotes);
            assertParity(expected, "tie variant " + variant);
            ties += expected.ties;
            mixedTies += expected.mixedTies;
            orbs.forEach(litOrbs::remove);
            orbs.clear();
        }
        assertTrue(ties > 100, "equal distances: " + ties);
        assertTrue(mixedTies > 0, "a carried light at a block's distance: " + mixedTies);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Comparison
    // ---------------------------------------------------------------------------------------------------------

    private static void assertParity(Result expected, String where) throws ReflectiveOperationException {
        assertEquals(expected.count, DynamicLights.count(), where + ": near count");
        // Since the light budget setting, far lights also take the near slots nothing fills: past the old far
        // tier's 64 there may be more, after the same first 64.
        int farCount = DynamicLights.farCount();
        if (expected.farCount < OLD_FAR) {
            assertEquals(expected.farCount, farCount, where + ": far count");
        } else {
            assertTrue(farCount >= OLD_FAR && expected.count + farCount <= OLD_LIGHTS, where + ": far count " + farCount);
        }
        assertEquals(expected.held ? 0 : -1, DynamicLights.heldTorchIndex(), where + ": held torch slot");
        Vector3d position = new Vector3d();
        for (int i = 0; i < expected.count; i++) {
            String at = where + ": near light " + i;
            assertEquals(expected.positions[i], DynamicLights.position(i, position), at + " position");
            assertEquals(expected.keys[i], DynamicLights.sourceKey(i), at + " key");
            assertEquals(Float.floatToRawIntBits(expected.pulses[i]), Float.floatToRawIntBits(DynamicLights.pulse(i)),
                    at + " pulse " + expected.pulses[i] + " vs " + DynamicLights.pulse(i));
            assertEquals(expected.blocks[i], DynamicLights.sourceBlock(i), at + " block");
            assertSameEntity(expected.holders[i], DynamicLights.holder(i), at + " holder");
        }
        // The light block the shaders read against the uniforms the old walk uploaded.
        float[] block = new float[MasonLights.BLOCK_FLOATS];
        MasonLights.pack(lightBuffer(), RenderOrigin.blockX(), RenderOrigin.blockY(), RenderOrigin.blockZ(), RADIUS,
                DynamicLights.SOFT_CAP, DynamicLights.NIGHT_AMBIENT, DynamicLights.DAY_AMBIENT, false, false, block);
        assertEquals(expected.count, Float.floatToRawIntBits(block[0]), where + ": block near count");
        assertEquals(farCount, Float.floatToRawIntBits(block[1]), where + ": block far count");
        assertRows(expected.nearPos, block, Rows.NEAR_POS, expected.count, where + ": near position row");
        assertRows(expected.nearColor, block, Rows.NEAR_COLOR, expected.count, where + ": near color row");
        assertRows(expected.farPos, block, Rows.FAR_POS, expected.farCount, where + ": far position row");
        assertRows(expected.farColor, block, Rows.FAR_COLOR, expected.farCount, where + ": far color row");
    }

    private static void assertSameEntity(Entity expected, Entity actual, String message) {
        if (expected != actual) fail(message + ": expected " + expected + " but was " + actual);
    }

    private static void assertRows(float[] expected, float[] block, int firstRow, int rows, String message) {
        for (int r = 0; r < rows; r++) for (int c = 0; c < 4; c++) {
            float e = expected[r * 4 + c], a = block[(firstRow + r) * 4 + c];
            if (Float.floatToRawIntBits(e) != Float.floatToRawIntBits(a)) {
                fail(message + " " + r + " component " + c + ": expected " + e + " but was " + a);
            }
        }
    }

    /** The block's vec4 rows (light_block.glsl): header, look, then the four arrays. */
    private static final class Rows {
        static final int NEAR_POS = 2;
        static final int NEAR_COLOR = NEAR_POS + MasonLights.MAX_NEAR;
        static final int FAR_POS = NEAR_COLOR + MasonLights.MAX_NEAR;
        static final int FAR_COLOR = FAR_POS + MasonLights.MAX_FAR;
    }

    /** The frame's light list DynamicLights built (its private buffer; same module, read by reflection). */
    private static MasonLights.LightBuffer lightBuffer() throws ReflectiveOperationException {
        Field f = DynamicLights.class.getDeclaredField("lights");
        f.setAccessible(true);
        return (MasonLights.LightBuffer) f.get(null);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Scenarios: a mocked world, as DynamicLightsFarTierTest builds it, plus players and orbs
    // ---------------------------------------------------------------------------------------------------------

    private static final class Scenario {
        final Map<BlockPos, BlockType> blocks = new HashMap<>();
        final Map<BlockPos, String> states = new HashMap<>();
        final Map<BlockPos, Facing> facings = new HashMap<>();
        final Map<BlockPos, FurnaceState> furnaces = new HashMap<>();
        final Set<BlockPos> furnacePositions = new LinkedHashSet<>();
        final AnimatedBlockRegistry animated = new AnimatedBlockRegistry();
        final RememberedLights remembered = new RememberedLights();
        final Set<BlockPos> used = new HashSet<>();
        final World world = mock(World.class);
        final Vector3d camera = new Vector3d();
        final List<RemotePlayer> remotes = new ArrayList<>();
        Player player;
        float time;
        String summary = "";

        Scenario() {
            FurnaceStateRegistry furnaceRegistry = mock(FurnaceStateRegistry.class);
            when(furnaceRegistry.positions()).thenReturn(furnacePositions);
            when(furnaceRegistry.get(any())).thenAnswer(inv -> furnaces.get(inv.<BlockPos>getArgument(0)));
            when(world.getAnimatedBlockRegistry()).thenReturn(animated);
            when(world.getFurnaceRegistry()).thenReturn(furnaceRegistry);
            when(world.getRememberedLights()).thenReturn(remembered);
            when(world.getBlockAt(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> blocks.getOrDefault(
                    pos(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), BlockType.AIR));
            when(world.getBlockStateAt(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> states.get(
                    pos(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
            when(world.getBlockFacing(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> facings.get(
                    pos(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        }

        private static BlockPos pos(long x, long y, long z) {
            return new BlockPos((int) x, (int) y, (int) z);
        }

        static Scenario random(Random random, DynamicLightsParityTest test) {
            Scenario s = new Scenario();
            boolean centred = random.nextBoolean(); // block-centred eyes make equal distances common
            int cx = random.nextInt(400) - 200, cy = 40 + random.nextInt(60), cz = random.nextInt(400) - 200;
            if (centred) s.camera.set(cx + 0.5, cy + 0.5, cz + 0.5);
            else s.camera.set(cx + random.nextDouble(), cy + random.nextDouble(), cz + random.nextDouble());
            int spread = 8 + random.nextInt(110);
            int torches = random.nextInt(160);
            for (int i = 0; i < torches; i++) {
                BlockPos p = s.free(random, cx, cy, cz, spread);
                if (p == null) continue;
                int kind = random.nextInt(10);
                if (kind < 7) s.torch(p.x(), p.y(), p.z(), random);
                else if (kind < 9) s.put(p, BlockType.CAMPFIRE, null, true);
                else s.put(p, BlockType.AIR, null, true); // indexed, but nothing emitting there
            }
            int furnaceCount = random.nextInt(12);
            for (int i = 0; i < furnaceCount; i++) {
                BlockPos p = s.free(random, cx, cy, cz, spread);
                if (p != null) s.furnace(p, random);
            }
            int rememberedCubes = random.nextInt(5);
            for (int c = 0; c < rememberedCubes; c++) s.rememberCube(random, cx, cy, cz, spread + 40);
            int remotes = random.nextInt(4);
            for (int i = 0; i < remotes; i++) s.remote(random, cx, cy, cz);
            int orbCount = random.nextInt(4);
            for (int i = 0; i < orbCount; i++) {
                Vector3d at = new Vector3d(s.camera).add((random.nextDouble() - 0.5) * 160,
                        (random.nextDouble() - 0.5) * 40, (random.nextDouble() - 0.5) * 160);
                s.orb(test, at, random.nextFloat() * 1.05f, random.nextInt(5000));
            }
            if (random.nextInt(10) < 5) s.holdTorch(random);
            s.time = random.nextFloat() * 2000f;
            s.summary = "eye " + s.camera + " torches " + torches + " furnaces " + furnaceCount + " remembered cubes "
                    + rememberedCubes + " remotes " + remotes + " orbs " + orbCount + " held " + (s.player != null);
            return s;
        }

        /** A random unused cell within {@code spread} of the eye (null after a few collisions). */
        BlockPos free(Random random, int cx, int cy, int cz, int spread) {
            for (int attempt = 0; attempt < 8; attempt++) {
                BlockPos p = new BlockPos(cx + random.nextInt(2 * spread + 1) - spread,
                        cy + random.nextInt(2 * Math.min(spread, 30) + 1) - Math.min(spread, 30),
                        cz + random.nextInt(2 * spread + 1) - spread);
                if (used.add(p)) return p;
            }
            return null;
        }

        void put(BlockPos p, BlockType type, String state, boolean animatedIndex) {
            blocks.put(p, type);
            if (state != null) states.put(p, state);
            if (animatedIndex) animated.positions().add(p);
        }

        void torch(int x, int y, int z, Random random) {
            BlockPos p = new BlockPos(x, y, z);
            used.add(p);
            put(p, BlockType.TORCH_PLACED, torchState(random), true);
        }

        static String torchState(Random random) {
            String facing = Facing.values()[random.nextInt(4)].name();
            return TorchState.STATE_PREFIX + "state=" + (random.nextBoolean() ? "Ground" : "Side") + ";facing=" + facing;
        }

        void furnace(BlockPos p, Random random) {
            blocks.put(p, random.nextInt(8) == 0 ? BlockType.AIR : BlockType.FURNACE);
            furnacePositions.add(p);
            Facing facing = random.nextInt(5) == 0 ? null : Facing.values()[random.nextInt(4)];
            if (facing != null) facings.put(p, facing);
            FurnaceState state = mock(FurnaceState.class);
            when(state.isLit()).thenReturn(random.nextInt(4) != 0);
            furnaces.put(p, state);
            if (random.nextInt(4) == 0) {
                // A block in front of the mouth: stone seals it, water does not.
                Facing mouth = facing != null ? facing : com.stonebreak.blocks.BlockMeta.AUTHORED_FRONT;
                BlockPos front = new BlockPos(p.x() + mouth.dx(), p.y(), p.z() + mouth.dz());
                if (used.add(front)) blocks.put(front, random.nextBoolean() ? BlockType.STONE : BlockType.WATER);
            }
        }

        /** Torches and campfires of one cube, captured as the cube unloads (while resident in a world of its own). */
        void rememberCube(Random random, int cx, int cy, int cz, int spread) {
            int bx = cx + random.nextInt(2 * spread + 1) - spread;
            int by = cy + random.nextInt(61) - 30;
            int bz = cz + random.nextInt(2 * spread + 1) - spread;
            int ox = Math.floorDiv(bx, 32) * 32, oy = Math.floorDiv(by, 32) * 32, oz = Math.floorDiv(bz, 32) * 32;
            World resident = mock(World.class);
            AnimatedBlockRegistry registry = new AnimatedBlockRegistry();
            Map<BlockPos, BlockType> residentBlocks = new HashMap<>();
            Map<BlockPos, String> residentStates = new HashMap<>();
            when(resident.getAnimatedBlockRegistry()).thenReturn(registry);
            when(resident.getFurnaceRegistry()).thenReturn(new com.stonebreak.blocks.container.Containers(null, null).furnaces());
            when(resident.getBlockAt(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> residentBlocks.getOrDefault(
                    pos(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), BlockType.AIR));
            when(resident.getBlockStateAt(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> residentStates.get(
                    pos(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
            int lights = 1 + random.nextInt(24);
            for (int i = 0; i < lights; i++) {
                BlockPos p = new BlockPos(ox + random.nextInt(32), oy + random.nextInt(32), oz + random.nextInt(32));
                if (!used.add(p)) continue; // never the cell of a live source: a cube is loaded or remembered
                registry.positions().add(p);
                if (random.nextInt(4) == 0) {
                    residentBlocks.put(p, BlockType.CAMPFIRE);
                } else {
                    residentBlocks.put(p, BlockType.TORCH_PLACED);
                    residentStates.put(p, torchState(random));
                }
            }
            if (registry.positions().isEmpty()) return;
            BlockPos first = registry.positions().iterator().next();
            remembered.onCubeUnloadPending(resident, new Cube(resident, CubePos.ofBlock(first.x(), first.y(), first.z())));
        }

        /** Another player (holding a torch, something else, or dead), not yet posed: lit from the chest. */
        void remote(Random random, int cx, int cy, int cz) {
            RemotePlayer rp = mock(RemotePlayer.class);
            when(rp.isAlive()).thenReturn(random.nextInt(6) != 0);
            when(rp.getHeldItem()).thenReturn(random.nextInt(5) == 0 ? null : TorchBlock.item());
            when(rp.getPlayerId()).thenReturn(random.nextInt(100_000));
            when(rp.getPosition()).thenReturn(new Vector3d(cx + (random.nextDouble() - 0.5) * 150,
                    cy + (random.nextDouble() - 0.5) * 20, cz + (random.nextDouble() - 0.5) * 150));
            when(rp.mounts()).thenReturn(new BodyMounts());
            remotes.add(rp);
        }

        void orb(DynamicLightsParityTest test, Vector3d at, float brightness, int networkId) {
            LightOrb orb = mock(LightOrb.class);
            when(orb.isAlive()).thenReturn(true);
            when(orb.shownBrightness()).thenReturn(brightness);
            when(orb.getNetworkId()).thenReturn(networkId);
            Vector3d where = new Vector3d(at);
            when(orb.shownPosition(any(Vector3d.class))).thenAnswer(inv -> inv.<Vector3d>getArgument(0).set(where));
            test.litOrbs.add(orb);
            test.orbs.add(orb);
        }

        /** The local player holding a torch in first person (no posed body: the ember rides the camera basis). */
        void holdTorch(Random random) {
            player = mock(Player.class);
            Camera camera = mock(Camera.class);
            when(player.getCamera()).thenReturn(camera);
            when(camera.getPosition()).thenReturn(new Vector3d(this.camera));
            Vector3f front = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f,
                    random.nextFloat() - 0.5f).normalize();
            Vector3f right = new Vector3f(front).cross(0, 1, 0).normalize();
            when(camera.getFront()).thenReturn(front);
            when(camera.getRight()).thenReturn(right);
            when(camera.getUp()).thenReturn(new Vector3f(right).cross(front).normalize());
            Inventory inventory = mock(Inventory.class);
            when(player.getInventory()).thenReturn(inventory);
            when(inventory.getSelectedHotbarSlot()).thenReturn(new ItemStack(TorchBlock.item(), 1));
            // Sometimes the ember's first spot is inside a wall, and the light pulls back toward the eye.
            if (random.nextBoolean()) {
                Vector3d ember = new Vector3d(this.camera).fma(0.35, front).fma(0.30, right)
                        .fma(-0.25, new Vector3f(right).cross(front).normalize());
                BlockPos wall = new BlockPos((int) Math.floor(ember.x), (int) Math.floor(ember.y),
                        (int) Math.floor(ember.z));
                if (used.add(wall)) blocks.put(wall, BlockType.STONE);
            }
        }

        @Override
        public String toString() {
            return summary;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // The old Java walk (frozen)
    // ---------------------------------------------------------------------------------------------------------

    /** What the old {@code DynamicLights.update} produced: the near facts and the uniform arrays it uploaded. */
    private static final class Result {
        final Vector3d[] positions = new Vector3d[PointLightGlsl.MAX_LIGHTS];
        final long[] keys = new long[PointLightGlsl.MAX_LIGHTS];
        final float[] pulses = new float[PointLightGlsl.MAX_LIGHTS];
        final BlockType[] blocks = new BlockType[PointLightGlsl.MAX_LIGHTS];
        final Entity[] holders = new Entity[PointLightGlsl.MAX_LIGHTS];
        final float[] nearPos = new float[PointLightGlsl.MAX_LIGHTS * 4];
        final float[] nearColor = new float[PointLightGlsl.MAX_LIGHTS * 4];
        final float[] farPos = new float[DynamicLights.MAX_FAR_LIGHTS * 4];
        final float[] farColor = new float[DynamicLights.MAX_FAR_LIGHTS * 4];
        int count;
        int farCount;
        boolean held;
        /** Coverage of the walk (not part of the parity): orbs / remote torches selected, equal-distance neighbours. */
        int orbs, remotes, ties, mixedTies;
    }

    /**
     * FROZEN - never edit. The update loop of {@code DynamicLights} before OpenMason #131 (git HEAD at the port,
     * 2026-12-19), over {@link FrozenNearestLightSources}, with the old Java flicker ({@code LightProfile.pulse} /
     * {@code intensity}) and the ambient-FX keys ({@code AmbientSources.blockKey} / {@code holderKey}) copied as they
     * were. Only the outputs moved: into a {@link Result} instead of the static arrays and float buffers.
     */
    private static final class FrozenTierWalk {
        private static final float MAX_DISTANCE_SQ = 64f * 64f;
        private static final float HELD_FORWARD = 0.35f;
        private static final float HELD_RIGHT = 0.30f;
        private static final float HELD_UP = -0.25f;
        private static final float FLAME_ABOVE_TIP = 0.02f;
        private static final float CHEST_FRACTION = 0.7f;
        private static final int MAX_FAR_LIGHTS = 64;
        private static final float MIN_ORB_BRIGHTNESS = 0.02f;

        private final FrozenNearestLightSources nearest =
                new FrozenNearestLightSources(PointLightGlsl.MAX_LIGHTS + MAX_FAR_LIGHTS);
        private final Vector3d scratch = new Vector3d();
        private final Vector3f emitterScratch = new Vector3f();
        private final Vector3f renderScratch = new Vector3f();
        private final Result r = new Result();

        static Result run(World world, Player player, Vector3dc cameraPos, float totalTime,
                          Iterable<RemotePlayer> remotePlayers) {
            FrozenTierWalk walk = new FrozenTierWalk();
            walk.update(world, player, cameraPos, totalTime, remotePlayers);
            return walk.r;
        }

        private void update(World world, Player player, Vector3dc cameraPos, float totalTime,
                            Iterable<RemotePlayer> remotePlayers) {
            r.held = world != null && player != null && !player.getCamera().isCinematicActive()
                    && DynamicLights.isHoldingTorch(player);
            int nearLimit = PointLightGlsl.MAX_LIGHTS - (r.held ? 1 : 0);
            nearest.clear(nearLimit + MAX_FAR_LIGHTS);
            if (world != null && cameraPos != null) {
                for (BlockLightSource source : BlockLightSource.VALUES) {
                    for (BlockPos pos : source.candidates(world)) {
                        float distance = distanceSquared(pos, cameraPos);
                        if (nearest.wouldAccept(distance) && source.isEmitting(world, pos)) {
                            nearest.offer(pos, distance);
                        }
                    }
                }
                RememberedLights remembered = world.getRememberedLights();
                if (remembered != null) {
                    for (RememberedLights.Light[] lights : remembered.chunks()) {
                        for (RememberedLights.Light light : lights) {
                            nearest.offer(light.pos(), distanceSquared(light.pos(), cameraPos));
                        }
                    }
                }
                if (remotePlayers != null) {
                    for (RemotePlayer rp : remotePlayers) {
                        if (!DynamicLights.isHoldingTorch(rp) || !com.stonebreak.rendering.models.entities.EntityRenderer
                                .isInRenderableChunk(rp, world)) continue;
                        float distance = (float) heldFlame(rp, scratch).distanceSquared(cameraPos);
                        if (distance <= MAX_DISTANCE_SQ) nearest.offer(rp, distance);
                    }
                }
                for (LightOrb orb : LightOrb.lit()) {
                    if (!orb.isAlive() || orb.shownBrightness() < MIN_ORB_BRIGHTNESS) continue;
                    float distance = (float) orb.shownPosition(scratch).distanceSquared(cameraPos);
                    if (distance <= MAX_DISTANCE_SQ) nearest.offer(orb, distance);
                }
                if (r.held) {
                    r.positions[r.count] = new Vector3d();
                    heldTorchPosition(world, player, r.positions[r.count]);
                    addLight(TorchLight.PROFILE, totalTime, null, 0L, null);
                }
                for (int i = 0; i < nearest.size(); i++) {
                    boolean near = i < nearLimit && nearest.distance(i) <= MAX_DISTANCE_SQ;
                    if (!near && r.farCount == MAX_FAR_LIGHTS) break;
                    if (i > 0 && nearest.distance(i) == nearest.distance(i - 1)) { // coverage only
                        r.ties++;
                        if (nearest.holder(i) != null || nearest.holder(i - 1) != null) r.mixedTies++;
                    }
                    Vector3d out = near ? (r.positions[r.count] = new Vector3d()) : scratch;
                    LightProfile profile;
                    float elapsed;
                    BlockType sourceBlock;
                    long sourceKey;
                    Entity holder = null;
                    if (nearest.holder(i) instanceof LightOrb orb) {
                        r.orbs++; // coverage only
                        orb.shownPosition(out);
                        profile = LightOrbLight.profile(orb.shownBrightness());
                        sourceBlock = null;
                        sourceKey = holderKey(-1 - orb.getNetworkId());
                        elapsed = totalTime + (orb.getNetworkId() & 0xFF) / 256f * profile.period();
                    } else if (nearest.holder(i) instanceof RemotePlayer rp) {
                        r.remotes++; // coverage only
                        remoteTorchPosition(world, rp, out);
                        if (near) holder = rp;
                        profile = TorchLight.PROFILE;
                        sourceBlock = BlockType.TORCH_PLACED;
                        sourceKey = holderKey(rp.getPlayerId());
                        elapsed = totalTime + (rp.getPlayerId() & 0xFF) / 256f * profile.period();
                    } else {
                        BlockPos pos = nearest.get(i);
                        RememberedLights.Light light = remembered != null ? remembered.find(pos) : null;
                        if (light != null) {
                            out.set(light.x(), light.y(), light.z());
                            profile = light.source().profile();
                            sourceBlock = null;
                        } else {
                            sourceBlock = world.getBlockAt(pos.x(), pos.y(), pos.z());
                            BlockLightSource source = BlockLightSource.of(sourceBlock);
                            if (source == null) continue;
                            out.set(source.emitterPosition(world, pos, emitterScratch));
                            profile = source.profile();
                        }
                        sourceKey = blockKey(pos.x(), pos.y(), pos.z());
                        elapsed = totalTime + AnimatedBlockRenderer.loopPhaseOffset(pos, profile.period());
                    }
                    if (near) {
                        addLight(profile, elapsed, sourceBlock, sourceKey, holder);
                    } else {
                        putLight(r.farPos, r.farColor, r.farCount, out, profile, elapsed, 0f);
                        r.farCount++;
                    }
                }
            }
        }

        private static float distanceSquared(BlockPos pos, Vector3dc cameraPos) {
            double dx = pos.x() + 0.5 - cameraPos.x();
            double dy = pos.y() + 0.5 - cameraPos.y();
            double dz = pos.z() + 0.5 - cameraPos.z();
            return (float) (dx * dx + dy * dy + dz * dz);
        }

        private void heldTorchPosition(World world, Player player, Vector3d out) {
            if (player.isThirdPerson()) {
                flameOrChest(world, com.stonebreak.rendering.models.entities.HeldItemFrames.point(player,
                        com.stonebreak.rendering.models.entities.HeldItemFrames.FLAME, new Vector3d()),
                        player.getPosition(), out);
                return;
            }
            Camera camera = player.getCamera();
            Vector3d eye = camera.getPosition();
            Vector3d flame = com.stonebreak.rendering.models.entities.HeldItemFrames.firstPersonPoint(player,
                    com.stonebreak.rendering.models.entities.HeldItemFrames.FLAME, new Vector3d());
            if (flame != null) {
                out.set(flame);
                out.y += FLAME_ABOVE_TIP;
                if (!isSolidAt(world, out)) return;
            }
            for (float scale = 1f; scale >= 0.5f; scale *= 0.5f) {
                out.set(eye)
                        .fma(HELD_FORWARD * scale, camera.getFront())
                        .fma(HELD_RIGHT * scale, camera.getRight())
                        .fma(HELD_UP * scale, camera.getUp());
                if (!isSolidAt(world, out)) return;
            }
            out.set(eye);
        }

        private static void remoteTorchPosition(World world, RemotePlayer rp, Vector3d out) {
            flameOrChest(world, heldFlamePoint(rp), rp.getPosition(), out);
        }

        private static void flameOrChest(World world, Vector3d flame, Vector3d feet, Vector3d out) {
            if (flame != null) {
                out.set(flame);
                out.y += FLAME_ABOVE_TIP;
                if (!isSolidAt(world, out)) return;
            }
            out.set(feet.x, feet.y + com.stonebreak.player.PlayerCharacter.get().height() * CHEST_FRACTION, feet.z);
        }

        private static Vector3d heldFlame(RemotePlayer rp, Vector3d out) {
            Vector3d flame = heldFlamePoint(rp);
            if (flame != null) return out.set(flame.x, flame.y + FLAME_ABOVE_TIP, flame.z);
            Vector3d feet = rp.getPosition();
            return out.set(feet.x, feet.y + com.stonebreak.player.PlayerCharacter.get().height() * CHEST_FRACTION, feet.z);
        }

        private static Vector3d heldFlamePoint(RemotePlayer rp) {
            return com.stonebreak.rendering.models.entities.HeldItemFrames.point(rp,
                    com.stonebreak.rendering.models.entities.HeldItemFrames.FLAME, new Vector3d());
        }

        private static boolean isSolidAt(World world, Vector3d p) {
            BlockType block = world.getBlockAt((long) Math.floor(p.x), (long) Math.floor(p.y), (long) Math.floor(p.z));
            return block != null && block.isSolid();
        }

        private void addLight(LightProfile profile, float elapsed, BlockType sourceBlock, long sourceKey,
                              Entity holder) {
            r.blocks[r.count] = sourceBlock;
            r.keys[r.count] = sourceKey;
            r.holders[r.count] = holder;
            r.pulses[r.count] = pulse(profile, elapsed);
            putLight(r.nearPos, r.nearColor, r.count, r.positions[r.count], profile, elapsed, r.count);
            r.count++;
        }

        private void putLight(float[] posOut, float[] colorOut, int row, Vector3dc world, LightProfile profile,
                              float elapsed, float slot) {
            Vector3f p = RenderOrigin.toRender(world, renderScratch);
            posOut[row * 4] = p.x;
            posOut[row * 4 + 1] = p.y;
            posOut[row * 4 + 2] = p.z;
            posOut[row * 4 + 3] = PointLightGlsl.RADIUS;
            float k = profile.peak() * intensity(profile, elapsed);
            colorOut[row * 4] = profile.red() * k;
            colorOut[row * 4 + 1] = profile.green() * k;
            colorOut[row * 4 + 2] = profile.blue() * k;
            colorOut[row * 4 + 3] = slot;
        }

        /** The old {@code LightProfile.intensity}. */
        private static float intensity(LightProfile profile, float elapsed) {
            return profile.floor() + (1f - profile.floor()) * pulse(profile, elapsed);
        }

        /** The old {@code LightProfile.pulse}. */
        private static float pulse(LightProfile profile, float elapsed) {
            float t = elapsed / profile.period();
            t -= (float) Math.floor(t);
            float tri = t < 0.5f ? t * 2f : 2f - t * 2f;
            return tri * tri * (3f - 2f * tri);
        }

        /** {@code AmbientSources.blockKey}. */
        private static long blockKey(long x, long y, long z) {
            return mix(mix(mix(x) + y) + z) & Long.MAX_VALUE;
        }

        private static long mix(long v) {
            v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L;
            v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL;
            return v ^ (v >>> 31);
        }

        /** {@code AmbientSources.holderKey}. */
        private static long holderKey(int id) {
            return Long.MIN_VALUE | (id & 0xFFFFFFFFL);
        }
    }
}
