package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.campfire.CampfireRegistry;
import com.stonebreak.blocks.container.ChestRegistry;
import com.stonebreak.blocks.furnace.FurnaceState;
import com.stonebreak.blocks.meatrack.MeatRackRegistry;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.packet.world.WeatherSetC2S;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import com.stonebreak.world.weather.WeatherMode;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** The scenes there are. Each looks at some systems closely; a part to be ported adds the ones it needs. */
final class Scenes {

    static final List<Scene> ALL = Stream.of(List.of(new Blocks(), new EveryBlock(0), new EveryBlock(1), new EveryBlock(2), new EveryBlock(3), new Animals(),
        new Combat(), new Waters(), new Woods(), new Farm(), new Growth(), new Snow(), new Containers()), MobScenes.ALL, BodyScenes.ALL, FightScenes.ALL, ServerScenes.ALL).flatMap(List::stream).toList();

    private Scenes() {
    }

    static Scene named(String name) {
        List<Scene> found = ALL.stream().filter(s -> s.name().equals(name)).toList();
        if (found.size() != 1) {
            throw new IllegalArgumentException(found.size() + " scenes are called '" + name + "'; there are " + ALL.stream().map(Scene::name).toList());
        }
        return found.getFirst();
    }

    /** Water, falling leaves, saplings, torches, and a player who digs, builds and throws things away. */
    private static final class Blocks implements Scene {
        @Override
        public String name() { return "blocks"; }

        @Override
        public boolean quiet() { return true; }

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
        public boolean quiet() { return true; }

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

    /** Water that falls, spreads, finds holes, meets plants and sources, makes sources of its own, and dries up again. */
    private static final class Waters implements Scene {
        @Override
        public String name() { return "waters"; }

        @Override
        public boolean quiet() { return true; }

        @Override
        public int ticks() { return 700; }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            switch (tick) {
                case 0 -> {
                    s.floor(14, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    for (int i = -3; i <= 3; i++) s.set(x + i, y, z - 4, BlockType.COBBLESTONE);
                    for (BlockType plant : List.of(BlockType.ROSE, BlockType.DANDELION, BlockType.WILDGRASS)) {
                        s.set(x - 1 + plant.getId() % 3, y, z + 2, plant);
                    }
                    s.set(x + 5, y, z + 5, BlockType.TORCH_PLACED);
                    s.set(x + 4, y - 1, z - 2, BlockType.AIR); // a hole to seek
                }
                case 5 -> s.set(x, y + 5, z, BlockType.WATER);
                case 40 -> s.set(x + 8, y, z, BlockType.WATER);
                case 90 -> {
                    // two sources with a gap between them, over ground: the gap becomes one
                    s.set(x - 8, y, z + 6, BlockType.WATER);
                    s.set(x - 6, y, z + 6, BlockType.WATER);
                }
                case 150 -> s.set(x + 2, y, z, BlockType.COBBLESTONE);
                case 200 -> s.set(x, y + 5, z, BlockType.AIR);
                case 300 -> s.set(x + 2, y, z, BlockType.AIR);
                case 330 -> s.set(x + 8, y, z, BlockType.COBBLESTONE);
                case 400 -> {
                    for (int h = 0; h < 6; h++) s.set(x - 2, y + h, z + 8, BlockType.DIRT);
                    s.set(x - 2, y + 6, z + 8, BlockType.WATER);
                }
                case 460 -> {
                    // a pool with plants in it, then let out at the bottom
                    for (int dx = 7; dx <= 11; dx++) for (int dz = 7; dz <= 11; dz++) for (int h = 0; h < 4; h++) {
                        boolean wall = dx == 7 || dx == 11 || dz == 7 || dz == 11;
                        s.set(x + dx, y + h, z + dz, wall ? BlockType.STONE : BlockType.WATER);
                    }
                    s.set(x + 9, y, z + 9, BlockType.KELP);
                    s.set(x + 9, y + 1, z + 9, BlockType.KELP);
                    s.set(x + 8, y, z + 8, BlockType.SEAWEED);
                }
                case 520 -> s.set(x + 7, y, z + 9, BlockType.AIR);
                case 560 -> s.set(x + 9, y, z + 9, BlockType.AIR);
                case 600 -> {
                    for (int dx = 8; dx <= 10; dx++) for (int dz = 8; dz <= 10; dz++) for (int h = 0; h < 4; h++) {
                        s.set(x + dx, y + h, z + dz, BlockType.AIR);
                    }
                }
                default -> { }
            }
        }
    }

    /** Trees that lose their trunks, one of them held by a second trunk, and a crown that is saved halfway. */
    private static final class Woods implements Scene {
        @Override
        public String name() { return "woods"; }

        @Override
        public boolean quiet() { return true; }

        @Override
        public int ticks() { return 500; }

        private static void tree(Stage s, int x, int z, BlockType log, BlockType leaves) {
            for (int h = 0; h < 6; h++) s.set(x, s.y0 + h, z, log);
            for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int h = 4; h <= 7; h++) {
                if ((dx != 0 || dz != 0 || h > 5) && Math.abs(dx) + Math.abs(dz) + Math.abs(h - 5) <= 4) s.set(x + dx, s.y0 + h, z + dz, leaves);
            }
        }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            switch (tick) {
                case 0 -> {
                    s.floor(14, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    tree(s, x - 7, z, BlockType.WOOD, BlockType.LEAVES);
                    tree(s, x - 2, z, BlockType.ELM_WOOD_LOG, BlockType.ELM_LEAVES);
                    tree(s, x + 7, z + 6, BlockType.PINE, BlockType.PINE_LEAVES);
                }
                case 20 -> {
                    for (int h = 0; h < 6; h++) s.set(x - 7, y + h, z, BlockType.AIR);
                    s.set(x + 1, y + 8, z + 8, BlockType.DRY_OAK_LEAVES); // in the air: nothing holds it
                }
                case 30 -> s.set(x - 2, y + 5, z, BlockType.AIR);
                case 60 -> s.set(x - 7, y + 6, z + 1, BlockType.WOOD); // some of it is held again
                case 150 -> {
                    for (int h = 0; h < 5; h++) s.set(x - 2, y + h, z, BlockType.AIR);
                    s.set(x + 7, y + 4, z + 6, BlockType.STONE);
                }
                case 300 -> {
                    for (int h = 0; h < 6; h++) s.set(x + 7, y + h, z + 6, BlockType.AIR);
                }
                default -> { }
            }
        }
    }

    /** Tilled ground near and far from water, wheat on it, and the ground trampled by blocks set over it. */
    private static final class Farm implements Scene {
        @Override
        public String name() { return "farm"; }

        @Override
        public boolean quiet() { return true; }

        @Override
        public int ticks() { return 5600; }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            switch (tick) {
                case 0 -> {
                    s.floor(12, BlockType.DIRT);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(1_000));
                    s.set(x + 3, y - 1, z, BlockType.WATER);
                    for (int i = -6; i <= 8; i++) if (i != 3) s.set(x + i, y - 1, z, BlockType.TILLED_DIRT);
                    for (int i = -6; i <= 8; i += 2) s.set(x + i, y, z, BlockType.WHEAT_CROP);
                    s.set(x + 4, y - 1, z + 2, BlockType.TILLED_DIRT);
                    s.set(x + 5, y - 1, z + 2, BlockType.TILLED_DIRT);
                }
                case 400 -> s.set(x + 5, y, z + 2, BlockType.STONE);
                case 1200 -> s.set(x + 3, y - 1, z, BlockType.DIRT); // the water is gone
                case 2400 -> s.set(x + 3, y - 1, z, BlockType.WATER);
                case 3000 -> s.set(x + 4, y - 1, z, BlockType.DIRT); // what it stood on
                case 3400 -> s.set(x + 6, y, z, BlockType.AIR);
                default -> { }
            }
        }
    }

    /** Saplings of every kind, free and hemmed in, blueberry bushes, and kelp that was cut. Long: a tree takes ten minutes. */
    private static final class Growth implements Scene {
        private static final List<BlockType> SAPLINGS = List.of(BlockType.OAK_SAPLING, BlockType.PINE_SAPLING, BlockType.ELM_SAPLING,
            BlockType.CYPRESS_SAPLING, BlockType.DRY_OAK_SAPLING);

        @Override
        public String name() { return "growth"; }

        @Override
        public boolean quiet() { return true; }

        @Override
        public int ticks() { return 12_400; }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            switch (tick) {
                case 0 -> {
                    s.floor(24, BlockType.DIRT);
                    s.send(new CheatsSetC2S(true));
                    s.say("/invincible on");
                    for (int i = 0; i < SAPLINGS.size(); i++) s.set(x - 20 + 10 * i, y, z + 14, SAPLINGS.get(i));
                    for (int i = 0; i < SAPLINGS.size(); i++) {
                        s.set(x - 20 + 10 * i, y, z - 14, SAPLINGS.get(i));
                        s.set(x - 19 + 10 * i, y + 4, z - 14, BlockType.COBBLESTONE); // in the way of the crown
                        s.set(x - 20 + 10 * i, y + 5, z - 13, BlockType.WOOD_PLANKS);
                    }
                    s.set(x + 4, y, z, BlockType.OAK_SAPLING);
                    s.set(x + 4, y + 2, z, BlockType.STONE); // no room to grow
                    for (int i = 0; i < 4; i++) s.set(x - 3 + i, y, z + 3, BlockType.BLUEBERRY_BUSH);
                    for (int h = 0; h < 9; h++) for (int dx = 6; dx <= 9; dx++) for (int dz = -2; dz <= 1; dz++) {
                        boolean wall = dx == 6 || dx == 9 || dz == -2 || dz == 1;
                        s.set(x + dx, y + h, z + dz, wall ? BlockType.STONE : BlockType.WATER);
                    }
                    s.set(x + 7, y, z, BlockType.KELP);
                }
                case 5000 -> s.set(x + 7, y + 2, z, BlockType.AIR);
                case 8000 -> s.set(x + 4, y + 2, z, BlockType.AIR);
                default -> { }
            }
        }
    }

    /** Snow that is laid, piled up and taken away, and torches and stalagmites that lose what they hold on to. */
    private static final class Snow implements Scene {
        @Override
        public String name() { return "snow"; }

        @Override
        public boolean quiet() { return true; }

        @Override
        public int ticks() { return 160; }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            switch (tick) {
                case 0 -> {
                    s.floor(10, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    for (int i = 0; i < 8; i++) s.set(x - 4 + i, y, z + 3, BlockType.SNOW);
                    s.set(x + 3, y, z - 3, BlockType.STONE);
                    s.set(x + 3, y + 1, z - 3, BlockType.TORCH_PLACED);
                    s.set(x + 2, y, z - 3, BlockType.TORCH_PLACED);
                    s.state(x + 2, y, z - 3, com.stonebreak.blocks.torch.TorchState.forPlacementNormal(-1, 0, 0).toStateString());
                }
                case 10 -> {
                    for (int i = 0; i < 8; i++) s.snow(x - 4 + i, y, z + 3, i + 1);
                }
                case 20 -> s.snow(x - 4, y, z + 3, 2);
                case 30 -> s.snow(x - 2, y, z + 3, 0);
                case 40 -> s.set(x - 1, y, z + 3, BlockType.AIR);
                case 50 -> s.set(x - 3, y, z + 3, BlockType.WATER);
                case 60 -> s.set(x + 3, y, z - 3, BlockType.AIR);
                case 80 -> s.set(x - 1, y, z + 3, BlockType.SNOW);
                default -> { }
            }
        }
    }

    /** A furnace, a campfire, chests and a meat rack: filled, worked, looked into, broken. */
    private static final class Containers implements Scene {
        @Override
        public String name() { return "containers"; }

        @Override
        public int ticks() { return 900; }

        @Override
        public void play(int tick, Stage s) {
            int x = s.x0, y = s.y0, z = s.z0;
            World w = s.world();
            CampfireRegistry fires = w.getCampfireRegistry();
            ChestRegistry chests = w.getChestRegistry();
            MeatRackRegistry racks = w.getMeatRackRegistry();
            BlockPos fire = new BlockPos(x - 2, y, z + 2);
            switch (tick) {
                case 0 -> {
                    s.floor(10, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    for (int i = 0; i < 3; i++) {
                        s.set(x + 2 + i, y, z + 2, BlockType.FURNACE);
                        w.getFurnaceRegistry().onBlockPlaced(w, x + 2 + i, y, z + 2, BlockType.FURNACE);
                    }
                    s.set(fire.x(), y, fire.z(), BlockType.CAMPFIRE);
                    fires.onBlockPlaced(w, fire.x(), y, fire.z());
                    for (int i = 0; i < 2; i++) {
                        s.set(x - 2 - i, y, z - 3, BlockType.CHEST);
                        chests.onBlockPlaced(w, x - 2 - i, y, z - 3);
                    }
                    s.set(x + 4, y, z - 3, BlockType.MEAT_RACK);
                    racks.onBlockPlaced(w, x + 4, y, z - 3);
                }
                case 10 -> {
                    FurnaceState f = w.getFurnaceRegistry().get(new BlockPos(x + 2, y, z + 2));
                    f.setIngredient(new ItemStack(BlockType.SAND, 3));
                    f.setFuel(new ItemStack(BlockType.WOOD, 2));
                    w.getFurnaceRegistry().persist(w, f.getPos());
                    f = w.getFurnaceRegistry().get(new BlockPos(x + 3, y, z + 2));
                    f.setIngredient(new ItemStack(ItemType.RAW_BEEF, 2));
                    f.setFuel(new ItemStack(ItemType.STICK, 1));
                }
                case 12 -> {
                    fires.cook(w, fire, ItemType.RAW_BEEF);
                    fires.cook(w, fire, ItemType.RAW_CHICKEN);
                }
                case 40 -> fires.cook(w, fire, ItemType.RAW_MUTTON);
                case 50 -> {
                    chests.get(new BlockPos(x - 2, y, z - 3)).getSlots().set(4, new ItemStack(ItemType.ARROW, 20));
                    chests.persist(w, new BlockPos(x - 2, y, z - 3));
                    chests.setViewing(w, new BlockPos(x - 2, y, z - 3), 1, true);
                    chests.setViewing(w, new BlockPos(x - 3, y, z - 3), 2, true);
                    chests.setViewing(w, new BlockPos(x - 3, y, z - 3), 1, true);
                }
                case 60 -> chests.stopViewingAll(w, 1);
                case 70 -> chests.setViewing(w, new BlockPos(x - 3, y, z - 3), 2, false);
                case 80 -> {
                    BlockPos at = new BlockPos(x + 4, y, z - 3);
                    racks.get(at).hang(new ItemStack(ItemType.COOKED_BEEF, 5));
                    racks.get(at).hang(new ItemStack(ItemType.BASS, 2));
                    racks.persist(w, at);
                }
                case 90 -> {
                    racks.get(new BlockPos(x + 4, y, z - 3)).takeLast();
                    racks.persist(w, new BlockPos(x + 4, y, z - 3));
                }
                case 180 -> {
                    fires.cook(w, fire, ItemType.RAW_GOOSE);
                    fires.cook(w, fire, ItemType.RAW_VULTURE);
                }
                case 200 -> w.flushCubeBlobs();
                case 220 -> s.set(fire.x(), y, fire.z(), BlockType.AIR); // the next tick finds it gone
                case 260 -> {
                    chests.onBlockBroken(w, x - 2, y, z - 3, null);
                    s.set(x - 2, y, z - 3, BlockType.AIR);
                    racks.onBlockBroken(w, x + 4, y, z - 3, null);
                    s.set(x + 4, y, z - 3, BlockType.AIR);
                }
                case 300 -> {
                    w.getFurnaceRegistry().onBlockBroken(w, x + 3, y, z + 2);
                    s.set(x + 3, y, z + 2, BlockType.AIR);
                }
                default -> { }
            }
        }
    }
}
