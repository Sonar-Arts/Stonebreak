package com.stonebreak.mobs.entities.ai;

import com.openmason.engine.nav.NavPath;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenAiContext;
import com.stonebreak.frozen.FrozenAirSteering;
import com.stonebreak.frozen.FrozenAirborneMotion;
import com.stonebreak.frozen.FrozenAwarenessController;
import com.stonebreak.frozen.FrozenBehavior;
import com.stonebreak.frozen.FrozenCloseIn;
import com.stonebreak.frozen.FrozenLoudness;
import com.stonebreak.frozen.FrozenMinds;
import com.stonebreak.frozen.FrozenMobAI;
import com.stonebreak.frozen.FrozenNoiseBus;
import com.stonebreak.frozen.FrozenPathAgent;
import com.stonebreak.frozen.FrozenReachWatch;
import com.stonebreak.frozen.FrozenServerPlayerLocator;
import com.stonebreak.frozen.FrozenSteering;
import com.stonebreak.frozen.FrozenThreatSense;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.entities.ai.behavior.CloseIn;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.behavior.ThreatSense;
import com.stonebreak.mobs.entities.ai.nav.AirSteering;
import com.stonebreak.mobs.entities.ai.nav.AirborneMotion;
import com.stonebreak.mobs.entities.ai.nav.PathAgent;
import com.stonebreak.mobs.entities.ai.nav.ReachWatch;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.mobs.entities.ai.perception.NoiseBus;
import com.stonebreak.mobs.entities.status.StatusEffectType;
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
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * libstonebreak's minds ({@code stonebreak/minds.h}) notice, choose, walk and fly as the Java ones did that they replaced ({@code frozen/Frozen*}): two
 * worlds that are alike, the same players walking about in both, and behaviours that do everything they can at random. Every answer a behaviour gets,
 * every call it gets, and all values of every creature, its random seed too, are compared after every tick, to the bit.
 */
class MindsParityTest {

    private static final float TICK = 0.05f;
    private static final int TOP = 10;

    private long now;

    @BeforeEach
    void ownClock() {
        SimClock.use(() -> now);
    }

    @AfterEach
    void realClock() {
        SimClock.use(null);
        FrozenMinds.forget();
    }

    // ---- What a behaviour can do, on both sides ---------------------------------------------------------------------------------------------

    private interface Doings {
        Random random();
        float dt();
        Vector3d nearest();
        float toNearest();
        Vector3d target();
        boolean alerted();
        boolean sprints();
        boolean sees(Vector3dc eye, boolean leaves);
        boolean hurts(float amount, float push);
        Vector3d attacker();
        float face(Vector3dc point, float turn);
        void goTo(Vector3dc goal, float near, float speed);
        void stay();
        int status();
        boolean reaches();
        boolean searchedOut();
        Vector3d goal();
        int cursor();
        boolean lost(float distance);
        void freshWatch();
        void steer(Vector3f way, float speed, boolean hops);
        boolean rise();
        void halt();
        float turnLeft(Vector3f way);
        boolean closeIn(Vector3dc point, float hold, float speed);
        Vector3d threat(float range);
        NavPath path();
        LivingEntity self();
    }

    private static final class New implements Doings {
        private final AiContext c;
        private final ReachWatch reach = new ReachWatch();
        private final CloseIn closing = new CloseIn();
        private final ThreatSense fear;
        New(AiContext c, ThreatSense fear) { this.c = c; this.fear = fear; }
        public Random random() { return c.random(); }
        public float dt() { return c.deltaTime(); }
        public Vector3d nearest() { return c.nearestPlayer(); }
        public float toNearest() { return c.distanceToNearestPlayer(); }
        public Vector3d target() { return c.targetPlayer(); }
        public boolean alerted() { return c.alertedToPlayer(); }
        public boolean sprints() { return c.nearestPlayerSprinting(); }
        public boolean sees(Vector3dc eye, boolean leaves) { return leaves ? c.canSeeTargetThroughLeaves(eye) : c.canSeeTarget(eye); }
        public boolean hurts(float amount, float push) { return c.hurtTarget(amount, push); }
        public Vector3d attacker() { return c.attacker(); }
        public float face(Vector3dc point, float turn) { return c.facePoint(point, turn); }
        public void goTo(Vector3dc goal, float near, float speed) { c.nav().moveTo(goal, near, speed); }
        public void stay() { c.nav().stop(); }
        public int status() { return c.nav().status().ordinal(); }
        public boolean reaches() { return c.nav().routeReachesGoal(); }
        public boolean searchedOut() { return c.nav().routeSearchedOut(); }
        public Vector3d goal() { return c.nav().goal(new Vector3d(Double.NaN)); }
        public int cursor() { return c.nav().cursor(); }
        public boolean lost(float distance) { return reach.outOfReach(c.nav(), distance); }
        public void freshWatch() { reach.reset(); }
        public void steer(Vector3f way, float speed, boolean hops) { c.steering().steerAlong(way, speed, c.deltaTime(), hops); }
        public boolean rise() { return c.steering().requestJump(); }
        public void halt() { c.steering().stopMoving(); }
        public float turnLeft(Vector3f way) { return c.steering().yawErrorTo(way); }
        public boolean closeIn(Vector3dc point, float hold, float speed) { return closing.toward(c, point, hold, speed); }
        public Vector3d threat(float range) { return fear.nearest(c, range, new Vector3d()); }
        public NavPath path() { return c.nav().path(); }
        public LivingEntity self() { return c.entity(); }
    }

    private static final class Old implements Doings {
        private final FrozenAiContext c;
        private final FrozenReachWatch reach = new FrozenReachWatch();
        private final FrozenCloseIn closing = new FrozenCloseIn();
        private final FrozenThreatSense fear;
        Old(FrozenAiContext c, FrozenThreatSense fear) { this.c = c; this.fear = fear; }
        public Random random() { return c.random(); }
        public float dt() { return c.deltaTime(); }
        public Vector3d nearest() { return c.nearestPlayer(); }
        public float toNearest() { return c.distanceToNearestPlayer(); }
        public Vector3d target() { return c.targetPlayer(); }
        public boolean alerted() { return c.alertedToPlayer(); }
        public boolean sprints() { return c.nearestPlayerSprinting(); }
        public boolean sees(Vector3dc eye, boolean leaves) { return leaves ? c.canSeeTargetThroughLeaves(eye) : c.canSeeTarget(eye); }
        public boolean hurts(float amount, float push) { return c.hurtTarget(amount, push); }
        public Vector3d attacker() { return c.attacker(); }
        public float face(Vector3dc point, float turn) { return c.facePoint(point, turn); }
        public void goTo(Vector3dc goal, float near, float speed) { c.nav().moveTo(goal, near, speed); }
        public void stay() { c.nav().stop(); }
        public int status() { return c.nav().status().ordinal(); }
        public boolean reaches() { return c.nav().routeReachesGoal(); }
        public boolean searchedOut() { return c.nav().routeSearchedOut(); }
        public Vector3d goal() { return c.nav().goal(new Vector3d(Double.NaN)); }
        public int cursor() { return c.nav().cursor(); }
        public boolean lost(float distance) { return reach.outOfReach(c.nav(), distance); }
        public void freshWatch() { reach.reset(); }
        public void steer(Vector3f way, float speed, boolean hops) { c.steering().steerAlong(way, speed, c.deltaTime(), hops); }
        public boolean rise() { return c.steering().requestJump(); }
        public void halt() { c.steering().stopMoving(); }
        public float turnLeft(Vector3f way) { return c.steering().yawErrorTo(way); }
        public boolean closeIn(Vector3dc point, float hold, float speed) { return closing.toward(c, point, hold, speed); }
        public Vector3d threat(float range) { return fear.nearest(c, range, new Vector3d()); }
        public NavPath path() { return c.nav().path(); }
        public LivingEntity self() { return c.entity(); }
    }

    /** A behaviour that does something else every second or so, and writes down all it is told and asked. Its numbers are its own, not the creature's. */
    private static final class Whim {
        final int index;
        final int priority;
        final float weight;
        final boolean legs, eyes;
        private final List<String> log;
        private final Map<String, Integer> seen;
        private final Random whims;
        private int doing;
        private float left;
        private final Vector3d goal = new Vector3d();

        Whim(int index, long seed, List<String> log, Map<String, Integer> seen) {
            this.index = index;
            this.log = log;
            this.seen = seen;
            whims = new Random(seed * 31 + index);
            priority = whims.nextInt(3) * 10;
            weight = whims.nextInt(4);
            int uses = whims.nextInt(4);
            legs = (uses & 1) != 0 || uses == 0;
            eyes = (uses & 2) != 0;
        }

        private void log(String what) { log.add(index + " " + what); }
        private boolean log(String what, boolean answer) {
            log(what + " " + answer);
            return answer;
        }
        private void saw(String what) { seen.merge(what, 1, Integer::sum); }

        boolean canStart(Doings d) { return log("start?", d.random().nextFloat() < (priority == 0 ? 0.02f : 0.3f) + d.dt()); }
        boolean goesOn(Doings d) { return log("on?", left > 0 && (priority > 0 || d.toNearest() > 1f)); }
        void stop(Doings d) {
            log("stop");
            if (legs && whims.nextBoolean()) d.stay();
        }
        int shows() { return log("shows", true) ? (index * 5 + doing) % MobBehaviorState.values().length : 0; }
        void hurt(Doings d, float damage) {
            log("hurt " + bits(damage) + " by " + text(d.attacker()));
            saw("hurt");
        }

        void start(Doings d) {
            log("start");
            left = 0.5f + whims.nextFloat() * 5f;
            doing = whims.nextInt(6);
            Vector3d self = d.self().getPosition();
            goal.set(self).add(whims.nextInt(25) - 12, whims.nextInt(5) - 2, whims.nextInt(25) - 12);
            d.freshWatch();
        }

        void tick(Doings d, float dt) {
            left -= dt;
            Vector3d self = d.self().getPosition();
            log("tick " + doing + " " + bits(dt) + " " + text(d.nearest()) + " " + text(d.target()) + " " + d.alerted() + d.sprints());
            if (d.alerted() && d.target() != null) saw("alerted to somebody");
            Vector3d threat = d.threat(8f);
            log("threat " + text(threat));
            if (threat != null) saw("threat");
            if (!legs) {
                log("face " + bits(d.face(whims.nextBoolean() ? d.target() : goal, whims.nextInt(3) * 90f)));
                Vector3d eye = new Vector3d(self).add(0, 1, 0);
                boolean plain = d.sees(eye, false), leaves = d.sees(eye, true);
                log("sees " + plain + leaves);
                if (d.target() != null) saw(plain ? "sees" : leaves ? "sees through leaves" : "hidden");
                return;
            }
            Vector3f way = new Vector3f((float) (goal.x - self.x), 0, (float) (goal.z - self.z));
            if (way.lengthSquared() > 0.01f) way.normalize();
            switch (doing) {
                case 0, 1 -> d.goTo(goal, 1f, 0.5f + 0.25f * index);
                case 2 -> {
                    Vector3d after = d.target();
                    if (after != null) log("closed in " + d.closeIn(after, 2.5f, 1.2f));
                }
                case 3 -> d.steer(way, 0.8f, whims.nextInt(4) != 0);
                case 4 -> {
                    if (log("rise", d.rise())) saw("rise");
                    d.halt();
                }
                default -> {
                    if (log("hurts", d.hurts(1f, 2f))) saw("hurts a player");
                    d.face(goal, 180f);
                }
            }
            boolean lost = d.lost((float) self.distance(goal));
            int status = d.status();
            log("route " + status + " " + d.cursor() + d.reaches() + d.searchedOut() + lost + " " + text(d.goal()) + " left " + bits(d.turnLeft(way)) + " " + text(d.path()));
            saw("route " + PathAgent.Status.values()[status]);
            if (lost) saw("out of reach");
            if (!d.reaches()) saw("part of a way");
        }
    }

    private static Behavior whim(Whim w, java.util.function.Supplier<Doings> doings) {
        return new Behavior() {
            public int priority() { return w.priority; }
            public float weight() { return w.weight; }
            public EnumSet<Flag> flags() { return w.legs && w.eyes ? EnumSet.allOf(Flag.class) : EnumSet.of(w.legs ? Flag.MOVE : Flag.LOOK); }
            public boolean canStart(AiContext c) { return w.canStart(doings.get()); }
            public boolean shouldContinue(AiContext c) { return w.goesOn(doings.get()); }
            public void start(AiContext c) { w.start(doings.get()); }
            public void tick(AiContext c, float dt) { w.tick(doings.get(), dt); }
            public void stop(AiContext c) { w.stop(doings.get()); }
            public MobBehaviorState animationState() { return MobBehaviorState.values()[w.shows()]; }
            public void onDamaged(AiContext c, float damage) { w.hurt(doings.get(), damage); }
        };
    }

    private static FrozenBehavior frozen(Whim w, java.util.function.Supplier<Doings> doings) {
        return new FrozenBehavior() {
            public int priority() { return w.priority; }
            public float weight() { return w.weight; }
            public EnumSet<Flag> flags() { return w.legs && w.eyes ? EnumSet.allOf(Flag.class) : EnumSet.of(w.legs ? Flag.MOVE : Flag.LOOK); }
            public boolean canStart(FrozenAiContext c) { return w.canStart(doings.get()); }
            public boolean shouldContinue(FrozenAiContext c) { return w.goesOn(doings.get()); }
            public void start(FrozenAiContext c) { w.start(doings.get()); }
            public void tick(FrozenAiContext c, float dt) { w.tick(doings.get(), dt); }
            public void stop(FrozenAiContext c) { w.stop(doings.get()); }
            public MobBehaviorState animationState() { return MobBehaviorState.values()[w.shows()]; }
            public void onDamaged(FrozenAiContext c, float damage) { w.hurt(doings.get(), damage); }
        };
    }

    // ---- Two worlds that are alike ----------------------------------------------------------------------------------------------------------

    private final class Side {
        final boolean old;
        final World world = World.createDetached(new WorldConfiguration(), 481L);
        final EntityManager entities = new EntityManager(world);
        final List<String> log = new ArrayList<>();
        final Map<String, Integer> seen = new TreeMap<>();
        final List<StubMob> mobs = new ArrayList<>();
        final List<Object> awareness = new ArrayList<>();
        PlayerLocator frozenPlayers;

        Side(boolean old, long seed, List<ServerPlayer> roster, int hills) {
            this.old = old;
            Random land = new Random(seed);
            for (int x = -24; x < 24; x++) for (int z = -24; z < 24; z++) {
                world.setBlockRaw(x, TOP - 1, z, BlockType.STONE);
                int what = land.nextInt(40), high = land.nextInt(3) + 1;
                if (what == 0) for (int y = TOP; y < TOP + high + hills; y++) world.setBlockRaw(x, y, z, land.nextBoolean() ? BlockType.STONE : BlockType.LEAVES);
                else if (what == 1) world.setBlockRaw(x, TOP, z, BlockType.STONE);
                else if (what == 2) world.setBlockRaw(x, TOP + 3, z, BlockType.STONE);
                else if (what == 3) world.setBlockRaw(x, TOP, z, BlockType.OAK_STAIRS);
                else if (what == 4) for (int y = TOP; y < TOP + 2; y++) world.setBlockRaw(x, y, z, BlockType.LEAVES);
                if (x > 10 && z > 10 && x < 20 && z < 20) for (int y = TOP - 1; y > TOP - 4; y--) world.setBlockRaw(x, y, z, BlockType.WATER);
            }
            world.setEntityManager(entities);
            ServerLevel level = mock(ServerLevel.class);
            when(level.world()).thenReturn(world);
            ServerWorldContext context = new ServerWorldContext(mock(com.openmason.engine.net.ConnectionRegistry.class));
            context.setServerLevel(level);
            world.setDaylightSource(() -> 0.5 + 0.5 * Math.cos(now / 4.0e9));
            if (old) frozenPlayers = new FrozenServerPlayerLocator(roster, context, mock(ServerHealthHandler.class));
            else world.setPlayerLocator(new ServerPlayerLocator(roster, context, mock(ServerHealthHandler.class)));
        }

        void mob(EntityType type, Vector3d at, long seed, boolean aware, boolean thinks) {
            StubMob mob = old ? new OldMob(type, at, world) : new StubMob(type, at, world) {
                @Override
                public void onDamage(float damage, DamageSource source) { if (getAI() != null) getAI().onDamaged(damage); }
                { if (thinks) mobAI = mind(this, seed, log, seen); }
            };
            mob.random().setSeed(seed);
            int index = mobs.size();
            mobs.add(mob);
            if (aware) {
                if (old) {
                    FrozenAwarenessController a = new FrozenAwarenessController(mob, com.stonebreak.frozen.FrozenPerceptionProfile.forType(EntityType.GOBLIN), frozenPlayers,
                        com.stonebreak.frozen.FrozenLightProbe.SKY, com.stonebreak.frozen.FrozenShoutRelay.WORLD, null);
                    a.addListener((m, from, to, shout) -> heard(index, from + ">" + to, shout));
                    FrozenMinds.aware(mob, a);
                    awareness.add(a);
                } else {
                    AwarenessController a = new AwarenessController(mob, com.stonebreak.mobs.entities.ai.perception.PerceptionProfile.forType(EntityType.GOBLIN));
                    a.addListener((m, from, to, shout) -> heard(index, from + ">" + to, shout));
                    mob.setAwareness(a);
                    awareness.add(a);
                }
            } else awareness.add(null);
            if (old && thinks) ((OldMob) mob).ai = oldMind(mob, seed, log, seen, frozenPlayers);
            entities.addEntity(mob);
        }

        private void heard(int who, String what, boolean shout) {
            log.add("mob " + who + " " + what + (shout ? " by shout" : ""));
            seen.merge(what + (shout ? " by shout" : ""), 1, Integer::sum);
        }

        void noise(Vector3d at, float loudness, int source) {
            if (old) FrozenNoiseBus.emitIn(world, at, loudness, source < 0 ? null : mobs.get(source));
            else NoiseBus.emitIn(world, at, loudness, source < 0 ? null : mobs.get(source));
        }

        void tick() {
            entities.update(TICK);
            if (old) FrozenMinds.paths(world).step();
        }

        String state(int i) {
            StubMob m = mobs.get(i);
            StringBuilder s = new StringBuilder("mob " + i + " " + text(m.getPosition()) + " " + bits(m.getYaw()) + " " + bits(m.velocityX()) + bits(m.velocityY()) + bits(m.velocityZ())
                + " " + bits(m.getHealth()) + m.isAlive() + m.isOnGround() + bits(m.getSubmersion()) + " " + m.getClipClock().snapshot() + " chance " + m.random().nextInt() + " effects "
                + m.getStatusEffectBits());
            Object a = awareness.get(i);
            if (a instanceof AwarenessController now) s.append(now.getState()).append(now.targetPlayerId()).append(now.caughtUnaware()).append(now.snapshot()).append(text(now.lastKnownPlayerPosition(new Vector3d())));
            if (a instanceof FrozenAwarenessController was) s.append(was.getState()).append(was.targetPlayerId()).append(was.caughtUnaware()).append(was.snapshot()).append(text(was.lastKnownPlayerPosition(new Vector3d())));
            return s.toString();
        }
    }

    private static MobAI mind(LivingEntity mob, long seed, List<String> log, Map<String, Integer> seen) {
        Doings[] doings = new Doings[1];
        List<Behavior> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) all.add(whim(new Whim(i, seed, log, seen), () -> doings[0]));
        Steering steering = new Steering(mob, 200f, 4f, 0.4f);
        PathAgent nav = new PathAgent(mob, steering);
        // Of the two contexts there are then, both use the mind of the agent.
        doings[0] = new New(new AiContext(mob, nav, mob.random(), PlayerLocator.ofWorld(mob)), ThreatSense.ofTypes(12f, EntityType.GOBLIN, EntityType.DIRE_VULTURE));
        return new MobAI(mob, nav, PlayerLocator.ofWorld(mob), mob.random(), all);
    }

    private static FrozenMobAI oldMind(LivingEntity mob, long seed, List<String> log, Map<String, Integer> seen, PlayerLocator players) {
        Doings[] doings = new Doings[1];
        List<FrozenBehavior> all = new ArrayList<>();
        FrozenThreatSense fear = FrozenThreatSense.ofTypes(12f, EntityType.GOBLIN, EntityType.DIRE_VULTURE);
        for (int i = 0; i < 6; i++) all.add(new Passing(frozen(new Whim(i, seed, log, seen), () -> doings[0]), c -> {
            if (doings[0] == null) doings[0] = new Old(c, fear);
        }));
        return new FrozenMobAI(mob, new FrozenPathAgent(mob, new FrozenSteering(mob, 200f, 4f, 0.4f)), players, mob.random(), all);
    }

    /** Takes the context from the first call: the frozen mind makes its own. */
    private record Passing(FrozenBehavior to, java.util.function.Consumer<FrozenAiContext> first) implements FrozenBehavior {
        public int priority() { return to.priority(); }
        public float weight() { return to.weight(); }
        public EnumSet<Flag> flags() { return to.flags(); }
        public boolean canStart(FrozenAiContext c) { first.accept(c); return to.canStart(c); }
        public boolean shouldContinue(FrozenAiContext c) { first.accept(c); return to.shouldContinue(c); }
        public void start(FrozenAiContext c) { first.accept(c); to.start(c); }
        public void tick(FrozenAiContext c, float dt) { first.accept(c); to.tick(c, dt); }
        public void stop(FrozenAiContext c) { first.accept(c); to.stop(c); }
        public MobBehaviorState animationState() { return to.animationState(); }
        public void onDamaged(FrozenAiContext c, float damage) { first.accept(c); to.onDamaged(c, damage); }
    }

    /** Thinks and is hurt as {@code LivingEntity.updateAI} and {@code LivingEntityCombat.damage} had it. */
    private static final class OldMob extends StubMob {
        FrozenMobAI ai;

        OldMob(EntityType type, Vector3dc at, World world) { super(type, at, world); }

        @Override
        protected void updateAI(float dt) {
            FrozenAwarenessController a = FrozenMinds.aware(this);
            if (a != null) a.update(dt);
            if (ai != null) ai.update(dt);
        }

        @Override
        public void onDamage(float damage, DamageSource source) {
            FrozenAwarenessController a = FrozenMinds.aware(this);
            if (!isAlive() && source != DamageSource.MOB) {
                FrozenNoiseBus.emitIn(getWorld(), getPosition(), FrozenLoudness.ofDeath(a != null && a.caughtUnaware()), this);
            }
            Vector3d from = getLastAttackerPosition();
            if (from != null && a != null && (source == DamageSource.PLAYER || source == DamageSource.ARCANE || source == DamageSource.ARROW)) a.onAttacked(from);
            if (ai != null) ai.onDamaged(damage);
        }
    }

    // ---- The comparisons --------------------------------------------------------------------------------------------------------------------

    private static String bits(float v) { return Integer.toHexString(Float.floatToRawIntBits(v)) + " "; }
    private static String text(Vector3d v) {
        return v == null ? "none" : Long.toHexString(Double.doubleToRawLongBits(v.x)) + "," + Long.toHexString(Double.doubleToRawLongBits(v.y)) + "," + Long.toHexString(Double.doubleToRawLongBits(v.z));
    }
    private static String text(NavPath path) {
        StringBuilder s = new StringBuilder("path " + path.isComplete());
        for (int i = 0; i < path.size(); i++) s.append(' ').append(path.x(i)).append(',').append(path.y(i)).append(',').append(path.z(i));
        return s.toString();
    }

    /** One life of a pack, two animals and three players; what happened in it is added to {@code seen}. */
    private void live(long seed, int ticks, Map<String, Integer> seen) {
        FrozenMinds.forget();
        List<ServerPlayer> roster = new ArrayList<>();
        Side[] sides = {new Side(true, seed, roster, 0), new Side(false, seed, roster, 0)};
        Random script = new Random(seed * 77);
        for (int id = 1; id <= 3; id++) {
            ServerPlayer p = new ServerPlayer(null, id);
            p.markHandshakeDone();
            p.updateState(script.nextInt(20) - 10, TOP, script.nextInt(20) - 10, 0, 0);
            p.serverStats().restore("rogue", List.of("rogue"), Map.of(), Map.of("stealth", id * 2), java.util.Set.of(), 0, 0, 0, new int[] {10, 10, 10, 10, 10, 10}, 0, 3, 0);
            roster.add(p);
        }
        EntityType[] types = {EntityType.GOBLIN, EntityType.GOBLIN, EntityType.GOBLIN, EntityType.COW, EntityType.SHEEP, EntityType.GOOSE};
        for (int i = 0; i < types.length; i++) {
            Vector3d at = new Vector3d(script.nextInt(24) - 12 + 0.5, TOP + 2.5, script.nextInt(24) - 12 + 0.5);
            long own = script.nextLong();
            for (Side s : sides) s.mob(types[i], at, own, i < 3, true);
        }
        for (int t = 0; t < ticks; t++) {
            now += 50_000_000L;
            // In every other life they go far away for a while, and it is quiet: whoever searches for them gives up.
            boolean away = seed % 2 == 0 && t >= ticks / 3 && t < ticks / 3 + 260;
            if (seed % 2 == 0 && (t == ticks / 3 || t == ticks / 3 + 260)) for (ServerPlayer p : roster) p.updateState(away ? 500 : 3, TOP, 2 * p.playerId(), 0, 0);
            for (ServerPlayer p : roster) {
                int what = script.nextInt(60);
                if (what < 25) p.updateState(p.x() + script.nextFloat() * 0.5 - 0.25, TOP, p.z() + script.nextFloat() * 0.5 - 0.25, script.nextInt(360), script.nextInt(120) - 60);
                else if (what == 25 && !away) p.updateState(script.nextInt(36) - 18, TOP, script.nextInt(36) - 18, 0, 0);
                else if (what == 26) p.setDead(script.nextInt(3) == 0);
                else if (what == 27) p.setObserver(script.nextInt(3) == 0);
                else if (what == 28) p.setMovementFlags((short) ((script.nextBoolean() ? PlayerStateFlags.STEALTHED : PlayerStateFlags.SPRINTING) | (script.nextInt(3) == 0 ? PlayerStateFlags.DODGE_NOISE : 0)));
                else if (what == 29) p.setMovementFlags((short) 0);
            }
            int event = script.nextInt(30), whom = script.nextInt(types.length);
            Vector3d where = new Vector3d(script.nextInt(30) - 15, TOP, script.nextInt(30) - 15);
            float loud = script.nextInt(11);
            ServerPlayer by = roster.get(script.nextInt(roster.size()));
            LivingEntity.DamageSource source = LivingEntity.DamageSource.values()[script.nextInt(LivingEntity.DamageSource.values().length)];
            for (Side s : sides) {
                if (event == 0 && !away) s.noise(where, loud, script.nextInt(1) - 1);
                if (event == 1 && !away) s.noise(s.mobs.get(whom).getPosition(), loud, whom);
                if (event == 2 && t % 3 == 0 && !away) s.mobs.get(whom).damage(t > ticks * 3 / 4 ? 1000f : 0.5f, source, t % 2 == 0 ? new Vector3d(by.x(), by.y(), by.z()) : null, false);
                if (event == 3) s.mobs.get(whom).applyStatusEffect(StatusEffectType.CRIPPLE, 2f, 0.5f);
                if (event == 4) s.mobs.get(whom).applyStatusEffect(StatusEffectType.FLAT_FOOTED, 5f, 1f);
                s.tick();
            }
            assertEquals(String.join("\n", sides[0].log), String.join("\n", sides[1].log), "seed " + seed + ", tick " + t);
            sides[0].log.clear();
            sides[1].log.clear();
            for (int i = 0; i < types.length; i++) assertEquals(sides[0].state(i), sides[1].state(i), "seed " + seed + ", tick " + t);
        }
        assertEquals(sides[0].seen, sides[1].seen);
        sides[1].seen.forEach((k, n) -> seen.merge(k, n, Integer::sum));
        for (Side s : sides) s.entities.cleanup();
    }

    private static void happened(Map<String, Integer> seen, int least, String... what) {
        for (String w : what) assertTrue(seen.getOrDefault(w, 0) >= least, w + ": " + seen);
    }

    @Test
    void aPackLivesAsItDid() {
        Map<String, Integer> seen = new TreeMap<>();
        for (long seed = 1; seed <= 4; seed++) live(seed, 500, seen);
        happened(seen, 1, "UNAWARE>SUSPICIOUS", "SUSPICIOUS>ALERTED", "ALERTED>SEARCHING", "SEARCHING>UNAWARE", "hurts a player", "hurt", "threat", "sees", "hidden", "rise", "alerted to somebody",
            "route SEARCHING", "route FOLLOWING", "route ARRIVED");
    }

    @Test
    @Tag("data")
    void packsLiveAsTheyDid() {
        Map<String, Integer> seen = new TreeMap<>();
        for (long seed = 100; seed < 200; seed++) live(seed, 1200, seen);
        System.out.println("[MindsParityTest] " + seen);
        happened(seen, 20, "UNAWARE>SUSPICIOUS", "UNAWARE>SUSPICIOUS by shout", "SUSPICIOUS>ALERTED", "UNAWARE>ALERTED by shout", "ALERTED>SEARCHING", "SEARCHING>ALERTED", "SEARCHING>UNAWARE",
            "hurts a player", "hurt", "threat", "sees", "sees through leaves", "hidden", "rise", "alerted to somebody", "route SEARCHING", "route FOLLOWING", "route ARRIVED", "route NO_PATH", "route STUCK",
            "out of reach", "part of a way");
    }

    // ---- In the air -------------------------------------------------------------------------------------------------------------------------

    private void fly(long seed, int ticks, boolean banks, float span, Map<String, Integer> seen) {
        FrozenMinds.forget();
        List<ServerPlayer> nobody = new ArrayList<>();
        Side was = new Side(true, seed, nobody, 9), is = new Side(false, seed, nobody, 9);
        Vector3d at = new Vector3d(-15.5, TOP + 4, -15.5);
        StubMob a = new StubMob(EntityType.DIRE_VULTURE, at, was.world), b = new StubMob(EntityType.DIRE_VULTURE, at, is.world);
        FrozenAirborneMotion oldMotion = new FrozenAirborneMotion(a);
        AirborneMotion motion = new AirborneMotion(b);
        FrozenAirSteering old = new FrozenAirSteering(a, oldMotion, new FrozenSteering(a, 90, 0, 0), new FrozenAirSteering.Tuning(5f, 4f, 120f, 20f, 3f, span, banks));
        AirSteering wings = new AirSteering(b, motion, new Steering(b, 90, 0, 0), new AirSteering.Tuning(5f, 4f, 120f, 20f, 3f, span, banks));
        Random script = new Random(seed);
        Vector3d goal = new Vector3d(18, TOP + 3, 18);
        int doing = 0;
        for (int t = 0; t < ticks; t++) {
            if (t % 60 == 0) {
                goal.set(script.nextInt(40) - 20, TOP + script.nextInt(10), script.nextInt(40) - 20);
                doing = script.nextInt(5);
                double cruise = TOP + script.nextInt(9);
                old.setCruiseAltitude(cruise);
                wings.setCruiseAltitude(cruise);
                float load = script.nextInt(3) == 0 ? 1.5f : 0;
                old.setLoad(load);
                wings.setLoad(load);
                if (script.nextInt(4) == 0) { old.reset(); wings.reset(); }
                if (script.nextInt(4) == 0) { old.releaseRoute(); wings.releaseRoute(); }
                if (script.nextInt(6) == 0) { oldMotion.clearContacts(); motion.clearContacts(); }
            }
            oldMotion.move(TICK);
            motion.move(TICK);
            switch (doing) {
                case 0, 1 -> { old.steerAlongRoute(goal, 8f, TICK); wings.steerAlongRoute(goal, 8f, TICK); }
                case 2 -> { old.steerDirect(goal, 8f, TICK); wings.steerDirect(goal, 8f, TICK); }
                case 3 -> { old.steerTo(goal, 6f, TICK); wings.steerTo(goal, 6f, TICK); }
                default -> {
                    assertEquals(text(old.routeTarget(goal, TICK, new Vector3d())), text(wings.routeTarget(goal, TICK, new Vector3d())));
                    Vector3f x = new Vector3f(script.nextFloat() - 0.5f, 0, script.nextFloat() - 0.5f).normalize(), y = new Vector3f(x);
                    old.bank(x, 90f, TICK);
                    wings.bank(y, 90f, TICK);
                    assertEquals(bits(x.x) + bits(x.y) + bits(x.z), bits(y.x) + bits(y.y) + bits(y.z));
                    old.faceTravel(x, TICK);
                    wings.faceTravel(y, TICK);
                }
            }
            old.applyStuckRecovery(TICK);
            wings.applyStuckRecovery(TICK);
            FrozenMinds.paths(was.world).step();
            is.world.pathfinding().step();
            assertEquals(text(a.getPosition()) + bits(a.velocityX()) + bits(a.velocityY()) + bits(a.velocityZ()) + bits(a.getYaw()) + oldMotion.blockedHorizontally() + oldMotion.blockedVertically()
                    + old.cruiseAltitude() + old.route().isFollowing() + old.route().cursor() + old.route().hasGoal() + text(old.route().goal(new Vector3d())) + text(old.route().path()),
                text(b.getPosition()) + bits(b.velocityX()) + bits(b.velocityY()) + bits(b.velocityZ()) + bits(b.getYaw()) + motion.blockedHorizontally() + motion.blockedVertically()
                    + wings.cruiseAltitude() + wings.route().isFollowing() + wings.route().cursor() + wings.route().hasGoal() + text(wings.route().goal(new Vector3d())) + text(wings.route().path()),
                "seed " + seed + ", tick " + t);
            if (motion.blockedHorizontally()) seen.merge("against a wall", 1, Integer::sum);
            if (wings.route().isFollowing()) seen.merge("along a route", 1, Integer::sum);
            if (wings.route().path().size() > 2) seen.merge("round something", 1, Integer::sum);
        }
    }

    @Test
    void theyFlyAsTheyDid() {
        Map<String, Integer> seen = new TreeMap<>();
        for (long seed = 1; seed <= 4; seed++) fly(seed, 600, seed % 2 == 0, seed > 2 ? 2f : 0f, seen);
        happened(seen, 20, "against a wall", "along a route", "round something");
    }

    @Test
    @Tag("data")
    void flocksFlyAsTheyDid() {
        Map<String, Integer> seen = new TreeMap<>();
        for (long seed = 100; seed < 200; seed++) fly(seed, 2000, seed % 2 == 0, seed % 3 == 0 ? 2f : 0f, seen);
        System.out.println("[MindsParityTest] " + seen);
        happened(seen, 1000, "against a wall", "along a route", "round something");
    }
}
