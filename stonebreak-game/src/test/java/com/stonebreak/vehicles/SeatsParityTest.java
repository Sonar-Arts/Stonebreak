package com.stonebreak.vehicles;

import com.stonebreak.core.Game;
import com.stonebreak.frozen.FrozenVehicles;
import com.stonebreak.items.Inventory;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.IllusionDecoy;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.client.NetworkInterpolator;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.combat.ConstrainedGuard;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static com.stonebreak.vehicles.BoatParityTest.bits;
import static com.stonebreak.vehicles.BoatParityTest.same;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** Who sits where, is carried, and rides, against the Java it was ({@link FrozenVehicles}): the same things happen to both, and all is the same. */
class SeatsParityTest {

    private static final class Fish extends StubMob {
        Fish(Vector3dc at) { super(EntityType.BASS, at); }
        @Override public boolean isAquatic() { return true; }
    }

    /** The same ones twice, in one order. */
    private static final class Pairs {
        final List<FrozenVehicles.Entity> old = new ArrayList<>();
        final List<Entity> now = new ArrayList<>();
        final Map<String, Integer> seen = new TreeMap<>();

        int add(FrozenVehicles.Entity a, Entity b) {
            old.add(a);
            now.add(b);
            return old.size() - 1;
        }

        int boat(World world, Vector3dc at, float yaw) {
            return add(new FrozenVehicles.Dinghy(world, at, yaw), new Dinghy(world, at, yaw));
        }

        int mob(EntityType type, Vector3dc at) {
            return add(new FrozenVehicles.Mob(null, at, type), type == EntityType.BASS ? new Fish(at) : new StubMob(type, at));
        }

        int captor(World world, Vector3dc at) {
            DireVulture bird = new DireVulture(world, at);
            FrozenVehicles.Captor before = new FrozenVehicles.Captor(world, at, EntityType.DIRE_VULTURE);
            DireVulture its = new DireVulture(null, at); // the old one's own place, which is not the new one's in the middle of a tick
            before.grip = c -> {
                its.setPosition(c.getPosition());
                its.setYaw(c.getYaw());
                return its.seatPosition(0, new Vector3d());
            };
            return add(before, bird);
        }

        void put(int i, Vector3dc at, float yaw) {
            old.get(i).setPosition(at);
            now.get(i).setPosition(at);
            old.get(i).setYaw(yaw);
            now.get(i).setYaw(yaw);
        }

        void alive(int i, boolean alive) {
            old.get(i).setAlive(alive);
            now.get(i).setAlive(alive);
        }

        void sit(int i, int vehicle, int seat) {
            old.get(i).setVehicle(vehicle < 0 ? null : (FrozenVehicles.Rideable) old.get(vehicle), seat);
            now.get(i).setVehicle(vehicle < 0 ? null : (Rideable) now.get(vehicle), seat);
        }

        void name(int i, String[] tokens) {
            if (now.get(i) instanceof Dinghy boat) {
                String state = "1,2;" + tokens[0] + ";" + tokens[1];
                ((FrozenVehicles.Dinghy) old.get(i)).applyNetworkState(state);
                boat.applyNetworkState(state);
            } else {
                ((FrozenVehicles.Captor) old.get(i)).token = tokens[0];
                ((DireVulture) now.get(i)).applyNetworkState("fly;" + tokens[0]);
            }
        }

        void count(String what) { seen.merge(what, 1, Integer::sum); }

        void compare(String where) {
            for (int i = 0; i < old.size(); i++) {
                FrozenVehicles.Entity a = old.get(i);
                Entity b = now.get(i);
                String here = where + ", " + b.getType() + " " + i;
                assertEquals(old.indexOf(a.getVehicle()), now.indexOf(b.getVehicle()), here);
                assertEquals(a.getSeatIndex() + " " + a.isRiding(), b.getSeatIndex() + " " + b.isRiding(), here);
                same(a, b, here);
                if (a.isRiding()) count(a instanceof FrozenVehicles.RemotePlayer ? "player rides" : a.getVehicle().isCaptor() ? "is carried off" : "rides");
                if (a instanceof FrozenVehicles.Dinghy boat) {
                    Dinghy other = (Dinghy) b;
                    assertEquals(boat.networkVisualState(), other.networkVisualState(), here);
                    for (int seat = 0; seat < 2; seat++) assertEquals(boat.isSeatFree(seat), other.isSeatFree(seat), here);
                    assertEquals(boat.driverPlayerId() + " " + boat.carriesPlayer(), other.driverPlayerId() + " " + other.carriesPlayer(), here);
                }
            }
        }
    }

    private static IllusionDecoy decoy(Vector3dc at) {
        IllusionDecoy decoy = new IllusionDecoy(null, at, null, 0f);
        new EntityManager(null).addEntity(decoy); // there it gets its own type
        return decoy;
    }

    private static Vector3d near(Random r, Vector3dc at, double reach) {
        return new Vector3d(at).add((r.nextDouble() - 0.5) * reach, (r.nextDouble() - 0.5) * reach * 0.5, (r.nextDouble() - 0.5) * reach);
    }

    @Test
    void onTheServerCreaturesClimbInAreCarriedAndGetOutAsEver() {
        EntityType[] types = {EntityType.COW, EntityType.CHICKEN, EntityType.GOBLIN, EntityType.BASS, EntityType.SHEEP, EntityType.GOOSE};
        Pairs all = new Pairs();
        for (int round = 0; round < 25; round++) {
            all.old.clear();
            all.now.clear();
            Random r = new Random(round);
            Vector3d mid = new Vector3d(r.nextInt(-9000, 9000), 64, 12.5);
            for (int i = 0; i < 12; i++) {
                int kind = r.nextInt(12);
                if (kind < 3 || i == 0) all.boat(null, near(r, mid, 12), r.nextFloat() * 360);
                else if (kind == 3) all.captor(null, near(r, mid, 12));
                else if (kind == 4) all.add(new FrozenVehicles.RemotePlayer(mid, i, EntityType.REMOTE_PLAYER), new RemotePlayer(null, mid, i, "p" + i));
                else all.mob(types[r.nextInt(types.length)], near(r, mid, 12));
                int last = all.old.size() - 1;
                all.old.get(last).setNetworkId(r.nextInt(5) == 0 ? -1 : 100 + i);
                all.now.get(last).setNetworkId(all.old.get(last).getNetworkId());
                boolean shadow = r.nextInt(14) == 0;
                all.old.get(last).setNetworkShadow(shadow);
                all.now.get(last).setNetworkShadow(shadow);
            }
            for (int t = 0; t < 160; t++) {
                int i = r.nextInt(all.old.size());
                Entity one = all.now.get(i);
                if (one instanceof Dinghy boat) {
                    FrozenVehicles.Dinghy before = (FrozenVehicles.Dinghy) all.old.get(i);
                    int player = r.nextInt(4);
                    switch (r.nextInt(9)) {
                        case 0, 1 -> assertEquals(before.boardPlayer(player), boat.boardPlayer(player));
                        case 2, 3 -> {
                            before.dismountPlayer(player);
                            boat.dismountPlayer(player);
                        }
                        case 4 -> {
                            before.dismountAll();
                            boat.dismountAll();
                            if (r.nextInt(3) == 0) all.alive(i, false);
                            all.count("breaks");
                        }
                        case 5 -> {
                            int mob = r.nextInt(all.old.size());
                            if (mob != i && !(all.now.get(mob) instanceof Rideable)) {
                                boolean in = before.boardMob(all.old.get(mob));
                                assertEquals(in, boat.boardMob(all.now.get(mob)));
                            }
                        }
                        default -> all.put(i, near(r, one.getPosition(), 3), r.nextFloat() * 720 - 360);
                    }
                    assertEquals(before.seatOfPlayer(player), boat.seatOfPlayer(player));
                } else if (one instanceof DireVulture) {
                    if (r.nextInt(3) == 0) {
                        int prey = r.nextInt(all.old.size());
                        if (!(all.now.get(prey) instanceof Rideable)) {
                            if (all.now.get(prey).isRiding()) all.count("is snatched");
                            all.sit(prey, i, 0);
                        }
                    } else if (r.nextInt(12) == 0) {
                        all.alive(i, !one.isAlive());
                    } else {
                        all.put(i, near(r, one.getPosition(), 4), r.nextFloat() * 360);
                    }
                } else {
                    switch (r.nextInt(14)) {
                        case 0 -> {
                            if (one.isRiding() && one.isAlive()) all.count("dies aboard");
                            all.alive(i, !one.isAlive());
                        }
                        case 1, 2 -> all.sit(i, -1, -1);
                        default -> {
                            int to = r.nextInt(all.old.size());
                            all.put(i, near(r, all.now.get(to).getPosition(), 2), r.nextFloat() * 360);
                        }
                    }
                }
                long riding = all.now.stream().filter(Entity::isRiding).count();
                FrozenVehicles.RiderSystem.updateServer(all.old);
                RiderSystem.updateServer(all.now);
                if (all.now.stream().filter(Entity::isRiding).count() > riding) all.count("climbs in");
                all.compare("round " + round + " tick " + t);
            }
        }
        for (Map.Entry<String, Integer> most : Map.of("rides", 2000, "is carried off", 300, "breaks", 60, "is snatched", 5, "dies aboard", 10, "climbs in", 100).entrySet()) {
            assertTrue(all.seen.getOrDefault(most.getKey(), 0) >= most.getValue(), all.seen + ", too few: " + most.getKey());
        }
    }

    @Test
    void onAClientWhoeverTheServerNamesIsSeatedAsEver() {
        Pairs all = new Pairs();
        for (int round = 0; round < 25; round++) {
            all.old.clear();
            all.now.clear();
            Random r = new Random(1000 + round);
            Vector3d mid = new Vector3d(r.nextInt(-9000, 9000), 64, 12.5);
            for (int i = 0; i < 14; i++) {
                Vector3d at = near(r, mid, 12);
                if (i < 3) all.boat(null, at, r.nextFloat() * 360);
                else if (i < 5) all.captor(null, at);
                else if (i < 8) all.add(new FrozenVehicles.RemotePlayer(at, i, EntityType.REMOTE_PLAYER), new RemotePlayer(null, at, i, "p" + i));
                else if (i == 8) all.add(new FrozenVehicles.IllusionDecoy(at), decoy(at));
                else all.mob(i == 9 ? EntityType.BASS : EntityType.COW, at);
                if (i >= 8 || i < 5) {
                    all.old.get(i).setNetworkId(100 + i);
                    all.now.get(i).setNetworkId(100 + i);
                }
                all.old.get(i).setNetworkShadow(true);
                all.now.get(i).setNetworkShadow(true);
            }
            String[] names = {"-", "p5", "p6", "p7", "p5", "p2", "p99", "e108", "e109", "e110", "e111", "e112", "e113", "e110", "e999", "e-1", "p-1", "p-7", "pp", "", "e", "x12", "p5x"};
            int me = r.nextInt(3) == 0 ? -1 : 5 + r.nextInt(3);
            for (int t = 0; t < 160; t++) {
                int i = r.nextInt(all.old.size());
                if (i < 5 && r.nextInt(3) > 0) all.name(i, new String[] {names[r.nextInt(names.length)], names[r.nextInt(names.length)]});
                else if (r.nextInt(8) == 0) all.alive(i, !all.now.get(i).isAlive());
                else all.put(i, near(r, mid, 12), r.nextFloat() * 720 - 360);
                FrozenVehicles.RiderSystem.updateClient(all.old, id -> id < 0 ? null : all.old.stream().filter(e -> e.getNetworkId() == id).findFirst().orElse(null), me);
                RiderSystem.updateClient(all.now, me);
                all.compare("round " + round + " tick " + t);
            }
        }
        for (Map.Entry<String, Integer> most : Map.of("rides", 1000, "is carried off", 500, "player rides", 1000).entrySet()) {
            assertTrue(all.seen.getOrDefault(most.getKey(), 0) >= most.getValue(), all.seen + ", too few: " + most.getKey());
        }
    }

    @Test
    void aWorldsTickSeatsThem() {
        World world = BoatParityTest.lake(5);
        EntityManager all = new EntityManager(world);
        Dinghy boat = new Dinghy(world, new Vector3d(9.5, 66, 9.5), 30f);
        Cow cow = new Cow(world, new Vector3d(9.5, 66.5, 9.5), "default");
        cow.getAI().setState(MobBehaviorState.GRAZING);
        all.addEntity(boat);
        all.addEntity(cow);
        all.update(0.05f);
        assertSame(boat, cow.getVehicle());
        assertEquals(Dinghy.PASSENGER_SEAT, cow.getSeatIndex());
        assertEquals(MobBehaviorState.IDLE, cow.getAI().getCurrentState());
        all.update(0.05f);
        Vector3d seat = boat.seatPosition(Dinghy.PASSENGER_SEAT, new Vector3d());
        assertEquals(bits(seat.x, seat.y + cow.getLegHeight(), seat.z), bits(cow.getX(), cow.getY(), cow.getZ()), "carried after the boat has moved");
        boat.setAlive(false);
        all.update(0.05f);
        assertTrue(!cow.isRiding() && cow.isAlive(), "the boat is gone under it");
    }

    // ---- The player of this machine ---------------------------------------------------------------------------------------------------------

    /** One side's player, and all that is done and sent. */
    private static final class Me {
        final Vector3d position = new Vector3d();
        final Vector3f velocity = new Vector3f();
        boolean onGround, dead;
        int strength = 10;
        final List<String> log = new ArrayList<>();
        final List<String> ways = new ArrayList<>(); // what the interpolators are asked
        final PlayerRiding riding = new PlayerRiding();
        final Player player = mock(Player.class, withSettings().stubOnly());

        Me() {
            when(player.isDead()).thenAnswer(i -> dead);
            when(player.getVelocity()).thenReturn(velocity);
            doAnswer(i -> onGround = i.getArgument(0)).when(player).setOnGround(anyBoolean());
            doAnswer(i -> position.set(i.<Double>getArgument(0), i.<Double>getArgument(1), i.<Double>getArgument(2))).when(player).setPosition(anyDouble(), anyDouble(), anyDouble());
            CharacterStats stats = mock(CharacterStats.class, withSettings().stubOnly());
            when(stats.getStrength()).thenAnswer(i -> strength);
            when(player.getCharacterStats()).thenReturn(stats);
            ConstrainedGuard guard = mock(ConstrainedGuard.class, withSettings().stubOnly());
            doAnswer(i -> log.add("seized at " + position)).when(guard).onSeized(any());
            when(player.getConstrained()).thenReturn(guard);
            Inventory inventory = mock(Inventory.class, withSettings().stubOnly());
            when(inventory.getSelectedHotbarSlotIndex()).thenReturn(3);
            when(player.getInventory()).thenReturn(inventory);
            doAnswer(i -> {
                teleport(i.getArgument(0), i.getArgument(1), i.getArgument(2));
                return null;
            }).when(player).teleport(anyDouble(), anyDouble(), anyDouble());
        }

        void teleport(double x, double y, double z) {
            riding.onTeleport(player, x, y, z);
            position.set(x, y, z);
            velocity.zero();
        }
    }

    /** Where the server has each of them, for both sides' interpolators. */
    private record Way(Vector3d at, float[] yaw) {}

    @Test
    void thePlayerOfThisMachineRidesAsEver() {
        Map<String, Integer> seen = new TreeMap<>();
        List<String> before = FrozenVehicles.MultiplayerSession.sent;
        try (MockedStatic<MultiplayerSession> session = mockStatic(MultiplayerSession.class, withSettings().stubOnly())) {
            Me[] current = new Me[1];
            session.when(() -> MultiplayerSession.sendVehicleAction(anyByte(), anyInt())).thenAnswer(i -> current[0].log.add("action " + i.getArgument(0) + " " + i.getArgument(1)));
            session.when(() -> MultiplayerSession.sendVehicleMove(any())).thenAnswer(i -> current[0].log.add(i.<VehicleMoveC2S>getArgument(0).toString()));
            session.when(() -> MultiplayerSession.sendHotbarSelect(anyInt())).thenAnswer(i -> current[0].log.add("hotbar " + i.getArgument(0)));
            for (int round = 0; round < 16; round++) ride(round, current, before, seen);
        }
        for (Map.Entry<String, Integer> most : Map.of("rows", 800, "sits in the stern", 300, "hangs", 200, "waits", 100, "seized", 15, "dropped", 15, "asks", 40,
            "leaves", 15, "stands up", 30, "reports", 400).entrySet()) {
            assertTrue(seen.getOrDefault(most.getKey(), 0) >= most.getValue(), seen + ", too few: " + most.getKey());
        }
    }

    private static void ride(int round, Me[] current, List<String> before, Map<String, Integer> seen) {
        final int ME = 7;
        Random r = new Random(500 + round);
        World world = BoatParityTest.lake(40 + round);
        Pairs all = new Pairs();
        List<Way> places = new ArrayList<>();
        List<String> ways = new ArrayList<>();
        FrozenVehicles.Player old = new FrozenVehicles.Player();
        Me now = current[0] = new Me();
        before.clear();
        FrozenVehicles.MultiplayerSession.me = ME;
        FrozenVehicles.Game.world = world;
        FrozenVehicles.Game.entities = () -> all.old;
        for (int i = 0; i < 6; i++) {
            Vector3d at = new Vector3d(3 + r.nextDouble() * 20, 65, 3 + r.nextDouble() * 20);
            float yaw = r.nextFloat() * 360;
            int at_ = i < 4 ? all.boat(world, at, yaw) : all.captor(world, at);
            all.old.get(at_).setNetworkId(i == 3 ? -1 : 50 + i);
            all.now.get(at_).setNetworkId(i == 3 ? -1 : 50 + i);
            Way way = new Way(new Vector3d(at), new float[] {yaw});
            places.add(way);
            int which = i;
            all.old.get(at_).setInterpolator(new FrozenVehicles.NetworkInterpolator() {
                @Override
                public void seed(double x, double y, double z, float yawDeg, float pitchDeg) {
                    ways.add("seed " + which + " " + bits(x, y, z) + bits(yawDeg, pitchDeg));
                }

                @Override
                public void apply(FrozenVehicles.Entity e) {
                    ways.add("apply " + which);
                    e.setPosition(way.at);
                    e.setYaw(way.yaw[0]);
                }
            });
            NetworkInterpolator interpolator = mock(NetworkInterpolator.class, withSettings().stubOnly());
            doAnswer(c -> now.ways.add("seed " + which + " " + bits(c.<Double>getArgument(0), c.<Double>getArgument(1), c.<Double>getArgument(2))
                + bits(c.<Float>getArgument(3), c.<Float>getArgument(4)))).when(interpolator).seed(anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat());
            doAnswer(c -> {
                now.ways.add("apply " + which);
                Entity e = c.getArgument(0);
                e.setPosition(way.at);
                e.setYaw(way.yaw[0]);
                return null;
            }).when(interpolator).apply(any());
            all.now.get(at_).setInterpolator(interpolator);
        }
        String[][] tokens = new String[6][];
        for (int i = 0; i < 6; i++) tokens[i] = new String[] {"-", "-"};
        int asked = -1;
        for (int t = 0; t < 700; t++) {
            String where = "round " + round + " tick " + t;
            float dt = r.nextInt(30) == 0 ? 0.6f : r.nextFloat() * 0.05f;
            int i = r.nextInt(6);
            Entity one = all.now.get(i);
            int what = r.nextInt(70);
            if (what < 5 && i < 4) {
                old.riding.requestBoard((FrozenVehicles.Dinghy) all.old.get(i));
                now.riding.requestBoard((Dinghy) one);
                asked = i;
            } else if (what == 5 && r.nextInt(3) == 0) {
                old.riding.requestDismount(old);
                now.riding.requestDismount(now.player);
            } else if (what == 6) {
                Vector3d at = r.nextInt(4) == 0 ? null : r.nextBoolean() ? near(r, one.getPosition(), 2) : new Vector3d(500, 64, 500);
                old.riding.resumeSeat(at);
                now.riding.resumeSeat(at);
            } else if (what == 7) {
                Vector3d to = near(r, old.position, r.nextBoolean() ? 3 : 200);
                old.teleport(to.x, to.y, to.z);
                now.teleport(to.x, to.y, to.z);
            } else if (what == 8) {
                old.riding.escape(old);
                now.riding.escape(now.player);
            } else if (what == 9 && r.nextInt(3) == 0) {
                all.alive(i, false);
            } else if (what == 10 || what == 11) {
                for (int k = 0; k < 6; k++) all.alive(k, true);
                all.put(i, new Vector3d(3 + r.nextDouble() * 20, 65, 3 + r.nextDouble() * 20), r.nextFloat() * 360);
                places.get(i).at.set(all.now.get(i).getPosition());
            } else if (what < 15 && asked >= 0) { // the server says yes
                tokens[asked][r.nextInt(2)] = "p" + ME;
                all.name(asked, tokens[asked]);
            } else if (what < 17 && i >= 4) {
                tokens[i][0] = r.nextInt(3) == 0 ? "p8" : "p" + ME;
                all.name(i, tokens[i]);
            } else if (what < 22 && (i >= 4 || r.nextInt(3) == 0)) { // ... and no
                tokens[i][0] = tokens[i][1] = "-";
                all.name(i, tokens[i]);
            } else if (what == 22 && i < 4) {
                tokens[i] = new String[] {tokens[i][1], tokens[i][0]};
                all.name(i, tokens[i]);
            }
            if (r.nextInt(20) == 0) {
                boolean[] keys = {r.nextBoolean(), r.nextInt(3) == 0, r.nextBoolean(), r.nextBoolean()};
                old.riding.setKeys(keys[0], keys[1], keys[2], keys[3]);
                now.riding.setKeys(keys[0], keys[1], keys[2], keys[3]);
                old.strength = now.strength = 1 + r.nextInt(30);
            }
            old.dead = now.dead = r.nextInt(120) == 0;
            Way way = places.get(i);
            way.at.add((r.nextDouble() - 0.5) * 0.3, 0, (r.nextDouble() - 0.5) * 0.3);
            way.yaw[0] += r.nextFloat();

            Vector3f fall = new Vector3f(r.nextFloat(), -r.nextFloat(), r.nextFloat());
            old.velocity.set(fall);
            now.velocity.set(fall);
            boolean carried = old.riding.tick(old, dt);
            assertEquals(carried, now.riding.tickHeld(now.player, all.now, ME, dt), where);

            assertEquals(before, now.log, where);
            assertEquals(ways, now.ways, where);
            assertEquals(bits(old.position.x, old.position.y, old.position.z), bits(now.position.x, now.position.y, now.position.z), where);
            assertEquals(bits(old.velocity.x, old.velocity.y, old.velocity.z), bits(now.velocity.x, now.velocity.y, now.velocity.z), where);
            assertEquals(old.onGround, now.onGround, where);
            assertEquals(old.riding.isRiding() + " " + old.riding.isCaptive(), now.riding.isRiding() + " " + now.riding.isCaptive(), where);
            assertEquals(all.old.indexOf(old.riding.getVehicle()), all.now.indexOf(now.riding.getVehicle()), where);
            assertEquals(bits(old.riding.seatYaw()), bits(now.riding.seatYaw()), where);
            for (int k = 0; k < 6; k++) {
                same(all.old.get(k), all.now.get(k), where);
                assertEquals(all.old.get(k).isLocallyControlled(), all.now.get(k).isLocallyControlled(), where);
            }
            if (carried) {
                String how = old.riding.isCaptive() ? "hangs" : !old.riding.isRiding() ? "waits" : FrozenVehicles.seat(old.riding) == 0 ? "rows" : "sits in the stern";
                seen.merge(how, 1, Integer::sum);
            }
            for (String s : before) {
                String how = s.startsWith("seized") ? "seized" : s.startsWith("hotbar") ? "dropped" : s.startsWith("action 1") ? "asks" : s.startsWith("action 2") ? "leaves"
                    : s.startsWith("Vehicle") ? "reports" : null;
                if (how != null) seen.merge(how, 1, Integer::sum);
            }
            if (!carried && ways.stream().anyMatch(s -> s.startsWith("seed"))) seen.merge("stands up", 1, Integer::sum);
            before.clear();
            now.log.clear();
            ways.clear();
            now.ways.clear();
        }
    }

    @Test
    void thePlayerIsCarriedByWhoIsInTheWorld() {
        World world = BoatParityTest.lake(3);
        EntityManager all = new EntityManager(world);
        Dinghy boat = new Dinghy(world, new Vector3d(9.5, 66, 9.5), 30f);
        boat.setNetworkId(4);
        boat.setNetworkShadow(true);
        all.addEntity(boat);
        all.update(0.05f);
        boat.applyNetworkState("0,0;-;p7");
        Me me = new Me();
        try (MockedStatic<MultiplayerSession> session = mockStatic(MultiplayerSession.class); MockedStatic<Game> game = mockStatic(Game.class)) {
            session.when(MultiplayerSession::localPlayerId).thenReturn(7);
            game.when(Game::getEntityManager).thenReturn(all);
            me.riding.requestBoard(boat);
            assertTrue(me.riding.tick(me.player, 0.05f));
            assertSame(boat, me.riding.getVehicle());
            Vector3d seat = boat.seatPosition(Dinghy.PASSENGER_SEAT, new Vector3d());
            assertEquals(seat.y - RiderSystem.PLAYER_SIT_DROP, me.position.y);
        }
    }
}
