package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.FishingBobber;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.network.packet.entity.DecoyCastC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.entity.RuneCastC2S;
import com.stonebreak.network.packet.entity.RuneHoldC2S;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.FishingRodC2S;
import com.stonebreak.network.packet.player.PlayerDamageC2S;
import com.stonebreak.network.packet.player.PlayerLifeC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** What players do to creatures and to each other, and what is thrown, cast, laid out and summoned on the way. */
final class FightScenes {

    static final List<Scene> ALL = List.of(new Afflictions(), new Missiles(), new Runes(0), new Runes(1), new Orb(), new Tricks(), new Fishing(), new Nights(), new Duel());

    private static final String BERSERKER = "berserker", RANGER = "ranger", ILLUSIONIST = "illusionist", ROGUE = "rogue", ARCANIST = "arcanist";

    private FightScenes() {
    }

    /** The living creature nearest to this player, of any kind but players. */
    private static LivingEntity nearest(Stage s) {
        LivingEntity best = null;
        double d = Double.MAX_VALUE;
        for (Entity e : s.entities().getAllEntities()) {
            if (!(e instanceof LivingEntity l) || !l.isAlive() || l.getNetworkId() < 0 || l.getType() == EntityType.ILLUSION_DECOY) continue;
            double to = l.getPosition().distance(s.x(), s.y(), s.z());
            if (to < d) {
                d = to;
                best = l;
            }
        }
        return best;
    }

    /** Every effect there is, alone and on top of others, from calls and from the abilities of each class; and hits that meet them. */
    private static final class Afflictions implements Scene {
        private final List<LivingEntity> all = new ArrayList<>();

        @Override
        public String name() { return "afflictions"; }

        @Override
        public int ticks() { return 1000; }

        private void apply(Stage s, int who, StatusEffectType type, float seconds, float magnitude, boolean credit) {
            s.done(type + " on " + who);
            all.get(who).applyStatusEffect(type, seconds, magnitude, credit ? s.self().playerId() : -1);
        }

        @Override
        public void play(int tick, Stage s) {
            StatusEffectType[] types = StatusEffectType.values();
            switch (tick) {
                case 0 -> {
                    all.clear();
                    s.floor(20, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.say("/invincible on");
                }
                case 2 -> {
                    for (int i = 0; i < types.length + 3; i++) {
                        all.add(s.spawn(i % 5 == 4 ? EntityType.GOBLIN : i % 2 == 0 ? EntityType.COW : EntityType.SHEEP, -12 + i % 7 * 4, 0, -8 + i / 7 * 6));
                    }
                }
                case 10 -> {
                    for (int i = 0; i < types.length; i++) apply(s, i, types[i], 2f + 0.37f * i, 0.5f + 0.1f * i, i % 3 != 0);
                }
                case 30 -> {
                    for (int i = 0; i < types.length; i++) apply(s, i, types[i], 1f, 0.3f + 0.15f * (i % 4), i % 2 == 0); // again, before it ran out
                }
                case 200 -> {
                    for (StatusEffectType type : types) apply(s, 17, type, 3f, 0.4f, true); // all at once
                    apply(s, 18, StatusEffectType.BURNING, 3f, 2f, true);
                    apply(s, 18, StatusEffectType.BLEED, 5f, 1f, false);
                    apply(s, 18, StatusEffectType.BLIGHTED, 4f, 1f, true); // kept off by the fire
                    apply(s, 19, StatusEffectType.BLIGHTED, 4f, 0.5f, true);
                    apply(s, 19, StatusEffectType.VEILED, 4f, 0f, false);
                }
                case 220 -> {
                    apply(s, 19, StatusEffectType.REVEALED, 2f, 0f, false);
                    apply(s, 19, StatusEffectType.VEILED, 4f, 0f, false); // cannot hide now
                    apply(s, 19, StatusEffectType.BURNING, 2f, 1f, false);
                }
                case 300 -> {
                    // hits on weakened ones
                    int i = 0;
                    for (StatusEffectType type : List.of(StatusEffectType.ARMOR_BREAK, StatusEffectType.EXPOSED, StatusEffectType.AMPLIFIED, StatusEffectType.SPELLMARKED)) {
                        for (LivingEntity.DamageSource source : List.of(LivingEntity.DamageSource.PLAYER, LivingEntity.DamageSource.ARCANE)) {
                            LivingEntity e = all.get(i++);
                            if (!e.isAlive()) continue;
                            s.done(source + " on " + type);
                            e.applyStatusEffect(type, 5f, 0.5f);
                            e.damage(1.25f, source);
                            e.damage(1.5f, source);
                        }
                    }
                }
                case 320 -> s.become(BERSERKER, "berserker:0", "berserker:1");
                case 480 -> s.become(RANGER, "ranger:0", "ranger:1");
                case 640 -> s.become(ILLUSIONIST, "illusionist:0", "illusionist:1");
                case 800 -> s.become(ROGUE, "rogue:0", "rogue:1");
                default -> { }
            }
            if (tick > 320 && tick % 8 == 0) {
                LivingEntity near = nearest(s);
                if (near == null) return;
                s.stand(near.getX() + 2, s.y0, near.getZ(), 180f);
                StatusEffectType type = types[tick / 8 % types.length];
                s.afflict(near, type, 2.5f, 0.6f); // the server lets each class have its own
                if (tick % 40 == 0) {
                    s.send(new EntityDamageC2S(near.getNetworkId(), 2f, (byte) LivingEntity.DamageSource.PLAYER.ordinal(), (byte) 0, HitKind.ABILITY.wireId(), tick % 80 == 0));
                }
            }
        }
    }

    /** Arrows and fire into walls, water, the sky, animals, goblins and another player, who shoots back. */
    private static final class Missiles implements Scene {
        @Override
        public String name() { return "missiles"; }

        @Override
        public int ticks() { return 1100; }

        @Override
        public int players() { return 2; }

        @Override
        public void play(int tick, Stage s) {
            Stage o = s.other();
            switch (tick) {
                case 0 -> {
                    s.floor(20, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.say("/pvp on");
                    s.fill(12, 0, -8, 12, 4, 8, BlockType.WOOD_PLANKS);
                    s.fill(11, 0, -4, 11, 0, 4, BlockType.OAK_STAIRS);
                    s.pond(-12, 6, -4, 14, 3);
                    s.at(0.5, 0, 0.5, 0f);
                    o.at(-10, 0, -10, 45f);
                    for (Stage p : List.of(s, o)) {
                        p.hold(ItemType.BOW, 1);
                        p.say("/obtain stonebreak:arrow 90");
                    }
                }
                case 4, 300, 600 -> {
                    for (int i = 0; i < 3; i++) {
                        s.spawn(EntityType.COW, 6 + i, 0, -4 + 3 * i);
                        s.spawn(EntityType.CHICKEN, -3 + 2 * i, 0, 9);
                    }
                    s.spawn(EntityType.SHEEP, -8, 0, 0);
                }
                case 500 -> s.spawn(EntityType.GOBLIN, 8, 0, 8);
                case 700 -> s.hold(ItemType.STAFF, 1);
                case 720 -> o.hold(ItemType.STAFF, 1);
                default -> { }
            }
            for (Stage p : List.of(s, o)) {
                if (p.self().isDead()) p.send(new PlayerLifeC2S(false, p.x(), p.y(), p.z()));
            }
            if (tick < 20) return;
            if (tick % 15 == 0) {
                int turn = tick / 15 % 6;
                int flags = PlayerStateFlags.ON_GROUND;
                switch (turn) {
                    case 0 -> s.move(s.x(), s.y(), s.z(), tick % 40 - 20, 5f, flags); // the wall
                    case 1 -> s.move(s.x(), s.y(), s.z(), 130f, -15f, flags); // the water
                    case 2 -> s.move(s.x(), s.y(), s.z(), tick, 60f, flags); // the sky
                    case 3 -> s.move(s.x(), s.y(), s.z(), (float) Math.toDegrees(Math.atan2(o.z() - s.z(), o.x() - s.x())), 3f, flags);
                    default -> { if (nearest(s) != null) s.face(nearest(s)); }
                }
                byte kind = tick < 700 ? ProjectileSpawnC2S.KIND_ARROW : ProjectileSpawnC2S.KIND_FIRE_BOLT;
                s.launch(kind, kind == ProjectileSpawnC2S.KIND_ARROW ? 20f + tick % 40 : 1f);
            }
            if (tick % 50 == 25) {
                o.move(o.x(), o.y(), o.z(), (float) Math.toDegrees(Math.atan2(s.z() - o.z(), s.x() - o.x())), 2f, PlayerStateFlags.ON_GROUND);
                o.launch(tick < 720 ? ProjectileSpawnC2S.KIND_ARROW : ProjectileSpawnC2S.KIND_FIRE_BOLT, tick < 720 ? 45f : 1f);
            }
        }
    }

    /** An Arcanist spells through the elements with every way to shape them, into a pen of animals and goblins. */
    private static final class Runes implements Scene {
        private static final RuneType PR = RuneType.PROJECTILE, RA = RuneType.RADIUS, DU = RuneType.DURATION, PO = RuneType.POWER;
        private static final int EACH = 36;
        private final int part;
        private final List<List<RuneType>> spells = new ArrayList<>();

        Runes(int part) {
            this.part = part;
            RuneType[] elements = {RuneType.FIRE, RuneType.WATER, RuneType.ELECTRICITY, RuneType.WIND, RuneType.KINETIC, RuneType.LUMINOSITY, RuneType.BLIGHT};
            for (int i = part * 4; i < Math.min(elements.length, part * 4 + 4); i++) {
                RuneType e = elements[i], f = elements[(i + 1) % elements.length];
                spells.add(List.of(e));
                spells.add(List.of(e, PR));
                spells.add(List.of(e, RA));
                spells.add(List.of(e, DU));
                spells.add(List.of(e, PR, PR, PR));
                spells.add(List.of(e, PR, PO, PO));
                spells.add(List.of(e, PR, RA, DU));
                spells.add(List.of(e, RA, PR, RA));
                spells.add(List.of(e, RA, DU, DU));
                spells.add(List.of(e, f, PR, RA));
                spells.add(List.of(e, PO, RA, f, DU));
                spells.add(List.of(e, PR, f, RA, DU, PO));
                spells.add(List.of(e, DU, PO, DU));
                spells.add(List.of(e, DU, PR)); // held, as the next two
                spells.add(List.of(e, DU, RA, RA));
                spells.add(List.of(e, DU, RA, PR));
            }
        }

        @Override
        public String name() { return "runes_" + (part + 1); }

        @Override
        public int ticks() { return 40 + spells.size() * EACH + 300; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(18, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.say("/invincible on");
                    s.fill(2, 0, -5, 14, 1, 5, BlockType.STONE);
                    s.fill(3, 0, -4, 13, 1, 4, BlockType.AIR);
                    s.become(ARCANIST, "arcanist:0");
                    s.at(0.5, 2, 0.5, 0f);
                }
                case 4 -> s.fill(-1, 0, -1, 1, 1, 1, BlockType.STONE); // stands where it sees into the pen
                default -> { }
            }
            if (tick >= 20 && tick % 40 == 20) {
                int there = 0;
                for (Entity e : s.entities().getAllEntities()) if (e instanceof LivingEntity && e.isAlive() && Math.hypot(e.getX() - s.x0 - 8, e.getZ() - s.z0) < 9) there++;
                for (int i = there; i < 8; i++) s.spawn(i % 3 == 2 ? EntityType.GOBLIN : i % 3 == 1 ? EntityType.SHEEP : EntityType.COW, 4 + i % 4 * 2, 0, -3 + tick % 7);
            }
            int spell = (tick - 40) / EACH, since = (tick - 40) % EACH;
            LivingEntity target = nearest(s);
            if (tick < 40) return;
            if (spell >= spells.size()) {
                cantrips(tick - 40 - spells.size() * EACH, s, target);
                return;
            }
            if (since == 0 && target != null) s.face(target);
            boolean again = since == 6 || since == 12 || since == 18; // a held one repeats
            if (since == 0 || again) {
                Vector3d from = spells.get(spell).contains(PR) ? s.eye() : new Vector3d(s.x(), s.y(), s.z());
                Vector3f way = s.look();
                s.send(new RuneCastC2S(100 + spell, from.x, from.y, from.z, way.x, way.y, way.z, 1f, spell % 7 == 6, spells.get(spell)));
            }
            if (since % 4 == 2 && since < 24) s.send(new RuneHoldC2S(100 + spell, since < 20));
        }

        /** The bolts and cones that cost no slot. */
        private static void cantrips(int t, Stage s, LivingEntity target) {
            if (target == null || t % 12 != 0) return;
            s.face(target);
            int i = t / 12;
            if (i < 7) s.launch(ProjectileSpawnC2S.KIND_RUNE_BOLT, 1f, RuneType.values()[i].ordinal(), 4f, 20f);
            else s.launch(ProjectileSpawnC2S.KIND_RUNE_CONE, 1f, 2f, RuneType.values()[i % 7].ordinal());
        }
    }

    /** An orb of light that follows its caster under a roof and around a pillar, is knocked out, shot out, renewed, and goes out. */
    private static final class Orb implements Scene {
        @Override
        public String name() { return "orb"; }

        @Override
        public int ticks() { return 1500; }

        @Override
        public int players() { return 2; }

        private static Entity orb(Stage s) {
            for (Entity e : s.entities().getEntitiesByType(EntityType.LIGHT_ORB)) return e;
            return null;
        }

        @Override
        public void play(int tick, Stage s) {
            Stage o = s.other();
            switch (tick) {
                case 0 -> {
                    s.floor(12, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(14_000));
                    s.say("/invincible on");
                    s.fill(-6, 2, -6, 0, 2, 6, BlockType.WOOD_PLANKS);
                    s.fill(4, 0, -1, 5, 3, 0, BlockType.STONE);
                    s.become(ARCANIST, "arcanist:0");
                    o.hold(ItemType.BOW, 1);
                    o.say("/obtain stonebreak:arrow 30");
                }
                case 10, 250, 500, 700 -> s.launch(ProjectileSpawnC2S.KIND_LIGHT_ORB, 0f);
                case 200 -> {
                    if (orb(s) == null) return;
                    Vector3d p = orb(s).getPosition();
                    o.stand(p.x + 1, s.y0, p.z, 180f);
                    o.send(new EntityDamageC2S(orb(s).getNetworkId(), 1f, (byte) LivingEntity.DamageSource.PLAYER.ordinal(), (byte) 0, HitKind.MELEE.wireId(), false));
                }
                case 400, 410, 420 -> {
                    if (orb(s) != null) {
                        Vector3d p = orb(s).getPosition();
                        o.stand(p.x + 5, s.y0, p.z, 180f);
                        o.face(orb(s));
                        o.launch(ProjectileSpawnC2S.KIND_ARROW, 50f);
                    }
                }
                case 600 -> s.spawn(EntityType.GOBLIN, 8, 0, 8);
                default -> { }
            }
            if (tick > 10) {
                double a = tick * 0.03;
                s.move(s.x0 + 0.5 + 5 * Math.cos(a), s.y0, s.z0 + 0.5 + 5 * Math.sin(a), (float) Math.toDegrees(a) + 90f, (float) (30 * Math.sin(a * 3)), PlayerStateFlags.ON_GROUND);
            }
        }
    }

    /** A Rogue's caltrops under walking feet, and an Illusionist's doubles, which goblins take for the player. */
    private static final class Tricks implements Scene {
        @Override
        public String name() { return "tricks"; }

        @Override
        public int ticks() { return 900; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    s.floor(14, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(14_000));
                    s.say("/invincible on");
                    s.become(ROGUE, "rogue:0", "rogue:1");
                }
                case 4 -> {
                    for (int i = 0; i < 5; i++) {
                        Vector3d p = s.at(2 + i, 0, 2);
                        s.send(new ProjectileSpawnC2S(ProjectileSpawnC2S.KIND_CALTROP, p.x, p.y, p.z, 0f, 0f, 0f, new float[] {i == 4 ? 5f : 40f}));
                    }
                }
                case 10 -> {
                    for (int i = 0; i < 5; i++) s.spawn(i == 4 ? EntityType.CHICKEN : EntityType.SHEEP, 2 + i * 1.2, 0, 4);
                }
                case 60 -> {
                    s.done("three onto the caltrops");
                    int i = 0;
                    for (Entity e : s.entities().getEntitiesByType(EntityType.CALTROP_CLUSTER)) {
                        if (i == 3) break;
                        s.spawn(i == 1 ? EntityType.GOBLIN : EntityType.CHICKEN, 0, 0, 8).setPosition(e.getPosition().add(0.2, i == 2 ? 2 : 0, 0.1));
                        i++;
                    }
                }
                case 300 -> s.spawn(EntityType.GOBLIN, 8, 0, -6);
                case 302 -> s.spawn(EntityType.GOBLIN, 9, 0, -3);
                case 303 -> s.spawn(EntityType.VESTIGE, -8, 0, 0); // no Shade here: it falls apart
                case 304 -> s.become(ILLUSIONIST, "illusionist:0", "illusionist:1");
                case 360, 400, 800 -> s.send(new DecoyCastC2S()); // the second comes too soon
                default -> { }
            }
            if (tick > 300) s.at(0.5 + 3 * Math.sin(tick * 0.02), 0, 0.5, tick);
            if (tick > 20 && tick < 200 && tick % 20 == 0) s.strike(200, 1f);
        }
    }

    /** A line cast into a pond, left until something bites, reeled in; once too early, once on land. */
    private static final class Fishing implements Scene {
        private int after;

        @Override
        public String name() { return "fishing"; }

        @Override
        public int ticks() { return 2000; }

        @Override
        public void play(int tick, Stage s) {
            switch (tick) {
                case 0 -> {
                    after = 20;
                    s.floor(14, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.pond(3, -6, 12, 6, 3);
                    s.at(0.5, 0, 0.5, 0f);
                    s.hold(ItemType.FISHING_ROD, 1);
                }
                case 1800 -> s.at(0.5, 0, 0.5, 180f); // over dry land
                default -> { }
            }
            FishingBobber bobber = FishingBobber.findOwnedBy(s.entities(), s.self().playerId());
            boolean use = false;
            if (bobber == null) use = tick >= after;
            else if (bobber.isFishBiting() || bobber.getAge() > 1 && tick > 1000 && tick < 1060 || tick > 1900) {
                use = true;
                after = tick + 40;
            }
            if (use && tick % 8 == 0) {
                Vector3d from = s.eye();
                Vector3f way = s.look();
                s.send(new FishingRodC2S(from.x, from.y, from.z, way.x, way.y + 0.2f, way.z, s.seq()));
            }
        }
    }

    /** Two beds: lying down by day, one alone, getting up, both, a night slept through, and one woken by a blow. */
    private static final class Nights implements Scene {
        @Override
        public String name() { return "nights"; }

        @Override
        public int ticks() { return 700; }

        @Override
        public int players() { return 2; }

        private static void use(Stage who, Stage s, int bed) {
            who.at(bed + 0.5, 0.5, 3.5, 0f);
            who.send(new BlockToggleC2S(s.x0 + bed, s.y0, s.z0 + 3, who.seq()));
        }

        @Override
        public void play(int tick, Stage s) {
            Stage o = s.other();
            switch (tick) {
                case 0 -> {
                    s.floor(10, BlockType.GRASS);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(5_000));
                    s.set(s.x0, s.y0, s.z0 + 3, BlockType.BED);
                    s.set(s.x0 + 3, s.y0, s.z0 + 3, BlockType.BED);
                    s.spawn(EntityType.COW, -5, 0, 0);
                }
                case 10 -> use(s, s, 0);
                case 20 -> s.send(new TimeSetC2S(13_000));
                case 30 -> use(s, s, 0);
                case 80 -> use(s, s, 0); // up again
                case 100 -> use(s, s, 0);
                case 140 -> use(o, s, 3);
                case 300 -> s.send(new TimeSetC2S(13_500));
                case 310 -> use(s, s, 0);
                case 312 -> use(o, s, 3);
                case 340 -> {
                    s.done("something bites the sleeper");
                    s.level().world().getPlayerLocator().hurtPlayer(s.self().playerId(), s.at(5, 0, 3), 2f, 3f);
                }
                case 400 -> o.at(8, 0, 3, 0f); // walks off in its sleep
                default -> { }
            }
        }
    }

    /** Two players who hurt each other: by hand, by arrow, in and out of reach, to the death; the dead one's things are picked up. */
    private static final class Duel implements Scene {
        @Override
        public String name() { return "duel"; }

        @Override
        public int ticks() { return 700; }

        @Override
        public int players() { return 2; }

        private static void hit(Stage by, Stage at, float damage, boolean crit) {
            by.send(new PlayerDamageC2S(at.self().playerId(), damage, (byte) LivingEntity.DamageSource.PLAYER.ordinal(), (byte) 0, HitKind.MELEE.wireId(), crit));
        }

        @Override
        public void play(int tick, Stage s) {
            Stage o = s.other();
            switch (tick) {
                case 0 -> {
                    s.floor(12, BlockType.STONE);
                    s.send(new CheatsSetC2S(true));
                    s.send(new TimeSetC2S(3_000));
                    s.hold(ItemType.SWORD, 1);
                    o.hold(ItemType.PATTY_SMACKER, 1);
                    o.say("/obtain stonebreak:arrow 30");
                    s.at(0, 0, 0, 0f);
                    o.at(2, 0, 0, 180f);
                }
                case 20 -> hit(s, o, 3f, false); // not allowed yet
                case 30 -> s.say("/pvp on");
                case 300 -> o.send(new PlayerLifeC2S(false, o.x(), o.y(), o.z()));
                case 320 -> o.at(2, 0, 0, 180f);
                case 400 -> s.send(new DropItemC2S(ItemType.SWORD.getId(), 1, s.seq()));
                case 430 -> o.at(0.5, 0, 0.5, 180f);
                case 500 -> o.move(o.x(), o.y() + 9, o.z(), 0f, 0f, 0);
                case 501, 502, 503, 504, 505, 506, 507, 508 -> o.move(o.x(), o.y() - 1, o.z(), 0f, 0f, 0);
                case 510 -> o.at(0.5, 0, 0.5, 0f); // a fall
                default -> { }
            }
            if (tick > 40 && tick < 300 && tick % 15 == 0 && !o.self().isDead()) hit(s, o, 4f, tick % 45 == 0);
            if (tick > 40 && tick < 200 && tick % 40 == 7) hit(o, s, 2f, false);
            if (tick == 260) s.at(-10, 0, 0, 0f); // out of reach
            if (tick == 280) s.at(0, 0, 0, 0f);
        }
    }
}
