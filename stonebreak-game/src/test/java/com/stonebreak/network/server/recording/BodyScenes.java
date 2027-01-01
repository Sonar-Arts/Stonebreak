package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Arrow;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Bodies among blocks, in water and among each other: creatures that fall and are thrown, drops, boats, and a world put away and fetched back. */
final class BodyScenes {

    static final List<Scene> ALL = List.of(new Falls(), new Crowd(), new Drops(), new Boats(), new Reload());

    private BodyScenes() {
    }

    private static final List<EntityType> WALKERS = List.of(EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.GOBLIN);

    /** What they come down on, a strip of 3 x 3 for each. */
    private static void strips(Stage s) {
        for (int i = 0; i < 8; i++) {
            int dx = -14 + 4 * i;
            for (int dz = -1; dz <= 1; dz++) for (int w = 0; w < 3; w++) {
                switch (i) {
                    case 1 -> s.set(s.x0 + dx + w, s.y0, s.z0 + dz, BlockType.OAK_STAIRS);
                    case 2 -> {
                        s.set(s.x0 + dx + w, s.y0, s.z0 + dz, BlockType.SNOW);
                        s.world().getSnowLayerManager().setSnowLayers(s.x0 + dx + w, s.y0, s.z0 + dz, 2 + w * 2);
                    }
                    case 3 -> s.set(s.x0 + dx + w, s.y0 - 1, s.z0 + dz, BlockType.WATER);
                    case 4 -> s.set(s.x0 + dx + w, s.y0, s.z0 + dz, w == 1 ? BlockType.PALISADE : BlockType.AIR);
                    case 5 -> s.set(s.x0 + dx + w, s.y0, s.z0 + dz, w == 1 ? BlockType.CACTUS : BlockType.AIR);
                    case 6 -> s.set(s.x0 + dx + w, s.y0, s.z0 + dz, w == 1 ? BlockType.CHEST : BlockType.WOOD_PLANKS);
                    case 7 -> s.set(s.x0 + dx + w, s.y0, s.z0 + dz, w == 2 ? BlockType.LIMESTONE_STALAGMITE : BlockType.AIR);
                    default -> { }
                }
            }
        }
    }

    /** Creatures dropped onto every kind of ground, thrown against it, struck back, let fall out of the world, and put where no land is. */
    private static final class Falls implements Scene {
        private final List<LivingEntity> all = new ArrayList<>();

        @Override
        public String name() { return "falls"; }

        @Override
        public int ticks() { return 900; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    all.clear();
                    s.floor(18, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.say("/invincible on");
                    strips(s);
                    for (int i = 0; i < 5; i++) s.fill(-10 + 4 * i, 0, 8, -9 + 4 * i, i, 12, BlockType.STONE); // walls 1 to 5 high
                }
                case 2 -> {
                    for (int i = 0; i < 8; i++) for (int k = 0; k < WALKERS.size(); k++) {
                        all.add(s.spawn(WALKERS.get(k), -13 + 4 * i + 0.3 * k, 4 + 2 * k, k == 3 ? -1 : k - 1));
                    }
                }
                case 150, 190, 230, 270 -> {
                    for (int i = 0; i < all.size(); i++) {
                        LivingEntity e = all.get(i);
                        double a = i * 0.7 + tick;
                        s.done("throw " + i);
                        e.setVelocity(new Vector3f((float) Math.cos(a) * 7f, 6f + i % 4 * 2f, (float) Math.sin(a) * 7f));
                    }
                }
                case 310 -> {
                    for (int i = 0; i < 10; i++) {
                        s.done("stand " + i + " before the walls");
                        all.get(i).setPosition(s.at(-9.5 + 2 * i, all.get(i).getLegHeight(), 6.5));
                        all.get(i).setVelocity(new Vector3f(0f, 0f, 3f));
                    }
                }
                case 330, 350, 370, 390 -> {
                    for (int i = 0; i < 10; i++) {
                        s.done("push " + i);
                        all.get(i).setVelocity(new Vector3f(0f, tick == 370 ? all.get(i).getVelocity().y : 9f, 5f));
                    }
                }
                case 450 -> {
                    // over the edge of the world
                    for (int i = 12; i < 16; i++) {
                        s.done("drop " + i + " out of the world");
                        int x = s.x0 - 12 + i, z = s.z0 - 12;
                        for (int y = WorldConfiguration.MIN_Y; y < WorldConfiguration.MIN_Y + 14; y++) {
                            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) s.world().setBlockAt(x + dx, y, z + dz, BlockType.AIR);
                        }
                        all.get(i).setPosition(x + 0.5, WorldConfiguration.MIN_Y + 10, z + 0.5);
                    }
                }
                case 460 -> {
                    // where no land is, and right at its edge
                    for (int i = 16; i < 20; i++) {
                        s.done("put " + i + " at the edge");
                        all.get(i).setPosition(s.x0 + (i == 16 ? 400 : 84 + 4 * i), s.y0 + 6, s.z0);
                    }
                }
                default -> { }
            }
            if (tick > 500 && tick % 25 == 0) s.strike(200, 2f); // too far for most: refused
            if (tick > 500 && tick % 25 == 5) {
                LivingEntity near = all.get(20 + tick / 25 % 6);
                if (near.isAlive()) {
                    s.stand(near.getX() + 1.2, near.getY(), near.getZ() + 0.4, 180f);
                    s.hit(near, 1f);
                    s.send(new com.stonebreak.network.packet.entity.EntityKnockbackC2S(near.getNetworkId(), -1f, 0.3f, 8f, 5f));
                }
            }
        }
    }

    /** Two dozen in a pen for eight, a player in the middle; then the pen is flooded, and opened. */
    private static final class Crowd implements Scene {
        @Override
        public String name() { return "crowd"; }

        @Override
        public int ticks() { return 700; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(14, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.say("/invincible on");
                    s.fill(-4, 0, -4, 4, 2, 4, BlockType.STONE);
                    s.fill(-3, 0, -3, 3, 2, 3, BlockType.AIR);
                    s.at(0.5, 0, 0.5, 0f);
                }
                case 2 -> {
                    for (int i = 0; i < 24; i++) {
                        EntityType type = List.of(EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.GOOSE, EntityType.GOBLIN).get(i % 5);
                        s.spawn(type, -2.5 + i % 6, i / 6 * 1.6, -2 + i / 6 * 1.2);
                    }
                }
                case 300 -> s.fill(-3, 0, -3, 3, 1, 3, BlockType.WATER);
                case 500 -> s.fill(4, 0, -3, 4, 2, 3, BlockType.AIR);
                default -> { }
            }
            if (tick > 50 && tick < 300) s.at(0.5 + 2 * Math.cos(tick * 0.1), 0, 0.5 + 2 * Math.sin(tick * 0.1), tick);
        }
    }

    /** Drops that fall on all kinds of ground, bounce, slide, join, float, lie under a block that is set on them, are tossed, taken, and time out. */
    private static final class Drops implements Scene {
        private static final List<BlockType> BLOCKS = List.of(BlockType.DIRT, BlockType.STONE, BlockType.SAND, BlockType.WOOD_PLANKS);
        private static final List<ItemType> ITEMS = List.of(ItemType.STICK, ItemType.ARROW, ItemType.RAW_BEEF, ItemType.SWORD);

        @Override
        public String name() { return "drops"; }

        @Override
        public int ticks() { return 900; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(18, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    strips(s);
                    s.pond(8, 8, 14, 14, 3);
                    s.at(0.5, 0, -12, 90f);
                    for (ItemType item : List.of(ItemType.WHEAT_SEEDS, ItemType.BONE)) s.say("/obtain stonebreak:" + item.getName().toLowerCase().replace(' ', '_') + " 20");
                }
                case 2 -> {
                    for (int i = 0; i < 8; i++) for (int k = 0; k < 4; k++) {
                        s.put(new BlockDrop(s.world(), s.at(-13.5 + 4 * i + 0.4 * k, 2 + k, 0.5), BLOCKS.get((i + k) % 4)));
                        s.put(ItemDrop.createDropWithVelocity(s.world(), s.at(-13.5 + 4 * i, 3 + k, -0.5), new ItemStack(ITEMS.get(k), 1 + k),
                            new Vector3f(k - 1.5f, 1f + k, 0.5f * i - 2f)));
                    }
                }
                case 20 -> {
                    for (int i = 0; i < 6; i++) { // into the water
                        s.put(new BlockDrop(s.world(), s.at(9 + i, 3, 9 + i), BLOCKS.get(i % 4)));
                        s.put(new ItemDrop(s.world(), s.at(9 + i, 5, 13 - i), ITEMS.get(i % 4), 1));
                    }
                }
                case 40 -> {
                    for (int i = 0; i < 70; i++) { // more than one stack of a kind in one place
                        s.put(BlockDrop.createDropWithVelocity(s.world(), s.at(-8 + i % 5 * 0.3, 1 + i * 0.05, 10), BlockType.DIRT, new Vector3f(i % 3 - 1f, 2f, 0f)));
                    }
                }
                case 150 -> {
                    for (Entity e : s.entities().getEntitiesByType(EntityType.BLOCK_DROP)) { // a block on each that lies in the open
                        Vector3d p = e.getPosition();
                        int x = (int) Math.floor(p.x), y = (int) Math.floor(p.y), z = (int) Math.floor(p.z);
                        if (e.isOnGround() && z < s.z0 + 5 && s.world().getBlockAt(x, y, z) == BlockType.AIR) s.set(x, y, z, BlockType.STONE);
                    }
                }
                case 250 -> { // the ground goes from under them
                    s.fill(-10, -3, 8, -5, -1, 12, BlockType.AIR);
                }
                case 300, 310, 320 -> s.send(new DropItemC2S(ItemType.BONE.getId(), 3, s.seq()));
                case 330 -> s.send(new DropItemC2S(ItemType.WHEAT_SEEDS.getId(), 20, s.seq()));
                case 700 -> {
                    int i = 0;
                    for (Entity e : s.entities().getAllEntities()) {
                        if (e instanceof ItemDrop d) {
                            s.done("old drop");
                            d.setDespawnTimer(0.5f + 0.1f * i++);
                        } else if (e instanceof BlockDrop d) {
                            s.done("old drop");
                            d.setDespawnTimer(0.5f + 0.1f * i++);
                        }
                    }
                }
                default -> { }
            }
            if (tick > 350 && tick < 700) { // the player goes and takes what lies about
                double way = (tick - 350) * 0.1;
                s.at(-14 + way, 0, tick < 500 ? 2.5 : 9.5, 0f);
            }
        }
    }

    /** Dinghies on a lake: put down, boarded and rowed, a cow that bumps into one, currents, land, hits, and the end of one. */
    private static final class Boats implements Scene {
        private double bx, bz;
        private float heading;

        @Override
        public String name() { return "boats"; }

        @Override
        public int ticks() { return 900; }

        @Override
        public int players() { return 2; }

        private static Dinghy boat(Stage s) {
            for (Entity e : s.entities().getAllEntities()) if (e instanceof Dinghy d && d.isAlive()) return d;
            return null;
        }

        @Override
        public void play(int tick, Stage s) {
            Stage o = s.other();
            switch (tick) {
                case 0 -> {
                    s.floor(18, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.pond(-14, -14, 14, 14, 3);
                    s.fill(-2, -3, 10, 2, 3, 14, BlockType.STONE);
                    s.set(s.x0, s.y0 + 4, s.z0 + 10, BlockType.WATER); // runs down into the lake: a current
                    s.at(-16, 0, 0, 0f);
                    o.at(-16, 0, 2, 0f);
                    s.hold(ItemType.DINGHY, 3);
                }
                case 4 -> s.send(VehicleActionC2S.place(s.x0 - 12.5, s.y0, s.z0 + 0.5, 90f, s.seq()));
                case 8 -> s.send(VehicleActionC2S.place(s.x0 - 14.5, s.y0 + 2, s.z0 + 4.5, 0f, s.seq())); // falls in
                case 12 -> {
                    s.put(new Dinghy(s.world(), s.at(0.5, 3, 8.5), 45f)); // into the current
                    s.put(new Dinghy(s.world(), s.at(16.5, 4, 0.5), 200f)); // onto land
                }
                case 30 -> s.send(VehicleActionC2S.on(VehicleActionC2S.BOARD, boat(s).getNetworkId()));
                case 40 -> o.send(VehicleActionC2S.on(VehicleActionC2S.BOARD, boat(s).getNetworkId()));
                case 50 -> {
                    bx = boat(s).getX();
                    bz = boat(s).getZ();
                    heading = boat(s).getYaw();
                }
                case 260 -> o.send(VehicleActionC2S.on(VehicleActionC2S.DISMOUNT, 0));
                case 270 -> o.at(-16, 0, 2, 0f);
                case 280 -> {
                    LivingEntity cow = s.spawn(EntityType.COW, 10, 1, 0);
                    s.done("the cow is beside the boat");
                    cow.setPosition(boat(s).getX() + 0.5, boat(s).getY() + 0.6, boat(s).getZ() + 0.3);
                }
                case 420 -> s.send(VehicleActionC2S.on(VehicleActionC2S.DISMOUNT, 0));
                case 600 -> s.spawn(EntityType.GOBLIN, 5, 1, 5);
                case 800 -> s.fill(-14, -3, -14, -8, -1, 8, BlockType.AIR); // the lake runs out at one end
                default -> { }
            }
            Dinghy boat = boat(s);
            if (tick > 50 && tick < 420 && boat != null && boat.driverPlayerId() == s.self().playerId()) {
                boolean turning = tick % 120 > 80;
                heading += turning ? 2.5f : 0f;
                double a = Math.toRadians(heading);
                double fx = -Math.sin(a) * 0.12, fz = -Math.cos(a) * 0.12;
                if (Math.abs(bx + fx - s.x0) < 12 && Math.abs(bz + fz - s.z0) < 9) {
                    bx += fx;
                    bz += fz;
                }
                s.move(bx, boat.getY() + 0.1, bz, 0f, 0f, 0);
                if (boat.seatOfPlayer(o.self().playerId()) >= 0) o.move(bx, boat.getY() + 0.1, bz + 0.5, 90f, 0f, 0);
                s.send(new VehicleMoveC2S(boat.getNetworkId(), bx, boat.getY(), bz, heading, (byte) (turning ? 2 : 2), (byte) (turning ? -2 : 2)));
            }
            if (tick > 450 && tick < 600 && tick % 12 == 0 && boat != null) {
                o.move(boat.getX() + 1, boat.getY() + 0.5, boat.getZ() + 1, 200f, 0f, PlayerStateFlags.SWIMMING);
                o.send(VehicleActionC2S.on(VehicleActionC2S.HIT, boat.getNetworkId()));
            }
        }
    }

    /** One of everything that is kept goes to the disk with its land, and comes back; what is not kept stays away. */
    private static final class Reload implements Scene {
        @Override
        public String name() { return "reload"; }

        @Override
        public int ticks() { return 400; }

        @Override
        public void play(int tick, Stage s) {
            int ox = (s.x0 >> 5 << 5) + 16 - s.x0, oz = (s.z0 >> 5 << 5) + 16 - s.z0;
            switch (tick) {
                case 0 -> {
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.fill(ox - 15, 0, oz - 15, ox + 15, 5, oz + 15, BlockType.AIR);
                    s.fill(ox - 15, -1, oz - 15, ox + 15, -1, oz + 15, BlockType.GRASS);
                    s.fill(ox - 13, 0, oz - 13, ox + 13, 2, oz - 13, BlockType.STONE);
                    s.fill(ox - 13, 0, oz + 13, ox + 13, 2, oz + 13, BlockType.STONE);
                    s.fill(ox - 13, 0, oz - 13, ox - 13, 2, oz + 13, BlockType.STONE);
                    s.fill(ox + 13, 0, oz - 13, ox + 13, 2, oz + 13, BlockType.STONE);
                    s.at(ox + 0.5, 0, oz + 0.5, 0f);
                }
                case 2 -> {
                    int i = 0;
                    for (EntityType type : List.of(EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.GOOSE, EntityType.GOBLIN,
                            EntityType.DIRE_VULTURE_CHICK, EntityType.BASS, EntityType.COW, EntityType.SHEEP)) {
                        LivingEntity e = s.spawn(type, ox - 9 + 2 * i, 0.7, oz - 5);
                        if (++i == 8) e.setHealth(3f);
                        if (i == 9) ((com.stonebreak.mobs.sheep.Sheep) e).shear();
                        if (i == 2) e.setScriptData("a word for the scripts");
                    }
                    s.put(new ItemDrop(s.world(), s.at(ox - 5, 1, oz + 6), ItemType.ARROW, 7));
                    s.put(new ItemDrop(s.world(), s.at(ox + 5, 1, oz + 6), new ItemStack(ItemType.WOODEN_BUCKET, 1)));
                    s.put(new BlockDrop(s.world(), s.at(ox, 1, oz + 9), BlockType.COBBLESTONE));
                    s.put(new Dinghy(s.world(), s.at(ox + 8, 1, oz + 5), 30f));
                    s.put(new Arrow(s.world(), s.at(ox - 8, 1, oz + 5), new Vector3f(4f, 1f, 0f)));
                }
                case 60 -> {
                    LivingEntity cow = s.first(EntityType.COW);
                    for (Entity e : s.entities().getEntitiesByType(EntityType.DINGHY)) cow.setPosition(e.getPosition().add(0.3, 0.6, 0.2)); // a passenger
                    s.done("the cow is beside the boat");
                }
                case 100, 250 -> s.restart();
                default -> { }
            }
        }
    }
}
