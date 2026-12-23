package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The vulture nests of a cube, as bytes in its blob. */
class NestSectionCodecTest {

    private static final BlockPos CENTRE = new BlockPos(-10, 190, 75);
    private static final CubePos CUBE = CubePos.ofBlock(CENTRE.x(), CENTRE.y(), CENTRE.z());
    private static final NestRecord HURT = new NestRecord(CENTRE, false, 1, 3, 123_456_789_012L, false);
    private static final NestRecord GONE =
            new NestRecord(new BlockPos(-20, 180, 70), true, 2, 2, -1L, true);

    @Test
    void everyNestInTheCubeRoundTrips() throws IOException {
        byte[] bytes = NestSectionCodec.encode(CUBE, List.of(HURT, GONE));
        assertEquals(List.of(HURT, GONE), NestSectionCodec.decode(CUBE, bytes));
        assertArrayEquals(bytes, NestSectionCodec.encode(CUBE, List.of(HURT, GONE)), "the same nests, the same bytes");
    }

    @Test
    void aNestOfAnotherCubeIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> NestSectionCodec.encode(new CubePos(0, 0, 0), List.of(HURT)));
    }

    @Test
    void damagedBytesAreAnIoExceptionAndNothingElse() {
        byte[] good = NestSectionCodec.encode(CUBE, List.of(HURT));
        for (int length = 0; length < good.length; length++) {
            byte[] cut = Arrays.copyOf(good, length);
            assertThrows(IOException.class, () -> NestSectionCodec.decode(CUBE, cut), "cut to " + length);
        }
        assertThrows(IOException.class, () -> NestSectionCodec.decode(CUBE, Arrays.copyOf(good, good.length + 1)));

        byte[] version = good.clone();
        version[0] = 9;
        assertThrows(IOException.class, () -> NestSectionCodec.decode(CUBE, version));

        byte[] chicks = good.clone();
        chicks[6] = 50; // version, count (2), cell (2), flags, then the chicks
        assertThrows(IOException.class, () -> NestSectionCodec.decode(CUBE, chicks));
    }
}
