package com.stonebreak.mobs.entities.ai;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenAirProbe;
import com.stonebreak.frozen.FrozenGroundProbe;
import com.stonebreak.frozen.FrozenLightProbe;
import com.stonebreak.frozen.FrozenLookTracker;
import com.stonebreak.frozen.FrozenLoudness;
import com.stonebreak.frozen.FrozenNavProfiles;
import com.stonebreak.frozen.FrozenPerceptionProfile;
import com.stonebreak.frozen.FrozenPlayerGaze;
import com.stonebreak.frozen.FrozenPlayerTracking;
import com.stonebreak.frozen.FrozenServerPlayerLocator;
import com.stonebreak.frozen.FrozenSightLine;
import com.stonebreak.frozen.FrozenStealthSkill;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.nav.AirProbe;
import com.stonebreak.mobs.entities.ai.nav.GroundProbe;
import com.stonebreak.mobs.entities.ai.nav.NavProfiles;
import com.stonebreak.mobs.entities.ai.perception.LookTracker;
import com.stonebreak.mobs.entities.ai.perception.Loudness;
import com.stonebreak.mobs.entities.ai.perception.PerceptionProfile;
import com.stonebreak.mobs.entities.ai.perception.PlayerGaze;
import com.stonebreak.mobs.entities.ai.perception.PlayerTracking;
import com.stonebreak.mobs.entities.ai.perception.SightLine;
import com.stonebreak.mobs.entities.ai.perception.StealthSkill;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerPlayerLocator;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.network.server.handlers.ServerHealthHandler;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What creatures can know of players and of what is around them, asked of libstonebreak ({@code stonebreak/minds.h}) and of the Java classes it
 * replaced ({@code frozen/Frozen*}), at random: the same answer to the bit.
 */
class PerceptionParityTest {

    private final Random random = new Random(481);
    private long now = 1;

    @AfterEach
    void realClock() {
        SimClock.use(null);
    }

    private float near(float range) { return (random.nextFloat() - 0.5f) * 2 * range; }
    private Vector3d place(double range) { return new Vector3d((random.nextDouble() - 0.5) * 2 * range, 10 + (random.nextDouble() - 0.5) * 8, (random.nextDouble() - 0.5) * 2 * range); }
    private Vector3f look() { return new Vector3f(near(1), near(1), near(1)).normalize(); }

    private static void same(float was, float is, String what) { assertEquals(Float.floatToRawIntBits(was), Float.floatToRawIntBits(is), what + ": " + was + " " + is); }
    private static void same(double was, double is, String what) { assertEquals(Double.doubleToRawLongBits(was), Double.doubleToRawLongBits(is), what + ": " + was + " " + is); }

    @Test
    void noisesCarryAsFar() {
        for (int i = 0; i < 20_000; i++) {
            float loud = random.nextInt(8) == 0 ? 0 : random.nextFloat() * 10, far = random.nextFloat() * 40, ears = random.nextFloat() * 20, points = near(12);
            same(FrozenLoudness.audibleRadius(loud, ears), Loudness.audibleRadius(loud, ears), "reach");
            same(FrozenLoudness.strength(loud, far, ears), Loudness.strength(loud, far, ears), "strength");
            same(FrozenStealthSkill.factor(points), StealthSkill.factor(points), "skill");
            boolean stealthed = random.nextBoolean(), sprints = random.nextBoolean(), dodges = random.nextBoolean();
            float pace = random.nextFloat();
            same(FrozenLoudness.ofMovement(stealthed, loud, sprints, pace, dodges), Loudness.ofMovement(stealthed, loud, sprints, pace, dodges), "movement");
        }
    }

    @Test
    void aPlayerIsWatchedTheSame() {
        FrozenLookTracker was = new FrozenLookTracker();
        LookTracker is = new LookTracker();
        FrozenPlayerTracking hunted = new FrozenPlayerTracking();
        PlayerTracking hunt = new PlayerTracking();
        Vector3d player = place(5), stalker = place(20);
        Vector3f look = look();
        int away = 0, inside = 0, tracked = 0;
        for (int i = 0; i < 30_000; i++) {
            if (random.nextInt(4) == 0) player.add(near(0.3f), 0, near(0.3f));
            if (random.nextInt(50) == 0) stalker = place(20);
            boolean stares = i % 400 > 250; // at it, for a while
            if (stares) look = new Vector3f((float) (stalker.x - player.x), (float) (stalker.y - player.y), (float) (stalker.z - player.z)).normalize();
            else if (random.nextInt(10) == 0) look = look();
            float dt = random.nextInt(50) == 0 ? 0 : 0.05f, half = random.nextInt(90), most = random.nextInt(stares ? 60 : 30);
            was.update(look, player, stalker, dt);
            is.update(look, player, stalker, dt);
            same(was.franticness(), is.franticness(), "turning");
            same(was.backTurnedSeconds(), is.backTurnedSeconds(), "back");
            assertEquals(was.isMoving(), is.isMoving());
            assertEquals(was.predict(player, 2f, new Vector3d()), is.predict(player, 2f, new Vector3d()));
            boolean view = FrozenPlayerGaze.inCone(player, look, stalker, half, most);
            assertEquals(view, PlayerGaze.inCone(player, look, stalker, half, most));
            same(FrozenPlayerGaze.horizontalAngleTo(player, look, stalker), PlayerGaze.horizontalAngleTo(player, look, stalker), "angle");
            Vector3f known = random.nextInt(8) == 0 ? null : look;
            hunted.update(view, view && half < 20, stalker, player, known, dt);
            hunt.update(view, view && half < 20, stalker, player, known, dt);
            same(hunted.level(), hunt.level(), "level");
            assertEquals(hunted.isTracking(), hunt.isTracking());
            assertEquals(hunted.lastSeen(), hunt.lastSeen());
            if (is.backTurnedSeconds() > 0) away++;
            if (view) inside++;
            if (hunt.isTracking()) tracked++;
            if (i % 5_000 == 4_999) {
                was.reset();
                is.reset();
                hunted.reset();
                hunt.reset();
            }
        }
        assertTrue(away > 1000 && inside > 1000 && tracked > 100, away + " " + inside + " " + tracked);
    }

    @Test
    void everyKindHasItsSensesAndItsWalk() {
        for (EntityType type : EntityType.values()) {
            FrozenPerceptionProfile a = FrozenPerceptionProfile.forType(type);
            PerceptionProfile b = PerceptionProfile.forType(type);
            assertEquals(a.toString().replace("Frozen", ""), b.toString(), type.name());
            if (!type.isLiving()) continue;
            StubMob walks = new StubMob(type), swims = new StubMob(type) {
                @Override
                public boolean canSwim() { return true; }
                @Override
                public float getGlideSinkSpeed() { return 2f; }
                @Override
                public float getMaxGlideDrop() { return 9f; }
                @Override
                public float getMaxStepUp() { return 1f; }
            };
            assertEquals(FrozenNavProfiles.forEntity(walks), NavProfiles.forEntity(walks), type.name());
            assertEquals(FrozenNavProfiles.forEntity(swims), NavProfiles.forEntity(swims), type.name());
        }
    }

    private World land() {
        World world = World.createDetached(new WorldConfiguration(), 481L);
        for (int x = -16; x < 16; x++) for (int z = -16; z < 16; z++) {
            world.setBlockRaw(x, 7, z, BlockType.STONE);
            int what = random.nextInt(6);
            if (what == 0) for (int y = 8; y < 9 + random.nextInt(4); y++) world.setBlockRaw(x, y, z, BlockType.STONE);
            if (what == 1) world.setBlockRaw(x, 8, z, BlockType.WATER);
            if (what == 2) world.setBlockRaw(x, 9 + random.nextInt(5), z, random.nextBoolean() ? BlockType.LEAVES : BlockType.STONE);
            if (what == 3) world.setBlockRaw(x, 8, z, BlockType.OAK_STAIRS);
        }
        return world;
    }

    @Test
    void whatIsAroundIsTheSame() {
        World world = land();
        world.setDaylightSource(() -> 0.4);
        FrozenSightLine was = new FrozenSightLine();
        SightLine is = new SightLine();
        int ground = 0, water = 0, seen = 0, through = 0, covered = 0;
        for (int i = 0; i < 4_000; i++) {
            Vector3d p = place(18), q = place(18);
            same(FrozenGroundProbe.groundLevel(world, p.x, p.z, p.y), GroundProbe.groundLevel(world, p.x, p.z, p.y), "ground");
            same(FrozenGroundProbe.waterSurface(world, p.x, p.y, p.z), GroundProbe.waterSurface(world, p.x, p.y, p.z), "water");
            same(FrozenAirProbe.columnPeak(world, p.x, p.z, p.y), AirProbe.columnPeak(world, p.x, p.z, p.y), "peak");
            same(FrozenAirProbe.localCoverTop(world, p, i % 4), AirProbe.localCoverTop(world, p, i % 4), "cover");
            assertEquals(FrozenAirProbe.isCovered(world, p, 1.5f), AirProbe.isCovered(world, p, 1.5f));
            assertEquals(FrozenAirProbe.isClear(world, p.x, p.y, p.z, 1.5f), AirProbe.isClear(world, p.x, p.y, p.z, 1.5f));
            boolean plain = was.clear(world, p, q, false), leaves = was.clear(world, p, q, true);
            assertEquals(plain, is.clear(world, p, q, false));
            assertEquals(leaves, is.clear(world, p, q, true));
            float light = FrozenLightProbe.SKY.lightAt(world, p);
            same(light, com.stonebreak.abi.MindsAbi.sbg_around_light(Place.of(world).handle(), p.x, p.y, p.z), "light");
            if (GroundProbe.groundLevel(world, p.x, p.z, p.y) > 8) ground++;
            if (GroundProbe.waterSurface(world, p.x, p.y, p.z) > 0) water++;
            if (plain) seen++;
            else if (leaves) through++;
            if (light < 0.4f) covered++;
        }
        assertTrue(ground > 100 && water > 100 && seen > 100 && through > 20 && covered > 100, ground + " " + water + " " + seen + " " + through + " " + covered);
        same(FrozenGroundProbe.groundLevel(null, 0, 0, 0), GroundProbe.groundLevel(null, 0, 0, 0), "nowhere");
        assertEquals(FrozenAirProbe.isClear(null, 0, 0, 0, 1), AirProbe.isClear(null, 0, 0, 0, 1));
        assertTrue(is.clear(null, new Vector3d(), new Vector3d(9), false));
    }

    /** A server's health that only writes down who was hit. */
    private static ServerHealthHandler health(List<String> log) {
        ServerHealthHandler health = mock(ServerHealthHandler.class);
        when(health.hurt(any(), anyFloat(), anyByte(), anyLong(), any())).thenAnswer(c -> {
            log.add("hurt " + ((ServerPlayer) c.getArgument(0)).playerId() + " " + c.getArgument(1) + " " + c.getArgument(2));
            return 1f;
        });
        org.mockito.Mockito.doAnswer(c -> log.add("push " + ((ServerPlayer) c.getArgument(0)).playerId() + " " + c.getArgument(1) + " " + c.getArgument(2)))
            .when(health).knockback(any(), any(), anyFloat());
        when(health.hitByPlayerProjectile(any(), any(), any(), any())).thenAnswer(c -> {
            log.add("shot " + ((ServerPlayer) c.getArgument(0)).playerId() + " " + ((ServerPlayer) c.getArgument(1)).playerId() + " " + c.getArgument(2));
            return ((ServerPlayer) c.getArgument(1)).playerId() % 2 == 0;
        });
        return health;
    }

    @Test
    void playersAreKnownAndHitTheSame() {
        SimClock.use(() -> now);
        ServerLevel level = mock(ServerLevel.class);
        World world = land();
        when(level.world()).thenReturn(world);
        ServerWorldContext ctx = new ServerWorldContext(mock(com.openmason.engine.net.ConnectionRegistry.class));
        ctx.setServerLevel(level);
        List<String> wasDone = new ArrayList<>(), isDone = new ArrayList<>();
        PlayerLocator was = new FrozenServerPlayerLocator(ctx.players(), ctx, health(wasDone)), is = new ServerPlayerLocator(ctx.players(), ctx, health(isDone));
        List<ServerPlayer> all = new ArrayList<>();
        for (int id = 1; id <= 6; id++) {
            ServerPlayer p = new ServerPlayer(null, id * 7919);
            p.serverStats().restore(id % 2 == 0 ? "rogue" : "mage", List.of(id % 2 == 0 ? "rogue" : "mage"), Map.of(), Map.of("stealth", id), Set.of(), 0, 0, 0,
                new int[] {10, 10, 10, 10, 10, 10}, 0, id, 0);
            all.add(p);
        }
        int found = 0;
        for (int i = 0; i < 6_000; i++) {
            now += 50_000_000L;
            ServerPlayer p = all.get(random.nextInt(all.size()));
            switch (random.nextInt(12)) {
                case 0 -> ctx.addPlayer(p);
                case 1 -> { if (random.nextInt(4) == 0) ctx.removePlayer(p); }
                case 2 -> p.markHandshakeDone();
                case 3 -> p.setDead(random.nextInt(4) == 0);
                case 4 -> p.setObserver(random.nextInt(4) == 0);
                case 5 -> p.setMovementFlags((short) (random.nextInt(4) * PlayerStateFlags.STEALTHED | (random.nextBoolean() ? PlayerStateFlags.SPRINTING : 0)));
                default -> {
                    Vector3d at = place(8);
                    p.updateState(at.x, at.y, at.z, near(180), near(89));
                }
            }
            Vector3d from = random.nextBoolean() ? new Vector3d(p.x(), p.y() + random.nextDouble() * 2.5, p.z()) : place(8), eye = place(8);
            int id = random.nextInt(3) == 0 ? PlayerLocator.NEAREST : random.nextInt(8) == 0 ? 5 : p.playerId();
            Vector3d nearest = was.nearestPlayer(from, new Vector3d());
            assertEquals(nearest, is.nearestPlayer(from, new Vector3d()));
            if (nearest != null) found++;
            assertEquals(was.nearestPlayerSprinting(from), is.nearestPlayerSprinting(from));
            assertEquals(was.nearestPlayerStealthed(from), is.nearestPlayerStealthed(from));
            same(was.nearestPlayerLoudness(from), is.nearestPlayerLoudness(from), "loudness");
            assertEquals(was.playerPosition(id, from, new Vector3d()), is.playerPosition(id, from, new Vector3d()));
            assertEquals(was.playerLook(id, from, new Vector3f()), is.playerLook(id, from, new Vector3f()));
            assertEquals(was.canSeePlayer(id, from, eye), is.canSeePlayer(id, from, eye));
            assertEquals(was.canSeePlayerThroughLeaves(id, from, eye), is.canSeePlayerThroughLeaves(id, from, eye));
            List<Object> a = new ArrayList<>(), b = new ArrayList<>();
            was.forEachPlayer(from, 6f, a::add);
            is.forEachPlayer(from, 6f, b::add);
            assertEquals(a, b);
            assertEquals(was.hurtPlayer(id, from, 2f, 3f), is.hurtPlayer(id, from, 2f, 3f));
            int owner = random.nextBoolean() ? -1 : all.get(random.nextInt(all.size())).playerId();
            DamageRoll roll = new DamageRoll(random.nextInt(9), random.nextBoolean(), false);
            if (owner < 0 || ctx.player(owner) != null) {
                assertEquals(was.hitPlayerAt(from, 0.2f, roll, owner), is.hitPlayerAt(from, 0.2f, roll, owner));
            }
            assertEquals(was.ignitePlayerAt(from, 0.1f, 1f, 1f), is.ignitePlayerAt(from, 0.1f, 1f, 1f));
            assertEquals(wasDone, isDone);
        }
        assertTrue(found > 1000, "somebody was there " + found);
        for (String what : List.of("hurt", "push", "shot")) assertTrue(isDone.stream().filter(s -> s.startsWith(what)).count() > 50, what);
    }
}
