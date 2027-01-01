package com.stonebreak.mobs.entities;

import com.stonebreak.abi.LivingAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.frozen.living.FrozenEntity;
import com.stonebreak.frozen.living.FrozenEntityCollision;
import com.stonebreak.frozen.living.FrozenEntityManager;
import com.stonebreak.frozen.living.FrozenEntityType;
import com.stonebreak.frozen.living.FrozenLivingEntity;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.chicken.Chicken;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.openmason.engine.voxel.world.CubePos;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * libstonebreak's entities ({@code stonebreak/living.h}) live, are hurt, walk, swim, crowd, are saved and come and go as the Java ones did that they
 * replaced ({@code frozen/FrozenLiving*}, {@code FrozenEntity*}): the same random life on both sides in two worlds that are alike, with every value
 * compared after every tick, to the bit, and everything that was called, in its order. What hangs on a session or a screen (packets of a shadow, damage
 * numbers, sounds, noise) is not compared here.
 */
class LivingParityTest {

    private static final float TICK = 0.05f;
    private static final BlockType[] GROUND = {BlockType.STONE, BlockType.DIRT, BlockType.OAK_STAIRS, BlockType.SNOW, BlockType.ICE, BlockType.WATER, BlockType.WATER};
    private static final EntityType[] KINDS = {EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.GOOSE, EntityType.GOBLIN, EntityType.VESTIGE,
        EntityType.DIRE_VULTURE, EntityType.DIRE_VULTURE_CHICK, EntityType.BASS, EntityType.REMOTE_PLAYER};

    // ---- The two sides ----------------------------------------------------------------------------------------------------------------------

    /** What both have under the same name. */
    private interface Body {
        int id();
        Random random();
        Vector3d getPosition();
        Vector3f getVelocity();
        void setVelocity(Vector3f v);
        void setPosition(double x, double y, double z);
        void setYaw(float yaw);
        float getYaw();
        float getHealth();
        float getMaxHealth();
        void setHealth(float health);
        void setMaxHealth(float health);
        boolean isAlive();
        void setAlive(boolean alive);
        boolean isOnGround();
        boolean isInWater();
        float getSubmersion();
        float getAge();
        void setAge(float age);
        float getWidth();
        float getHeight();
        void setNetworkShadow(boolean shadow);
        void setNetworkId(int id);
        void damage(float amount);
        double[] box();
    }

    private interface Mob extends Body {
        float getMoveSpeed();
        float getMoveSpeedMultiplier();
        float getIncomingDamageMultiplier(DamageSource source);
        float getStatusEffectMagnitude(StatusEffectType type);
        int getStatusEffectBits();
        boolean isMoving();
        boolean isStunned();
        boolean isRooted();
        boolean isBewildered();
        void setBewildered(float seconds);
        float getJumpApexHeight();
        float getSwimStrokeReach();
        void jump();
        void swimUp();
        void recoil();
        boolean fly(float dt);
        boolean damage(float amount, DamageSource source);
        boolean damage(DamageRoll roll, DamageSource source, DamageType type, int weapon, Vector3dc attacker, boolean credit);
        void applyStatusEffect(StatusEffectType type, float seconds, float strength, int player);
        void removeStatusEffect(StatusEffectType type);
        void applyKnockback(Vector3f way, float across, float up);
        void applyNetworkStatus(float health, int bits);
        Vector3d getLastAttackerPosition();
        void turnOn(Mob victim);
        Mob victim();
        float[] clip();
        void play(int clip, boolean once);
    }

    /** A world and everybody in it, old or new. */
    private abstract static class Yard {
        final World world = World.createDetached(new WorldConfiguration(), 481L);
        final List<String> log = new ArrayList<>();
        final List<Body> all = new ArrayList<>();
        final Map<String, Integer> seen = new TreeMap<>();
        boolean fails;
        boolean birds;

        void hears(String what, Body who) {
            log.add(what + " " + who.id());
            seen.merge(what, 1, Integer::sum);
        }

        void saw(String what) { seen.merge(what, 1, Integer::sum); }

        abstract Body make(EntityType type, int id, Vector3dc at);
        abstract void add(Body who);
        abstract void remove(Body who);
        abstract void tick(float dt);
        abstract List<Integer> in();
        abstract List<Integer> coming();
        abstract List<Integer> near(Vector3dc at, double radius);
        abstract Integer nearest(Vector3dc at, EntityType type);
        abstract List<Integer> of(EntityType type);
        abstract List<Integer> creatures();
        abstract void clear(CubePos cube);
        abstract void saving(CubePos cube);
        abstract void leaves(CubePos cube);
        abstract void comesBack(CubePos cube, int firstId);
        abstract void ready(CubePos column);
        abstract Vector3d room(EntityType type, Vector3dc at, boolean waterAnimal);
        abstract void end();

        Body call(EntityType type, Vector3dc at, long seed) {
            Body b = make(type, all.size(), at);
            b.random().setSeed(seed);
            all.add(b);
            add(b);
            return b;
        }

        Mob mob(int from) {
            for (int i = 0; i < all.size(); i++) if (all.get((from + i) % all.size()) instanceof Mob m) return m;
            throw new AssertionError("no creature");
        }

        void throwsSometimes(Body who, int chance) {
            if (fails && who.random().nextInt(chance) == 0) {
                saw("failed");
                throw new IllegalStateException("of " + who.id());
            }
        }

        // What everybody does by itself, the same on both sides; what is left to chance is the entity's own.
        void thinks(Mob m) {
            hears("think", m);
            Random r = m.random();
            Vector3f v = m.getVelocity();
            int what = r.nextInt(60);
            if (what < 20) m.setVelocity(new Vector3f((r.nextFloat() - 0.5f) * 8 * m.getMoveSpeedMultiplier(), v.y, (r.nextFloat() - 0.5f) * 8));
            else if (what < 24) m.jump();
            else if (what < 32) m.swimUp();
            else if (what == 32) {
                Mob other = mob(r.nextInt(all.size()));
                saw("hit inside " + other.damage(r.nextFloat() * 2, DamageSource.values()[r.nextInt(11)]));
            } else if (what == 33) mob(r.nextInt(all.size())).applyKnockback(new Vector3f(r.nextFloat() - 0.5f, 0, r.nextFloat() - 0.5f), 4, 3);
            else if (what == 34) m.recoil();
            else if (what == 35 && all.size() < 400) { call(EntityType.CHICKEN, m.getPosition().add(0.25, 1, 0), r.nextLong()); saw("called inside"); }
            else if (what == 36 && r.nextInt(6) == 0) { remove(m); saw("left inside"); }
            else if (what == 37 && r.nextInt(6) == 0) { remove(all.get(r.nextInt(all.size()))); saw("removed inside"); }
            else if (what == 38) m.play(r.nextInt(5), r.nextBoolean());
            else if (what == 39) m.applyStatusEffect(StatusEffectType.values()[r.nextInt(17)], r.nextFloat() * 3, r.nextFloat() * 2, r.nextInt(3) - 1);
            m.setYaw(m.getYaw() + r.nextFloat() * 20 - 10);
            throwsSometimes(m, 900);
        }

        void dies(Body m) {
            hears("died", m);
            throwsSometimes(m, 12);
        }

        void isHurt(Mob m, float dealt, DamageSource source) {
            log.add("hurt " + m.id() + " " + bits(dealt) + " " + source + " alive " + m.isAlive());
            saw("hurt by " + source);
            if (m.id() % 3 == 0) m.recoil();
            if (m.id() % 10 == 4) saw("hit again " + m.damage(0.5f, DamageSource.UNKNOWN));
            throwsSometimes(m, 40);
        }

        void joined(Body b) {
            hears("joined", b);
            if (b.id() % 17 == 5) { remove(b); saw("removed as it joined"); }
        }

        void left(Body b) {
            hears("left", b);
            if (b.id() % 7 == 3) remove(all.get((b.id() * 31 + 1) % all.size()));
            if (b.id() % 11 == 6 && b.isAlive() && b.random().nextInt(3) > 0) { add(b); saw("came back at once"); }
        }
    }

    private static boolean glides(int id) { return id % 5 == 0; }
    private static boolean climbs(int id) { return id % 7 == 0; }
    private static boolean flies(int id) { return id % 6 == 1; }
    private static boolean tough(int id) { return id % 13 == 2; }

    // ---- As it was ----

    private static final class Old extends Yard {
        final FrozenEntityManager em = new FrozenEntityManager(world) {
            @Override
            protected byte[] keep(CubePos cube, List<FrozenEntity> some) {
                if (some.isEmpty()) return null;
                kept.put(cube, some.stream().map(e -> new Kept((OldMob) e)).toList());
                return new byte[] {1};
            }

            @Override
            protected void restore(CubePos cube, byte[] section) {
                int id = first;
                for (Kept k : kept.get(cube)) {
                    OldMob back = (OldMob) make(EntityType.CHICKEN, id, k.position);
                    // As EntitySerializer.deserializeChicken did.
                    back.setPosition(k.position);
                    back.setVelocity(k.velocity);
                    back.setRotation(k.rotation);
                    back.setHealth(k.health);
                    back.setMaxHealth(k.maxHealth);
                    back.setAlive(true);
                    back.setAge(k.age);
                    back.random().setSeed(id++);
                    all.add(back);
                    addEntity(back);
                }
            }

            @Override
            protected void firstAnimals(long cx, long cz) { saw("first animals"); }
        };
        final Map<CubePos, List<Kept>> kept = new HashMap<>();
        int first;

        record Kept(Vector3d position, Vector3f velocity, Vector3f rotation, float health, float maxHealth, float age) {
            Kept(OldMob m) { this(m.getPosition(), m.getVelocity(), m.getRotation(), m.getHealth(), m.getMaxHealth(), m.getAge()); }
        }

        Old() {
            em.addListener(new FrozenEntityManager.Listener() {
                @Override public void onEntityAdded(FrozenEntity e) { joined((Body) e); }
                @Override public void onEntityRemoved(FrozenEntity e) { left((Body) e); }
            });
        }

        private static List<Integer> ids(List<? extends FrozenEntity> some) { return some.stream().map(e -> ((Body) e).id()).toList(); }
        private static FrozenEntityType type(EntityType t) { return FrozenEntityType.values()[t.ordinal()]; }

        @Override Body make(EntityType t, int id, Vector3dc at) { return t.isLiving() ? new OldMob(this, type(t), id, at) : new OldThing(this, type(t), id, at); }
        @Override void add(Body who) { em.addEntity((FrozenEntity) who); }
        @Override void remove(Body who) { em.removeEntity((FrozenEntity) who); }
        @Override void tick(float dt) { em.update(dt); }
        @Override List<Integer> in() { return ids(em.getAllEntities()); }
        @Override List<Integer> coming() { return ids(em.getAllEntitiesIncludingPending()); }
        @Override List<Integer> near(Vector3dc at, double radius) { return ids(em.getEntitiesInRange(at, radius)); }
        @Override Integer nearest(Vector3dc at, EntityType type) {
            FrozenEntity e = em.getNearestEntity(at, type(type));
            return e == null ? null : ((Body) e).id();
        }
        @Override List<Integer> of(EntityType type) { return ids(em.getEntitiesByType(type(type))); }
        @Override List<Integer> creatures() { return ids(em.getLivingEntities()); }
        @Override void clear(CubePos c) { em.removeEntitiesInCube(c.x(), c.y(), c.z()); }
        // The world tells its own list of its cubes, as it always did.
        private void each(java.util.function.Consumer<com.stonebreak.frozen.living.FrozenCubeEntityStore> what) { what.accept(em.watch()); }
        @Override void saving(CubePos c) { each(s -> s.onCubeSave(world, world.getCube(c.x(), c.y(), c.z()))); }
        @Override void leaves(CubePos c) { each(s -> s.onCubeUnloadPending(world, world.getCube(c.x(), c.y(), c.z()))); }
        @Override void comesBack(CubePos c, int firstId) {
            first = firstId;
            each(s -> s.onCubeInstalled(world, world.getCube(c.x(), c.y(), c.z())));
        }
        @Override void ready(CubePos c) { each(s -> s.onColumnReady(world, c.x(), c.z())); }
        @Override Vector3d room(EntityType type, Vector3dc at, boolean waterAnimal) {
            OldMob m = new OldMob(this, type(type), 0, at);
            m.waterAnimal = waterAnimal;
            return em.findSafeSpawnPosition(at, m);
        }
        @Override void end() {
            em.cleanup();
            world.cleanup();
        }
    }

    private static final class OldMob extends FrozenLivingEntity implements Mob {
        private final Yard yard;
        private final FrozenEntityType type;
        private final int id;
        private final FrozenEntityCollision moves;
        boolean waterAnimal;

        OldMob(Yard yard, FrozenEntityType type, int id, Vector3dc at) {
            super(yard.world, at, type);
            this.yard = yard;
            this.type = type;
            this.id = id;
            moves = new FrozenEntityCollision(yard.world);
            if (type == FrozenEntityType.CHICKEN) jumpVelocity = 12.0f;
            if (yard.birds) play(0, false); // as a chicken's AI begins
        }

        @Override public int id() { return id; }
        @Override public FrozenEntityType getType() { return type; }
        @Override public boolean isAquatic() { return waterAnimal; }
        @Override public float getGlideSinkSpeed() { return glides(id) ? 2.5f : 0f; }
        @Override public float getMaxStepUp() { return climbs(id) ? 1f : super.getMaxStepUp(); }
        @Override public boolean isSelfPropelled() { return flies(id); }
        @Override public float getIncomingDamageMultiplier(DamageSource s) { return tough(id) ? super.getIncomingDamageMultiplier(s) * 0.3f : super.getIncomingDamageMultiplier(s); }
        @Override protected void applyPhysics(float dt) {
            if (flies(id)) yard.saw("flew " + fly(dt));
            else super.applyPhysics(dt);
        }
        @Override public boolean fly(float dt) {
            boolean[] b = moves.moveAirborneWithCollision(this, dt);
            yard.log.add("fly " + id + Arrays.toString(b));
            return b[0] || b[1];
        }
        @Override protected void updateAI(float dt) { yard.thinks(this); }
        @Override public void onDamage(float dealt, DamageSource source) { yard.isHurt(this, dealt, source); }
        @Override protected void onDeath() { yard.dies(this); }
        @Override public void onRemovedFromWorld() { yard.hears("gone", this); }
        @Override public void updateClientVisuals(float dt) { yard.hears("shown", this); clipClock.advance(dt, dt); }
        @Override public void recoil() { applyPlayerKnockback(); }
        @Override public void turnOn(Mob victim) { setForcedAttackTarget((OldMob) victim); }
        @Override public Mob victim() { return (OldMob) getForcedAttackTarget(); }
        @Override public float[] clip() { var c = clipClock.snapshot(); return new float[] {c.clip(), c.flags(), c.stateTime(), c.totalTime(), clipClock.clipTime()}; }
        @Override public void play(int clip, boolean once) { clipClock.setClip(clip, once); }
        @Override public double[] box() { var b = getBoundingBox(); return new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ}; }
    }

    private static final class OldThing extends FrozenEntity implements Body {
        private final Yard yard;
        private final FrozenEntityType type;
        private final int id;

        OldThing(Yard yard, FrozenEntityType type, int id, Vector3dc at) {
            super(yard.world, at);
            this.yard = yard;
            this.type = type;
            this.id = id;
        }

        @Override public int id() { return id; }
        @Override public FrozenEntityType getType() { return type; }
        @Override public void update(float dt) { yard.hears("thing", this); applyPhysics(dt); }
        @Override protected void onDeath() { yard.dies(this); }
        @Override public void onRemovedFromWorld() { yard.hears("gone", this); }
        @Override public double[] box() { var b = getBoundingBox(); return new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ}; }
    }

    // ---- As it is ----

    private static final class New extends Yard {
        final EntityManager em = new EntityManager(world);

        New() {
            em.addListener(new EntityManager.Listener() {
                @Override public void onEntityAdded(Entity e) { joined((Body) e); }
                @Override public void onEntityRemoved(Entity e) { left((Body) e); }
            });
        }

        private static List<Integer> ids(List<? extends Entity> some) { return some.stream().map(e -> ((Body) e).id()).toList(); }

        @Override Body make(EntityType t, int id, Vector3dc at) {
            if (!t.isLiving()) return new NewThing(this, t, id, at);
            return birds ? new NewBird(this, id, at) : new NewMob(this, t, id, at);
        }
        @Override void add(Body who) { em.addEntity((Entity) who); }
        @Override void remove(Body who) { em.removeEntity((Entity) who); }
        @Override void tick(float dt) { em.update(dt); }
        @Override List<Integer> in() { return ids(em.getAllEntities()); }
        @Override List<Integer> coming() { return ids(em.getAllEntitiesIncludingPending()); }
        @Override List<Integer> near(Vector3dc at, double radius) { return ids(em.getEntitiesInRange(at, radius)); }
        @Override Integer nearest(Vector3dc at, EntityType type) {
            Entity e = em.getNearestEntity(at, type);
            return e == null ? null : ((Body) e).id();
        }
        @Override List<Integer> of(EntityType type) { return ids(em.getEntitiesByType(type)); }
        @Override List<Integer> creatures() { return ids(em.getLivingEntities()); }
        @Override void clear(CubePos c) { em.removeEntitiesInCube(c.x(), c.y(), c.z()); }
        @Override void saving(CubePos c) { em.cubeWatch().onCubeSave(world, world.getCube(c.x(), c.y(), c.z())); }
        @Override void leaves(CubePos c) { em.cubeWatch().onCubeUnloadPending(world, world.getCube(c.x(), c.y(), c.z())); }
        @Override void comesBack(CubePos c, int id) {
            em.cubeWatch().onCubeInstalled(world, world.getCube(c.x(), c.y(), c.z()));
            // What came back are plain chickens: ours take their places, with their values.
            for (Entity e : em.getAllEntitiesIncludingPending()) {
                if (e.getClass() != Chicken.class) continue;
                em.removeEntity(e);
                NewBird back = new NewBird(this, id, e.getPosition());
                back.setVelocity(e.getVelocity());
                back.setRotation(e.getRotation());
                back.setMaxHealth(e.getMaxHealth());
                back.setHealth(e.getHealth());
                back.setAge(e.getAge());
                back.setAlive(e.isAlive());
                back.random().setSeed(id++);
                all.add(back);
                em.addEntity(back);
                saw("came back with its cube");
            }
        }
        @Override void ready(CubePos c) {
            byte[] begun = world.getCube(c.x(), c.y(), c.z()).blobSection("entities.gen");
            em.cubeWatch().onColumnReady(world, c.x(), c.z());
            if (begun == null) saw("first animals");
        }
        @Override Vector3d room(EntityType type, Vector3dc at, boolean waterAnimal) {
            LivingEntity m = waterAnimal ? new NewMob(this, type, 0, at) {
                @Override public boolean isAquatic() { return true; }
            } : new NewMob(this, type, 0, at);
            WorldCells.of(world).lend(cells -> EntityHost.check(LivingAbi.sbg_entity_make_room(m.handle(), cells)));
            return m.getPosition();
        }
        @Override void end() {
            em.cleanup();
            world.cleanup();
        }
    }

    private static class NewMob extends LivingEntity implements Mob {
        private final Yard yard;
        private final EntityType type;
        private final int id;

        NewMob(Yard yard, EntityType type, int id, Vector3dc at) {
            super(yard.world, at, type);
            this.yard = yard;
            this.type = type;
            this.id = id;
            if (type == EntityType.CHICKEN) setJumpVelocity(12.0f);
            if (tough(id)) setHarmFactor(0.3f);
        }

        @Override public int id() { return id; }
        @Override public EntityType getType() { return type; }
        @Override protected boolean hasFootsteps() { return false; }
        @Override public ItemStack[] getDrops() { return new ItemStack[0]; }
        @Override public float getGlideSinkSpeed() { return glides(id) ? 2.5f : 0f; }
        @Override public float getMaxStepUp() { return climbs(id) ? 1f : super.getMaxStepUp(); }
        @Override public boolean isSelfPropelled() { return flies(id); }
        @Override protected void applyPhysics(float dt) {
            if (flies(id)) yard.saw("flew " + fly(dt));
            else super.applyPhysics(dt);
        }
        @Override public boolean fly(float dt) {
            boolean[] b = EntityCollision.moveAirborneWithCollision(this, dt);
            yard.log.add("fly " + id + Arrays.toString(b));
            return b[0] || b[1];
        }
        @Override protected void updateAI(float dt) { yard.thinks(this); }
        @Override public void onDamage(float dealt, DamageSource source) { yard.isHurt(this, dealt, source); }
        @Override protected void onDeath() { yard.dies(this); }
        @Override public void onRemovedFromWorld() { yard.hears("gone", this); }
        @Override public void updateClientVisuals(float dt) { yard.hears("shown", this); clipClock.advance(dt, dt); }
        @Override public void recoil() { applyPlayerKnockback(); }
        @Override public void turnOn(Mob victim) { setForcedAttackTarget((LivingEntity) victim); }
        @Override public Mob victim() { return (Mob) getForcedAttackTarget(); }
        @Override public float[] clip() { return clipOf(clipClock); }
        @Override public void play(int clip, boolean once) { clipClock.setClip(clip, once); }
        @Override public double[] box() { return boxOf(this); }
    }

    /** The same as a kind that is saved. */
    private static final class NewBird extends Chicken implements Mob {
        private final Yard yard;
        private final int id;

        NewBird(Yard yard, int id, Vector3dc at) {
            super(yard.world, at);
            this.yard = yard;
            this.id = id;
            if (tough(id)) setHarmFactor(0.3f);
        }

        @Override public int id() { return id; }
        @Override protected boolean hasFootsteps() { return false; }
        @Override public float getGlideSinkSpeed() { return glides(id) ? 2.5f : 0f; }
        @Override public float getMaxStepUp() { return climbs(id) ? 1f : super.getMaxStepUp(); }
        @Override public boolean isSelfPropelled() { return flies(id); }
        @Override protected void applyPhysics(float dt) {
            if (flies(id)) yard.saw("flew " + fly(dt));
            else super.applyPhysics(dt);
        }
        @Override public boolean fly(float dt) {
            boolean[] b = EntityCollision.moveAirborneWithCollision(this, dt);
            yard.log.add("fly " + id + Arrays.toString(b));
            return b[0] || b[1];
        }
        @Override protected void updateAI(float dt) { yard.thinks(this); }
        @Override public void onDamage(float dealt, DamageSource source) { yard.isHurt(this, dealt, source); }
        @Override protected void onDeath() { yard.dies(this); }
        @Override public void onRemovedFromWorld() { yard.hears("gone", this); }
        @Override public void updateClientVisuals(float dt) { yard.hears("shown", this); clipClock.advance(dt, dt); }
        @Override public void recoil() { applyPlayerKnockback(); }
        @Override public void turnOn(Mob victim) { setForcedAttackTarget((LivingEntity) victim); }
        @Override public Mob victim() { return (Mob) getForcedAttackTarget(); }
        @Override public float[] clip() { return clipOf(clipClock); }
        @Override public void play(int clip, boolean once) { clipClock.setClip(clip, once); }
        @Override public double[] box() { return boxOf(this); }
    }

    private static final class NewThing extends Entity implements Body {
        private final Yard yard;
        private final EntityType type;
        private final int id;

        NewThing(Yard yard, EntityType type, int id, Vector3dc at) {
            super(yard.world, at);
            this.yard = yard;
            this.type = type;
            this.id = id;
        }

        @Override public int id() { return id; }
        @Override public EntityType getType() { return type; }
        @Override public void update(float dt) { yard.hears("thing", this); applyPhysics(dt); }
        @Override protected void onDeath() { yard.dies(this); }
        @Override public void onRemovedFromWorld() { yard.hears("gone", this); }
        @Override public double[] box() { return boxOf(this); }
    }

    private static float[] clipOf(EntityClipClock clock) {
        var c = clock.snapshot();
        return new float[] {c.clip(), c.flags(), c.stateTime(), c.totalTime(), clock.clipTime()};
    }

    private static double[] boxOf(Entity e) {
        var b = e.getBoundingBox();
        return new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ};
    }

    // ---- Comparing --------------------------------------------------------------------------------------------------------------------------

    /** A NaN is a NaN; everything else counts to the bit, -0 too. */
    private static int bits(float v) { return Float.floatToIntBits(v); }

    private static long[] values(Body b) {
        List<Long> out = new ArrayList<>();
        Vector3d p = b.getPosition();
        Vector3f v = b.getVelocity();
        for (double d : new double[] {p.x, p.y, p.z}) out.add(Double.doubleToLongBits(d));
        for (double d : b.box()) out.add(Double.doubleToLongBits(d));
        for (float f : new float[] {v.x, v.y, v.z, b.getYaw(), b.getHealth(), b.getMaxHealth(), b.getAge(), b.getSubmersion(), b.getWidth(), b.getHeight()}) out.add((long) bits(f));
        for (boolean is : new boolean[] {b.isAlive(), b.isOnGround(), b.isInWater()}) out.add(is ? 1L : 0L);
        if (b instanceof Mob m) {
            for (float f : new float[] {m.getMoveSpeed(), m.getMoveSpeedMultiplier(), m.getJumpApexHeight(), m.getSwimStrokeReach()}) out.add((long) bits(f));
            for (DamageSource s : new DamageSource[] {DamageSource.PLAYER, DamageSource.ARCANE}) out.add((long) bits(m.getIncomingDamageMultiplier(s)));
            for (boolean is : new boolean[] {m.isMoving(), m.isStunned(), m.isRooted(), m.isBewildered()}) out.add(is ? 1L : 0L);
            out.add((long) m.getStatusEffectBits());
            for (StatusEffectType t : StatusEffectType.values()) out.add((long) bits(m.getStatusEffectMagnitude(t)));
            Vector3d from = m.getLastAttackerPosition();
            out.add(from == null ? -1L : Double.doubleToLongBits(from.x) ^ Double.doubleToLongBits(from.z));
            Mob victim = m.victim();
            out.add(victim == null ? -1L : victim.id());
            for (float f : m.clip()) out.add((long) bits(f));
        }
        return out.stream().mapToLong(Long::longValue).toArray();
    }

    private final class Both {
        final Old old = new Old();
        final New now = new New();
        final Random r;
        int compared;
        int failed;

        Both(long seed, boolean birds) {
            r = new Random(seed);
            old.birds = now.birds = birds;
            long ground = r.nextLong();
            for (Yard y : List.of(old, now)) terrain(y.world, new Random(ground));
        }

        static void terrain(World w, Random r) {
            for (int x = 0; x < 20; x++) {
                for (int z = 0; z < 20; z++) {
                    int top = 60 + (int) (2.5 + 2.5 * Math.sin(x * 0.7) * Math.cos(z * 0.5));
                    for (int y = 59; y <= top; y++) w.setBlockAt(x, y, z, BlockType.STONE);
                    for (int y = top + 1; y <= 64; y++) w.setBlockAt(x, y, z, BlockType.WATER);
                    if (r.nextInt(8) == 0) w.setBlockAt(x, top + 1, z, GROUND[r.nextInt(GROUND.length)]);
                    if (r.nextInt(25) == 0) w.setBlockAt(x, top + 3, z, BlockType.STONE);
                    if (x == 0 || z == 0 || x == 19 || z == 19) for (int y = top + 1; y < 72; y++) if (r.nextInt(12) != 0) w.setBlockAt(x, y, z, BlockType.STONE);
                }
            }
        }

        Vector3d anywhere() { return new Vector3d(1.5 + r.nextDouble() * 17, 66 + r.nextDouble() * 6, 1.5 + r.nextDouble() * 17); }

        void call(EntityType type, Vector3dc at) {
            long seed = r.nextLong();
            float vx = r.nextFloat() * 6 - 3, vz = r.nextFloat() * 6 - 3;
            boolean shadow = r.nextInt(12) == 0;
            int number = r.nextInt(3) - 1;
            for (Yard y : List.of(old, now)) {
                Body b = y.call(type, at, seed);
                b.setVelocity(new Vector3f(vx, 0, vz));
                b.setNetworkShadow(shadow);
                b.setNetworkId(number);
            }
        }

        interface Does { Object by(Yard y); }

        /** What both do; what it gives back, or throws, has to be the same. */
        void both(Does what) {
            Object[] got = new Object[2];
            int i = 0;
            for (Yard y : List.of(old, now)) {
                try {
                    got[i] = what.by(y);
                } catch (IllegalStateException | IllegalArgumentException e) {
                    got[i] = "threw " + e.getMessage(); // the engine refuses a body whose speed is no number; it was the other exception before
                }
                i++;
            }
            if (got[0] instanceof String s && s.startsWith("threw")) {
                failed++;
                if (s.contains("cp_step")) now.saw("no number for a speed");
                if (s.contains("cp_step")) old.saw("no number for a speed");
            }
            assertEquals(Objects.toString(got[0]), Objects.toString(got[1]));
        }

        /** Something happens to somebody, from outside. */
        void happens() {
            int who = r.nextInt(old.all.size()), other = r.nextInt(old.all.size());
            float a = !old.birds && r.nextInt(400) == 0 ? Float.NaN : // a save does not read one again, and never did
                    r.nextFloat() * 3 - (r.nextInt(20) == 0 ? 2 : 0), b = r.nextFloat() * 3;
            int n = r.nextInt(1 << 20);
            boolean flag = r.nextBoolean();
            switch (r.nextInt(18)) {
                case 0, 1, 2, 3 -> {
                    DamageSource source = DamageSource.values()[n % 11];
                    DamageType type = DamageType.values()[(n >> 4) % DamageType.values().length];
                    int weapon = new int[] {-1, -1, -3, 1001, 1002}[(n >> 8) % 5];
                    both(y -> y.mob(who).damage(new DamageRoll(a, flag), source, type, weapon, flag ? y.all.get(other).getPosition() : null, false));
                }
                case 4, 5, 6, 7, 8 -> {
                    StatusEffectType type = StatusEffectType.values()[n % 17];
                    both(y -> { y.mob(who).applyStatusEffect(type, b * 2, a * 0.4f, (n >> 6) % 4 - 1); return null; });
                }
                case 9 -> both(y -> { y.mob(who).removeStatusEffect(StatusEffectType.values()[n % 17]); return null; });
                case 10, 11 -> {
                    Vector3f way = n % 9 == 0 ? new Vector3f(0.001f, 5, 0) : new Vector3f(a - 1, b, b - 1.5f);
                    both(y -> { y.mob(who).applyKnockback(way, a * 4, flag ? b : -b); return null; });
                }
                case 12 -> both(y -> { y.mob(who).setBewildered(b); y.mob(who).turnOn(flag ? y.mob(other) : null); return null; });
                case 13 -> both(y -> { y.remove(y.all.get(who)); return null; });
                case 14 -> { if (n % 8 == 0) both(y -> { y.all.get(who).setAlive(false); return null; }); }
                case 15 -> both(y -> { y.mob(who).applyNetworkStatus(n % 3 == 0 ? Float.NaN : a, n); y.mob(who).applyNetworkStatus(1, 0); return null; });
                case 16 -> both(y -> { y.all.get(who).damage(a); return null; });
                default -> {
                    Vector3d to = n % 64 == 0 ? new Vector3d(5, -399.9, 5) : anywhere();
                    both(y -> { y.all.get(who).setPosition(to.x, to.y, to.z); y.add(y.all.get(who)); return null; });
                }
            }
        }

        void blockChanges() {
            int x = r.nextInt(20), y = 62 + r.nextInt(6), z = r.nextInt(20);
            BlockType to = r.nextBoolean() ? BlockType.AIR : GROUND[r.nextInt(GROUND.length)];
            both(s -> s.world.setBlockAt(x, y, z, to));
        }

        void tick(float dt) {
            before = overlaps();
            both(y -> { y.tick(dt); return null; });
        }

        void compare(String when) {
            assertEquals(old.log, now.log, when);
            old.log.clear();
            now.log.clear();
            assertEquals(old.in(), now.in(), when);
            assertEquals(old.coming(), now.coming(), when);
            assertEquals(old.all.size(), now.all.size(), when);
            for (int i = 0; i < old.all.size(); i++) {
                Body a = old.all.get(i), b = now.all.get(i);
                assertArrayEquals(values(a), values(b), () -> when + ", " + b.id() + ": " + a.getPosition() + " " + a.getVelocity() + " / " + b.getPosition() + " " + b.getVelocity());
                assertEquals(a.random().nextLong(), b.random().nextLong(), when + ": the dice of " + b.id());
                compared++;
                if (!(b instanceof Mob) || !b.isAlive() || ((Entity) b).getEntityHandle() == 0) continue;
                float vy = b.getVelocity().y;
                if (vy == -2.5f) count("sinks slowly");
                if (vy > 8) count("jumps");
                if (b.isInWater()) count(vy > 0 ? "rises in water" : "sinks in water");
            }
            count("crowded", before);
        }

        final Map<String, Integer> counted = new TreeMap<>();
        int before;

        private void count(String what) { count(what, 1); }
        private void count(String what, int times) { counted.merge(what, times, Integer::sum); }

        /** How many are in each other's way, which the tick has to change. */
        private int overlaps() {
            List<double[]> boxes = now.all.stream().filter(b -> b instanceof Mob && b.isAlive() && ((Entity) b).getEntityHandle() != 0).map(Body::box).toList();
            int n = 0;
            for (int i = 0; i < boxes.size(); i++) {
                for (int k = i + 1; k < boxes.size(); k++) {
                    double[] a = boxes.get(i), b = boxes.get(k);
                    if (a[0] < b[3] && a[3] > b[0] && a[1] < b[4] && a[4] > b[1] && a[2] < b[5] && a[5] > b[2]) n++;
                }
            }
            return n;
        }

        void ask() {
            Vector3d at = anywhere();
            double radius = r.nextInt(8) == 0 ? Double.POSITIVE_INFINITY : r.nextDouble() * 12;
            EntityType type = KINDS[r.nextInt(KINDS.length)];
            both(y -> y.near(at, radius) + " " + y.nearest(at, type) + " " + y.of(type) + " " + y.creatures());
        }

        void end() {
            both(y -> { y.end(); return null; });
            compare("after the end");
        }
    }

    private static void happened(Map<String, Integer> seen, String... what) {
        for (String w : what) assertTrue(seen.getOrDefault(w, 0) > 0, () -> w + " never happened: " + seen);
    }

    private void live(long seed, int ticks, int crowd, boolean fails, Map<String, Integer> seen) {
        Both b = new Both(seed, false);
        b.old.fails = b.now.fails = fails;
        for (int i = 0; i < crowd; i++) b.call(b.r.nextInt(8) == 0 ? EntityType.CALTROP_CLUSTER : KINDS[b.r.nextInt(KINDS.length)], b.anywhere());
        for (int t = 0; t < ticks; t++) {
            for (int i = b.r.nextInt(crowd / 3); i > 0; i--) b.happens();
            if (t % 5 == 0) b.blockChanges();
            if (t % 9 == 0) b.ask();
            if (b.now.in().size() < crowd) b.call(KINDS[b.r.nextInt(KINDS.length)], b.anywhere());
            if (t % 97 == 96) b.both(y -> { y.clear(new CubePos(0, 2, 0)); return null; });
            b.tick(b.r.nextInt(30) == 0 ? b.r.nextFloat() * 1.5f : TICK);
            b.compare("seed " + seed + ", tick " + t);
        }
        b.end();
        assertEquals(b.old.seen, b.now.seen);
        b.now.seen.forEach((k, v) -> seen.merge(k, v, Integer::sum));
        seen.merge("compared", b.compared, Integer::sum);
        b.counted.forEach((k, v) -> seen.merge(k, v, Integer::sum));
        seen.merge("failures that came out", b.failed, Integer::sum);
        for (Body e : b.now.all) {
            if (e.isInWater()) seen.merge("in water", 1, Integer::sum);
            if (e.isOnGround()) seen.merge("on ground", 1, Integer::sum);
        }
    }

    @Test
    void theyLiveAndDieAsBefore() {
        Map<String, Integer> seen = new TreeMap<>();
        live(1, 250, 24, false, seen);
        happened(seen, "think", "died", "joined", "left", "gone", "shown", "thing", "flew true", "flew false", "hit inside true", "called inside",
            "hurt by FIRE", "hurt by ARCANE", "hurt by BLEED", "hurt by PLAYER", "hurt by MOB", "in water", "on ground",
            "sinks slowly", "jumps", "rises in water", "sinks in water", "crowded");
    }

    @Test
    void whatFailsInTheMiddleComesOutAndTheNextTickGoesOn() {
        Map<String, Integer> seen = new TreeMap<>();
        live(2, 120, 20, true, seen);
        happened(seen, "failed", "failures that came out");
    }

    @Test
    @Tag("data")
    void theyLiveAndDieAsBeforeForLong() {
        Map<String, Integer> seen = new TreeMap<>();
        for (int seed = 10; seed < 40; seed++) live(seed, 1000, 20 + seed, seed % 3 == 0, seen);
        System.out.println(seen);
        for (DamageSource s : DamageSource.values()) happened(seen, "hurt by " + s);
        happened(seen, "left inside", "removed inside", "removed as it joined", "came back at once", "hit again true", "hit again false", "hit inside false");
        assertTrue(seen.get("compared") > 1_000_000 && seen.get("died") > 500 && seen.get("failures that came out") > 100, seen::toString);
    }

    private void withCubes(long seed, int ticks, Map<String, Integer> seen) {
        Both b = new Both(seed, true);
        List<CubePos> cubes = List.of(new CubePos(0, 1, 0), new CubePos(0, 2, 0));
        for (int i = 0; i < 20; i++) b.call(EntityType.CHICKEN, b.anywhere());
        CubePos away = null;
        for (int t = 0; t < ticks; t++) {
            for (int i = b.r.nextInt(5); i > 0; i--) b.happens();
            if (t % 7 == 0) b.call(EntityType.CHICKEN, b.anywhere().add(0, b.r.nextInt(3) == 0 ? 300 : 0, 0));
            int what = b.r.nextInt(12);
            CubePos c = cubes.get(b.r.nextInt(2));
            if (what == 0) b.both(y -> { y.saving(c); return y.world.getCube(c.x(), c.y(), c.z()).blobSection("entities") != null; });
            if (what == 1) b.both(y -> { y.ready(new CubePos(0, 2, 0)); return null; });
            if (away != null) {
                CubePos back = away;
                int first = b.now.all.size();
                b.both(y -> { y.comesBack(back, first); return null; });
                away = null;
            } else if (what == 2) {
                away = c;
                b.both(y -> { y.saving(c); y.leaves(c); return y.world.getCube(c.x(), c.y(), c.z()).blobSection("entities") != null; });
                if (b.old.world.getCube(c.x(), c.y(), c.z()).blobSection("entities") == null) away = null;
            }
            b.tick(TICK);
            b.compare("seed " + seed + ", tick " + t);
        }
        b.end();
        assertEquals(b.old.seen.get("first animals"), b.now.seen.get("first animals"));
        b.now.seen.forEach((k, v) -> seen.merge(k, v, Integer::sum));
        seen.merge("compared", b.compared, Integer::sum);
        b.counted.forEach((k, v) -> seen.merge(k, v, Integer::sum));
    }

    @Test
    void theyGoAndComeBackWithTheirCubes() {
        Map<String, Integer> seen = new TreeMap<>();
        withCubes(3, 120, seen);
        happened(seen, "came back with its cube", "first animals");
    }

    @Test
    @Tag("data")
    void theyGoAndComeBackWithTheirCubesForLong() {
        Map<String, Integer> seen = new TreeMap<>();
        for (int seed = 50; seed < 70; seed++) withCubes(seed, 600, seen);
        System.out.println(seen);
        assertTrue(seen.get("came back with its cube") > 1000, seen::toString);
    }

    @Test
    void thereIsRoomAtTheSamePlaces() {
        Both b = new Both(4, false);
        int moved = 0, swims = 0;
        for (int i = 0; i < 250; i++) {
            EntityType type = KINDS[b.r.nextInt(KINDS.length)];
            boolean fish = i % 4 == 0;
            Vector3d at = new Vector3d(b.r.nextDouble() * 20, fish ? 62 + b.r.nextDouble() * 4 : 58 + b.r.nextDouble() * 12, b.r.nextDouble() * 20);
            Vector3d before = b.old.room(type, at, fish), now = b.now.room(type, at, fish);
            assertEquals(before, now, type + " at " + at);
            if (!now.equals(at)) moved++;
            else if (fish && b.now.world.getWaterLevelAt((long) at.x, (long) at.y, (long) at.z) >= 0) swims++;
        }
        assertTrue(moved > 50 && swims > 3, moved + " " + swims);
        b.end();
    }

    @Test
    void everyKindIsWhatItWas() {
        assertEquals(FrozenEntityType.values().length, EntityType.values().length);
        for (EntityType now : EntityType.values()) {
            FrozenEntityType old = FrozenEntityType.values()[now.ordinal()];
            assertEquals(old.name(), now.name());
            assertEquals(List.of(old.getDisplayName(), old.getArmorType(), old.getResistances(), List.of(old.getTextureVariants()), List.of(old.getSpecialAbilities()),
                    old.replicates(), old.isLiving(), old.getMaxHealth(), old.getMoveSpeed(), old.getHeight(), old.getWidth(), old.getLength(), old.getLegHeight()),
                List.of(now.getDisplayName(), now.getArmorType(), now.getResistances(), List.of(now.getTextureVariants()), List.of(now.getSpecialAbilities()),
                    now.replicates(), now.isLiving(), now.getMaxHealth(), now.getMoveSpeed(), now.getHeight(), now.getWidth(), now.getLength(), now.getLegHeight()));
            assertEquals(old.getSbeObjectId(), now.getSbeObjectId());
            assertEquals(old.getAttributes(), now.getAttributes());
            assertEquals(old.getWeakness(), now.getWeakness());
            assertEquals(old.getWeaknessDescription(), now.getWeaknessDescription());
            for (DamageType t : DamageType.values()) assertEquals(old.resistance(t), now.resistance(t));
            assertEquals(Arrays.asList(FrozenEntityType.GLOSSARY_TYPES).contains(old), Arrays.asList(EntityType.GLOSSARY_TYPES).contains(now));
        }
        assertEquals(Arrays.stream(FrozenEntityType.GLOSSARY_TYPES).map(Enum::name).toList(), Arrays.stream(EntityType.GLOSSARY_TYPES).map(Enum::name).toList());
    }

    /** Its dice are kept in C++ and are java.util.Random's all the same. */
    @Test
    void theDiceOfAnEntityAreJavas() {
        Random r = new StubMob(EntityType.COW).random(), java = new Random(0);
        for (long seed : new long[] {0, -1, 481, Long.MIN_VALUE, 0x5DEECE66DL}) {
            r.setSeed(seed);
            java.setSeed(seed);
            for (int i = 0; i < 500; i++) {
                assertEquals(java.nextInt(), r.nextInt());
                assertEquals(java.nextInt(1 + i * 7919), r.nextInt(1 + i * 7919));
                assertEquals(java.nextFloat(), r.nextFloat());
                assertEquals(java.nextGaussian(), r.nextGaussian());
                assertEquals(java.nextDouble(-2, 3), r.nextDouble(-2, 3));
                assertEquals(java.nextBoolean(), r.nextBoolean());
                assertEquals(java.nextLong(), r.nextLong());
            }
            java.nextGaussian();
            r.nextGaussian(); // the other half of the pair is forgotten with the seed
        }
    }
}
