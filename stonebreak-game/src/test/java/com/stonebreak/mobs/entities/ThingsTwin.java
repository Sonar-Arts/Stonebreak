package com.stonebreak.mobs.entities;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.frozen.things.FrozenBlockDrop;
import com.stonebreak.frozen.things.FrozenEntity;
import com.stonebreak.frozen.things.FrozenEntityManager;
import com.stonebreak.frozen.things.FrozenFishingBobber;
import com.stonebreak.frozen.things.FrozenItemDrop;
import com.stonebreak.frozen.things.FrozenLightOrb;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.player.Player;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;

/**
 * Two worlds with the same land, creatures and chance. In the one lie and fly the drops, shots and areas as they were in Java, in the other those of
 * today. After every tick all of their values are compared bit for bit, and so is everything they told the server.
 */
final class ThingsTwin implements AutoCloseable {

    static final float TICK = 0.05f;
    static final int SIZE = 32, FLOOR = 10;

    /** One of the two, and what was heard in it. */
    final class Side {
        final TestWorld world;
        final EntityManager entities;
        final List<String> heard = new ArrayList<>();
        final List<StubMob> mobs = new ArrayList<>();
        final Body body;

        Side(long seed) {
            System.setProperty(WorldRandom.SEED_PROPERTY, Long.toString(seed));
            try {
                world = new TestWorld(new WorldConfiguration(8, 4), 1L, true);
            } finally {
                System.clearProperty(WorldRandom.SEED_PROPERTY);
            }
            entities = new EntityManager(world);
            body = new Body(world);
        }
    }

    /**
     * The turn of the old things in the real list, after the creatures and before those are pushed apart. It also stands in for an old arrow or bobber
     * while the world moves it: that part is not what is compared here.
     */
    private static final class Body extends Entity {
        private Runnable turn;

        Body(World world) {
            super(world, new Vector3d());
        }

        @Override
        public void update(float deltaTime) {
            turn.run();
            setPosition(0, 64, 0);
        }

        @Override
        public boolean isSelfPropelled() {
            return true;
        }

        @Override
        public EntityType getType() {
            return EntityType.ARROW;
        }

        void move(FrozenEntity e) {
            setPosition(e.getPosition());
            setVelocity(e.getVelocity());
            setSize(e.getWidth(), e.getHeight(), e.getLength());
            setOnGround(e.isOnGround());
            setSubmersion(e.getSubmersion());
            EntityCollision.applyEntityPhysics(this, TICK);
            e.setPosition(getPosition());
            e.setVelocity(getVelocity());
            e.setOnGround(isOnGround());
            e.setSubmersion(getSubmersion());
        }
    }

    final Side old, now;
    final FrozenEntityManager before;
    /** How often what happened. */
    final Map<String, Integer> seen = new TreeMap<>();
    private Side ticking;
    private final MockedStatic<MultiplayerSession> session;
    private MockedStatic<Game> game;
    int tick;

    ThingsTwin(long seed) {
        old = new Side(seed);
        now = new Side(seed);
        before = new FrozenEntityManager(old.world, old.entities);
        old.body.turn = this::turnOfTheOld;
        session = Mockito.mockStatic(MultiplayerSession.class);
        session.when(() -> MultiplayerSession.tryServerPickup(any(), anyFloat(), any())).thenAnswer(inv -> {
            Vector3dc at = inv.getArgument(0);
            NetItemStack stack = inv.getArgument(2);
            ticking.heard.add("pickup " + bits(at) + " " + inv.<Float>getArgument(1) + " " + stack);
            long chance = Double.doubleToLongBits(at.x() + tick) >>> 7;
            int taken = chance % 31 == 0 ? stack.count() : chance % 17 == 0 ? stack.count() / 2 : 0;
            if (taken > 0) count(taken == stack.count() ? "taken" : "partly taken");
            return taken;
        });
        session.when(() -> MultiplayerSession.sendKillCredit(anyInt(), any(), anyFloat(), anyBoolean(), any(), any())).thenAnswer(inv -> {
            DamageRoll roll = inv.getArgument(5);
            count(inv.<Boolean>getArgument(3) ? "killed" : "credited");
            ticking.heard.add("credit " + inv.getArgument(0) + " mob " + ticking.mobs.indexOf(inv.<LivingEntity>getArgument(1)) + " " + bits(inv.<Float>getArgument(2))
                + inv.getArgument(3) + inv.getArgument(4) + bits(roll.amount()) + roll.crit() + roll.saved());
            return null;
        });
    }

    void count(String what) {
        if (ticking == null || ticking == now) seen.merge(what, 1, Integer::sum);
    }

    @Override
    public void close() {
        session.close();
        if (game != null) game.close();
        old.world.cleanup();
        now.world.cleanup();
    }

    // ---- The same in both ------------------------------------------------------------------------------------------------------------------

    void block(int x, int y, int z, BlockType type, String state) {
        for (Side s : List.of(old, now)) {
            s.world.setBlockAt(x, y, z, type);
            if (state != null) s.world.setRawBlockStateAt(x, y, z, state);
        }
    }

    /** A floor with steps, holes, plants, snow, halves, doors, trees, walls and water that flows. */
    void land(Random r) {
        for (Side s : List.of(old, now)) {
            for (int x = 0; x < SIZE; x++) {
                for (int z = 0; z < SIZE; z++) {
                    s.world.setBlockRaw(x, FLOOR - 1, z, BlockType.STONE);
                    s.world.setBlockRaw(x, FLOOR, z, BlockType.STONE);
                }
            }
        }
        BlockType slab = BlockType.getByObjectId("stonebreak:oak_slab");
        String[] facings = {"^", "^facing=EAST", "^facing=SOUTH", "^facing=WEST"};
        for (int i = 0; i < 260; i++) {
            int x = r.nextInt(SIZE), z = r.nextInt(SIZE), y = FLOOR + 1;
            switch (r.nextInt(11)) {
                case 0 -> block(x, y, z, BlockType.OAK_STAIRS, facings[r.nextInt(4)]);
                case 1 -> {
                    block(x, y, z, BlockType.SNOW, null);
                    int layers = 1 + r.nextInt(7);
                    for (Side s : List.of(old, now)) s.world.getSnowLayerManager().setSnowLayers(x, y, z, layers);
                }
                case 2 -> block(x, y, z, slab, r.nextBoolean() ? null : "half=top");
                case 3 -> block(x, y, z, BlockType.ROSE, null);
                case 4 -> block(x, y, z, BlockType.WILDGRASS, null);
                case 5 -> block(x, y, z, BlockType.OAK_DOOR, null);
                case 6 -> block(x, y, z, BlockType.CHEST, null);
                case 7 -> {
                    for (int h = 0; h < 4; h++) block(x, y + h, z, h < 3 ? BlockType.WOOD : BlockType.LEAVES, null);
                    block(Math.min(x + 1, SIZE - 1), y + 3, z, BlockType.LEAVES, null);
                }
                case 8 -> {
                    for (int h = 0; h < 1 + r.nextInt(3); h++) block(x, y + h, z, BlockType.STONE, null);
                }
                case 9 -> block(x, FLOOR, z, BlockType.AIR, null);
                default -> {
                    if (i % 4 == 0) block(x, y, z, BlockType.WATER, null);
                }
            }
        }
        for (Side s : List.of(old, now)) {
            s.world.advance(WorldAbi.SBG_SYSTEM_WATER, 60);
            s.world.setEntityManager(s.entities); // not before: the water washes flowers away
        }
    }

    /** Creatures, too far from each other to push. */
    void creatures(Random r, EntityType... types) {
        for (int x = 3; x < SIZE; x += 6) {
            for (int z = 3; z < SIZE; z += 6) {
                EntityType type = types[r.nextInt(types.length)];
                Vector3d at = new Vector3d(x + r.nextDouble(), FLOOR + 4 + type.getLegHeight(), z + r.nextDouble());
                boolean ally = r.nextInt(6) == 0;
                for (Side s : List.of(old, now)) {
                    StubMob mob = new StubMob(type, at, s.world) {
                        @Override
                        public boolean isPlayerAttackable() {
                            return !ally && super.isPlayerAttackable();
                        }
                    };
                    mob.setMaxHealth(60);
                    mob.setHealth(60);
                    s.mobs.add(mob);
                    s.entities.addEntity(mob);
                }
            }
        }
    }

    /** Players at {@code feet}: who stands where changes in both at once. */
    void players(List<Vector3d> feet) {
        for (Side s : List.of(old, now)) {
            s.world.setPlayerLocator(new PlayerLocator() {
                @Override
                public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
                    Vector3d best = null;
                    for (Vector3d p : feet) if (best == null || p.distance(from) < best.distance(from)) best = p;
                    return best == null ? null : out.set(best);
                }

                @Override
                public Vector3d playerPosition(int id, Vector3dc from, Vector3d out) {
                    return id < 0 ? nearestPlayer(from, out) : id < feet.size() ? out.set(feet.get(id)) : null;
                }

                private boolean in(Vector3dc point, float margin, int but) {
                    for (int i = 0; i < feet.size(); i++) {
                        Vector3d p = feet.get(i);
                        if (i != but && Math.abs(point.x() - p.x) <= 0.3 + margin && Math.abs(point.z() - p.z) <= 0.3 + margin
                            && point.y() >= p.y - margin && point.y() <= p.y + 1.8 + margin) return true;
                    }
                    return false;
                }

                @Override
                public boolean hitPlayerAt(Vector3dc point, float margin, DamageRoll roll, int owner) {
                    boolean hit = in(point, margin, owner);
                    s.heard.add("hit " + bits(point) + bits(margin) + bits(roll.amount()) + roll.crit() + owner + hit);
                    if (hit) count(owner < 0 ? "player hit" : "player hit by another");
                    return hit;
                }

                @Override
                public boolean ignitePlayerAt(Vector3dc point, float margin, float seconds, float damagePerSecond) {
                    s.heard.add("burn " + bits(point) + bits(margin) + bits(seconds) + bits(damagePerSecond));
                    count("player burns");
                    return in(point, margin, -1);
                }
            });
        }
    }

    /** No server: the worlds are the ones on the screen, and the player here stands at {@code feet}. */
    void alone(Vector3d feet) {
        game = Mockito.mockStatic(Game.class);
        Player player = Mockito.mock(Player.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(player.getPosition()).thenAnswer(inv -> new Vector3d(feet));
        Mockito.when(player.isDead()).thenReturn(false);
        Mockito.doAnswer(inv -> {
            count("the player here hit");
            return ticking.heard.add("hurt" + bits(inv.<Float>getArgument(0)));
        }).when(player).damage(anyFloat());
        com.stonebreak.player.combat.ranger.RangerAbilityController ranger = player.getRangerAbilities();
        Mockito.doAnswer(inv -> {
            count("his arrow hit");
            return ticking.heard.add("arrow in " + ticking.mobs.indexOf(inv.<LivingEntity>getArgument(1)));
        }).when(ranger).onPlayerArrowHit(any(), any());
        Mockito.when(player.getRangerAbilities()).thenReturn(ranger);
        game.when(Game::getPlayer).thenReturn(player);
        game.when(Game::getWorld).thenAnswer(inv -> ticking == null ? null : ticking.world);
    }

    void add(Function<World, ? extends FrozenEntity> then, Function<World, ? extends Entity> today) {
        before.addEntity(then.apply(old.world));
        now.entities.addEntity(today.apply(now.world));
    }

    // ---- The tick --------------------------------------------------------------------------------------------------------------------------

    void tick() {
        if (tick++ == 0) old.entities.addEntity(old.body); // after the creatures
        ticking = old;
        old.entities.update(TICK);
        ticking = now;
        now.entities.update(TICK);
        ticking = null;
        compare();
    }

    private void turnOfTheOld() {
        before.all.addAll(before.coming);
        before.coming.clear();
        List<FrozenEntity> gone = new ArrayList<>();
        for (FrozenEntity e : List.copyOf(before.all)) {
            if (!e.isAlive()) {
                gone.add(e);
                continue;
            }
            e.update(TICK);
            if (e.getY() < WorldConfiguration.MIN_Y - 16) {
                e.setAlive(false);
            } else if (!(e.isSelfPropelled() || e instanceof FrozenBlockDrop || e instanceof FrozenItemDrop
                || e instanceof FrozenFishingBobber bobber && bobber.isSettled())) {
                old.body.move(e);
            }
        }
        before.all.removeAll(gone);
    }

    private void compare() {
        List<Entity> today = now.entities.getAllEntities().stream().filter(e -> !(e instanceof LivingEntity)).toList();
        String when = "tick " + tick;
        assertEquals(before.all.stream().map(e -> e.getType().name()).toList(), today.stream().map(e -> e.getType().name()).toList(), when);
        for (int i = 0; i < today.size(); i++) {
            FrozenEntity a = before.all.get(i);
            Entity b = today.get(i);
            String what = when + ", " + i + " " + b.getType();
            if (a instanceof FrozenLightOrb) {
                // The spring uses Math.exp, which a JVM may have from its processor: the last bits of a double can differ.
                assertEquals(0, a.getPosition().distance(b.getPosition()), 1e-9, what);
                seen.merge(a.getPosition().equals(b.getPosition()) ? "orb at the same place" : "orb a last bit off", 1, Integer::sum);
            } else {
                assertEquals(bits(a.getPosition()), bits(b.getPosition()), what + " at");
            }
            assertEquals(values(a), values(b), what);
            assertEquals(a.networkVisualState(), b.networkVisualState(), what);
            assertEquals(a.random().nextLong(), b.random().nextLong(), what + ": chance");
        }
        for (int i = 0; i < now.mobs.size(); i++) assertEquals(creature(old.mobs.get(i)), creature(now.mobs.get(i)), when + ", mob " + i);
        assertEquals(old.heard, now.heard, when);
        old.heard.clear();
        now.heard.clear();
    }

    private static String creature(StubMob m) {
        return bits(m.getPosition()) + bits(m.getVelocity()) + bits(m.getHealth()) + m.isAlive() + Integer.toBinaryString(m.getStatusEffectBits()) + " "
            + m.random().nextInt();
    }

    private static String values(FrozenEntity e) {
        String all = bits(e.getVelocity()) + bits(e.getYaw()) + bits(e.getScale()) + bits(e.getAge()) + bits(e.getHealth()) + bits(e.getMaxHealth()) + bits(e.getWidth())
            + bits(e.getHeight()) + bits(e.getLength()) + e.isAlive() + e.isOnGround() + e.isInWater() + e.getOwnerPlayerId();
        return all + switch (e) {
            case FrozenBlockDrop d -> d.getStackCount() + bits(d.getDespawnTimer()) + bits(d.getHoverPhase());
            case FrozenItemDrop d -> d.getStackCount() + bits(d.getDespawnTimer()) + bits(d.getHoverPhase());
            case com.stonebreak.frozen.things.FrozenFireBolt b -> b.isImpacted() + " " + b.hasHeading() + bits(b.getHeading(new Vector3f()));
            case com.stonebreak.frozen.things.FrozenRuneBolt b -> b.isImpacted() + "";
            case FrozenFishingBobber b -> b.isSettled() + " " + b.isFishBiting() + bits(b.getBobOffset());
            case FrozenLightOrb o -> o.isShattered() + bits(o.getSecondsLeft());
            case com.stonebreak.frozen.things.FrozenArrow a -> bits(a.heading());
            default -> "";
        };
    }

    private static String values(Entity e) {
        String all = bits(e.getVelocity()) + bits(e.getYaw()) + bits(e.getScale()) + bits(e.getAge()) + bits(e.getHealth()) + bits(e.getMaxHealth()) + bits(e.getWidth())
            + bits(e.getHeight()) + bits(e.getLength()) + e.isAlive() + e.isOnGround() + e.isInWater() + e.getOwnerPlayerId();
        return all + switch (e) {
            case Drop d -> d.getStackCount() + bits(d.getDespawnTimer()) + bits(d.getHoverPhase());
            case FireBolt b -> b.isImpacted() + " " + b.hasHeading() + bits(b.getHeading(new Vector3f()));
            case RuneBolt b -> b.isImpacted() + "";
            case FishingBobber b -> b.isSettled() + " " + b.isFishBiting() + bits(b.getBobOffset());
            case LightOrb o -> o.isShattered() + bits(o.getSecondsLeft());
            case Arrow a -> bits(a.heading());
            default -> "";
        };
    }

    static String bits(float v) {
        return " " + v + "/" + Integer.toHexString(Float.floatToRawIntBits(v)) + " ";
    }

    static String bits(Vector3f v) {
        return bits(v.x) + bits(v.y) + bits(v.z);
    }

    static String bits(Vector3dc v) {
        return " " + v.x() + "/" + Long.toHexString(Double.doubleToRawLongBits(v.x())) + " " + v.y() + "/" + Long.toHexString(Double.doubleToRawLongBits(v.y()))
            + " " + v.z() + "/" + Long.toHexString(Double.doubleToRawLongBits(v.z())) + " ";
    }
}
