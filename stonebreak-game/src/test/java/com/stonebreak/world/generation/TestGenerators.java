package com.stonebreak.world.generation;

import com.stonebreak.world.generation.NativeCubeGenerator.ColumnProfiles;
import com.stonebreak.world.generation.abi.WorldgenAbi;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_gen_config;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/** Generators without a world, over columns made up by a test. Their blocks are the generator's own roles. */
public final class TestGenerators {

    private TestGenerators() {
    }

    /** {@code cacheColumns}: 0 for as many as ever. */
    public static NativeCubeGenerator of(long seed, int cacheColumns, ColumnProfiles columns) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment config = sbw_gen_config.allocate(a);
            WorldgenAbi.sbw_config_defaults(config);
            sbw_gen_config.set_kind(config, WorldgenAbi.SBW_KIND_PROFILE);
            sbw_gen_config.set_seed(config, seed);
            sbw_gen_config.set_cache_columns(config, cacheColumns);
            for (int role = 0; role < WorldgenAbi.SBW_BLOCK_COUNT; role++) sbw_gen_config.set_block_ids(config, role, (char) role);
            return NativeCubeGenerator.create(config, columns);
        }
    }
}
