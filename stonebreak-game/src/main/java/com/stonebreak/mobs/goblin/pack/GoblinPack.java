package com.stonebreak.mobs.goblin.pack;

import com.stonebreak.util.BlockPos;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.nav.NavProfiles;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.camp.CampRegistry;
import com.stonebreak.mobs.goblin.camp.CampSiteFinder;
import com.stonebreak.mobs.goblin.camp.CampSitePlan;
import com.stonebreak.mobs.goblin.camp.CampTerrain;
import com.stonebreak.mobs.goblin.camp.CampWalker;
import com.stonebreak.mobs.goblin.camp.GoblinCamp;
import com.stonebreak.mobs.goblin.camp.ScoutPlanner;
import com.stonebreak.mobs.goblin.food.FoodLedger;
import com.stonebreak.mobs.goblin.food.FoodStore;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A band of goblins. Formed from a spawn band; a goblin on its own joins the nearest pack it finds.
 *
 * <p><b>Roles.</b> Every pack has a {@link Role#LEADER leader} — it ticks the pack, chooses where the
 * band goes and makes camp — and a {@link Role#COOK cook}, who keeps the camp's fire: it puts the
 * raw meat the hunters bring home on to cook and stays home while they hunt. One goblin can hold
 * both (a pack of one does). When a role-holder dies or leaves, the role passes on at once: the
 * hardiest goblin left takes the lead; the cook is someone other than the leader whenever the pack
 * has anyone else.
 *
 * <p><b>Camp first.</b> A pack with no camp makes one, whatever food it has: meat is only eaten
 * cooked, and only a camp has a fire ({@link CampSiteFinder}). When the ground round it holds
 * nowhere, it scouts on ({@link ScoutPlanner}): it walks out to ground it has not searched yet and
 * looks again there, rather than milling about the same patch. It hunts only while there is nowhere
 * to camp in reach (a hunt takes the place of a scouting walk when the band is hungry), and the
 * moment a hunt ends it looks again from wherever the hunt took it. A camp
 * whose hunts keep coming home empty moves on ({@link #migrate}): the band treks off and settles
 * somewhere new.
 *
 * <p><b>Splitting the work.</b> A hunt gives each hunter its own quarry: animals are ranked by the
 * walk to them (a {@link PathCosts} flood, not the crow's flight), each takes as many hunters as it
 * needs (a cow two, anything smaller one), and no more animals are taken on than the pack needs
 * meals. Fights against rival packs work the same way: each goblin takes the rival with the fewest
 * pack-mates already on it, and a pack fights every pack that attacks it, not only the first.
 *
 * <p>Server-side only: client shadows never build or tick a pack.
 */
public final class GoblinPack {

    private static final Logger LOGGER = LoggerFactory.getLogger(GoblinPack.class);

    public enum Task { ROAM, HUNT, RAID }

    /** What a goblin does for its pack besides following it. One goblin may hold both. */
    public enum Role { LEADER, COOK }

    /** The most goblins one pack holds. */
    public static final int MAX_SIZE = 12;
    /** What goblins hunt. */
    public static final Set<EntityType> PREY =
            Collections.unmodifiableSet(EnumSet.of(EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.GOOSE));

    /** How far a lone goblin looks for a pack to join. */
    static final float JOIN_RADIUS = 16.0f;
    static final float JOIN_SCAN_SECONDS = 2.0f;
    /** How far the leader looks for prey, and how far a hunter lets one get before giving it up. */
    static final float PREY_RADIUS = 32.0f;
    static final float PREY_LEASH = 48.0f;
    static final float PREY_SCAN_SECONDS = 1.0f;
    /** Most cells the walk-cost flood behind a prey scan may visit. */
    static final int PREY_FLOOD_CELLS = 3000;
    /** A hunt that finds nothing to chase for this long is called off. */
    static final float FRUITLESS_HUNT_SECONDS = 120.0f;
    /** A hunt that brings in no food for this long is called off, whatever it is chasing. */
    static final float HUNT_DEADLINE_SECONDS = 180.0f;
    /** A quarry its hunters get no closer to for this long is out of reach: it is let go... */
    static final float QUARRY_STALL_SECONDS = 15.0f;
    /** ...and left alone for this long. */
    static final float QUARRY_IGNORE_SECONDS = 60.0f;
    /** Score, in blocks, against a target that already has the hunters (or fighters) it needs, per extra one. */
    static final float CROWD_PENALTY = 16.0f;
    /** Score, in blocks, against taking on another animal once the ones taken cover the meals needed. */
    static final float SURPLUS_PENALTY = 24.0f;
    /** A camp hunts by day only below this much food per goblin. */
    static final float DAY_HUNT_BELOW = 0.2f;
    /** Daylight under which it counts as night for hunting. */
    static final float NIGHT_DAYLIGHT = 0.35f;
    /** How near a rival pack has to be to start a fight. */
    static final float ENCOUNTER_RADIUS = 16.0f;
    /** Beyond this the fight is over: the other side got away. */
    static final float DISENGAGE_RADIUS = 40.0f;
    static final float ENCOUNTER_SCAN_SECONDS = 1.0f;
    /** A raid that has not reached its target in this long is called off. */
    static final float RAID_TIMEOUT_SECONDS = 180.0f;
    /** Columns of ground a campless pack searches per tick. */
    static final int SEARCH_COLUMNS_PER_TICK = 96;
    /** After finding nowhere to camp, roam this long before looking again. */
    static final float SEARCH_RETRY_SECONDS = 60.0f;
    /** ...or only this long while it carries raw meat: it has meat and no fire to cook it on. */
    static final float MEAT_SEARCH_RETRY_SECONDS = 15.0f;
    /** A search that had nowhere to walk from (the leader mid-jump, or swimming) is tried again this soon. */
    static final float STRANDED_RETRY_SECONDS = 3.0f;
    /** Search origins a campless band remembers, so it scouts away from ground it has already searched. */
    static final int SEARCH_MEMORY = 6;
    /** A migrating band settles no nearer than this to the camp it left. */
    public static final float MIGRATE_AVOID = 40.0f;
    /** A trek that has not got there in this long ends where it is. */
    static final float TREK_TIMEOUT_SECONDS = 90.0f;

    private final List<Goblin> members = new ArrayList<>();
    private final List<Goblin> membersView = Collections.unmodifiableList(members);
    private final FoodLedger ledger = new FoodLedger();
    private final FoodStore carried;

    private Goblin leader;
    private Goblin cook;

    private Task task = Task.ROAM;
    private float joinTimer;
    private float preyTimer;
    private float fruitless;
    private float sinceFood;
    private float lastFood;
    private boolean caughtSomething;
    /** Each hunter's own quarry. */
    private final Map<Goblin, LivingEntity> preyOf = new LinkedHashMap<>();
    /** How the chase after each quarry is going: the nearest any of its hunters has got, and for how long not nearer. */
    private final Map<LivingEntity, Chase> chases = new LinkedHashMap<>();
    /** Animals the pack could not reach, and when it may try them again. */
    private final Map<LivingEntity, Float> unreachable = new HashMap<>();
    private float clock;

    private GoblinCamp camp;
    private CampSiteFinder finder;
    private final ArrayDeque<CampSitePlan> plans = new ArrayDeque<>();
    private float searchCooldown;
    /** Where a migrating or scouting band is walking to before it looks for a new site, or null. */
    private Vector3d trek;
    private float trekTime;
    /** Whether {@link #trek} is a scouting walk (nowhere to camp here), not a migration. */
    private boolean scouting;
    /** Where this campless band last searched from, most recent last. */
    private final ArrayDeque<Vector3d> searchedFrom = new ArrayDeque<>();
    /** The camp this band left behind, which it will not settle near again; or null. */
    private BlockPos leftCamp;

    /** The rival packs this one is fighting, and how many it went into the fight with. */
    private final List<GoblinPack> enemies = new ArrayList<>();
    /** Each fighter's own rival. */
    private final Map<Goblin, Goblin> rivalOf = new LinkedHashMap<>();
    private int startedWith;
    private float encounterTimer;

    /** The rival camp's fire this pack is raiding, while {@link Task#RAID}. */
    private BlockPos raidTarget;
    private float raidTime;

    private static final class Chase {
        float best = Float.MAX_VALUE;
        float stall;
    }

    public GoblinPack(Goblin founder) {
        members.add(founder);
        leader = founder;
        cook = founder;
        // A live view: food is whatever the current members carry.
        this.carried = FoodStore.union(new AbstractList<>() {
            @Override
            public FoodStore get(int index) {
                return members.get(index).inventory();
            }

            @Override
            public int size() {
                return members.size();
            }
        });
    }

    // ----- Membership ----------------------------------------------------------------------

    public List<Goblin> members() {
        return membersView;
    }

    public int size() {
        return members.size();
    }

    /** The goblin leading the pack (it ticks it), or {@code null} once the pack is empty. */
    public Goblin leader() {
        return leader;
    }

    public boolean isLeader(Goblin goblin) {
        return goblin != null && leader == goblin;
    }

    /** The goblin keeping the pack's fire, or {@code null} once the pack is empty. */
    public Goblin cook() {
        return cook;
    }

    public boolean isCook(Goblin goblin) {
        return goblin != null && cook == goblin;
    }

    /** The roles {@code goblin} holds in this pack (empty for a plain member or a stranger). */
    public EnumSet<Role> rolesOf(Goblin goblin) {
        EnumSet<Role> roles = EnumSet.noneOf(Role.class);
        if (isLeader(goblin)) {
            roles.add(Role.LEADER);
        }
        if (isCook(goblin)) {
            roles.add(Role.COOK);
        }
        return roles;
    }

    /**
     * Whether {@code goblin} stays by the fire rather than going out with the pack: the cook of a camp
     * pack that has others to do the hunting. A pack of one cooks and hunts both.
     */
    public boolean keepsHome(Goblin goblin) {
        return camp != null && isCook(goblin) && members.size() > 1;
    }

    /** Moves {@code goblin} out of whatever pack it is in and into this one. */
    public void recruit(Goblin goblin) {
        GoblinPack old = goblin.pack();
        if (old == this) {
            return;
        }
        old.leave(goblin);
        if (!members.contains(goblin)) {
            members.add(goblin);
        }
        goblin.setPack(this);
        ensureRoles();
    }

    /** Drops {@code goblin}; its roles pass to others. Safe to call twice. */
    public void leave(Goblin goblin) {
        if (members.remove(goblin)) {
            dropped(goblin);
        }
    }

    /**
     * {@code goblin} left the world. Alive (despawned, or unloaded with a far chunk), a camp
     * goblin goes back on its camp's roster, to return at the fire.
     */
    public void memberRemoved(Goblin goblin) {
        if (members.remove(goblin)) {
            dropped(goblin);
            if (camp != null && goblin.isAlive()) {
                camp.recall(goblin);
            }
        }
    }

    private void dropped(Goblin goblin) {
        LivingEntity prey = preyOf.remove(goblin);
        if (prey != null && !preyOf.containsValue(prey)) {
            chases.remove(prey);
        }
        rivalOf.remove(goblin);
        ensureRoles();
    }

    /**
     * Keeps both roles held by members: a missing leader is replaced by the hardiest goblin left
     * (most health, the longest in the pack on a tie); a missing cook by a goblin other than the
     * leader if there is one. A leader holding the cook's job hands it on once someone else is there.
     */
    private void ensureRoles() {
        if (members.isEmpty()) {
            leader = null;
            cook = null;
            return;
        }
        if (leader == null || !members.contains(leader)) {
            Goblin old = leader;
            leader = electLeader();
            if (old != null) {
                LOGGER.debug("Goblin pack lost its leader; goblin {} leads now", leader.getNetworkId());
            }
        }
        if (cook == null || !members.contains(cook) || (cook == leader && members.size() > 1)) {
            cook = chooseCook();
        }
    }

    private Goblin electLeader() {
        Goblin best = null;
        for (Goblin g : members) {
            if (g.isAlive() && (best == null || g.getHealth() > best.getHealth())) {
                best = g;
            }
        }
        return best != null ? best : members.getFirst();
    }

    /** Someone other than the leader when there is anyone: the most worn-down, the newest on a tie. */
    private Goblin chooseCook() {
        Goblin best = null;
        for (Goblin g : members) {
            if (g != leader && g.isAlive() && (best == null || g.getHealth() <= best.getHealth())) {
                best = g;
            }
        }
        return best != null ? best : leader;
    }

    /** A member that holds no role (the newest such), or any non-leader, to move to another pack. */
    public Goblin spare() {
        Goblin fallback = null;
        for (int i = members.size() - 1; i >= 0; i--) {
            Goblin g = members.get(i);
            if (g != leader && g != cook) {
                return g;
            }
            if (g != leader && fallback == null) {
                fallback = g;
            }
        }
        return fallback;
    }

    /** The camp this pack belongs to, or {@code null} while it has none. */
    public GoblinCamp camp() {
        return camp;
    }

    /** Called by {@link GoblinCamp#adopt}, and with null when the camp is gone. */
    public void setCamp(GoblinCamp camp) {
        this.camp = camp;
        this.plans.clear();
        this.finder = null;
        if (camp != null) {
            trek = null;
            scouting = false;
            leftCamp = null;
            searchedFrom.clear();
        }
    }

    /** Where this campless pack means to make camp, or {@code null}. */
    public CampSitePlan plan() {
        return plans.peek();
    }

    /** The plan fell through (the way is blocked): on to the next site, or scout on and look again there. */
    public void abandonPlan() {
        plans.poll();
        if (plans.isEmpty()) {
            Goblin lead = leader();
            scoutOn(lead == null ? null : lead.getWorld(), lead);
        }
    }

    /**
     * Nowhere to camp round here: walk on to ground not yet searched ({@link ScoutPlanner}) and look
     * there. Without a world to read (or with every heading barred) the band roams where it is and
     * looks again after {@link #retrySeconds}.
     */
    private void scoutOn(World world, Goblin lead) {
        searchCooldown = retrySeconds();
        if (world == null || lead == null || world.isRenderOnly() || world.goblinCamps() == null) {
            return;
        }
        CampRegistry camps = world.goblinCamps();
        BlockPos left = leftCamp;
        Vector3d goal = ScoutPlanner.goal(CampTerrain.of(world), lead.getPosition(), searchedFrom,
                cell -> !camps.campWithin(new Vector3d(cell.x, cell.y, cell.z), CampRegistry.TERRITORY)
                        && (left == null || farFrom(left, cell)),
                searchedFrom.size() * 0.39);
        if (goal != null) {
            scoutTo(goal);
        }
    }

    /** Sets the band walking to {@code goal} to look for a site there. */
    void scoutTo(Vector3dc goal) {
        trek = new Vector3d(goal);
        trekTime = 0.0f;
        scouting = true;
    }

    /** Makes one pack of a band spawned together; the first goblin leads. */
    public static void formBand(List<Goblin> band) {
        if (band.isEmpty()) {
            return;
        }
        GoblinPack pack = band.getFirst().pack();
        for (Goblin g : band) {
            pack.recruit(g);
        }
    }

    // ----- Migration -----------------------------------------------------------------------

    /**
     * The band has left its camp at {@code from} for want of food: it treks toward {@code goal}
     * first, then looks for a new site — never within {@link #MIGRATE_AVOID} of the old one.
     */
    public void migrate(BlockPos from, Vector3dc goal) {
        endHunt(false);
        endRaid();
        leftCamp = from;
        trek = new Vector3d(goal);
        trekTime = 0.0f;
        scouting = false;
        plans.clear();
        finder = null;
        searchCooldown = 0.0f;
    }

    /** Whether the band is looking round for somewhere to camp right now. */
    public boolean searching() {
        return finder != null;
    }

    /** Seconds until a campless band with no site looks round again (0 when it is looking, or has a site). */
    public float searchCooldown() {
        return finder == null && plans.isEmpty() ? Math.max(0.0f, searchCooldown) : 0.0f;
    }

    /** How long a campless band roams before looking again: less while it carries meat it cannot cook. */
    private float retrySeconds() {
        return carried.rawCount() > 0 ? MEAT_SEARCH_RETRY_SECONDS : SEARCH_RETRY_SECONDS;
    }

    /** Where the band is trekking to, or {@code null}. */
    public Vector3dc trek() {
        return trek;
    }

    /** Whether the band's trek is a scouting walk to fresh ground (no site where it searched), not a migration. */
    public boolean scouting() {
        return trek != null && scouting;
    }

    /** The trek is over (there, or as far as it goes): time to look for a site. */
    public void trekDone() {
        trek = null;
        scouting = false;
        searchCooldown = 0.0f;
    }

    // ----- Hunting -------------------------------------------------------------------------

    public Task task() {
        return task;
    }

    /** {@code goblin}'s own quarry, or {@code null} when it is not hunting anything. */
    public LivingEntity quarryOf(Goblin goblin) {
        if (task != Task.HUNT) {
            return null;
        }
        LivingEntity prey = preyOf.get(goblin);
        return prey != null && prey.isAlive() ? prey : null;
    }

    /** What the pack is hunting: its leader's quarry, else any hunter's; {@code null} when none. */
    public LivingEntity quarry() {
        LivingEntity own = quarryOf(leader);
        if (own != null || task != Task.HUNT) {
            return own;
        }
        for (LivingEntity prey : preyOf.values()) {
            if (prey.isAlive()) {
                return prey;
            }
        }
        return null;
    }

    /** Every animal some hunter of this pack is after. */
    public boolean isHunting(LivingEntity prey) {
        return task == Task.HUNT && preyOf.containsValue(prey);
    }

    /**
     * {@code hunter}'s route says it cannot get to {@code prey} (the search found no way, or two
     * partial routes in a row ended no nearer): the pack lets it go for a while, every hunter on it.
     */
    public void reportUnreachable(Goblin hunter, LivingEntity prey) {
        if (prey == null || preyOf.get(hunter) != prey) {
            return;
        }
        giveUp(prey);
    }

    /** Everything the members carry, as one store. */
    public FoodStore carried() {
        return carried;
    }

    /** The stomach the pack hunts for: its camp's, or its own while it has none. */
    public FoodLedger ledger() {
        return camp != null ? camp.ledger() : ledger;
    }

    /** The food the pack hunts to fill: the camp's stash and the pockets, or the pockets alone. */
    public FoodStore food() {
        return camp != null ? camp.food() : carried;
    }

    /** How many mouths the hunt feeds: the whole camp, or just the pack. */
    public int population() {
        return camp != null ? camp.population() : size();
    }

    /** Runs the pack for one tick. Called by the leader only. */
    public void tick(float deltaSeconds, NearbyEntities nearby) {
        for (Goblin g : new ArrayList<>(members)) {
            if (!g.isAlive()) {
                leave(g);
            }
        }
        Goblin lead = leader();
        if (lead == null) {
            return;
        }
        if (camp == null) {
            ledger.tick(deltaSeconds, size()); // a camp's hunger builds on its own tick
        }

        joinTimer -= deltaSeconds;
        if (joinTimer <= 0.0f) {
            joinTimer = JOIN_SCAN_SECONDS;
            if (size() == 1 && camp == null && (trek == null || scouting) && joinNearbyPack(lead, nearby)) {
                return; // this pack is gone; the one it joined runs itself
            }
        }

        encounterTimer -= deltaSeconds;
        if (encounterTimer <= 0.0f) {
            encounterTimer = ENCOUNTER_SCAN_SECONDS;
            if (fightOrSurrender(lead, nearby)) {
                return; // this pack gave up and went over to the winners
            }
        }
        if (task == Task.RAID) {
            raidTime += deltaSeconds;
            if (raidTime > RAID_TIMEOUT_SECONDS || raidTarget == null) {
                endRaid();
            }
            return;
        }

        if (camp == null) {
            // Camp first, whatever the food: meat is no use to anyone until it is cooked.
            searchForCamp(deltaSeconds, lead);
            if (task == Task.HUNT && !mayHuntWithoutCamp()) {
                endHunt(false);
            }
        }
        if (task == Task.ROAM && ledger().shouldHunt(food(), population()) && goodTimeToHunt(lead)
                && (camp != null ? camp.mayHunt(this) : mayHuntWithoutCamp())) {
            task = Task.HUNT;
            preyTimer = 0.0f;
            fruitless = 0.0f;
            sinceFood = 0.0f;
            caughtSomething = false;
            lastFood = ledger().stocked(food());
            if (camp != null) {
                camp.huntStarted(this); // the camp's hunting party
            } else if (scouting) {
                trek = null; // hungry: the hunt goes where the game is, and the search follows from there
                scouting = false;
            }
        }
        if (task == Task.HUNT) {
            hunt(deltaSeconds, lead, nearby);
        }
    }

    /**
     * A campless band hunts only while it has nowhere to make camp: not searching, no site, not
     * migrating. Scouting is no bar: a hungry band hunts on the way.
     */
    private boolean mayHuntWithoutCamp() {
        return plans.isEmpty() && finder == null && (trek == null || scouting);
    }

    // ----- Fights between packs ---------------------------------------------------------

    /** The first rival pack this one is fighting, or {@code null}. */
    public GoblinPack enemy() {
        List<GoblinPack> live = enemies();
        return live.isEmpty() ? null : live.getFirst();
    }

    /** Every rival pack this one is fighting. */
    public List<GoblinPack> enemies() {
        enemies.removeIf(e -> e.size() == 0 || e == this);
        return Collections.unmodifiableList(enemies);
    }

    /** Goblins on the other side, all enemy packs together. */
    public int enemyStrength() {
        int n = 0;
        for (GoblinPack e : enemies()) {
            n += e.size();
        }
        return n;
    }

    /**
     * The rival {@code fighter} is after: the one it already has while that one lives and is near,
     * otherwise the one with the fewest of this pack already on it, nearest first. So the pack
     * spreads over the enemy rather than all piling on one, and a swing lands on the goblin it was
     * aimed at.
     */
    public Goblin rivalFor(Goblin fighter) {
        if (enemies().isEmpty()) {
            rivalOf.clear();
            return null;
        }
        Goblin current = rivalOf.get(fighter);
        if (current != null && current.isAlive() && enemies.contains(current.pack())
                && current.getPosition().distance(fighter.getPosition()) <= DISENGAGE_RADIUS) {
            return current;
        }
        Map<Goblin, Integer> claims = new HashMap<>();
        for (Map.Entry<Goblin, Goblin> e : rivalOf.entrySet()) {
            if (e.getKey() != fighter) {
                claims.merge(e.getValue(), 1, Integer::sum);
            }
        }
        Goblin best = null;
        float bestScore = Float.MAX_VALUE;
        for (GoblinPack e : enemies) {
            for (Goblin g : e.members()) {
                if (!g.isAlive()) {
                    continue;
                }
                float d = (float) g.getPosition().distance(fighter.getPosition());
                if (d > DISENGAGE_RADIUS) {
                    continue;
                }
                float score = d + CROWD_PENALTY * claims.getOrDefault(g, 0);
                if (score < bestScore) {
                    bestScore = score;
                    best = g;
                }
            }
        }
        if (best == null) {
            rivalOf.remove(fighter);
        } else {
            rivalOf.put(fighter, best);
        }
        return best;
    }

    /**
     * Starts a fight with {@code other}, or adds it to the one under way. It always fights back —
     * against this pack too, if it is already fighting another. How many a pack went into its
     * fight with decides when it gives up, so it is set only when its first enemy comes along —
     * never when another joins in.
     */
    void engage(GoblinPack other) {
        if (other == this) {
            return;
        }
        if (enemies().isEmpty()) {
            startedWith = size();
        }
        if (!enemies.contains(other)) {
            enemies.add(other);
        }
        if (!other.enemies.contains(this)) {
            if (other.enemies().isEmpty()) {
                other.startedWith = other.size();
            }
            other.enemies.add(this);
            other.preyOf.clear(); // the hunt can wait
            other.chases.clear();
        }
        preyOf.clear();
        chases.clear();
    }

    private void disengage(GoblinPack other) {
        enemies.remove(other);
        other.enemies.remove(this);
        rivalOf.values().removeIf(g -> g.pack() == other);
        other.rivalOf.values().removeIf(g -> g.pack() == this);
    }

    private void disengageAll() {
        for (GoblinPack e : new ArrayList<>(enemies)) {
            disengage(e);
        }
        rivalOf.clear();
    }

    /**
     * Looks for a rival pack to fight, or keeps the fights going: a rival pack that is gone or out
     * of reach is let go, and a pack that has lost enough to the lot of them gives up.
     *
     * @return whether this pack surrendered (and so no longer exists)
     */
    private boolean fightOrSurrender(Goblin lead, NearbyEntities nearby) {
        if (enemies().isEmpty()) {
            rivalOf.clear();
            GoblinPack rival = nearestRival(lead, nearby);
            if (rival != null) {
                engage(rival);
            }
            return false;
        }
        for (GoblinPack e : new ArrayList<>(enemies)) {
            if (nearestMemberDistance(e, lead.getPosition()) > DISENGAGE_RADIUS) {
                disengage(e);
            }
        }
        if (enemies.isEmpty()) {
            return false;
        }
        if (SurrenderRule.surrenders(startedWith, size(), enemyStrength())) {
            surrenderTo(strongestEnemy());
            return true;
        }
        return false;
    }

    private GoblinPack strongestEnemy() {
        GoblinPack best = null;
        for (GoblinPack e : enemies()) {
            if (best == null || e.size() > best.size()) {
                best = e;
            }
        }
        return best;
    }

    private static float nearestMemberDistance(GoblinPack pack, Vector3dc from) {
        float best = Float.MAX_VALUE;
        for (Goblin g : pack.members()) {
            if (g.isAlive()) {
                best = Math.min(best, (float) g.getPosition().distance(from));
            }
        }
        return best;
    }

    /** The nearest pack within reach that is not this one's own kind — another camp's, or a rival band's. */
    private GoblinPack nearestRival(Goblin lead, NearbyEntities nearby) {
        GoblinPack best = null;
        float bestDistance = Float.MAX_VALUE;
        for (Entity e : nearby.within(lead.getPosition(), ENCOUNTER_RADIUS)) {
            if (e instanceof Goblin g && g.isAlive() && !lead.isAllyOf(g)) {
                GoblinPack other = g.pack();
                // A campless loner does not fight: it joins someone (see joinNearbyPack).
                if (other.size() < 2 && other.camp() == null) {
                    continue;
                }
                float d = (float) g.getPosition().distanceSquared(lead.getPosition());
                if (d < bestDistance) {
                    bestDistance = d;
                    best = other;
                }
            }
        }
        return best;
    }

    /** This pack gives up: every survivor goes over to the winners — their camp, or their band. */
    void surrenderTo(GoblinPack winner) {
        disengageAll();
        if (task == Task.HUNT) {
            endHunt(false);
        }
        endRaid();
        for (Goblin g : new ArrayList<>(members)) {
            if (winner.camp != null) {
                winner.camp.join(g);
            } else {
                winner.recruit(g);
            }
        }
    }

    // ----- Raids ---------------------------------------------------------------------------

    /** The camp sends this pack to raid the rival camp whose fire is at {@code target}. */
    public void startRaid(BlockPos target) {
        task = Task.RAID;
        raidTarget = target;
        raidTime = 0.0f;
        preyOf.clear();
        chases.clear();
    }

    /** The fire being raided, or {@code null}. */
    public BlockPos raidTarget() {
        return task == Task.RAID ? raidTarget : null;
    }

    /** The raid is over — done, called off or failed; the pack goes home. */
    public void endRaid() {
        if (task == Task.RAID) {
            task = Task.ROAM;
        }
        raidTarget = null;
    }

    /** Campless packs hunt whenever hungry; a camp waits for dark unless the stores are nearly bare. */
    private boolean goodTimeToHunt(Goblin lead) {
        if (camp == null) {
            return true;
        }
        World world = lead.getWorld();
        return world == null || world.getDaylight() < NIGHT_DAYLIGHT
                || ledger().stocked(food()) < DAY_HUNT_BELOW * population();
    }

    /**
     * A campless pack looks round for somewhere to make camp, a slice of ground per tick — unless it
     * is still trekking away from a camp it left.
     */
    private void searchForCamp(float deltaSeconds, Goblin lead) {
        if (trek != null) {
            trekTime += deltaSeconds;
            if (trekTime > TREK_TIMEOUT_SECONDS) {
                trekDone(); // as far as it goes: look round here
            }
            return;
        }
        World world = lead.getWorld();
        if (camp != null || !plans.isEmpty() || world == null || world.isRenderOnly()) {
            return;
        }
        if (finder == null) {
            searchCooldown -= deltaSeconds;
            if (searchCooldown > 0.0f) {
                return;
            }
            Vector3d at = lead.getPosition();
            CampRegistry camps = world.goblinCamps();
            if (camps == null) {
                return;
            }
            BlockPos left = leftCamp;
            searchedFrom.addLast(new Vector3d(at));
            while (searchedFrom.size() > SEARCH_MEMORY) {
                searchedFrom.removeFirst();
            }
            finder = new CampSiteFinder(CampTerrain.of(world),
                    CampWalker.of(world, NavProfiles.forEntity(lead)),
                    new Vector3i((int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z)),
                    cell -> !camps.campWithin(new Vector3d(cell.x, cell.y, cell.z), CampRegistry.TERRITORY)
                            && (left == null || farFrom(left, cell)));
        }
        if (finder.step(SEARCH_COLUMNS_PER_TICK)) {
            plans.addAll(finder.results());
            boolean stranded = finder.stranded();
            finder = null;
            if (stranded) {
                searchedFrom.pollLast(); // it never really looked here
                searchCooldown = STRANDED_RETRY_SECONDS; // nowhere to walk from: try again once it stands
            } else if (plans.isEmpty()) {
                scoutOn(world, lead); // nowhere here: on to fresh ground
            }
        }
    }

    private static boolean farFrom(BlockPos fire, Vector3i cell) {
        double dx = cell.x - fire.x();
        double dz = cell.z - fire.z();
        return dx * dx + dz * dz >= MIGRATE_AVOID * MIGRATE_AVOID;
    }

    private void hunt(float deltaSeconds, Goblin lead, NearbyEntities nearby) {
        clock += deltaSeconds;
        if (ledger().satisfied(food(), population())) {
            endHunt(true);
            return;
        }
        float inHand = ledger().stocked(food()); // raw meat brought down counts: it is a catch
        if (inHand > lastFood + 0.5f) {
            sinceFood = 0.0f; // something was caught
            caughtSomething = true;
        } else {
            sinceFood += deltaSeconds;
        }
        lastFood = Math.max(lastFood, inHand);
        if (sinceFood > HUNT_DEADLINE_SECONDS) {
            endHunt(caughtSomething);
            return;
        }
        trackChases(deltaSeconds);
        // A hunter whose quarry died, ran off past the leash or went home without it is free again.
        for (Iterator<Map.Entry<Goblin, LivingEntity>> it = preyOf.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Goblin, LivingEntity> e = it.next();
            LivingEntity prey = e.getValue();
            if (!prey.isAlive() || !members.contains(e.getKey()) || keepsHome(e.getKey())
                    || prey.getPosition().distance(e.getKey().getPosition()) > PREY_LEASH) {
                it.remove();
            }
        }
        chases.keySet().removeIf(prey -> !preyOf.containsValue(prey));
        preyTimer -= deltaSeconds;
        if (preyTimer <= 0.0f && hasIdleHunter()) {
            preyTimer = PREY_SCAN_SECONDS;
            unreachable.values().removeIf(until -> until < clock);
            assignPrey(lead, nearby);
        }
        fruitless = preyOf.isEmpty() ? fruitless + deltaSeconds : 0.0f;
        if (fruitless >= FRUITLESS_HUNT_SECONDS) {
            endHunt(caughtSomething);
        }
    }

    /** A quarry none of its hunters gets a block nearer to for {@link #QUARRY_STALL_SECONDS} is out of reach. */
    private void trackChases(float deltaSeconds) {
        for (Map.Entry<LivingEntity, Chase> e : new ArrayList<>(chases.entrySet())) {
            LivingEntity prey = e.getKey();
            float d = Float.MAX_VALUE;
            for (Map.Entry<Goblin, LivingEntity> h : preyOf.entrySet()) {
                if (h.getValue() == prey) {
                    d = Math.min(d, (float) h.getKey().getPosition().distance(prey.getPosition()));
                }
            }
            Chase c = e.getValue();
            if (d < c.best - 1.0f) {
                c.best = d;
                c.stall = 0.0f;
            } else if ((c.stall += deltaSeconds) > QUARRY_STALL_SECONDS) {
                giveUp(prey);
            }
        }
    }

    private void giveUp(LivingEntity prey) {
        unreachable.put(prey, clock + QUARRY_IGNORE_SECONDS);
        preyOf.values().removeIf(p -> p == prey);
        chases.remove(prey);
    }

    /** The members that go out hunting: everyone but a camp's cook, who stays to keep the fire. */
    private List<Goblin> hunters() {
        List<Goblin> out = new ArrayList<>(members.size());
        for (Goblin g : members) {
            if (g.isAlive() && !keepsHome(g)) {
                out.add(g);
            }
        }
        return out;
    }

    private boolean hasIdleHunter() {
        for (Goblin g : hunters()) {
            if (!preyOf.containsKey(g)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Gives each idle hunter a quarry of its own. Animals within {@link #PREY_RADIUS} of the leader
     * are ranked by the walk to them; one the walk cannot reach is skipped (and remembered). Each
     * hunter takes the best-scoring animal: an animal that already has the hunters it needs costs
     * {@link #CROWD_PENALTY} per extra one, and a new animal once those taken already cover the
     * meals the camp is short costs {@link #SURPLUS_PENALTY} — so hunters fan out over as many
     * animals as are wanted, and double up only when there are more hunters than that.
     */
    private void assignPrey(Goblin lead, NearbyEntities nearby) {
        List<LivingEntity> prey = new ArrayList<>();
        for (Entity e : nearby.within(lead.getPosition(), PREY_RADIUS)) {
            if (e instanceof LivingEntity le && PREY.contains(e.getType()) && le.isAlive()
                    && !unreachable.containsKey(le) && (camp == null || !camp.claimedByAnotherPack(le, this))) {
                prey.add(le);
            }
        }
        if (prey.isEmpty()) {
            return;
        }
        if (camp != null) {
            camp.preySeen(prey.getFirst().getPosition());
        }
        PathCosts costs = PathCosts.around(lead, (int) PREY_RADIUS, PREY_FLOOD_CELLS);
        if (costs != null) {
            for (Iterator<LivingEntity> it = prey.iterator(); it.hasNext(); ) {
                LivingEntity p = it.next();
                if (costs.unreachable(p.getPosition())) {
                    unreachable.put(p, clock + QUARRY_IGNORE_SECONDS);
                    it.remove();
                }
            }
        }
        Map<LivingEntity, Integer> claims = new HashMap<>();
        float covered = 0.0f;
        for (LivingEntity p : preyOf.values()) {
            if (claims.merge(p, 1, Integer::sum) == 1) {
                covered += mealsOf(p);
            }
        }
        // Whole meals: the sliver of hunger owed since the last meal does not make another animal worth taking on.
        float need = (float) Math.ceil(ledger().shortfall(food(), population()) - 0.01f);
        Vector3dc from = lead.getPosition();
        for (Goblin hunter : hunters()) {
            if (preyOf.containsKey(hunter)) {
                continue;
            }
            LivingEntity best = null;
            float bestScore = Float.MAX_VALUE;
            for (LivingEntity p : prey) {
                float score = (float) hunter.getPosition().distance(p.getPosition())
                        + (costs != null ? costs.detour(from, p.getPosition()) : 0.0f);
                int taken = claims.getOrDefault(p, 0);
                int wanted = huntersFor(p);
                if (taken >= wanted) {
                    score += CROWD_PENALTY * (taken - wanted + 1);
                } else if (taken == 0 && covered >= need) {
                    score += SURPLUS_PENALTY;
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = p;
                }
            }
            if (best == null) {
                return;
            }
            preyOf.put(hunter, best);
            if (claims.merge(best, 1, Integer::sum) == 1) {
                covered += mealsOf(best);
            }
            Chase c = chases.computeIfAbsent(best, _ -> new Chase());
            c.best = Math.min(c.best, (float) hunter.getPosition().distance(best.getPosition()));
        }
    }

    /** Meals an animal's meat makes (FoodRules: a cow's beef three, a sheep's mutton two, a bird one). */
    static int mealsOf(LivingEntity prey) {
        return switch (prey.getType()) {
            case COW -> 3;
            case SHEEP -> 2;
            default -> 1;
        };
    }

    /** Hunters an animal is worth: a cow takes two to bring down quickly, anything smaller one. */
    static int huntersFor(LivingEntity prey) {
        return prey.getType() == EntityType.COW ? 2 : 1;
    }

    private void endHunt(boolean broughtFood) {
        boolean wasHunting = task == Task.HUNT;
        if (wasHunting) {
            task = Task.ROAM;
        }
        preyOf.clear();
        chases.clear();
        if (wasHunting) {
            ledger().huntEnded();
            if (camp != null) {
                camp.huntEnded(this, broughtFood);
            } else if (trek == null && plans.isEmpty()) {
                // Campless: the hunt is over, so making camp comes first again — look round from
                // here at once, rather than wait out the retry from before the hunt.
                searchCooldown = 0.0f;
            }
        }
    }

    /** A lone goblin joins the nearest other pack with room. */
    private boolean joinNearbyPack(Goblin loner, NearbyEntities nearby) {
        GoblinPack best = null;
        float bestDistance = Float.MAX_VALUE;
        for (Entity e : nearby.within(loner.getPosition(), JOIN_RADIUS)) {
            if (e instanceof Goblin other && other != loner && other.isAlive()) {
                GoblinPack candidate = other.pack();
                if (candidate != this && candidate.size() < MAX_SIZE) {
                    float d = (float) other.getPosition().distanceSquared(loner.getPosition());
                    if (d < bestDistance) {
                        bestDistance = d;
                        best = candidate;
                    }
                }
            }
        }
        if (best == null) {
            return false;
        }
        best.recruit(loner);
        return true;
    }
}
