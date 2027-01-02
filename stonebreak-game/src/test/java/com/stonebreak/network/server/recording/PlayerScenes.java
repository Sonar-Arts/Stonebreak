package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.palisade.PalisadeState;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.FishingBobber;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.network.packet.entity.DecoyCastC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.EntityKnockbackC2S;
import com.stonebreak.network.packet.entity.EntityShearC2S;
import com.stonebreak.network.packet.entity.EntityStatusEffectC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.entity.RuneCastC2S;
import com.stonebreak.network.packet.entity.RuneHoldC2S;
import com.stonebreak.network.packet.player.ConsumeHeldC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.CraftC2S;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.FishingRodC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.PlayerDamageC2S;
import com.stonebreak.network.packet.player.PlayerLifeC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.vehicles.Dinghy;

import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.List;

/** What befalls players: falls, thorns, death, each other's swords and arrows, and where they sit, fish and sleep. */
final class PlayerScenes {

    static final List<Scene> ALL = List.of(new Hurts(), new Deaths(), new Blades(), new Shots(), new Seats(), new Lines(), new Beds(), new Powers());

    private PlayerScenes() {
    }

    private static final int GROUND = PlayerStateFlags.ON_GROUND, AIR = PlayerStateFlags.AIRBORNE;

    private static void live(Stage who, boolean dead) {
        who.send(new PlayerLifeC2S(dead, who.x(), who.y(), who.z()));
    }

    private static void swing(Stage by, Stage at, float damage, boolean crit) {
        by.send(new PlayerDamageC2S(at.self().playerId(), damage, (byte) DamageSource.PLAYER.ordinal(), (byte) 0, HitKind.MELEE.wireId(), crit));
    }

    /** Falls from all heights and onto and through what softens them, cactus and spiked walls, fire, blows that are dodged, and food after each. */
    private static final class Hurts extends Steps {

        private static final boolean HOST = false, GUEST = true;

        Hurts() { super("hurts", 2); }

        /** Up in steps no one takes for a teleport, and down again onto what {@code landing} says. */
        private void fall(boolean who, double dx, double dz, int height, int landing) {
            for (int h = 0; h < height; h += 6) go(who, dx, h, dz, AIR);
            for (int h = height; h > 0; h -= 6) go(who, dx, h, dz, AIR);
            go(who, dx, 0, dz, landing);
            pause(1);
        }

        private void go(boolean who, double dx, double h, double dz, int flags) {
            step(() -> stage(who).move(x + dx, y + h, z + dz, 90f, 0f, flags));
        }

        private Stage stage(boolean guest) { return guest ? o : s; }

        private void heal(boolean who) {
            step(() -> stage(who).hold(ItemType.COOKED_BEEF, 9));
            during(3, i -> stage(who).send(new ConsumeHeldC2S(ItemType.COOKED_BEEF.getId(), stage(who).seq())));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                s.set(x + 4, y, z + 4, BlockType.CACTUS);
                s.set(x - 4, y, z + 4, BlockType.PALISADE);
                s.state(x - 4, y, z + 4, new PalisadeState(com.openmason.engine.model.Facing.SOUTH).toStateString());
                s.pond(-8, -8, -6, -6, 2);
            });
            pause(50); // whoever arrives is safe for a moment
            for (int height : new int[] {3, 4, 5, 9, 20}) fall(HOST, 0.5, 0.5, height, GROUND);
            heal(HOST);
            fall(GUEST, 1.5, 0.5, 12, GROUND);
            fall(GUEST, 1.5, 0.5, 12, PlayerStateFlags.FLYING);
            go(GUEST, 1.5, 0, 0.5, GROUND);
            fall(GUEST, -6.5, -6.5, 12, PlayerStateFlags.SWIMMING);
            fall(GUEST, 1.5, 0.5, 12, AIR | PlayerStateFlags.PARTIALLY_IN_WATER);
            go(GUEST, 1.5, 0, 0.5, GROUND);
            go(GUEST, 1.5, 30, 0.5, AIR); // too far at once to be a fall
            go(GUEST, 1.5, 24, 0.5, AIR);
            go(GUEST, 1.5, 0, 0.5, GROUND);
            // thorns: beside them, in flight, and away
            step(() -> s.at(3.69, 0, 4.5, 0f));
            pause(35);
            step(() -> s.move(x + 3.69, y, z + 4.5, 0f, 0f, PlayerStateFlags.FLYING));
            pause(15);
            step(() -> s.at(0.5, 0, 0.5, 0f), () -> o.at(-3.5, 0, 5.3, 0f));
            pause(35);
            step(() -> o.at(-3.5, 0, 3.6, 0f)); // behind it
            pause(15);
            step(() -> o.say("/invincible on"), () -> o.at(-3.5, 0, 5.3, 0f));
            pause(15);
            step(() -> o.say("/invincible off"), () -> o.at(1.5, 0, 0.5, 0f));
            heal(GUEST);
            // blows, with and without a dodge, and a dodge too soon after another
            step(() -> s.bite(s.at(3, 0, 0), 2f, 3f), () -> s.move(s.x(), s.y(), s.z(), 0f, 0f, GROUND | PlayerStateFlags.DODGING),
                () -> s.bite(s.at(3, 0, 0), 2f, 3f), () -> s.bite(s.at(3, 0, 0), 2f, 0f), () -> s.move(s.x(), s.y(), s.z(), 0f, 0f, GROUND));
            pause(10);
            step(() -> s.move(s.x(), s.y(), s.z(), 0f, 0f, GROUND | PlayerStateFlags.DODGING), () -> s.bite(s.at(3, 0, 0), 2f, 3f),
                () -> s.bite(s.at(0.5, 0, 0.5), 2f, 3f), () -> s.bite(s.at(3, 0, 0), 0f, 3f));
            // fire, from two sides at once; out of it by dying below
            step(() -> s.burn(2f, 2f), () -> s.burn(1f, 3f));
            pause(50);
            step(() -> o.say("/invincible on"), () -> o.burn(1f, 2f));
            pause(25);
            step(() -> s.burn(20f, 1f));
            // more than a fall can take
            fall(HOST, 0.5, 0.5, 72, GROUND);
            pause(10);
            step(() -> live(s, false));
            pause(60);
        }
    }

    /** Lives given up and lost, what falls out, what the dead still do, and coming back. */
    private static final class Deaths extends Steps {

        Deaths() { super("deaths", 2); }

        private void click(byte action, byte region, int slot) {
            o.send(new ContainerActionC2S(0, 0, 0, ContainerActionC2S.ContainerKind.INVENTORY, region, (byte) slot, action, (short) 0, false));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                s.set(x + 3, y, z + 2, BlockType.OAK_DOOR);
                bag(o, some(ItemType.SWORD, 1), some(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER), some(BlockType.DIRT, 40), some(ItemType.TINKERING_TOOLS, 1));
            });
            step(() -> click(ContainerActionC2S.Action.QUICK_MOVE, ContainerActionC2S.Region.PLAYER_HOTBAR, 3),
                () -> click(ContainerActionC2S.Action.SPLIT_HALF, ContainerActionC2S.Region.PLAYER_HOTBAR, 2),
                () -> live(o, false), () -> live(o, true), () -> live(o, true)); // alive already; then dead, and once is enough
            // the dead one acts as if nothing had been
            step(() -> o.slot(0, some(BlockType.DIRT, 5)), () -> o.place(x + 1, y, z + 2, BlockType.DIRT),
                () -> o.send(new DropItemC2S(BlockType.DIRT.getId(), 1, o.seq())), () -> o.send(new BlockToggleC2S(x + 3, y, z + 2, o.seq())),
                () -> click(ContainerActionC2S.Action.TAKE_ALL, ContainerActionC2S.Region.PLAYER_HOTBAR, 0),
                () -> click(ContainerActionC2S.Action.DEPOSIT_CARRIED, ContainerActionC2S.Region.PLAYER_HOTBAR, 0), () -> o.slot(0, some(ItemType.BANANA, 2)),
                () -> o.send(new ConsumeHeldC2S(ItemType.BANANA.getId(), o.seq())), () -> o.at(2, 0, 2, 0f), () -> o.say("a voice"),
                () -> swing(o, s, 2f, false), () -> s.bite(s.at(2, 0, 0), 2f, 0f), () -> o.send(new HotbarSelectC2S(2)),
                () -> o.hold(ItemType.BOW, 1), () -> o.launch(ProjectileSpawnC2S.KIND_ARROW, 20f));
            pause(20);
            step(() -> live(o, false), () -> live(o, false), () -> live(o, true)); // too soon to die again
            pause(60);
            step(() -> o.at(1.5, 0, 0.5, 90f), () -> o.bite(o.at(5, 0, 0), 5f, 4f));
            pause(50);
            step(() -> o.say("/invincible on"), () -> o.bite(o.at(5, 0, 0), 500f, 4f));
            pause(70);
            step(() -> live(o, true)); // that he may
            pause(70);
            step(() -> live(o, false), () -> o.at(1.5, 0, 0.5, 90f), () -> o.say("/invincible off"));
            pause(60);
            step(() -> o.bite(o.at(5, 0, 0), 500f, 4f), () -> o.bite(o.at(5, 0, 0), 5f, 4f), () -> o.leave()); // and he leaves dead
            pause(40);
        }
    }

    /** Players who strike each other with everything there is: allowed or not, near or far, fast or slow, harder than the thing in the hand can. */
    private static final class Blades extends Steps {
        /** By number, as not all have a constant: nothing, the weapons, tools, and things that are none. */
        private static final int[] HELD = {0, 1009, 1014, 1019, 1006, 1015, 1022, 1029, 1032, 1033, 1008, 1013, 2};

        Blades() { super("blades", 2); }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                bag(s, some(ItemType.SWORD, 1));
                bag(o);
                s.send(new TimeSetC2S(3_000));
            }, () -> swing(s, o, 3f, false), () -> o.say("/pvp on"));
            pause(45);
            for (int held : HELD) {
                step(() -> s.slot(0, held == 0 ? null : new ItemStack(held, 1)), () -> swing(s, o, 1.5f, false));
                pause(10);
                step(() -> swing(s, o, 1000f, false));
                pause(10);
                step(() -> swing(s, o, 1000f, true), () -> swing(s, o, 5f, false)); // a second one too soon
                step(() -> live(o, false), () -> o.at(1.5, 0, 0.5, 90f));
                pause(45);
                step(() -> {
                    o.slot(0, some(ItemType.COOKED_BEEF, 9));
                    for (int i = 0; i < 4; i++) o.send(new ConsumeHeldC2S(ItemType.COOKED_BEEF.getId(), o.seq()));
                });
            }
            // no number, no such thing, himself, nobody, an arrow nobody shot, a kind there is not
            step(() -> swing(s, o, Float.NaN, false), () -> swing(s, o, -3f, false), () -> swing(s, o, Float.POSITIVE_INFINITY, false), () -> swing(s, s, 3f, false),
                () -> s.send(new PlayerDamageC2S(12345, 3f, (byte) 1, (byte) 0, HitKind.MELEE.wireId(), false)),
                () -> s.send(new PlayerDamageC2S(o.self().playerId(), 3f, (byte) 7, (byte) 0, HitKind.PROJECTILE.wireId(), false)),
                () -> s.send(new PlayerDamageC2S(o.self().playerId(), 3f, (byte) 1, (byte) 0, (byte) 77, false)));
            // how far an arm reaches
            during(8, i -> {
                o.at(4.5 + i, 0, 0.5, 90f);
                swing(s, o, 1f, false);
            });
            during(4, i -> {
                o.at(0.5, 5.5 + i, 0.5, 90f); // over his head, where there is no way to be thrown
                swing(s, o, 1f, false);
            });
            // both at once, and one that cannot be hurt
            step(() -> o.at(1.5, 0, 0.5, 90f));
            pause(10);
            step(() -> {
                swing(s, o, 1f, false);
                swing(o, s, 1f, true);
            }, () -> o.say("/invincible on"));
            pause(10);
            step(() -> swing(s, o, 1f, false), () -> o.say("/invincible off"), () -> s.say("/pvp off"));
            pause(10);
            step(() -> swing(s, o, 1f, false), () -> s.say("/pvp on"));
            pause(10);
            step(() -> live(o, true), () -> swing(s, o, 1f, false), () -> live(o, false), () -> swing(s, o, 1f, false)); // dead, and just back
            pause(20);
        }
    }

    /** Arrows and bolts: at walls, into water, at the other one, more than one may, without a bow or arrows, from where nobody stands. */
    private static final class Shots extends Steps {
        private static final byte ARROW = ProjectileSpawnC2S.KIND_ARROW, BOLT = ProjectileSpawnC2S.KIND_FIRE_BOLT;

        Shots() { super("shots", 2); }

        private void aim(float yaw, float pitch) { s.move(x + 0.5, y, z + 0.5, yaw, pitch, GROUND); }

        private void spawn(byte kind, double px, double vx, float... params) {
            s.send(new ProjectileSpawnC2S(kind, px, y + 1.6, z + 0.5, (float) vx, 0f, 0f, params, kind == ARROW ? s.seq() : 0));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(14, true);
                s.fill(8, 0, -3, 8, 4, 3, BlockType.WOOD_PLANKS);
                s.fill(-9, 0, -3, -9, 3, 3, BlockType.LEAVES);
                s.pond(-3, 6, 3, 10, 2);
                bag(s, some(ItemType.BOW, 1), some(ItemType.ARROW, 64), some(ItemType.STAFF, 1), some(ItemType.SWORD, 1));
                o.at(-5.5, 0, -6.5, 0f);
            });
            // at a wall, at leaves, into water, into the sky, at the ground
            for (float[] way : new float[][] {{0f, 5f}, {180f, 5f}, {90f, -12f}, {45f, 60f}, {270f, -40f}}) {
                step(() -> aim(way[0], way[1]), () -> s.launch(ARROW, 40f), () -> s.launch(ARROW, 12f));
                pause(14);
            }
            // three in a row and no more; faster than an arrow flies; standing still, which costs one
            step(() -> aim(0f, 5f), () -> {
                for (int i = 0; i < 6; i++) s.launch(ARROW, 30f + i);
            });
            pause(25);
            step(() -> s.launch(ARROW, 900f));
            pause(10);
            step(() -> s.launch(ARROW, 0f));
            pause(10);
            // no bow, no arrows, far from himself, no number, a kind there is not
            step(() -> s.send(new HotbarSelectC2S(3)), () -> s.launch(ARROW, 40f), () -> s.launch(BOLT, 20f), () -> s.send(new HotbarSelectC2S(0)),
                () -> s.slot(1, null), () -> s.launch(ARROW, 40f), () -> s.slot(1, some(ItemType.ARROW, 64)),
                () -> spawn(ARROW, x + 12, 20), () -> spawn(ARROW, Double.NaN, 20), () -> spawn(ARROW, x, Float.NaN),
                () -> spawn(ARROW, x, 20, 1f, Float.POSITIVE_INFINITY), () -> spawn((byte) 3, x, 20), () -> spawn((byte) 7, x, 20), () -> spawn((byte) -1, x, 20));
            // so many that the first have to go before there may be more
            step(() -> aim(0f, 89f));
            during(190, i -> {
                if (i % 5 == 0) s.launch(ARROW, 60f);
            });
            // bolts of fire, on wood, leaves and water, and too fast
            step(() -> s.send(new HotbarSelectC2S(2)));
            for (float[] way : new float[][] {{0f, 5f}, {180f, 5f}, {90f, -12f}, {270f, -40f}}) {
                step(() -> aim(way[0], way[1]), () -> s.launch(BOLT, 20f));
                pause(18);
            }
            step(() -> {
                for (int i = 0; i < 5; i++) s.launch(BOLT, 20f);
            }, () -> s.launch(BOLT, 0f));
            pause(20);
            // at the other one: through him, and not
            step(() -> s.send(new HotbarSelectC2S(0)), () -> o.at(-5.5, 0, 0.5, 0f), () -> aim(180f, -2f), () -> s.launch(ARROW, 40f));
            pause(25);
            step(() -> s.say("/pvp on"));
            during(60, i -> {
                if (i % 12 == 0) s.launch(ARROW, 40f);
            });
            step(() -> o.send(new DropItemC2S(1, 1, o.seq())), () -> s.launch(ARROW, 40f), () -> s.leave()); // he is gone before it hits
            pause(30);
        }
    }

    /** Boats, where two are not enough of a crowd: put down wrongly, boarded from afar and twice, steered by the one who does not row, left, lost, broken. */
    private static final class Seats extends Steps {

        Seats() { super("seats", 2); }

        private Dinghy boat() {
            for (Entity e : s.entities().getAllEntities()) if (e instanceof Dinghy d && d.isAlive()) return d;
            return null;
        }

        private void board(Stage who) { who.send(VehicleActionC2S.on(VehicleActionC2S.BOARD, boat().getNetworkId())); }

        private void out(Stage who) { who.send(VehicleActionC2S.on(VehicleActionC2S.DISMOUNT, 0)); }

        private void row(Stage who, double dx, double dz, float yaw, int left, int right) {
            Dinghy b = boat();
            who.send(new VehicleMoveC2S(b.getNetworkId(), b.getX() + dx, b.getY(), b.getZ() + dz, yaw, (byte) left, (byte) right));
        }

        private void beside(Stage who) {
            Dinghy b = boat();
            who.move(b.getX() + 0.8, b.getY() + 0.3, b.getZ(), 90f, 0f, PlayerStateFlags.SWIMMING);
        }

        private void settle(double dx, double dy, double dz, float yaw) { s.send(VehicleActionC2S.place(x + dx, y + dy, z + dz, yaw, s.seq())); }

        @Override
        protected void write() {
            step(() -> {
                begin(14, true);
                s.pond(-10, 3, 10, 13, 3);
                bag(s, some(ItemType.DINGHY, 1), some(ItemType.STICK, 1), some(ItemType.DINGHY, 1));
            });
            step(() -> settle(0.5, 0, 14.5, 0f), () -> settle(0.5, 0, 4.5, Float.NaN), () -> s.send(new HotbarSelectC2S(1)), () -> settle(0.5, 0, 4.5, 0f),
                () -> s.send(new HotbarSelectC2S(0)), () -> settle(0.5, 0, 4.5, 10f),
                () -> s.send(new VehicleActionC2S((byte) 9, 1, 0, 0, 0, 0f, s.seq())));
            pause(10);
            step(() -> s.send(VehicleActionC2S.on(VehicleActionC2S.BOARD, 999)), () -> s.send(VehicleActionC2S.on(VehicleActionC2S.HIT, 999)), () -> out(s),
                () -> o.at(12.5, 0, -6.5, 0f), () -> board(o), () -> o.send(VehicleActionC2S.on(VehicleActionC2S.HIT, boat().getNetworkId())));
            step(() -> beside(s), () -> board(s), () -> board(s), () -> beside(o), () -> board(o));
            // who rows, and how far from himself
            during(12, i -> row(s, 0.1, 0.05, 20f + i, 2, 2));
            step(() -> row(o, 0.1, 0, 90f, 2, 2), () -> row(s, 9, 0, 90f, 2, 2), () -> row(s, Double.NaN, 0, 90f, 2, 2), () -> row(s, 0, 0, Float.NaN, 2, 2),
                () -> row(s, 0, 0, 30f, 0, -2), () -> row(s, 0, 0, 30f, 9, -9),
                () -> s.send(new VehicleMoveC2S(999, x, y, z, 0f, (byte) 0, (byte) 0)));
            during(6, i -> {
                beside(s);
                row(s, -0.1, 0.1, 30f, -2, 2);
            });
            step(() -> s.bite(s.at(0, 0, 0), 1f, 3f));
            // the rower gets out and the other one goes on; he dies in it; he comes back and leaves the game from it
            step(() -> out(s), () -> row(s, 0, 0, 30f, 1, 1), () -> row(o, 0.1, 0, 40f, 1, 1), () -> out(o), () -> board(o), () -> row(o, 0.1, 0, 45f, 1, 1),
                () -> live(o, true), () -> board(o));
            pause(20);
            step(() -> live(o, false), () -> beside(o), () -> board(o), () -> o.leave());
            pause(10);
            // broken, with one in it
            step(() -> beside(s), () -> board(s));
            during(8, i -> {
                if (boat() != null) s.send(VehicleActionC2S.on(VehicleActionC2S.HIT, boat().getNetworkId()));
            });
            pause(40);
            step(() -> s.at(0.5, 0, 0.5, 90f), () -> settle(0.5, 0, 2.5, 0f));
            pause(20);
            // one that is not touched for a while forgets what it was hit
            during(3, i -> s.send(VehicleActionC2S.on(VehicleActionC2S.HIT, boat().getNetworkId())));
            pause(120);
            during(3, i -> {
                if (boat() != null) s.send(VehicleActionC2S.on(VehicleActionC2S.HIT, boat().getNetworkId()));
            });
            pause(20);
        }
    }

    /** Fishing lines that are refused or come to nothing: no rod, too soon, from afar, nowhere; the rod put away, its owner dead, or gone. */
    private static final class Lines extends Steps {

        Lines() { super("lines", 2); }

        private void use(Stage who, double dx, float wx, float wy, float wz) {
            Vector3d from = who.eye();
            who.send(new FishingRodC2S(from.x + dx, from.y, from.z, wx, wy, wz, who.seq()));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                s.pond(3, -6, 11, 6, 2);
                bag(s, some(ItemType.FISHING_ROD, 1), some(ItemType.STICK, 1), some(ItemType.FISHING_ROD, 1));
                bag(o, some(ItemType.FISHING_ROD, 1));
                s.at(0.5, 0, 0.5, 0f);
            });
            step(() -> s.send(new HotbarSelectC2S(1)), () -> use(s, 0, 1f, 0.2f, 0f), () -> s.send(new HotbarSelectC2S(0)), () -> use(s, 20, 1f, 0.2f, 0f));
            pause(6);
            step(() -> use(s, 0, 0f, 0f, 0f));
            pause(6);
            step(() -> use(s, Double.NaN, 1f, 0f, 0f));
            pause(6);
            step(() -> use(s, 0, Float.NaN, 0f, 0f));
            pause(6);
            step(() -> use(s, 0, 1f, 0.2f, 0f), () -> use(s, 0, 1f, 0.2f, 0f)); // out, and too soon to be in again
            pause(30);
            step(() -> s.send(new HotbarSelectC2S(2)), () -> use(s, 0, 1f, 0.2f, 0f)); // another rod pulls it in
            pause(10);
            step(() -> use(s, 0, 1f, 0.2f, 0.3f), () -> use(o, 0, 1f, 0.2f, -0.3f));
            pause(20);
            step(() -> {
                FishingBobber his = FishingBobber.findOwnedBy(s.entities(), o.self().playerId());
                if (his == null) throw new IllegalStateException("nothing on his line");
            }, () -> live(o, true));
            pause(10);
            step(() -> live(o, false), () -> o.slot(0, some(ItemType.FISHING_ROD, 1)), () -> o.at(0.5, 0, 2.5, 0f));
            pause(5);
            step(() -> use(o, 0, 1f, 0.2f, 0f));
            pause(5);
            step(() -> use(o, 0, 1f, 0.2f, 0f));
            pause(20);
            step(() -> o.leave());
            pause(5);
            // cast and dragged away from; then thrown away while the line is out
            step(() -> s.at(-60, 0, 0.5, 180f));
            pause(40);
            step(() -> s.at(0.5, 0, 0.5, 0f));
            pause(10);
            step(() -> use(s, 0, 1f, 0.2f, 0f), () -> s.send(new DropItemC2S(ItemType.FISHING_ROD.getId(), 1, s.seq())));
            pause(60);
        }
    }

    /** Beds for one of two and for both: the other is a guest, a ghost, dead or gone; a bed that is taken away; a morning that comes by itself. */
    private static final class Beds extends Steps {

        Beds() { super("beds", 2); }

        private void use(Stage who, int bed) {
            who.at(bed + 0.5, 0.5, 3.5, 0f);
            who.send(new BlockToggleC2S(x + bed, y, z + 3, who.seq()));
        }

        private void night() { s.send(new TimeSetC2S(13_500)); }

        @Override
        protected void write() {
            step(() -> {
                begin(10, true);
                s.set(x, y, z + 3, BlockType.BED);
                s.set(x + 3, y, z + 3, BlockType.BED);
                s.state(x + 3, y, z + 3, "^facing=EAST");
                night();
            });
            // he never gets there; he does and turns in his sleep; his bed goes
            step(() -> s.send(new BlockToggleC2S(x, y, z + 3, s.seq())));
            pause(50);
            step(() -> use(o, 3), () -> o.at(3.8, 0.5, 3.7, 40f));
            pause(10);
            step(() -> s.set(x + 3, y, z + 3, BlockType.AIR));
            pause(5);
            step(() -> s.set(x + 3, y, z + 3, BlockType.BED), () -> use(o, 3));
            pause(5);
            step(() -> s.send(new TimeSetC2S(2_000))); // awake with the sun
            pause(5);
            // the other one is dead and does not count; nor does one who sleeps and dies
            step(this::night, () -> use(s, 0), () -> live(o, true));
            pause(70);
            step(() -> live(o, false), this::night, () -> use(o, 3), () -> use(s, 0), () -> live(o, true));
            pause(70);
            // gone in his sleep, and the one that is left sleeps through
            step(() -> live(o, false), this::night, () -> use(o, 3), () -> o.at(3.5, 0.5, 3.5, 0f));
            pause(10);
            step(() -> o.leave());
            pause(5);
            step(() -> use(s, 0));
            pause(70);
        }
    }

    /** Everything that takes a class, a spell, a recipe or a creature, from somebody who has none of them: the answers of a server without rules for it. */
    private static final class Powers extends Steps {

        Powers() { super("powers", 2); }

        @Override
        protected void write() {
            step(() -> begin(10, true));
            for (byte kind : new byte[] {ProjectileSpawnC2S.KIND_CALTROP, ProjectileSpawnC2S.KIND_RUNE_BOLT, ProjectileSpawnC2S.KIND_RUNE_CONE, ProjectileSpawnC2S.KIND_LIGHT_ORB}) {
                step(() -> s.launch(kind, 10f, 1f, 2f, 3f));
            }
            step(() -> s.send(new DecoyCastC2S()),
                () -> s.send(new RuneCastC2S(1, s.x(), s.y() + 1, s.z(), 1f, 0f, 0f, 1f, false, List.of(RuneType.FIRE, RuneType.PROJECTILE))),
                () -> s.send(new RuneHoldC2S(1, true)), () -> s.send(new RuneHoldC2S(1, false)),
                () -> s.send(new CraftC2S("no such thing", 1)), () -> o.send(new CraftC2S("", 1)),
                () -> s.send(new EntityDamageC2S(77, 3f, (byte) 1, (byte) 0, HitKind.MELEE.wireId(), false)),
                () -> s.send(new EntityKnockbackC2S(77, 1f, 0f, 3f, 3f)), () -> s.send(new EntityStatusEffectC2S(77, (byte) 1, 1f, 1f)),
                () -> s.send(new EntityShearC2S(77)));
            // one without a class claims what only an ability does, and a hit by something that flies
            Stage[] plain = new Stage[1];
            step(() -> s.say("/pvp on"), () -> {
                plain[0] = s.another(true);
                plain[0].greet("Plain");
            });
            pause(1);
            step(() -> plain[0].send(new com.stonebreak.network.packet.player.CharacterCreationC2S("{\"inventory\":[],\"abilityScores\":[10,10,10,10,10,10]}".getBytes(java.nio.charset.StandardCharsets.UTF_8))), () -> plain[0].arrive());
            pause(50);
            step(() -> plain[0].send(new PlayerDamageC2S(s.self().playerId(), 5f, (byte) DamageSource.ARCANE.ordinal(), (byte) 0, HitKind.ABILITY.wireId(), false)),
                () -> plain[0].send(new PlayerDamageC2S(s.self().playerId(), 5f, (byte) DamageSource.ARROW.ordinal(), (byte) 0, HitKind.PROJECTILE.wireId(), false)), () -> plain[0].leave());
            // at things that are there and are no creatures
            step(() -> s.drop(s.at(2, 1, 2), some(ItemType.STICK, 1), new Vector3f()));
            pause(5);
            step(() -> {
                int drop = s.entities().getAllEntities().stream().mapToInt(Entity::getNetworkId).max().orElseThrow();
                s.send(new EntityDamageC2S(drop, 3f, (byte) 1, (byte) 0, HitKind.MELEE.wireId(), false));
                s.send(new EntityKnockbackC2S(drop, 1f, 0f, 3f, 3f));
                s.send(new EntityStatusEffectC2S(drop, (byte) 1, 1f, 1f));
                s.send(new EntityShearC2S(drop));
            });
            pause(10);
        }
    }
}
