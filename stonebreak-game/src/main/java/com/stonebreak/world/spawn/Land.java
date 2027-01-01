package com.stonebreak.world.spawn;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_land;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Function;

/**
 * A world as libstonebreak asks about it when it looks for a place on it ({@code sbg_land}): the cells are read from the world's native half, the rest
 * comes from here. Lent for one call, on the calling thread.
 */
public final class Land {

    private static final Logger LOGGER = LoggerFactory.getLogger(Land.class);
    private static final ThreadLocal<Land> NOW = new ThreadLocal<>();

    private final World world;
    private RuntimeException failure;

    private Land(World world) {
        this.world = world;
    }

    /** Runs {@code call} with a {@code sbg_land} over {@code world}. What a question throws is thrown again when the call is back. */
    public static <T> T lend(World world, Function<MemorySegment, T> call) {
        Land before = NOW.get(), now = new Land(world);
        NOW.set(now);
        T result;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment land = sbg_land.allocate(arena);
            MemorySegment.copy(FUNCTIONS, 0, land, 0, sbg_land.BYTES);
            // A stand-in for a world has no native half: then its cells are asked for too.
            if (world.handle() != null) sbg_land.set_world(land, world.handle());
            result = call.apply(land);
        } finally {
            NOW.set(before);
        }
        if (now.failure != null) throw now.failure;
        return result;
    }

    private static final MemorySegment FUNCTIONS = functions();

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment land = sbg_land.allocate(forever);
        sbg_land.set_block(land, GenerationAbi.sbg_land_block.pointer((user, x, y, z) -> ask(-1, w -> {
            BlockType block = w.getBlockAt(x, y, z);
            return block == null ? -1 : block.getId();
        }), forever));
        sbg_land.set_still_water(land, GenerationAbi.sbg_land_still_water.pointer((user, x, y, z) -> ask(0, w -> w.isWaterSourceAt(x, y, z) ? 1 : 0), forever));
        sbg_land.set_surface(land, GenerationAbi.sbg_land_surface.pointer((user, x, z) -> ask((long) GenerationAbi.SBG_MIN_Y, w -> w.surfaceY(x, z)), forever));
        sbg_land.set_top(land, GenerationAbi.sbg_land_top.pointer((user, x, z) -> ask((long) GenerationAbi.SBG_MIN_Y, w -> w.topY(x, z)), forever));
        sbg_land.set_ready(land, GenerationAbi.sbg_land_ready.pointer((user, cx, cz) -> ask(0, w -> w.isColumnReady(cx, cz) ? 1 : 0), forever));
        sbg_land.set_biome(land, GenerationAbi.sbg_land_biome.pointer(
            (user, x, z) -> ask(GameAbi.SBG_NONE, w -> w.terrain() == null ? GameAbi.SBG_NONE : w.terrain().getBiomeAt(x, z).ordinal()), forever));
        sbg_land.set_height(land, GenerationAbi.sbg_land_height.pointer(
            (user, x, z) -> ask(GenerationAbi.SBG_MIN_Y, w -> w.terrain().getFinalTerrainHeightAt(x, z)), forever));
        sbg_land.set_made_water(land, GenerationAbi.sbg_land_made_water.pointer(
            (user, x, z) -> ask(GenerationAbi.SBG_NO_WATER, w -> w.getGeneratedWaterLevelAt(x, z)), forever));
        return land;
    }

    /** Nothing may be thrown into the native code. */
    private static <T> T ask(T otherwise, Function<World, T> question) {
        Land now = NOW.get();
        if (now.failure != null) return otherwise; // it failed already, and asking on may take long for nothing
        try {
            return question.apply(now.world);
        } catch (RuntimeException e) {
            if (now.failure == null) now.failure = e;
        } catch (Throwable t) {
            LOGGER.error("The land could not be asked", t);
        }
        return otherwise;
    }
}
