package com.stonebreak.world;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.stream.DoubleStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

class WorldRandomTest {

    private static double[] draw(Random random) {
        return DoubleStream.generate(random::nextDouble).limit(5).toArray();
    }

    /** The port has to come to these very numbers. */
    @Test
    void theSameSeedGivesTheSameChance() {
        WorldRandom random = new WorldRandom(478);
        assertEquals(0.05101531155067196, random.stream("drops").nextDouble());
        assertEquals(-1245141700076307404L, random.nextEntitySeed());
        assertArrayEquals(draw(new WorldRandom(478).stream("spawner")), draw(random.stream("spawner")));
    }

    @Test
    void whatOneSystemRollsDoesNotShiftAnother() {
        WorldRandom quiet = new WorldRandom(1), busy = new WorldRandom(1);
        draw(busy.stream("drops"));
        busy.nextEntitySeed();
        assertArrayEquals(draw(quiet.stream("spawner")), draw(busy.stream("spawner")));
        assertSame(busy.stream("drops"), busy.stream("drops"));
    }

    @Test
    void restartingBeginsEveryStreamAgain() {
        WorldRandom random = new WorldRandom(9);
        Random held = random.stream("drops");
        double[] first = draw(held);
        long entity = random.nextEntitySeed();
        random.restart();
        assertArrayEquals(first, draw(held));
        assertEquals(entity, random.nextEntitySeed());
    }

    /** Most entities draw once or twice in their life, so their first draws have to be as even as one long sequence. */
    @Test
    void theFirstDrawsOfManyEntitiesAreEven() {
        WorldRandom random = new WorldRandom(5);
        int n = 100_000, tenths = 10;
        int[] first = new int[tenths], second = new int[tenths];
        for (int i = 0; i < n; i++) {
            Random entity = new Random(random.nextEntitySeed());
            first[(int) (entity.nextDouble() * tenths)]++;
            second[(int) (entity.nextFloat() * tenths)]++;
        }
        for (int i = 0; i < tenths; i++) {
            assertEquals(0.1, first[i] / (double) n, 0.004);
            assertEquals(0.1, second[i] / (double) n, 0.004);
        }
    }

    @Test
    void withoutAWorldChanceIsStillChance() {
        assertFalse(java.util.Arrays.equals(draw(WorldRandom.of(null).stream("a")), draw(WorldRandom.of(null).stream("a"))));
    }
}
