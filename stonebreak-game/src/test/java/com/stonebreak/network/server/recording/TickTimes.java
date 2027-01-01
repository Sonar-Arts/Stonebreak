package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What 400 creatures of mixed kinds and 200 drops on a flat floor cost the server: median and 95th percentile of a whole tick and of
 * {@code EntityManager.update}. Not a test; run it several times, in a fresh JVM each. {@code TickTimes [warm] [ticks]}.
 */
public final class TickTimes {

    private TickTimes() {
    }

    private static final class Multitude implements Scene {
        private static final List<EntityType> KINDS = List.of(EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.COW, EntityType.SHEEP,
            EntityType.CHICKEN, EntityType.GOOSE, EntityType.COW, EntityType.DIRE_VULTURE_CHICK, EntityType.CHICKEN);
        private static final List<ItemType> ITEMS = List.of(ItemType.STICK, ItemType.ARROW, ItemType.LEATHER, ItemType.FEATHER);
        private static final List<BlockType> BLOCKS = List.of(BlockType.DIRT, BlockType.STONE, BlockType.SAND, BlockType.WOOD_PLANKS);

        @Override
        public String name() { return "multitude"; }

        @Override
        public int ticks() { return 12; }

        @Override
        public void play(int tick, Stage s) {
            if (tick == 0) {
                s.floor(42, BlockType.GRASS);
                s.send(new CheatsSetC2S(true));
                s.send(new TimeSetC2S(3_000));
                s.say("/invincible on");
                s.at(0, 0, 44, 270f);
            }
            if (tick == 4) {
                s.level().entitySpawner().setSpawnAnchorSource(List::of); // with nobody about it neither adds animals nor takes the surplus away
                for (int i = 0; i < 400; i++) s.spawn(i % 40 == 7 ? EntityType.GOBLIN : KINDS.get(i % KINDS.size()), -38 + i % 20 * 4, 0, -38 + i / 20 * 3.8);
            }
            if (tick == 8) {
                for (int i = 0; i < 200; i++) { // too far apart to become one
                    double dx = -40 + i % 20 * 4.1, dz = -40 + i / 20 * 7.9;
                    if (i % 2 == 0) s.put(new BlockDrop(s.world(), s.at(dx, 2, dz), BLOCKS.get(i / 2 % 4)));
                    else s.put(new ItemDrop(s.world(), s.at(dx, 2, dz), new ItemStack(ITEMS.get(i / 2 % 4), 1)));
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        int warm = args.length > 0 ? Integer.parseInt(args[0]) : 1200, ticks = args.length > 1 ? Integer.parseInt(args[1]) : 600;
        Path home = Files.createTempDirectory("tick-times");
        SceneRecorder.Times t = SceneRecorder.time(new Multitude(), warm, ticks, home);
        RecordScene.delete(home);
        System.out.printf(Locale.ROOT, "TICKS whole tick: median %.3f ms, 95%% %.3f ms; EntityManager.update: median %.3f ms, 95%% %.3f ms; at the end %s%n", at(t.whole(), 0.5), at(t.whole(), 0.95), at(t.entities(), 0.5), at(t.entities(), 0.95), t.kinds());
        System.exit(0);
    }

    private static double at(long[] nanos, double share) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.min(sorted.length - 1, sorted.length * share)] / 1e6;
    }
}
