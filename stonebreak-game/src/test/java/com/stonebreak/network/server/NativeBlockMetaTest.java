package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;

import java.nio.file.Path;

/** Facing and the chest lid on the native server. */
@Tag("data")
class NativeBlockMetaTest extends BlockMetaReplicationTest {

    @Override
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return NativeServer.boot(home, world, limits);
    }
}
