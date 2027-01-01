package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.GoblinLoadout.Headwear;
import com.stonebreak.mobs.goblin.camp.GoblinCamp;
import com.stonebreak.network.packet.entity.EntityShearC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.player.PlayerLifeC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.packet.world.WeatherSetC2S;
import com.stonebreak.world.weather.WeatherMode;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/** Every kind of creature left to live: what it does on its own, and what it does about a player. */
final class MobScenes {

    static final List<Scene> ALL = List.of(new Herds(), new Geese(), new Camp(), new Rivals(), new Haunting(), new Hunt(), new Snatched(), new Shoal());

    private MobScenes() {
    }

    /** Cows, sheep and chickens over steps, stairs, snow and a pond; one is shorn, one hit; rain, then night. */
    private static final class Herds implements Scene {
        @Override
        public String name() { return "herds"; }

        @Override
        public int ticks() { return 1500; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(18, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(8_000));
                    s.pond(-14, -14, -8, -8, 3);
                    s.fill(6, 0, -12, 12, 0, -6, BlockType.GRASS);
                    s.fill(8, 1, -11, 12, 1, -7, BlockType.STONE);
                    s.fill(5, 0, -11, 5, 0, -7, BlockType.OAK_STAIRS);
                    for (int dx = -12; dx <= -4; dx++) for (int dz = 5; dz <= 12; dz++) {
                        s.set(s.x0 + dx, s.y0, s.z0 + dz, BlockType.SNOW);
                        s.world().getSnowLayerManager().setSnowLayers(s.x0 + dx, s.y0, s.z0 + dz, 1 + Math.floorMod(dx * 3 + dz, 8));
                    }
                }
                case 2 -> {
                    for (int i = 0; i < 2; i++) {
                        s.spawn(EntityType.COW, 7 + 2 * i, 1, -9);
                        s.spawn(EntityType.SHEEP, 3 + i, 0, -9 + i);
                        s.spawn(EntityType.CHICKEN, 10 + i, 2, -9);
                        s.spawn(EntityType.COW, -8 + 2 * i, 1, 8);
                        s.spawn(EntityType.SHEEP, -10 + i, 1, 10);
                        s.spawn(EntityType.CHICKEN, -6 + i, 1, 9);
                        s.spawn(EntityType.COW, -7, 0, -10 - 2 * i);
                        s.spawn(EntityType.SHEEP, -11 + i, -1, -11);
                        s.spawn(EntityType.CHICKEN, -12 + i, -2, -12);
                    }
                }
                case 290 -> s.hold(ItemType.SHEARS, 1);
                case 300, 302, 320, 340 -> {
                    Entity sheep = s.first(EntityType.SHEEP);
                    s.stand(sheep.getX() + 1.5, s.y0, sheep.getZ(), 180f);
                    s.send(new EntityShearC2S(sheep.getNetworkId()));
                }
                case 400 -> s.hold(ItemType.SWORD, 1);
                case 410, 440 -> {
                    LivingEntity cow = s.first(EntityType.COW);
                    s.stand(cow.getX() + 1.5, s.y0, cow.getZ(), 180f);
                    s.hit(cow, 3f);
                }
                case 600 -> s.send(new WeatherSetC2S(WeatherMode.RAIN, true));
                case 1000 -> s.send(new WeatherSetC2S(WeatherMode.CLEAR, true));
                case 1010 -> s.send(new TimeSetC2S(18_000));
                default -> { }
            }
            if (tick > 30 && tick < 280 || tick > 450) {
                double a = tick * 0.02;
                s.at(0.5 + 6 * Math.cos(a), 0, 0.5 + 6 * Math.sin(a), (float) Math.toDegrees(a) + 90f);
            }
        }
    }

    /** A flock by a lake, run at again and again: it takes off, flies, comes down on water and on land. */
    private static final class Geese implements Scene {
        private int roof = -1;

        private static boolean low(Stage s, Entity goose) {
            return ((LivingEntity) goose).getAI().getCurrentState() == MobBehaviorState.FLYING && goose.getY() > s.y0 + 2 && goose.getY() < s.y0 + 7
                && Math.hypot(goose.getX() - s.x0 - 10, goose.getZ() - s.z0) < 11;
        }

        @Override
        public String name() { return "geese"; }

        @Override
        public int ticks() { return 3000; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    roof = -1;
                    s.floor(22, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.pond(-16, -12, -2, 12, 2);
                    s.at(6, 0, 0, 0f);
                }
                case 4 -> s.say("/spawn goose 7");
                case 6 -> s.at(-12, -1, 0, 0f);
                case 8 -> s.say("/spawn goose 2"); // on the water
                case 10 -> s.at(20, 0, 20, 0f);
                case 1000 -> s.at(6, 0, 0, 0f);
                case 1002 -> {
                    s.fill(1, 0, -9, 19, 2, 9, BlockType.ICE); // a yard they can only leave by air
                    s.fill(2, 0, -8, 18, 2, 8, BlockType.AIR);
                    for (int i = 0; i < 6; i++) s.spawn(EntityType.GOOSE, 6 + i, 0, i % 3 * 2);
                }
                case 1004 -> s.at(20, 0, 20, 0f);
                case 2600 -> s.send(new TimeSetC2S(18_000));
                default -> { }
            }
            if (tick > 1300 && roof < 0 && s.entities().getEntitiesByType(EntityType.GOOSE).stream().anyMatch(g -> low(s, g))) {
                roof = tick; // one is just leaving the ground: it finds no way out and has to come down again
                s.fill(1, 9, -9, 19, 9, 9, BlockType.ICE);
                for (int[] w : new int[][] {{1, -9, 19, -9}, {1, 9, 19, 9}, {1, -9, 1, 9}, {19, -9, 19, 9}}) s.fill(w[0], 3, w[1], w[2], 8, w[3], BlockType.ICE);
            }
            if (tick > 300 && tick % 600 > 300 && tick % 600 < 420) {
                LivingEntity goose = s.first(EntityType.GOOSE);
                if (goose == null) return;
                double dx = goose.getX() - s.x(), dz = goose.getZ() - s.z(), d = Math.max(0.1, Math.hypot(dx, dz));
                double step = Math.min(0.3, d);
                s.move(s.x() + dx / d * step, s.y0, s.z() + dz / d * step, (float) Math.toDegrees(Math.atan2(dz, dx)), 0f,
                    PlayerStateFlags.ON_GROUND | PlayerStateFlags.SPRINTING);
            }
        }
    }

    /** Goblins and some cattle on the land as it is, nobody near: they look for a place, dig in, light a fire, hunt, cook, eat. */
    private static final class Camp implements Scene {
        @Override
        public String name() { return "camp"; }

        @Override
        public int ticks() { return 9000; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(9_000));
                    s.say("/invincible on");
                }
                case 2 -> s.say("/spawn goblin 4");
                case 4 -> {
                    for (int i = 0; i < 4; i++) {
                        s.spawn(EntityType.COW, 14 + 2 * i, s.ground(s.x0 + 14 + 2 * i, s.z0 + 12) - s.y0 + 1, 12);
                        s.spawn(EntityType.SHEEP, -14 - 2 * i, s.ground(s.x0 - 14 - 2 * i, s.z0 - 12) - s.y0 + 1, -12);
                    }
                }
                case 6 -> s.move(s.x0 + 60, s.y0 + 40, s.z0 + 60, 225f, -30f, PlayerStateFlags.FLYING);
                case 10 -> s.say("/goblins on");
                case 5000 -> s.say("/goblins grow 2");
                default -> { }
            }
            if (tick == 5200) {
                Vector3d by = s.first(EntityType.GOBLIN).getPosition();
                for (int i = 0; i < 3; i++) s.spawn(EntityType.CHICKEN, by.x - s.x0 + 2 + i, by.y - s.y0 + 1, by.z - s.z0 + 2);
            }
            if (tick == 3500) {
                for (GoblinCamp camp : s.world().goblinCamps().camps()) {
                    s.done("supper for a camp");
                    camp.stash().add(new ItemStack(ItemType.COOKED_BEEF, 3));
                }
                for (Entity e : s.entities().getEntitiesByType(EntityType.GOBLIN)) ((Goblin) e).pack().ledger().tick(600f, 2); // and they are hungry
            }
            if (tick == 3000 || tick == 6000) { // somebody lost his meat near their fire
                for (GoblinCamp camp : s.world().goblinCamps().camps()) {
                    for (int i = 0; i < 3; i++) {
                        s.put(new ItemDrop(s.world(), camp.fireCenter(new Vector3d()).add(1.5 + i, 0.5, 1.5 - i), new ItemStack(ItemType.RAW_BEEF, 2)));
                    }
                }
            }
        }
    }

    /** Two bands that do not know each other, with daggers, hammers and bows, and cattle between them. */
    private static final class Rivals implements Scene {
        @Override
        public String name() { return "rivals"; }

        @Override
        public int ticks() { return 900; }

        private static void band(Stage s, double dx, MobWeapon... weapons) {
            List<Entity> band = new ArrayList<>();
            for (int i = 0; i < weapons.length; i++) {
                band.add(s.put(new Goblin(s.world(), s.at(dx, 0, -2 + 2 * i), new GoblinLoadout(weapons[i], Headwear.NONE, null, false))));
            }
            band.get(0).onSpawnedWithGroup(band);
        }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(16, BlockType.GRASS);
                    s.fill(0, 0, -2, 0, 0, 2, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(18_000));
                }
                case 2 -> s.move(s.x0 + 55, s.y0 + 30, s.z0 + 55, 225f, -30f, PlayerStateFlags.FLYING);
                case 4 -> {
                    band(s, -5, MobWeapon.DAGGER, MobWeapon.BOW, MobWeapon.PATTY_SMACKER);
                    band(s, 5, MobWeapon.DAGGER, MobWeapon.BOW, MobWeapon.PATTY_SMACKER);
                    s.spawn(EntityType.COW, 3, 0, 10);
                    s.spawn(EntityType.CHICKEN, -3, 0, -10);
                }
                case 600 -> s.at(0, 0, 12, 270f); // now there is a player to fight
                default -> { }
            }
        }
    }

    /** Night in the Shade with somebody in it: watched, looked at, followed, hit, and then the sun comes up. */
    private static final class Haunting implements Scene {
        @Override
        public String name() { return "haunting"; }

        @Override
        public int ticks() { return 3900; }

        @Override
        public Place place() { return new Place(27, 36, 164); } // the Shade

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(18_500));
                    s.say("/invincible on");
                    s.hold(ItemType.SWORD, 1);
                }
                case 20 -> {
                    for (int[] d : new int[][] {{16, 4}, {-14, -12}}) {
                        s.spawn(EntityType.VESTIGE, d[0], s.ground(s.x0 + d[0], s.z0 + d[1]) - s.y0, d[1]);
                    }
                }
                case 3300 -> s.send(new TimeSetC2S(24_000 + 500));
                default -> { }
            }
            if (tick == 2700) s.spawn(EntityType.VESTIGE, 20, s.ground(s.x0 + 20, s.z0) - s.y0, 0); // it lives to see the morning
            LivingEntity one = s.first(EntityType.VESTIGE);
            if (one == null || tick < 40 || tick > 2700) return;
            if (tick % 600 < 250) { // walks on without a look back
                double a = tick * 0.01;
                int nx = (int) Math.floor(s.x0 + 8 * Math.cos(a)), nz = (int) Math.floor(s.z0 + 8 * Math.sin(a));
                s.stand(s.x0 + 8 * Math.cos(a), s.ground(nx, nz), s.z0 + 8 * Math.sin(a), (float) Math.toDegrees(a) + 90f);
            } else if (tick % 600 < 400) {
                s.face(one);
            } else if (tick % 60 == 0 && one.getPosition().distance(s.x(), s.y(), s.z()) < 4) {
                s.hit(one, 1f);
            } else if (tick % 600 == 450) { // goes right up to it
                s.stand(one.getX() + 1.5, one.getY(), one.getZ(), 180f);
            }
        }
    }

    /** An afternoon with a dire vulture over sheep and a cow, and its chick on a nest with a hen in reach. */
    private static final class Hunt implements Scene {
        @Override
        public String name() { return "hunt"; }

        @Override
        public int ticks() { return 2400; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(22, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(6_500));
                    s.fill(-2, 0, -14, 2, 2, -10, BlockType.STONE);
                    s.fill(-1, 3, -13, 1, 3, -11, BlockType.VULTURE_NEST);
                }
                case 2 -> s.move(s.x0 + 60, s.y0 - 20, s.z0 + 60, 225f, 0f, PlayerStateFlags.ON_GROUND);
                case 4 -> {
                    s.spawn(EntityType.DIRE_VULTURE, 8, 6, -12);
                    s.spawn(EntityType.DIRE_VULTURE_CHICK, 0.5, 4, -11.5);
                    s.spawn(EntityType.CHICKEN, 1.5, 4, -11.5);
                    s.spawn(EntityType.SHEEP, 6, 0, 8);
                    s.spawn(EntityType.SHEEP, -6, 0, 10);
                    s.spawn(EntityType.COW, 0, 0, 14);
                }
                default -> { }
            }
        }
    }

    /** A dire vulture with nothing to take but the player, who is carried off, shoots back, and hurts the chick. */
    private static final class Snatched implements Scene {
        @Override
        public String name() { return "snatched"; }

        @Override
        public int ticks() { return 2400; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(22, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(6_500));
                    s.fill(-2, 0, -14, 2, 0, -10, BlockType.VULTURE_NEST);
                    s.hold(ItemType.BOW, 1);
                    s.say("/obtain stonebreak:arrow 40");
                }
                case 2 -> {
                    s.spawn(EntityType.DIRE_VULTURE, 6, 8, -12);
                    s.spawn(EntityType.DIRE_VULTURE_CHICK, 0.5, 1, -11.5);
                }
                case 4 -> s.at(0, 0, 12, 270f);
                default -> { }
            }
            if (s.self().isDead()) s.send(new PlayerLifeC2S(false, s.x(), s.y(), s.z()));
            if (s.self().captor() != null) { // the bird says where it is
                if (tick > 900 && tick % 20 == 0) s.hit((LivingEntity) s.self().captor(), 2f); // refused: held fast
                return;
            }
            if (tick == 1400 || tick == 1900) {
                s.done("an arrow in the bird");
                s.first(EntityType.DIRE_VULTURE).damage(4f, LivingEntity.DamageSource.ARROW);
            }
            LivingEntity bird = s.first(EntityType.DIRE_VULTURE), chick = s.first(EntityType.DIRE_VULTURE_CHICK);
            if (tick > 4 && tick < 1200 && tick % 4 == 0) s.stand(s.self().x(), s.ground((int) Math.floor(s.self().x()), (int) Math.floor(s.self().z())), s.self().z(), tick);
            if (tick >= 1200 && tick % 40 == 0 && bird != null) {
                s.face(bird);
                s.launch(ProjectileSpawnC2S.KIND_ARROW, 45f);
            }
            if (tick == 1210) s.at(0.5, 1, -10.2, 270f); // at the nest's edge
            if (tick > 1210 && tick % 30 == 0 && chick != null) s.hit(chick, 2f);
        }
    }

    /** Bass in a deep basin: together, scattered by a swimmer and by an arrow, and left dry. */
    private static final class Shoal implements Scene {
        @Override
        public String name() { return "shoal"; }

        @Override
        public int ticks() { return 1300; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(14, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(9_000));
                    s.pond(-9, -9, 9, 9, 6);
                    s.fill(-2, -6, -2, 2, -3, -2, BlockType.STONE); // something to swim around
                    s.hold(ItemType.BOW, 1);
                    s.say("/obtain stonebreak:arrow 20");
                }
                case 2 -> s.move(s.x0 + 2, s.y0 - 4, s.z0 + 2, 45f, 0f, PlayerStateFlags.SWIMMING);
                case 4 -> s.say("/spawn bass 8");
                case 6 -> s.at(12, 0, 12, 225f);
                case 900 -> s.fill(-9, -4, -9, 9, -1, 9, BlockType.AIR);
                case 1000 -> s.fill(-9, -6, -9, 9, -5, 9, BlockType.AIR);
                default -> { }
            }
            if (tick > 300 && tick < 500) {
                double a = tick * 0.05;
                s.move(s.x0 + 5 * Math.cos(a), s.y0 - 3, s.z0 + 5 * Math.sin(a), (float) Math.toDegrees(a) + 90f, 0f,
                    PlayerStateFlags.SWIMMING | PlayerStateFlags.PARTIALLY_IN_WATER | (tick % 100 < 50 ? PlayerStateFlags.SPRINTING : 0));
            }
            if (tick == 520) s.at(10.5, 0, 0, 180f);
            LivingEntity bass = s.first(EntityType.BASS);
            if (tick > 520 && tick < 900 && tick % 40 == 0 && bass != null) {
                s.face(bass);
                s.launch(ProjectileSpawnC2S.KIND_ARROW, 40f);
            }
        }
    }
}
