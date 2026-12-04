package com.stonebreak.network.server;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.camp.GoblinCamp;
import com.stonebreak.mobs.goblin.food.FoodLedger;
import com.stonebreak.mobs.goblin.food.FoodStore;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import com.stonebreak.network.packet.world.GoblinWatchS2C;
import com.stonebreak.network.packet.world.GoblinWatchS2C.Card;
import com.stonebreak.network.packet.world.GoblinWatchS2C.Row;
import com.stonebreak.world.World;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The goblin watch (`/goblins`): what the goblin camps and bands near a player are doing, as cards
 * for the client's debug overlay ({@link GoblinWatchS2C}) — and, one line per card, for
 * `/goblins list`. Server thread only: it reads the live packs and camps.
 *
 * <p>Food is shown the way the goblins count it: FOOD is cooked meals (plus leftovers of an item
 * already started); RAW is raw cuts still to cook — in the stash, the pockets and on the fire —
 * with the meals they will make; STOCKED is both less the meals owed, against the hunt target
 * (a meal each and a slight excess, FoodLedger#huntTarget); HUNGER is the meals owed that nobody
 * has eaten yet.
 */
public final class GoblinWatch {

    /** How far round the player the watch looks. */
    public static final float RADIUS = 64.0f;
    /** Seconds between updates sent to a watching player. */
    public static final float INTERVAL_SECONDS = 0.5f;

    private static final int NORMAL = 0;
    private static final int GOOD = 1;
    private static final int WARN = 2;
    private static final int BAD = 3;
    private static final int DIM = 4;

    private GoblinWatch() {
    }

    /** The watch for a player at {@code at}: a card per camp, then one per campless band. */
    public static List<Card> cards(World world, EntityManager entities, Vector3d at) {
        Set<GoblinPack> packs = new LinkedHashSet<>();
        if (entities != null) {
            for (Entity e : entities.getEntitiesInRange(at, RADIUS)) {
                if (e instanceof Goblin g && g.isAlive()) {
                    packs.add(g.pack());
                }
            }
        }
        Map<GoblinCamp, List<GoblinPack>> camps = new LinkedHashMap<>();
        if (world != null && world.goblinCamps() != null) {
            for (GoblinCamp camp : world.goblinCamps().camps()) {
                double dx = camp.fire().x() + 0.5 - at.x;
                double dz = camp.fire().z() + 0.5 - at.z;
                if (dx * dx + dz * dz <= RADIUS * RADIUS) {
                    camps.put(camp, new ArrayList<>(camp.packs()));
                }
            }
        }
        List<GoblinPack> bands = new ArrayList<>();
        for (GoblinPack p : packs) {
            GoblinCamp camp = p.camp();
            if (camp == null) {
                bands.add(p);
            } else if (!camps.containsKey(camp)) {
                camps.put(camp, new ArrayList<>(camp.packs())); // its fire is out of range, its goblins are not
            }
        }
        List<Card> out = new ArrayList<>();
        for (Map.Entry<GoblinCamp, List<GoblinPack>> e : camps.entrySet()) {
            out.add(campCard(world, e.getKey(), e.getValue()));
        }
        for (GoblinPack band : bands) {
            if (band.size() > 0) {
                out.add(bandCard(band));
            }
        }
        if (out.isEmpty()) {
            out.add(new Card("Goblins", List.of(new Row(false, "none within", (int) RADIUS + " blocks", DIM))));
        }
        return out.size() > GoblinWatchS2C.MAX_CARDS ? out.subList(0, GoblinWatchS2C.MAX_CARDS) : out;
    }

    private static Card campCard(World world, GoblinCamp camp, List<GoblinPack> packs) {
        BlockPos fire = camp.fire();
        List<Row> rows = new ArrayList<>();
        int pop = camp.population();
        int inWorld = pop - camp.waiting().size();
        rows.add(row("goblins", pop + (camp.waiting().isEmpty() ? "" : " (" + inWorld + " here, "
                + camp.waiting().size() + " away)"), NORMAL));
        FoodLedger ledger = camp.ledger();
        FoodStore all = camp.food();
        foodRows(rows, ledger, all, pop);
        rows.add(row("on fire", onFire(world, fire), NORMAL));
        rows.add(row("stash", String.format(Locale.ROOT, "%d food, %d raw%s", camp.stash().food(),
                camp.stash().rawCount(), camp.chest() == null ? " (no chest)" : ""), NORMAL));
        if (camp.rackStash() != null) {
            rows.add(row("rack", camp.rackStash().food() + " food", NORMAL));
        }
        rows.add(row("built", camp.pieceCount(BlockType.PALISADE) + " stakes, "
                + camp.pieceCount(BlockType.BEDROLL) + " bedrolls", NORMAL));
        int out = 0;
        for (GoblinPack p : packs) {
            if (camp.isHunting(p)) {
                out++;
            }
        }
        rows.add(row("hunts", out + " out, " + camp.failedHunts() + " empty in a row",
                camp.failedHunts() >= GoblinCamp.MIGRATE_AFTER_FAILED_HUNTS - 1 ? WARN : NORMAL));
        if (camp.repairWait() > 0) {
            rows.add(row("repairs in", String.format(Locale.ROOT, "%.0fs", camp.repairWait()), WARN));
        }
        for (GoblinPack p : packs) {
            packRows(rows, p);
        }
        return new Card(String.format(Locale.ROOT, "Camp %d %d %d", fire.x(), fire.y(), fire.z()), rows);
    }

    private static Card bandCard(GoblinPack band) {
        List<Row> rows = new ArrayList<>();
        rows.add(row("camp", campless(band), WARN));
        foodRows(rows, band.ledger(), band.carried(), band.size());
        packRows(rows, band);
        return new Card("Band of " + band.size() + " (no camp)", rows);
    }

    /** What a campless band is doing about a camp. */
    private static String campless(GoblinPack band) {
        if (band.trek() != null) {
            return String.format(Locale.ROOT, "%s %.0f %.0f", band.scouting() ? "scouting toward" : "trekking to",
                    band.trek().x(), band.trek().z());
        }
        if (band.plan() != null) {
            var site = band.plan().site();
            return String.format(Locale.ROOT, "making camp %d %d %d%s", site.x, site.y, site.z,
                    band.plan().needsDigging() ? " (dig)" : "");
        }
        if (band.searching()) {
            return "looking for a site";
        }
        return String.format(Locale.ROOT, "no site, again in %.0fs", band.searchCooldown());
    }

    /** Food (cooked), raw meat and hunger, coloured by how the stores stand against the mouths to feed. */
    private static void foodRows(List<Row> rows, FoodLedger ledger, FoodStore store, int population) {
        float food = ledger.foodInHand(store);
        int tone = food < FoodLedger.HUNT_BELOW * population ? BAD : food < population ? WARN : GOOD;
        rows.add(row("food", String.format(Locale.ROOT, "%.1f meals cooked", food), tone));
        int cuts = store.rawCount();
        rows.add(row("raw", cuts == 0 ? "none" : String.format(Locale.ROOT, "%d cut%s (%d meals)", cuts,
                cuts == 1 ? "" : "s", store.raw()), cuts == 0 ? DIM : NORMAL));
        float stocked = ledger.stocked(store);
        int target = FoodLedger.huntTarget(population);
        rows.add(row("stocked", String.format(Locale.ROOT, "%.1f of %d (hunts < %.1f)", stocked, target,
                FoodLedger.HUNT_BELOW * population), stocked >= target - 0.5f ? GOOD
                : stocked < FoodLedger.HUNT_BELOW * population ? BAD : NORMAL));
        int claimed = ledger.mealsClaimed();
        rows.add(row("hunger", String.format(Locale.ROOT, "%.2f owed%s", ledger.owed(),
                claimed > 0 ? ", " + claimed + " eating" : ""), ledger.mealDue() ? WARN : NORMAL));
        if (ledger.cooldown() > 0) {
            rows.add(row("hunt rest", String.format(Locale.ROOT, "%.0fs", ledger.cooldown()), DIM));
        }
    }

    /** A pack's header — task, fight, raid — then a row per goblin: its roles and what it is doing. */
    private static void packRows(List<Row> rows, GoblinPack p) {
        String head = "Pack of " + p.size() + " - " + p.task().name().toLowerCase(Locale.ROOT);
        if (p.enemy() != null) {
            head += ", fighting " + p.enemyStrength();
        }
        if (p.raidTarget() != null) {
            head += String.format(Locale.ROOT, " %d %d", p.raidTarget().x(), p.raidTarget().z());
        }
        rows.add(new Row(true, head, "", NORMAL));
        for (Goblin g : p.members()) {
            String who = (p.isLeader(g) ? "L" : "") + (p.isCook(g) ? "C" : "") + " #" + g.getNetworkId();
            rows.add(row(who.trim(), doing(p, g), g.isAlive() ? NORMAL : BAD));
        }
    }

    private static String doing(GoblinPack p, Goblin g) {
        var ai = g.getAI();
        StringBuilder sb = new StringBuilder(ai == null ? "?" : ai.activeBehaviorName());
        LivingEntity quarry = p.quarryOf(g);
        if (quarry != null) {
            sb.append(' ').append(quarry.getType().getDisplayName())
                    .append(String.format(Locale.ROOT, " %.0fm", quarry.getPosition().distance(g.getPosition())));
        }
        int raw = g.inventory().rawCount();
        int food = g.inventory().food();
        if (raw > 0) {
            sb.append(" +").append(raw).append("raw");
        }
        if (food > 0) {
            sb.append(" +").append(food).append("food");
        }
        return sb.toString();
    }

    private static String onFire(World world, BlockPos fire) {
        var state = world == null ? null : world.getCampfireRegistry().get(fire);
        if (state == null) {
            return "no fire";
        }
        int n = state.contents().size();
        return n == 0 ? "nothing cooking" : n + " cooking";
    }

    private static Row row(String label, String value, int tone) {
        return new Row(false, label, value, tone);
    }

    /** One chat line per card, for `/goblins list` (and the server log a scripted run reads). */
    public static List<String> lines(List<Card> cards) {
        List<String> out = new ArrayList<>(cards.size());
        for (Card c : cards) {
            StringBuilder sb = new StringBuilder(c.title()).append(':');
            for (Row r : c.rows()) {
                sb.append(r.section() ? " | " + r.label() + ":" : " " + r.label() + " " + r.value() + ";");
            }
            String line = sb.toString();
            out.add(line.length() > 250 ? line.substring(0, 247) + "..." : line);
        }
        return out;
    }
}
