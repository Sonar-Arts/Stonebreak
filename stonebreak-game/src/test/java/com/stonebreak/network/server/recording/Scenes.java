package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.packet.world.WeatherSetC2S;
import com.stonebreak.world.weather.WeatherMode;

import java.util.List;

/** The scenes there are. Each looks at some systems closely; a part to be ported adds the ones it needs. */
final class Scenes {

    static final List<Scene> ALL = List.of(new Blocks(), new Animals(), new Combat());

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
