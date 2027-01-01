package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.things.FrozenArrow;
import com.stonebreak.frozen.things.FrozenBlockDrop;
import com.stonebreak.frozen.things.FrozenCaltropCluster;
import com.stonebreak.frozen.things.FrozenFireBolt;
import com.stonebreak.frozen.things.FrozenFishingBobber;
import com.stonebreak.frozen.things.FrozenFishingManager;
import com.stonebreak.frozen.things.FrozenItemDrop;
import com.stonebreak.frozen.things.FrozenLightOrb;
import com.stonebreak.frozen.things.FrozenRuneBolt;
import com.stonebreak.frozen.things.FrozenRuneZone;
import com.stonebreak.frozen.things.FrozenWillOWispOrb;
import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.mobs.vestige.WillOWispOrb;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drops, shots, areas, orbs and bobbers do what they did in Java, over random land and among creatures and players: {@link ThingsTwin}. */
class ThingsParityTest {

    private static final int SIZE = ThingsTwin.SIZE, FLOOR = ThingsTwin.FLOOR;
    private static final EntityType[] CREATURES = {EntityType.COW, EntityType.GOBLIN, EntityType.CHICKEN, EntityType.SHEEP};
    private static final List<RuneType> ELEMENTS = Arrays.stream(RuneType.values()).filter(RuneType::isElement).toList();

    @BeforeAll
    static void loadModels() {
        SbeEntityRegistry.scanAndLoad(); // creatures are hit by their models
    }

    private static Vector3d place(Random r, double low, double high) {
        return new Vector3d(1 + r.nextDouble() * (SIZE - 2), FLOOR + low + r.nextDouble() * (high - low), 1 + r.nextDouble() * (SIZE - 2));
    }

    private static Vector3f way(Random r, float up) {
        return new Vector3f(r.nextFloat() - 0.5f, (r.nextFloat() - 0.5f) * up, r.nextFloat() - 0.5f);
    }

    /** From beside a creature, toward it, most of the time. */
    private static Vector3f toward(Random r, ThingsTwin t, Vector3d from) {
        StubMob mob = t.now.mobs.get(r.nextInt(t.now.mobs.size()));
        if (r.nextInt(4) == 0) return way(r, 0.4f);
        return new Vector3f((float) (mob.getX() - from.x), (float) (mob.getY() + 0.4 - from.y), (float) (mob.getZ() - from.z));
    }

    private static RuneEffect effect(Random r, SpellStep.Form form, boolean held) {
        List<RuneType> elements = new ArrayList<>();
        for (int i = 0; i <= r.nextInt(2); i++) elements.add(ELEMENTS.get(r.nextInt(ELEMENTS.size())));
        boolean wide = form != SpellStep.Form.BOLT || r.nextInt(3) == 0;
        float lingers = r.nextInt(3) == 0 ? 0.5f + r.nextFloat() * 2 : 0f;
        return new RuneEffect(elements.stream().distinct().toList(), form, 2 + r.nextFloat() * 10, 1, 4 + r.nextFloat() * 14, r.nextInt(3),
            wide ? 1 + r.nextFloat() * 3 : 0f, lingers, lingers > 0 || held ? 1 + r.nextFloat() * 4 : 0f, 0.3f + r.nextFloat(), held,
            r.nextBoolean() ? 0f : 4f, r.nextInt(7) - 2);
    }

    // ---- What there is -------------------------------------------------------------------------------------------------------------------------

    private static void drop(Random r, ThingsTwin t) {
        Vector3d at = place(r, 1.2, 8);
        if (r.nextInt(3) == 0) at.set(t.now.mobs.isEmpty() ? at : new Vector3d(8, FLOOR + 2.5, 8).add(r.nextDouble(), 0, r.nextDouble())); // they gather
        Vector3f speed = way(r, 2f).mul(r.nextInt(5) == 0 ? 60f : 8f);
        int count = 1 + r.nextInt(r.nextInt(6) == 0 ? 64 : 5);
        boolean short_ = r.nextInt(8) == 0;
        switch (r.nextInt(3)) {
            case 0 -> {
                BlockType type = r.nextBoolean() ? BlockType.DIRT : BlockType.STONE;
                t.add(w -> {
                    FrozenBlockDrop d = FrozenBlockDrop.createDropWithVelocity(w, at, type, speed);
                    d.setStackCount(count);
                    if (short_) d.setDespawnTimer(1.3f);
                    return d;
                }, w -> {
                    BlockDrop d = BlockDrop.createDropWithVelocity(w, at, type, speed);
                    d.setStackCount(count);
                    if (short_) d.setDespawnTimer(1.3f);
                    return d;
                });
            }
            case 1 -> { // as it jumps by itself
                ItemType type = r.nextBoolean() ? ItemType.STICK : ItemType.BANANA;
                t.add(w -> new FrozenItemDrop(w, at, type, count), w -> new ItemDrop(w, at, type, count));
            }
            default -> {
                String state = new String[] {null, "empty", "water", "milk"}[r.nextInt(4)];
                t.add(w -> FrozenItemDrop.createDropWithVelocity(w, at, new ItemStack(ItemType.WOODEN_BUCKET, 1, state), speed),
                    w -> ItemDrop.createDropWithVelocity(w, at, new ItemStack(ItemType.WOODEN_BUCKET, 1, state), speed));
            }
        }
    }

    private static void shot(Random r, ThingsTwin t) {
        Vector3d at = place(r, 1.5, 4);
        Vector3f way = toward(r, t, at);
        int owner = r.nextInt(4) - 1;
        switch (r.nextInt(6)) {
            case 0 -> {
                Vector3f speed = new Vector3f(way).normalize(12 + r.nextFloat() * 36);
                t.add(w -> own(new FrozenArrow(w, at, speed), owner), w -> own(new Arrow(w, at, speed), owner));
            }
            case 1 -> {
                Vector3f speed = new Vector3f(way).normalize(20 + r.nextFloat() * 20);
                int shooter = r.nextInt(t.now.mobs.size());
                DamageDice dice = DamageDice.parse("1d6+1");
                t.add(w -> new FrozenArrow(w, at, speed).firedBy(t.old.mobs.get(shooter), dice), w -> new Arrow(w, at, speed).firedBy(t.now.mobs.get(shooter), dice));
            }
            case 2 -> t.add(w -> own(new FrozenFireBolt(w, at, way), owner), w -> own(new FireBolt(w, at, way), owner));
            case 3 -> {
                int victim = r.nextInt(4) - 1;
                DamageDice dice = DamageDice.parse("1d4");
                t.add(w -> new FrozenWillOWispOrb(w, at, way, victim, dice, 3f, 1f), w -> new WillOWispOrb(w, at, way, victim, dice, 3f, 1f));
            }
            default -> {
                RuneEffect e = effect(r, SpellStep.Form.BOLT, false);
                t.add(w -> {
                    FrozenRuneBolt b = own(new FrozenRuneBolt(w, at, way, e), owner);
                    b.onEnd((p, d) -> t.old.heard.add("ended " + ThingsTwin.bits(p) + ThingsTwin.bits(new Vector3f(d))));
                    return b;
                }, w -> {
                    RuneBolt b = own(new RuneBolt(w, at, way, e), owner);
                    b.onEnd((p, d) -> t.now.heard.add("ended " + ThingsTwin.bits(p) + ThingsTwin.bits(new Vector3f(d))));
                    t.count("rune bolt" + (e.radius() > 0 ? " that explodes" : "") + (e.pierce() > 0 ? " that pierces" : ""));
                    return b;
                });
            }
        }
    }

    private static <E extends com.stonebreak.frozen.things.FrozenEntity> E own(E e, int owner) {
        e.setOwnerPlayerId(owner);
        return e;
    }

    private static <E extends Entity> E own(E e, int owner) {
        e.setOwnerPlayerId(owner);
        return e;
    }

    /** A caster who walks in a circle and looks about; {@code now} is the twin's tick. */
    private record Caster(ThingsTwin t, double x, double z, double phase, int until) {
        boolean view(Vector3d eye, Vector3f look) {
            double a = phase + t.tick * 0.03;
            eye.set(x + Math.cos(a) * 3, FLOOR + 3.6, z + Math.sin(a) * 3);
            look.set((float) Math.cos(a * 1.7), -0.35f, (float) Math.sin(a * 1.7)).normalize();
            return t.tick < until + 60;
        }

        boolean holds() {
            return t.tick < until;
        }
    }

    private static void area(Random r, ThingsTwin t) {
        Vector3d at = place(r, 1.05, 3);
        int owner = r.nextInt(4) - 1;
        Caster c = new Caster(t, at.x, at.z, r.nextDouble() * 6, t.tick + r.nextInt(90));
        switch (r.nextInt(5)) {
            case 0, 1 -> {
                boolean held = r.nextBoolean();
                RuneEffect e = effect(r, held ? SpellStep.Form.BLAST : SpellStep.Form.BURST, held);
                t.add(w -> {
                    FrozenRuneZone z = own(new FrozenRuneZone(w, at, e), owner);
                    z.onEnd((p, d) -> t.old.heard.add("over " + ThingsTwin.bits(p) + d));
                    if (held) z.steerBy(new FrozenRuneZone.Steering() {
                        @Override
                        public boolean held() { return c.holds(); }
                        @Override
                        public boolean view(Vector3d eye, Vector3f look) { return c.view(eye, look); }
                    });
                    return z;
                }, w -> {
                    RuneZone z = own(new RuneZone(w, at, e), owner);
                    z.onEnd((p, d) -> t.now.heard.add("over " + ThingsTwin.bits(p) + d));
                    if (held) z.steerBy(new RuneZone.Steering() {
                        @Override
                        public boolean held() { return c.holds(); }
                        @Override
                        public boolean view(Vector3d eye, Vector3f look) { return c.view(eye, look); }
                    });
                    return z;
                });
            }
            case 2 -> {
                float seconds = 0.5f + r.nextFloat() * 6;
                StubMob mob = t.now.mobs.get(r.nextInt(t.now.mobs.size()));
                Vector3d by = new Vector3d(mob.getX() + r.nextDouble() - 0.5, mob.getY(), mob.getZ() + r.nextDouble() - 0.5);
                t.add(w -> new FrozenCaltropCluster(w, by, seconds), w -> new CaltropCluster(w, by, seconds));
            }
            default -> t.add(w -> own(new FrozenLightOrb(w, at, c::view), owner), w -> own(new LightOrb(w, at, c::view), owner));
        }
    }

    // ---- Rounds ----------------------------------------------------------------------------------------------------------------------------

    private interface Maker {
        void make(Random r, ThingsTwin t);
    }

    private static Map<String, Integer> play(long seed, int ticks, int most, Maker... makers) {
        Random r = new Random(seed);
        try (ThingsTwin t = new ThingsTwin(seed)) {
            t.land(r);
            t.creatures(r, CREATURES);
            List<Vector3d> feet = List.of(new Vector3d(8.5, FLOOR + 1, 8.5), new Vector3d(20.2, FLOOR + 1, 11.7), new Vector3d(13.1, FLOOR + 1, 25.4));
            t.players(feet);
            for (int i = 0; i < ticks; i++) {
                for (Vector3d p : feet) p.add((r.nextDouble() - 0.5) * 0.4, 0, (r.nextDouble() - 0.5) * 0.4);
                if (t.before.all.size() < most) makers[r.nextInt(makers.length)].make(r, t);
                int had = t.before.all.size();
                t.tick();
                if (t.before.all.size() < had) t.count("gone");
                for (Entity e : t.now.entities.getAllEntities()) {
                    if (e instanceof Drop d) {
                        if (d.isInWater()) t.count("drop in water");
                        if (!d.isAlive()) t.count("drop ended");
                    }
                    if (e instanceof LightOrb o && o.isShattered()) t.count("orb shot");
                    if (e instanceof CaltropCluster c && !c.isAlive()) t.count("caltrops used up");
                }
            }
            return t.seen;
        }
    }

    private static void sum(Map<String, Integer> all, Map<String, Integer> some) {
        some.forEach((k, v) -> all.merge(k, v, Integer::sum));
    }

    private static void happened(Map<String, Integer> seen, String... what) {
        for (String w : what) assertTrue(seen.getOrDefault(w, 0) > 0, w + " never happened: " + seen);
    }

    @Test
    void drops() {
        happened(play(1, 400, 60, ThingsParityTest::drop), "drop in water", "drop ended", "taken", "partly taken");
    }

    @Test
    void shots() {
        happened(play(2, 300, 30, ThingsParityTest::shot), "credited", "player hit", "rune bolt that explodes", "rune bolt that pierces");
    }

    /** Nobody serves the world: what is shot counts as the player's who sits here, and a creature's arrow hits him. */
    @Test
    void shotsWithoutAServer() {
        Random r = new Random(6);
        try (ThingsTwin t = new ThingsTwin(6)) {
            t.land(r);
            t.creatures(r, CREATURES);
            Vector3d feet = new Vector3d(16, FLOOR + 1, 16);
            t.alone(feet);
            for (int i = 0; i < 300; i++) {
                int kind = i % 3;
                Vector3d at = new Vector3d(feet).add(way(r, 0f).normalize(4)).add(0, 1.2, 0);
                Vector3f to = new Vector3f((float) (feet.x - at.x), 0.1f, (float) (feet.z - at.z)).normalize(25);
                if (kind == 0) {
                    DamageDice dice = DamageDice.parse("1d6");
                    t.add(w -> new FrozenArrow(w, at, to).firedBy(t.old.mobs.getFirst(), dice), w -> new Arrow(w, at, to).firedBy(t.now.mobs.getFirst(), dice));
                } else if (kind == 1) {
                    Vector3f away = toward(r, t, at).normalize(30);
                    t.add(w -> new FrozenArrow(w, at, away), w -> new Arrow(w, at, away));
                } else {
                    Vector3f away = toward(r, t, at);
                    t.add(w -> new FrozenFireBolt(w, at, away), w -> new FireBolt(w, at, away));
                }
                t.tick();
            }
            happened(t.seen, "the player here hit", "his arrow hit");
            assertEquals(null, t.seen.get("credited"), "nobody to send it to");
        }
    }

    /** What a broken block leaves, where it begins and how fast, with and without somebody who broke it. */
    @Test
    void whatBrokenBlocksLeave() {
        Random r = new Random(7);
        BlockType[] blocks = BlockType.values();
        ItemType[] tools = {null, ItemType.SHEARS, ItemType.STONE_SHOVEL, ItemType.WOODEN_PICKAXE, ItemType.STONE_HOE};
        String[] halves = {null, "top=stonebreak:brick_slab", "half=top"};
        int fell = 0;
        try (ThingsTwin t = new ThingsTwin(7)) {
            t.land(r);
            for (int i = 0; i < 700; i++) {
                BlockType block = i % 9 == 0 ? BlockType.getByObjectId("stonebreak:oak_slab") : i % 13 == 0 ? BlockType.SNOW : blocks[r.nextInt(blocks.length)];
                String state = i % 9 == 0 ? halves[r.nextInt(3)] : null;
                Vector3d at = new Vector3d(1 + r.nextInt(SIZE - 2) + 0.5, FLOOR - 1 + r.nextInt(4) + 0.5, 1 + r.nextInt(SIZE - 2) + 0.5);
                Vector3d by = switch (r.nextInt(4)) {
                    case 0 -> null;
                    case 1 -> new Vector3d(at); // no way to throw it
                    default -> new Vector3d(at).add(r.nextDouble() * 6 - 3, r.nextDouble() * 2, r.nextDouble() * 6 - 3);
                };
                ItemType tool = tools[r.nextInt(tools.length)];
                int layers = r.nextInt(9);
                com.stonebreak.frozen.things.FrozenDropUtil.handleBlockBroken(t.old.world, at, block, state, tool, layers, by);
                com.stonebreak.util.DropUtil.handleBlockBroken(t.now.world, at, block, state, tool, layers, by);
                ItemStack stack = new ItemStack(ItemType.STICK, r.nextInt(3));
                com.stonebreak.frozen.things.FrozenDropUtil.createItemDrop(t.old.world, at, stack, by);
                com.stonebreak.util.DropUtil.createItemDrop(t.now.world, at, stack, by);
                com.stonebreak.frozen.things.FrozenDropUtil.createBlockDrops(t.old.world, at, block, 2, null);
                com.stonebreak.util.DropUtil.createBlockDrops(t.now.world, at, block, 2, null);
                fell += t.before.coming.size();
                t.tick();
                t.before.all.forEach(e -> e.setAlive(false));
                t.now.entities.getAllEntities().forEach(e -> e.setAlive(false));
            }
            assertEquals(com.stonebreak.world.WorldRandom.of(t.old.world).stream("drops").nextLong(), com.stonebreak.world.WorldRandom.of(t.now.world).stream("drops").nextLong());
        }
        assertTrue(fell > 2000, fell + " drops");
    }

    /** The springs and the crawling as the client and tests use them: over ground of their own. */
    @Test
    void followingAViewOverAnyGround() {
        Random r = new Random(8);
        int walls = 0;
        for (int round = 0; round < 60; round++) {
            long salt = r.nextLong();
            com.stonebreak.mobs.entities.runes.LightOrbFollow.Solid solid = (x, y, z) -> {
                long h = (long) Math.floor(x) * 73856093L ^ (long) Math.floor(z) * 19349663L ^ salt;
                return y < 64 + Math.floorMod(h >> 3, 3) || Math.floorMod(h, 11) == 0 && y < 70;
            };
            Vector3d eye = new Vector3d(r.nextDouble() * 20, 67 + r.nextDouble() * 3, r.nextDouble() * 20);
            var then = new com.stonebreak.frozen.things.FrozenLightOrbFollow(eye);
            var today = new com.stonebreak.mobs.entities.runes.LightOrbFollow(eye);
            Vector3d a = new Vector3d(eye), b = new Vector3d(eye);
            for (int i = 0; i < 120; i++) {
                eye.add((r.nextDouble() - 0.5) * 0.4, (r.nextDouble() - 0.5) * 0.1, (r.nextDouble() - 0.5) * 0.4);
                if (r.nextInt(100) == 0) eye.add(30, 0, 0);
                Vector3f look = way(r, 1.5f).normalize();
                if (r.nextInt(30) == 0) look.set(0, 1, 0);
                float dt = r.nextInt(20) == 0 ? 0f : r.nextFloat() * 0.06f;
                then.step(dt, eye, look, round % 3 == 0 ? null : solid::at);
                today.step(dt, eye, look, round % 3 == 0 ? null : solid);
                assertEquals(0, then.position().distance(today.position()), 1e-9);
                com.stonebreak.frozen.things.FrozenZoneCrawl.step(dt, a, eye, look, solid::at);
                com.stonebreak.mobs.entities.runes.ZoneCrawl.step(dt, b, eye, look, solid);
                assertEquals(ThingsTwin.bits(a), ThingsTwin.bits(b));
                if (solid.at(today.position().x(), today.position().y(), today.position().z())) walls++;
            }
        }
        assertTrue(walls > 0);
    }

    /** A decoy goes as its owner went, turned; a figure's speed is that of the way it came. */
    @Test
    void figuresThatAreMovedFromElsewhere() {
        Random r = new Random(9);
        for (int round = 0; round < 50; round++) {
            Vector3d owner = new Vector3d(r.nextDouble() * 100 - 50, 64, r.nextDouble() * 1e5), before = new Vector3d(owner), at = new Vector3d(owner);
            float angle = r.nextBoolean() ? 120f : 240f;
            float[] yaw = {0};
            IllusionDecoy decoy = new IllusionDecoy(null, at, new IllusionDecoy.MirrorSource() {
                @Override
                public Vector3d position() { return owner; }
                @Override
                public float bodyYaw() { return yaw[0]; }
                @Override
                public float lookYaw() { return yaw[0] + 90; }
            }, angle);
            for (int i = 0; i < 40; i++) {
                owner.add(r.nextDouble() - 0.5, r.nextDouble() * 0.2, r.nextDouble() - 0.5);
                yaw[0] = r.nextFloat() * 360;
                boolean casting = r.nextBoolean();
                decoy.setFakeCasting(casting);
                // As IllusionDecoy.mirrorOwner and RemotePlayer.updateMovementAnimation had it.
                float dx = (float) (owner.x - before.x), dz = (float) (owner.z - before.z), dy = (float) (owner.y - before.y);
                double rad = Math.toRadians(angle);
                float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
                Vector3d was = new Vector3d(at);
                at.add(dx * cos - dz * sin, dy, dx * sin + dz * cos);
                before.set(owner);
                float mx = (float) (at.x - was.x), mz = (float) (at.z - was.z);
                float dt = i % 10 == 0 ? 0f : 0.05f;
                decoy.update(dt);
                assertEquals(ThingsTwin.bits(at), ThingsTwin.bits(decoy.getPosition()));
                assertEquals(ThingsTwin.bits((casting ? yaw[0] + 90 : yaw[0]) + angle), ThingsTwin.bits(decoy.getYaw()));
                assertEquals(ThingsTwin.bits(dt > 0f ? (float) Math.sqrt(mx * mx + mz * mz) / dt : 0f), ThingsTwin.bits(decoy.getHorizontalSpeed()));
            }
        }
    }

    @Test
    void areas() {
        happened(play(3, 300, 30, ThingsParityTest::area), "credited", "caltrops used up");
    }

    @Test
    @Tag("data")
    void everythingAtOnceForLong() {
        Map<String, Integer> seen = new TreeMap<>();
        for (long seed = 10; seed < 50; seed++) sum(seen, play(seed, 600, 60, ThingsParityTest::drop, ThingsParityTest::shot, ThingsParityTest::shot, ThingsParityTest::area));
        System.out.println(seen);
        happened(seen, "drop in water", "drop ended", "taken", "partly taken", "credited", "killed", "player hit", "player hit by another", "player burns",
            "rune bolt that explodes", "rune bolt that pierces", "orb shot", "caltrops used up");
    }

    /** Cast over water, over land and up, and reeled in now and then. */
    @Test
    void fishing() {
        Random r = new Random(5);
        int bites = 0, floating = 0, caught = 0;
        try (ThingsTwin t = new ThingsTwin(5)) {
            for (int x = 8; x < 20; x++) for (int z = 8; z < 20; z++) for (int y = FLOOR; y <= FLOOR + 1 + (x > 14 ? 1 : 0); y++) t.block(x, y, z, BlockType.WATER, null);
            t.land(r);
            FrozenFishingManager then = new FrozenFishingManager();
            FishingManager today = new FishingManager();
            for (int i = 0; i < 900; i++) {
                if (i % 30 == 0) {
                    Vector3d at = new Vector3d(6 + r.nextDouble() * 14, FLOOR + 3 + r.nextDouble() * 2, 6 + r.nextDouble() * 14);
                    Vector3f way = way(r, 1f);
                    t.add(w -> new FrozenFishingBobber(w, at, way), w -> new FishingBobber(w, at, way));
                }
                t.tick();
                List<Entity> all = t.now.entities.getAllEntities();
                for (int k = 0; k < all.size(); k++) {
                    if (!(all.get(k) instanceof FishingBobber b)) continue;
                    if (!"cast".equals(b.networkVisualState())) floating++;
                    if (!b.isFishBiting()) continue;
                    bites++;
                    if (r.nextInt(40) != 0) continue;
                    Vector3d angler = r.nextInt(5) == 0 ? b.getPosition() : place(r, 1, 3);
                    FrozenItemDrop a = then.tryCatch((FrozenFishingBobber) t.before.all.get(k), angler, t.before);
                    ItemDrop c = today.tryCatch(b, angler, t.now.entities);
                    assertEquals(a.getItemType(), c.getItemType());
                    assertEquals(ThingsTwin.bits(a.getVelocity()), ThingsTwin.bits(c.getVelocity()));
                    caught++;
                }
            }
        }
        assertTrue(bites > 50 && floating > 500 && caught > 3, bites + " bites, " + floating + " afloat, " + caught + " caught");
    }
}
