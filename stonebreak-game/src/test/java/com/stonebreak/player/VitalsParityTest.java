package com.stonebreak.player;

import com.stonebreak.frozen.FrozenEntityDiscoveries;
import com.stonebreak.frozen.FrozenHealthController;
import com.stonebreak.frozen.FrozenManaController;
import com.stonebreak.frozen.FrozenPlayerEffects;
import com.stonebreak.frozen.FrozenPlayerStats;
import com.stonebreak.frozen.FrozenPlayerVitals;
import com.stonebreak.frozen.FrozenStaminaController;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.server.PlayerVitals;
import com.stonebreak.player.combat.HealthController;
import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.StaminaController;
import com.stonebreak.player.effects.PlayerEffectType;
import com.stonebreak.player.effects.PlayerEffects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Health, stamina, mana, buffs, counts and discoveries of libstonebreak against the Java they were, tick by tick and to the last bit. */
class VitalsParityTest {

    private static final float[] ODD = {0f, -0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -3f, 1e-40f, Float.MAX_VALUE};

    private final Random random = new Random(4812);
    private PrintStream out;

    /** The health tells every blow. */
    @BeforeEach
    void quiet() {
        out = System.out;
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));
    }

    @AfterEach
    void loud() {
        System.setOut(out);
    }

    private float amount(float most) {
        return random.nextInt(60) == 0 ? ODD[random.nextInt(ODD.length)] : random.nextFloat() * most;
    }

    /** The same number, where one NaN is as good as another. */
    private static void same(float was, float is, String what) {
        assertEquals(Float.floatToIntBits(was), Float.floatToIntBits(is), () -> what + ": " + was + " became " + is);
    }

    @Test
    void thePlayersOwnHealth() {
        int deaths = 0, landed = 0;
        for (int life = 0; life < 400; life++) {
            HealthController is = new HealthController();
            FrozenHealthController was = new FrozenHealthController();
            for (int i = 0; i < 60; i++) {
                float a = amount(8), b = 10 + amount(30);
                boolean yes = random.nextInt(4) == 0;
                switch (random.nextInt(12)) {
                    case 0, 1, 2 -> { is.damage(a); was.damage(a); }
                    case 3, 4 -> { is.heal(a); was.heal(a); }
                    case 5 -> { is.applyNewMaxHealth(b); was.applyNewMaxHealth(b); }
                    case 6 -> { if (yes) { is.setHealth(b); was.setHealth(b); } }
                    case 7 -> { if (yes) { is.restoreFullHealth(); was.restoreFullHealth(); } }
                    case 8 -> { if (yes) { is.enableSpawnProtection(); was.enableSpawnProtection(); } }
                    case 9 -> { boolean dead = random.nextInt(6) == 0; is.applyServerState(a, b, dead); was.applyServerState(a, b, dead); }
                    default -> { float dt = random.nextFloat() * 0.3f; is.updateSpawnProtection(dt, yes); was.updateSpawnProtection(dt, yes); if (yes && !was.hasSpawnProtection()) landed++; }
                }
                same(was.getHealth(), is.getHealth(), "health");
                same(was.getMaxHealth(), is.getMaxHealth(), "most");
                assertEquals(was.isDead(), is.isDead());
                assertEquals(was.getHearts(), is.getHearts());
                assertEquals(was.hasSpawnProtection(), is.hasSpawnProtection());
            }
            if (was.isDead()) deaths++;
        }
        assertTrue(deaths > 50 && deaths < 380 && landed > 50, deaths + " deaths, " + landed + " landed");
    }

    @Test
    void staminaAndMana() {
        int spent = 0, refused = 0;
        for (int life = 0; life < 300; life++) {
            float most = 50 + random.nextInt(100), rate = random.nextFloat() * 4;
            StaminaController stamina = new StaminaController(most);
            FrozenStaminaController staminaWas = new FrozenStaminaController(most);
            ManaController mana = new ManaController(most, rate);
            FrozenManaController manaWas = new FrozenManaController(most, rate);
            for (int i = 0; i < 80; i++) {
                float a = amount(60), dt = random.nextFloat() * 0.5f;
                boolean yes = random.nextBoolean();
                switch (random.nextInt(9)) {
                    case 0 -> { stamina.setSprinting(yes); staminaWas.setSprinting(yes); }
                    case 1 -> {
                        boolean on = random.nextInt(4) == 0;
                        stamina.setInfinite(on); staminaWas.setInfinite(on); mana.setInfinite(on); manaWas.setInfinite(on);
                    }
                    case 2 -> { stamina.setMaxStamina(a * 3); staminaWas.setMaxStamina(a * 3); mana.setMaxMana(a * 3); manaWas.setMaxMana(a * 3); }
                    case 3, 4 -> {
                        assertEquals(staminaWas.canAfford(a), stamina.canAfford(a));
                        boolean did = staminaWas.consume(a);
                        assertEquals(did, stamina.consume(a));
                        assertEquals(manaWas.trySpend(a), mana.trySpend(a));
                        if (did) spent++; else refused++;
                    }
                    case 5 -> { mana.refund(a); manaWas.refund(a); mana.setRegenRate(rate + dt); manaWas.setRegenRate(rate + dt); }
                    default -> { stamina.update(dt); staminaWas.update(dt); mana.update(dt); manaWas.update(dt); }
                }
                same(staminaWas.getStamina(), stamina.getStamina(), "stamina");
                same(staminaWas.getMaxStamina(), stamina.getMaxStamina(), "most stamina");
                same(manaWas.getMana(), mana.getMana(), "mana");
                same(manaWas.getMaxMana(), mana.getMaxMana(), "most mana");
                assertEquals(staminaWas.hasStamina(), stamina.hasStamina());
                assertEquals(staminaWas.isSprinting(), stamina.isSprinting());
                assertEquals(staminaWas.isInfinite(), stamina.isInfinite());
                assertEquals(manaWas.isInfinite(), mana.isInfinite());
            }
        }
        assertTrue(spent > 1000 && refused > 1000, spent + " spent, " + refused + " refused");
    }

    @Test
    void theServersVitals() {
        int falls = 0, burns = 0, pricks = 0, dodged = 0, touched = 0, deaths = 0;
        for (int life = 0; life < 250; life++) {
            float health = amount(20), most = amount(30);
            PlayerVitals is = new PlayerVitals(health, most);
            FrozenPlayerVitals was = new FrozenPlayerVitals(health, most);
            // A clock may begin anywhere.
            long now = life % 5 == 0 ? Long.MAX_VALUE - 2_000_000_000L : random.nextLong() >> 2;
            double x = random.nextDouble() * 1e6, y = 64, z = 0;
            double rise = 0;
            for (int i = 0; i < 300; i++) {
                now += 50_000_000L + random.nextInt(5_000_000);
                rise = random.nextInt(10) == 0 ? random.nextDouble() * 1.2 : rise - 0.35;
                y = Math.max(40 + random.nextInt(3), y + rise);
                if (random.nextInt(60) == 0) { y += 30; rise = 0; }
                x += random.nextDouble();
                short flags = (short) (y < 43 ? PlayerStateFlags.ON_GROUND : PlayerStateFlags.AIRBORNE);
                if (random.nextInt(40) == 0) flags |= (short) PlayerStateFlags.PARTIALLY_IN_WATER;
                if (random.nextInt(60) == 0) flags |= (short) PlayerStateFlags.SWIMMING;
                if (random.nextInt(60) == 0) flags |= (short) PlayerStateFlags.FLYING;
                if (random.nextInt(8) == 0) flags |= (short) PlayerStateFlags.DODGING;
                boolean seated = random.nextInt(50) == 0;
                float fall = was.onStateReport(x, y, z, flags, seated, now);
                same(fall, is.onStateReport(x, y, z, flags, seated, now), "fall");
                if (fall > 0) falls++;
                float dt = 0.05f + random.nextFloat() * 0.01f;
                boolean yes = random.nextInt(3) != 0;
                float cactus = was.onCactusContact(yes, false, dt * 3, now, 0.25f, 0.5f);
                same(cactus, is.onCactusContact(yes, false, dt * 3, now, 0.25f, 0.5f), "cactus");
                if (cactus > 0) touched++;
                boolean prick = was.onSpikeContact(yes, dt, now, 0.5f);
                assertEquals(prick, is.onSpikeContact(yes, dt, now, 0.5f));
                if (prick) pricks++;
                float burn = was.onBurnTick(dt);
                same(burn, is.onBurnTick(dt), "burn");
                if (burn > 0) burns++;
                float a = amount(4), b = amount(30);
                byte cause = (byte) (1 + random.nextInt(5));
                switch (random.nextInt(14)) {
                    case 0, 1, 2 -> {
                        float taken = was.damage(a, cause, now);
                        same(taken, is.damage(a, cause, now), "taken");
                        if (taken == 0 && a > 0 && was.health() > 0) dodged++;
                    }
                    case 3, 4, 5 -> same(was.heal(a), is.heal(a), "healed");
                    case 6 -> { was.applyMaxHealth(b); is.applyMaxHealth(b); }
                    case 7 -> { was.ignite(a, b / 10); is.ignite(a, b / 10); }
                    case 8 -> { if (was.health() <= 0) { was.restore(now); is.restore(now); deaths++; } }
                    case 9 -> { if (random.nextInt(8) == 0) { was.setHealth(b); is.setHealth(b); } }
                    case 10 -> {
                        assertEquals(was.takeDirty(), is.takeDirty());
                        assertEquals(was.takeCause(), is.takeCause());
                    }
                    case 11 -> { if (random.nextInt(20) == 0) { was.protect(now); is.protect(now); } }
                    case 12 -> { was.markDirty(); is.markDirty(); }
                    default -> assertEquals(was.onCactusContact(true, true, dt, now, 0.25f, 0.5f), is.onCactusContact(true, true, dt, now, 0.25f, 0.5f));
                }
                same(was.health(), is.health(), "health");
                same(was.maxHealth(), is.maxHealth(), "most");
                assertEquals(was.isFullHealth(), is.isFullHealth());
                assertEquals(was.isBurning(), is.isBurning());
                assertEquals(was.isProtected(now), is.isProtected(now));
                assertEquals(was.isDodging(now), is.isDodging(now));
            }
        }
        assertTrue(falls > 200 && burns > 200 && pricks > 200 && dodged > 50 && touched > 200 && deaths > 20,
                falls + " falls, " + burns + " burns, " + pricks + " pricks, " + dodged + " dodged, " + touched + " touched, " + deaths + " deaths");
    }

    @Test
    void buffs() {
        PlayerEffects is = new PlayerEffects();
        FrozenPlayerEffects was = new FrozenPlayerEffects();
        int on = 0;
        for (int i = 0; i < 20000; i++) {
            PlayerEffectType type = PlayerEffectType.values()[random.nextInt(PlayerEffectType.values().length)];
            float a = amount(3), b = amount(1);
            switch (random.nextInt(40)) {
                case 0 -> { is.clear(); was.clear(); }
                case 1, 2 -> { is.apply(type, a, b); was.apply(type, a, b); }
                default -> { is.tick(a / 20); was.tick(a / 20); }
            }
            for (PlayerEffectType t : PlayerEffectType.values()) {
                assertEquals(was.isActive(t), is.isActive(t));
                same(was.remaining(t), is.remaining(t), "remaining");
                same(was.magnitude(t), is.magnitude(t), "magnitude");
                if (was.isActive(t)) on++;
            }
            same(was.movementMultiplier(), is.movementMultiplier(), "pace");
        }
        assertTrue(on > 5000 && on < 38000, "on: " + on);
    }

    @Test
    void countsAndDiscoveries() {
        PlayerStats is = new PlayerStats();
        FrozenPlayerStats was = new FrozenPlayerStats();
        EntityDiscoveries found = new EntityDiscoveries();
        FrozenEntityDiscoveries foundWas = new FrozenEntityDiscoveries();
        EntityType[] types = EntityType.values();
        String[] variants = {"default", "Default", "Angus", "highland", "ANGUS", "Shaggy Black"};
        for (int i = 0; i < 4000; i++) {
            double a = random.nextDouble() * 10 - 1;
            long n = random.nextInt(50);
            EntityType type = types[random.nextInt(types.length)];
            String variant = variants[random.nextInt(variants.length)];
            switch (random.nextInt(16)) {
                case 0 -> { is.incrementEntitiesKilled(); was.incrementEntitiesKilled(); is.incrementKillsForType(type); was.incrementKillsForType(type); }
                case 1 -> { is.addDamageDealt(a); was.addDamageDealt(a); }
                case 2 -> { is.addTotalDistance(a); was.addTotalDistance(a); is.addDistanceWalked(a / 3); was.addDistanceWalked(a / 3); }
                case 3 -> { is.addDistanceSprinted(a); was.addDistanceSprinted(a); }
                case 4 -> { is.addDistanceInAir(a); was.addDistanceInAir(a); is.addTimeInAir(a / 7); was.addTimeInAir(a / 7); }
                case 5 -> { is.addTimeFishing(a); was.addTimeFishing(a); is.addBassCaught(n); was.addBassCaught(n); is.addItemsCrafted(n); was.addItemsCrafted(n); }
                case 6 -> {
                    if (random.nextInt(40) != 0) break;
                    Map<EntityType, Long> kills = new EnumMap<>(EntityType.class);
                    for (EntityType t : types) if (random.nextInt(3) == 0) kills.put(t, (long) random.nextInt(3));
                    is.restoreKillsByType(kills); was.restoreKillsByType(kills);
                    is.restore(n, a, a, a, a, a, a); was.restore(n, a, a, a, a, a, a);
                    is.restoreActivity(a, n, n); was.restoreActivity(a, n, n);
                }
                case 7 -> {
                    if (random.nextInt(40) != 0) break;
                    Map<EntityType, Set<String>> seen = new EnumMap<>(EntityType.class);
                    for (EntityType t : types) {
                        Set<String> names = new HashSet<>();
                        for (int k = random.nextInt(3); k > 0; k--) names.add(variants[random.nextInt(variants.length)]);
                        if (random.nextBoolean()) seen.put(t, names);
                    }
                    Set<EntityType> weak = random.nextBoolean() ? null : EnumSet.of(type);
                    found.restore(seen, weak); foundWas.restore(seen, weak);
                }
                case 8 -> { found.recordWeaknessDiscovered(type); foundWas.recordWeaknessDiscovered(type); }
                default -> { found.recordVariantSeen(type, variant); foundWas.recordVariantSeen(type, variant); }
            }
            assertEquals(was.getKillsByType(), is.getKillsByType());
            assertEquals(java.util.List.of(was.getEntitiesKilled(), was.getDamageDealt(), was.getTotalDistance(), was.getDistanceWalked(), was.getDistanceSprinted(),
                            was.getDistanceInAir(), was.getTimeInAir(), was.getTimeFishing(), was.getBassCaught(), was.getItemsCrafted()),
                    java.util.List.of(is.getEntitiesKilled(), is.getDamageDealt(), is.getTotalDistance(), is.getDistanceWalked(), is.getDistanceSprinted(),
                            is.getDistanceInAir(), is.getTimeInAir(), is.getTimeFishing(), is.getBassCaught(), is.getItemsCrafted()));
            assertEquals(foundWas.getVariantsSeen(), found.getVariantsSeen());
            assertEquals(foundWas.getWeaknessesDiscovered(), found.getWeaknessesDiscovered());
            assertEquals(foundWas.hasSeenVariant(type, variant), found.hasSeenVariant(type, variant));
            assertEquals(foundWas.isWeaknessDiscovered(type), found.isWeaknessDiscovered(type));
        }
        assertEquals(false, found.hasSeenVariant(null, "default"));
        assertEquals(false, found.hasSeenVariant(EntityType.COW, null));
    }
}
