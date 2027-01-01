package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.packet.world.WeatherSetC2S;
import com.stonebreak.world.weather.WeatherMode;

import java.util.ArrayList;
import java.util.List;

/** The scenes there are. Each looks at some systems closely; a part to be ported adds the ones it needs. */
final class Scenes {

    static final List<Scene> ALL = List.of(new Blocks(), new EveryBlock(0), new EveryBlock(1), new EveryBlock(2), new EveryBlock(3), new Animals(), new Combat());

    private Scenes() {
    }

    static Scene named(String name) {
        return ALL.stream().filter(s -> s.name().equals(name)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("no scene '" + name + "'; there are "
                + ALL.stream().map(Scene::name).toList()));
    }

    /** Water, falling leaves, saplings, torches, and a player who digs, builds and throws things away. */
    private static final class Blocks implements Scene {
        @Override
        public String name() { return "blocks"; }

        @Override
        public int ticks() { return 400; }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            switch (tick) {
                case 0 -> {
                    s.floor(10, BlockType.DIRT);
                    s.send(new CheatsSetC2S(true));
                }
                case 5 -> {
                    s.say("/obtain stonebreak:cobblestone 32");
                    s.say("/obtain stonebreak:torch 8");
                    s.set(x + 6, y + 3, z, BlockType.WATER);
                }
                case 10 -> {
                    for (int h = 0; h < 5; h++) s.set(x - 6, y + h, z, BlockType.WOOD);
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int h = 4; h <= 6; h++) {
                                if (dx != 0 || dz != 0 || h > 4) s.set(x - 6 + dx, y + h, z + dz, BlockType.LEAVES);
                            }
                        }
                    }
                }
                case 15 -> {
                    for (int i = -4; i <= 4; i += 2) s.set(x + i, y, z + 8, BlockType.OAK_SAPLING);
                }
                case 40 -> {
                    for (int h = 0; h < 5; h++) s.set(x - 6, y + h, z, BlockType.AIR);
                }
                case 60 -> s.startBreak(x + 1, y - 1, z + 1);
                case 100 -> s.finishBreak(x + 1, y - 1, z + 1);
                case 110 -> s.place(x + 2, y, z + 2, BlockType.COBBLESTONE);
                case 111 -> s.place(x + 2, y + 1, z + 2, BlockType.COBBLESTONE);
                case 120 -> s.startBreak(x + 2, y, z + 2);
                case 300 -> s.finishBreak(x + 2, y, z + 2);
                case 200 -> s.set(x + 6, y + 3, z, BlockType.AIR);
                case 250 -> s.send(new WeatherSetC2S(WeatherMode.STORM, true));
                default -> { }
            }
        }
    }

    /**
     * One block after another, set before a player who breaks it with one tool or another: states, shapes, break times, drops, stacks. In four
     * parts, because a scene has to end before the wild bushes ripen: their timers start in the order the land loads, which no two runs share.
     */
    private static final class EveryBlock implements Scene {
        private static final int FIRST = 20, MOST = 90, PARTS = 4;
        /** The block whose turn it is, and since how many ticks, by tick. */
        private final List<int[]> turns = new ArrayList<>();

        private final int part;

        EveryBlock(int part) {
            this.part = part;
            BlockType[] all = BlockType.values();
            for (int i = part; i < all.length; i += PARTS) {
                BlockType b = all[i];
                // As long as it takes by hand. A break is not given up: the server would hold back the next ones until it is due.
                int ticks = b == BlockType.AIR || !b.isBreakable() ? 0 : (int) Math.ceil(Math.max(0, b.getHardness()) * 20) + 3;
                int wait = ticks > MOST ? 2 : ticks;
                for (int t = 0; t < wait + 4; t++) turns.add(new int[]{i, t, ticks});
            }
        }

        @Override
        public String name() { return "every_block_" + (part + 1); }

        @Override
        public int ticks() { return FIRST + turns.size() + 20; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(8, BlockType.DIRT);
                    s.send(new CheatsSetC2S(true));
                }
                case 2 -> {
                    for (String item : List.of("wooden_pickaxe", "wooden_axe", "stone_pickaxe", "sword", "wooden_bucket")) s.say("/obtain stonebreak:" + item + " 1");
                    s.say("/obtain stonebreak:cobblestone 70");
                }
                default -> { }
            }
            if (tick < FIRST || tick - FIRST >= turns.size()) return;
            int[] turn = turns.get(tick - FIRST);
            int x = s.x0 + 2, z = s.z0;
            if (turn[1] == 0) {
                s.set(x, s.y0, z, BlockType.values()[turn[0]]);
                s.send(new HotbarSelectC2S(turn[0] / PARTS % 6));
            }
            if (turn[1] == 1) s.startBreak(x, s.y0, z);
            if (turn[1] == turn[2]) s.finishBreak(x, s.y0, z);
        }
    }

    /** Animals, geese and a band of goblins in the evening, around a player who walks in circles. */
    private static final class Animals implements Scene {
        @Override
        public String name() { return "animals"; }

        @Override
        public int ticks() { return 600; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(12, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.say("/invincible on");
                }
                case 2 -> s.say("/spawn cow 4");
                case 4 -> s.say("/spawn sheep 3");
                case 6 -> s.say("/spawn chicken 4");
                case 8 -> s.say("/spawn goose 4");
                case 250 -> s.send(new TimeSetC2S(18_000));
                case 260 -> s.say("/spawn goblin 3");
                default -> { }
            }
            if (tick > 20) {
                double a = tick * 0.03;
                s.stand(s.x0 + 0.5 + 5 * Math.cos(a), s.y0, s.z0 + 0.5 + 5 * Math.sin(a), (float) Math.toDegrees(a) + 90f);
            }
        }
    }

    /** Swords and arrows against goblins and cows, until somebody is dead. */
    private static final class Combat implements Scene {
        @Override
        public String name() { return "combat"; }

        @Override
        public int ticks() { return 400; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(12, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(18_000));
                }
                case 2 -> {
                    s.say("/obtain stonebreak:sword 1");
                    s.say("/obtain stonebreak:bow 1");
                    s.say("/obtain stonebreak:arrow 32");
                    s.say("/spawn goblin 3");
                }
                case 4 -> s.say("/spawn cow 3");
                default -> { }
            }
            if (tick > 5 && tick % 2 == 0) {
                double a = tick * 0.02;
                s.stand(s.x0 + 0.5 + 3 * Math.cos(a), s.y0, s.z0 + 0.5 + 3 * Math.sin(a), tick % 360);
            }
            if (tick > 60 && tick % 100 == 0) s.send(new HotbarSelectC2S(tick / 100 % 2));
            if (tick > 30 && tick % 12 == 0) s.strike(4.0, 6f);
            if (tick > 30 && tick % 30 == 0) {
                double yaw = Math.toRadians(s.yaw());
                s.send(new ProjectileSpawnC2S(ProjectileSpawnC2S.KIND_ARROW, s.x(), s.y() + 1.6, s.z(),
                    (float) Math.cos(yaw) * 30f, 2f, (float) Math.sin(yaw) * 30f, new float[0], 0));
            }
        }
    }
}
