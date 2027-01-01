package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.util.BlockPos;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.food.FoodLedger;
import com.stonebreak.mobs.goblin.food.FoodStore;
import com.stonebreak.mobs.goblin.food.StackFoodStore;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import com.stonebreak.items.ItemStack;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A goblin camp: a hearth (its campfire), the goblins who live there, and the food they have put
 * by. Everything about it that survives a save is a {@link CampRecord} in its fire's cube
 * ({@link CampSectionCodec}), so the camp is frozen and thawed with that chunk — its goblins are not
 * saved as entities but as {@link GoblinRecord}s on its roster ({@link #waiting()}), each brought
 * back where it stood, as hurt as it was. A thawed camp lives through its time frozen
 * once, on thaw ({@link #catchUpTo}), so it costs nothing while it is away.
 *
 * <p>Its goblins run in packs of up to {@link CampGrowth#PACK_SIZE}. A pack goes out as a hunting
 * party until the meat it carries plus the stash is a meal for everyone, and brings it home, where
 * each pack's cook puts it on the fire; a camp short of more meals than one party brings in sends
 * more than one ({@link #partiesAllowed}), each after its own animals. Food put by beyond a day's
 * eating pays for new goblins ({@link CampGrowth}). Goblins eat only cooked meat.
 *
 * <p>A camp whose hunts come home empty {@value #MIGRATE_AFTER_FAILED_HUNTS} times running, with
 * its stores low, moves on ({@link #shouldMigrate}; CampRegistry carries it out).
 */
public final class GoblinCamp {

    /** Stash slots — the stores a camp can put by. */
    public static final int STASH_SLOTS = 9;
    /** How far a camp goblin wanders from its fire before heading home. */
    public static final float HOME_RADIUS = 10.0f;
    /** After its chest is broken, a camp waits this long before building another. */
    public static final float CHEST_REBUILD_SECONDS = 300.0f;
    /**
     * After one of its pieces is broken — a stake, a bedroll, the rack — a camp builds nothing for
     * this long, so breaking the wall really opens a way in. The clock stands still while an
     * enemy is about.
     */
    public static final float REPAIR_SECONDS = 180.0f;
    /** Hunts in a row that bring nothing home before a hungry camp moves on. */
    public static final int MIGRATE_AFTER_FAILED_HUNTS = 3;
    /** Meals short per extra hunting party: a camp this many meals short per party sends another. */
    static final float MEALS_PER_PARTY = CampGrowth.PACK_SIZE * 2.0f;

    private final BlockPos fire;
    /** Where the stash is kept until the camp has a chest (and what a chestless camp saves). */
    private final StackFoodStore pouch = new StackFoodStore(STASH_SLOTS);
    private BlockPos chest;
    private StackFoodStore chestStash;
    private float chestCooldown;
    /** The meat rack by the fire, while the camp has one in the world; its hooks hold cooked meat. */
    private BlockPos rack;
    private StackFoodStore rackStash;
    private final FoodLedger ledger = new FoodLedger();
    /** Members not in the world right now — frozen with the camp, or recalled — to be brought back. */
    private final List<GoblinRecord> waiting = new ArrayList<>();
    private final List<GoblinPack> packs = new ArrayList<>();
    /** The packs out hunting for the camp. */
    private final java.util.Set<GoblinPack> huntingParties = new java.util.LinkedHashSet<>();
    /** Hunts in a row that brought nothing home. */
    private int failedHunts;
    /** Where a hunt last saw an animal: a migrating camp heads that way. */
    private Vector3d preySeen;
    /** The food view over stash, rack, pockets and the fire; rebuilt when any of those changes. */
    private FoodStore foodView;
    /** Raw meat cooking on the camp's fire (CampRegistry reads the fire each tick): meals, items. */
    private int onFireMeals;
    private int onFireItems;
    /** The fire as a store: raw meat only, nothing to eat or put in (the cook puts meat on). */
    private final FoodStore fireStore = new FoodStore() {
        @Override
        public int food() {
            return 0;
        }

        @Override
        public int raw() {
            return onFireMeals;
        }

        @Override
        public int rawCount() {
            return onFireItems;
        }

        @Override
        public int eatOne() {
            return 0;
        }

        @Override
        public ItemStack add(ItemStack stack) {
            return stack;
        }
    };
    /** The camp's walk out to the sky (CampBuilder), cached between surveys; null until worked out. */
    private List<org.joml.Vector3i> walkway;
    private float walkwayAge;
    private float homeGroundAge = Float.MAX_VALUE;
    private float growthTimer = CampGrowth.INTERVAL_SECONDS;
    /** The pieces the camp has standing, and what each is: one gone missing was broken. */
    private final java.util.Map<BlockPos, com.stonebreak.blocks.BlockType> pieces = new java.util.HashMap<>();
    /** Seconds still to wait before building again after a piece was broken. */
    private float repairWait;
    /** Where the camp's goblins mill about at rest: floor round the fire they walk to and back from. */
    private List<org.joml.Vector3i> homeGround = List.of();
    private float raidCooldown = RaidPlanner.COOLDOWN_SECONDS;
    /** World tick the camp froze at, while it has not yet lived through its time away; -1 otherwise. */
    private long offlineSince = -1L;

    public GoblinCamp(BlockPos fire) {
        this.fire = fire;
    }

    public BlockPos fire() {
        return fire;
    }

    /** A piece of the camp stands at {@code at}: watched from now on, so its breaking is noticed. */
    public void pieceStanding(BlockPos at, com.stonebreak.blocks.BlockType block) {
        pieces.put(at, block);
    }

    /**
     * Checks every piece the camp knows of against the world ({@code blockAt}, {@code null} for an
     * unloaded cell, which is left alone). One that is gone was broken: it is forgotten, and the
     * camp waits {@link #REPAIR_SECONDS} before building again.
     *
     * @return whether anything was found broken
     */
    public boolean checkPieces(java.util.function.Function<BlockPos, com.stonebreak.blocks.BlockType> blockAt) {
        boolean broken = false;
        for (var it = pieces.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            com.stonebreak.blocks.BlockType now = blockAt.apply(e.getKey());
            if (now != null && now != e.getValue()) {
                it.remove();
                broken = true;
            }
        }
        if (broken) {
            repairWait = REPAIR_SECONDS;
        }
        return broken;
    }

    /**
     * Counts down the wait after a breakage by {@code dt} — but not while {@code enemyNear}.
     *
     * @return whether the camp may build now
     */
    public boolean readyToBuild(float dt, boolean enemyNear) {
        if (enemyNear) {
            return false;
        }
        repairWait = Math.max(0.0f, repairWait - dt);
        return repairWait <= 0.0f;
    }

    /** Floor round the fire a goblin at rest may amble to (empty until surveyed). */
    public List<org.joml.Vector3i> homeGround() {
        return homeGround;
    }

    public void setHomeGround(List<org.joml.Vector3i> cells) {
        homeGround = List.copyOf(cells);
        homeGroundAge = 0.0f;
    }

    /** How many of the camp's standing pieces are {@code block}s. */
    public int pieceCount(com.stonebreak.blocks.BlockType block) {
        int n = 0;
        for (com.stonebreak.blocks.BlockType b : pieces.values()) {
            if (b == block) {
                n++;
            }
        }
        return n;
    }

    /** Seconds left before the camp builds again after a breakage (saved with the camp). */
    public float repairWait() {
        return repairWait;
    }

    public void setRepairWait(float seconds) {
        repairWait = Math.max(0.0f, seconds);
    }

    /** Where to stand to tend the fire. */
    public Vector3d fireCenter(Vector3d out) {
        return out.set(fire.x() + 0.5, fire.y(), fire.z() + 0.5);
    }

    /** The camp's stores: its chest when it has one in the world, its pouch otherwise. */
    public StackFoodStore stash() {
        return chestStash != null ? chestStash : pouch;
    }

    /** What the camp keeps outside a chest. */
    public StackFoodStore pouch() {
        return pouch;
    }

    /** The camp's chest, or {@code null} while it has none. */
    public BlockPos chest() {
        return chest;
    }

    public void setChest(BlockPos chest) {
        this.chest = chest;
        this.chestStash = null;
        foodView = null;
    }

    /** The chest is in the world: the stash lives in its slots, and the pouch empties into it. */
    public void bindChest(com.stonebreak.items.StackRow slots) {
        chestStash = new StackFoodStore(slots);
        foodView = null;
        for (com.stonebreak.items.ItemStack s : pouch.takeAll()) {
            com.stonebreak.items.ItemStack left = chestStash.add(s);
            if (left != null) {
                pouch.add(left);
            }
        }
    }

    public boolean chestBound() {
        return chestStash != null;
    }

    /** The chest's chunk unloaded: until it is back, the pouch is the stash. */
    public void unbindChest() {
        chestStash = null;
        foodView = null;
    }

    /** The chest was broken: build another after a while. */
    public void loseChest() {
        chest = null;
        chestStash = null;
        foodView = null;
        chestCooldown = CHEST_REBUILD_SECONDS;
    }

    /** Counts down the wait to rebuild a chest; true once a new one may be built. */
    public boolean readyForChest(float dt) {
        chestCooldown = Math.max(0.0f, chestCooldown - dt);
        return chest == null && chestCooldown <= 0.0f;
    }

    /** The camp's meat rack, or {@code null} while it has none in the world. */
    public BlockPos rack() {
        return rack;
    }

    /** The rack's hooks as a store, or {@code null} while the camp has no rack. */
    public StackFoodStore rackStash() {
        return rackStash;
    }

    /** A rack stands by the fire: cooked meat hangs on {@code hooks} (its live slots). */
    public void bindRack(BlockPos rack, com.stonebreak.items.StackRow hooks) {
        this.rack = rack;
        this.rackStash = new StackFoodStore(hooks);
        foodView = null;
    }

    /** The rack was broken or its chunk unloaded: look for one again. */
    public void unbindRack() {
        rack = null;
        rackStash = null;
        foodView = null;
    }

    /**
     * Puts cooked meat by: on the rack's hooks first, where it shows, then in the stash.
     *
     * @return what did not fit anywhere, or {@code null}
     */
    public ItemStack storeCooked(ItemStack stack) {
        ItemStack left = rackStash != null ? rackStash.add(stack) : stack;
        return left != null ? stash().add(left) : null;
    }

    /** Food put by at the camp itself — stash and rack — not counting what its goblins carry. */
    public FoodStore stores() {
        return rackStash != null ? FoodStore.union(List.of(stash(), rackStash)) : stash();
    }

    public FoodLedger ledger() {
        return ledger;
    }

    /**
     * What is on the camp's fire right now (raw meat cooking), so the meat the cook put on is still
     * counted while it cooks. Set by CampRegistry from the fire's state.
     */
    public void setOnFire(List<ItemStack> cooking) {
        int meals = 0;
        int items = 0;
        for (ItemStack s : cooking) {
            if (s != null && !s.isEmpty() && com.stonebreak.items.FoodRules.isRawMeat(s.getItem())) {
                meals += com.stonebreak.items.FoodRules.goblinFood(s.getItem()) * s.getCount();
                items += s.getCount();
            }
        }
        onFireMeals = meals;
        onFireItems = items;
    }

    /** Food in hand: cooked meals put by and carried, plus the leftovers. */
    public float foodInHand() {
        return ledger.foodInHand(food());
    }

    /** Meals stocked, raw and cooked: what decides whether the camp needs meat. */
    public float stocked() {
        return ledger.stocked(food());
    }

    /** The camp's packs in the world. */
    public List<GoblinPack> packs() {
        return Collections.unmodifiableList(packs);
    }

    /** Every camp goblin in the world. */
    public List<Goblin> members() {
        List<Goblin> out = new ArrayList<>();
        for (GoblinPack p : packs) {
            out.addAll(p.members());
        }
        return out;
    }

    /** Makes {@code pack} one of this camp's own. */
    public void adopt(GoblinPack pack) {
        if (pack.camp() == null) {
            ledger.absorb(pack.ledger()); // its own, before it becomes the camp's
        }
        if (!packs.contains(pack)) {
            packs.add(pack);
            foodView = null;
        }
        pack.setCamp(this);
    }

    /** A camp goblin coming into the world joins a pack with room, or starts one. */
    public void join(Goblin goblin) {
        for (GoblinPack p : packs) {
            if (p.size() < CampGrowth.PACK_SIZE) {
                p.recruit(goblin);
                return;
            }
        }
        GoblinPack own = goblin.pack();
        if (own.size() == 1 && (own.camp() == null || own.camp() == this)) {
            adopt(own);
        } else {
            // It comes from another band: it starts a new pack here rather than bringing that one along.
            GoblinPack fresh = new GoblinPack(goblin);
            fresh.recruit(goblin);
            adopt(fresh);
        }
    }

    /**
     * Whether {@code pack} may go hunting: it is already out, or fewer parties are out than the
     * camp's hunger calls for ({@link #partiesAllowed}).
     */
    public boolean mayHunt(GoblinPack pack) {
        huntingParties.removeIf(p -> !packs.contains(p));
        return huntingParties.contains(pack) || huntingParties.size() < partiesAllowed();
    }

    /**
     * How many packs may hunt at once: one for every {@link #MEALS_PER_PARTY} meals the camp is
     * short, at least one — and never every pack while there are two or more, so someone is home.
     */
    int partiesAllowed() {
        float need = ledger.shortfall(food(), population());
        int byNeed = (int) Math.ceil(need / MEALS_PER_PARTY);
        int cap = Math.max(1, packs.size() - 1);
        return Math.max(1, Math.min(byNeed, cap));
    }

    public void huntStarted(GoblinPack pack) {
        huntingParties.add(pack);
    }

    /** {@code pack}'s hunt is over and it brought food home. */
    public void huntEnded(GoblinPack pack) {
        huntEnded(pack, true);
    }

    /**
     * {@code pack}'s hunt is over; {@code broughtFood}: whether it caught anything. Empty-handed
     * hunts in a row count toward moving on ({@link #shouldMigrate}); any catch resets them.
     */
    public void huntEnded(GoblinPack pack, boolean broughtFood) {
        if (huntingParties.remove(pack)) {
            failedHunts = broughtFood ? 0 : failedHunts + 1;
        }
    }

    /** Whether {@code pack} is out hunting for the camp. */
    public boolean isHunting(GoblinPack pack) {
        return huntingParties.contains(pack);
    }

    /** Whether some pack of this camp other than {@code pack} is already after {@code prey}. */
    public boolean claimedByAnotherPack(com.stonebreak.mobs.entities.LivingEntity prey, GoblinPack pack) {
        for (GoblinPack p : packs) {
            if (p != pack && p.isHunting(prey)) {
                return true;
            }
        }
        return false;
    }

    /** Hunts in a row that brought nothing home. */
    public int failedHunts() {
        return failedHunts;
    }

    /** A hunt saw an animal at {@code at}. */
    public void preySeen(org.joml.Vector3dc at) {
        if (preySeen == null) {
            preySeen = new Vector3d();
        }
        preySeen.set(at);
    }

    /** Where a hunt last saw an animal, or {@code null}. */
    public Vector3d lastPreySeen() {
        return preySeen;
    }

    /**
     * Whether the camp should move on: {@link #MIGRATE_AFTER_FAILED_HUNTS} hunts in a row came home
     * empty, its stores are low, and every pack is home and at peace (none hunting, raiding or fighting).
     */
    public boolean shouldMigrate() {
        if (failedHunts < MIGRATE_AFTER_FAILED_HUNTS || population() == 0 || !huntingParties.isEmpty() || raiding()) {
            return false;
        }
        for (GoblinPack p : packs) {
            if (p.enemy() != null) {
                return false;
            }
        }
        return stocked() < FoodLedger.HUNT_BELOW * population();
    }

    /** Whether a raid is under way: one of the camp's packs is out raiding. */
    public boolean raiding() {
        for (GoblinPack p : packs) {
            if (p.raidTarget() != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sends the camp's biggest pack that is not out hunting to raid the camp at {@code rivalFire}.
     *
     * @return whether a pack went
     */
    public boolean sendRaid(BlockPos rivalFire) {
        GoblinPack best = null;
        for (GoblinPack p : packs) {
            if (!huntingParties.contains(p) && p.size() >= 2 && (best == null || p.size() > best.size())) {
                best = p;
            }
        }
        if (best == null) {
            return false;
        }
        best.startRaid(rivalFire);
        raidCooldown = RaidPlanner.COOLDOWN_SECONDS;
        return true;
    }

    /** Counts down to the next raid the camp may plan; true once it may. */
    public boolean readyToRaid(float dt) {
        raidCooldown = Math.max(0.0f, raidCooldown - dt);
        return raidCooldown <= 0.0f && !raiding();
    }

    public List<GoblinRecord> waiting() {
        return Collections.unmodifiableList(waiting);
    }

    /** A new goblin for the roster, to come out at the fire. */
    public void addWaiting(GoblinLoadout loadout) {
        waiting.add(GoblinRecord.atFire(loadout));
    }

    public void addWaiting(GoblinRecord goblin) {
        waiting.add(java.util.Objects.requireNonNull(goblin, "goblin"));
    }

    /** Takes the next goblin waiting to come back, or {@code null}. */
    public GoblinRecord pollWaiting() {
        return waiting.isEmpty() ? null : waiting.removeFirst();
    }

    /** Takes the first goblin waiting to come back that is {@code ready} to, or {@code null}. */
    public GoblinRecord pollWaiting(java.util.function.Predicate<GoblinRecord> ready) {
        for (int i = 0; i < waiting.size(); i++) {
            if (ready.test(waiting.get(i))) {
                return waiting.remove(i);
            }
        }
        return null;
    }

    public int population() {
        int n = waiting.size();
        for (GoblinPack p : packs) {
            n += p.size();
        }
        return n;
    }

    /**
     * Meat the camp has: the stash plus whatever the goblins out and about carry, plus the raw meat
     * cooking on its fire. A live view, built once and kept until the packs, the chest or the rack
     * change.
     */
    public FoodStore food() {
        FoodStore view = foodView;
        if (view == null) {
            List<FoodStore> stores = new ArrayList<>(packs.size() + 2);
            stores.add(stores()); // the stash before the rack, so the rack stays hung while there is other food
            for (GoblinPack p : packs) {
                stores.add(p.carried());
            }
            stores.add(fireStore);
            view = FoodStore.union(List.copyOf(stores));
            foodView = view;
        }
        return view;
    }

    /** The world tick the camp froze at, while it still owes its time away; -1 when it owes none. */
    public long offlineSince() {
        return offlineSince;
    }

    public void setOfflineSince(long ticks) {
        offlineSince = Math.max(-1L, ticks);
    }

    /**
     * The world time the camp's state stands at, to save with it: when it froze, while it has not
     * yet lived through its time away (so a camp frozen again before catching up owes the lot);
     * {@code nowTicks} otherwise.
     */
    public long stampAt(long nowTicks) {
        return offlineSince >= 0 ? offlineSince : nowTicks;
    }

    /**
     * Lives through the time the camp spent frozen, from {@link #offlineSince()} to world tick
     * {@code nowTicks} (at most a day, {@link CampGrowth#catchUpSeconds}), in steps of
     * {@link CampGrowth#INTERVAL_SECONDS} — the same {@link #tick} it runs loaded, so it grows by the
     * same rules; its goblins are not in the world to go and eat, so each step's meals are settled
     * out of the stash ({@link FoodLedger#settle}). Its cooks work through the time away: raw meat
     * in the stash comes out cooked. Nobody hunts while frozen, so nothing comes in; a hungry camp stays
     * hungry and loses nobody; raids are planned by the world, never here. The repair wait counts
     * down. Owes nothing afterwards, so a second call lives through nothing.
     *
     * @return the seconds lived through
     */
    public float catchUpTo(long nowTicks, java.util.Random random) {
        if (offlineSince < 0) {
            return 0.0f;
        }
        float seconds = CampGrowth.catchUpSeconds(offlineSince, nowTicks);
        offlineSince = -1L;
        if (seconds > 0.0f && population() > 0) {
            // Its cooks kept the fire while it was away: the raw meat put by is cooked.
            pouch.cookAllRaw();
            if (chestStash != null) {
                chestStash.cookAllRaw();
            }
        }
        for (float left = seconds; left > 0.0f; ) {
            float step = Math.min(CampGrowth.INTERVAL_SECONDS, left);
            tick(step, random);
            ledger.settle(stores()); // nobody in the world to eat: the meals of the time away
            left -= step;
        }
        repairWait = Math.max(0.0f, repairWait - seconds);
        return seconds;
    }

    /**
     * Gets hungrier, keeps its packs in bands of {@link CampGrowth#PACK_SIZE}, and grows when it can
     * afford to. Eating is done by the goblins themselves (EatBehavior), never here.
     */
    public void tick(float dt, java.util.Random random) {
        if (packs.removeIf(p -> p.size() == 0 || p.camp() != this)) { // empty, or gone over to another camp
            foodView = null;
        }
        balancePacks();
        ledger.tick(dt, population());
        walkwayAge += dt;
        homeGroundAge += dt;
        growthTimer -= dt;
        if (growthTimer <= 0.0f) {
            growthTimer = CampGrowth.INTERVAL_SECONDS;
            // Paid in cooked meat put by, past the meals already owed: raw meat in the stash is not yet
            // anything anyone can eat, and food the goblins are due to eat is not spare.
            int spare = (int) Math.floor(ledger.foodInHand(stores()) - ledger.owed());
            if (CampGrowth.canGrow(population(), spare)) {
                payForNewGoblin();
                waiting.add(GoblinRecord.atFire(GoblinLoadout.roll(random))); // comes into the world at the fire
            }
        }
    }

    /**
     * Keeps the camp's goblins in packs of two to {@link CampGrowth#PACK_SIZE}: a pack that swelled
     * past its size (loners joined it) splits into even packs — five goes three and two, not four
     * and one — and a goblin left on its own (the camp's fifth, say) joins a pack with room or
     * takes a pack-mate from a full one. Only packs at rest are touched: never one out hunting,
     * raiding or in a fight.
     */
    private void balancePacks() {
        for (GoblinPack p : new ArrayList<>(packs)) {
            if (p.size() > CampGrowth.PACK_SIZE && atRest(p)) {
                split(p);
            }
        }
        for (GoblinPack lone : new ArrayList<>(packs)) {
            if (lone.size() != 1 || !atRest(lone)) {
                continue;
            }
            GoblinPack withRoom = null;
            GoblinPack full = null;
            for (GoblinPack p : packs) {
                if (p == lone || p.size() == 0 || !atRest(p)) {
                    continue;
                }
                if (p.size() < CampGrowth.PACK_SIZE && (withRoom == null || p.size() < withRoom.size())) {
                    withRoom = p;
                } else if (p.size() >= CampGrowth.PACK_SIZE && full == null) {
                    full = p;
                }
            }
            if (withRoom != null) {
                withRoom.recruit(lone.leader());
            } else if (full != null) {
                Goblin spare = full.spare(); // never its leader, its cook only if there is no one else
                if (spare != null) {
                    lone.recruit(spare);
                }
            }
        }
    }

    /** Splits {@code p} into the fewest even packs that fit: its leader and cook stay, others go. */
    private void split(GoblinPack p) {
        int n = p.size();
        int count = (n + CampGrowth.PACK_SIZE - 1) / CampGrowth.PACK_SIZE;
        List<Goblin> all = new ArrayList<>(n);
        all.add(p.leader());
        if (p.cook() != p.leader()) {
            all.add(p.cook());
        }
        for (Goblin g : p.members()) {
            if (!all.contains(g)) {
                all.add(g);
            }
        }
        int from = 0;
        for (int k = 0; k < count; k++) {
            int size = n / count + (k < n % count ? 1 : 0);
            if (k > 0) {
                GoblinPack fresh = null;
                for (Goblin g : all.subList(from, from + size)) {
                    if (fresh == null) {
                        fresh = new GoblinPack(g);
                        fresh.recruit(g);
                        adopt(fresh);
                    } else {
                        fresh.recruit(g);
                    }
                }
            }
            from += size;
        }
    }

    private boolean atRest(GoblinPack p) {
        return !huntingParties.contains(p) && p.task() == GoblinPack.Task.ROAM && p.enemy() == null;
    }

    /** Eats {@link CampGrowth#COST} meals' worth out of the stash; what is left of the last item stays as credit. */
    private void payForNewGoblin() {
        int paid = 0;
        while (paid < CampGrowth.COST) {
            int meal = stores().eatOne();
            if (meal <= 0) {
                break;
            }
            paid += meal;
        }
        ledger.addCredit(paid - CampGrowth.COST);
    }

    // ----- Survey caches (CampRegistry) ----------------------------------------------------

    /** The cached walk out to the sky, or {@code null} when it needs working out. */
    public List<org.joml.Vector3i> cachedWalkway() {
        return walkway;
    }

    /** Seconds since the walk out was worked out. */
    public float walkwayAge() {
        return walkwayAge;
    }

    /** Caches the walk out ({@code null}: none found — still cached, so it is not searched every survey). */
    public void cacheWalkway(List<org.joml.Vector3i> cells) {
        walkway = cells == null ? List.of() : List.copyOf(cells);
        walkwayAge = 0.0f;
    }

    /** Forgets the walk out and the home ground: something changed round the camp. */
    public void invalidateSurveys() {
        walkway = null;
        homeGroundAge = Float.MAX_VALUE;
    }

    /** Seconds since the home ground was surveyed. */
    public float homeGroundAge() {
        return homeGroundAge;
    }

    /**
     * A living member leaves the world without dying — unloaded with a far chunk, or frozen with
     * the camp: it goes back on the roster, remembered where it stood, and what it carried goes
     * into the stash.
     */
    public void recall(Goblin goblin) {
        recall(goblin, GoblinRecord.of(goblin));
    }

    /** A living member brought home (WayHome): back on the roster to come out at the fire. */
    public void recallHome(Goblin goblin) {
        recall(goblin, GoblinRecord.homeward(goblin));
    }

    private void recall(Goblin goblin, GoblinRecord record) {
        waiting.add(record);
        for (ItemStack carried : goblin.inventory().takeAll()) {
            stash().add(carried); // what does not fit is lost
        }
    }
}
