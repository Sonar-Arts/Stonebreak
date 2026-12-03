package com.stonebreak.mobs.goblin.behavior;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.campfire.CampfireRegistry;
import com.stonebreak.blocks.campfire.CampfireState;
import com.stonebreak.items.FoodRules;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.camp.GoblinCamp;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import com.stonebreak.world.World;
import org.joml.Vector3d;

import java.util.EnumSet;
import java.util.List;

/**
 * The cook's work (GoblinPack.Role#COOK): while the camp has raw meat — in the stash, or in its own
 * pockets — and its fire has a free spot, the cook goes to the fire and puts the meat on. Goblins
 * eat only cooked meat, so this is how the camp eats at all. What comes off the fire is picked up
 * (CollectMeatBehavior) and hung or stowed (TendCampBehavior) like any other meat.
 *
 * <p>Above the hunt: a cook with meat to cook cooks. A camp pack's cook stays home anyway
 * (GoblinPack#keepsHome); a pack of one cooks first and hunts after.
 */
public final class CookBehavior implements Behavior {

    public static final int PRIORITY = 28;

    /** Close enough to the fire (and the chest beside it) to use them. */
    static final float FIRE_REACH = 2.0f;
    private static final float SPEED = 1.0f;

    private final Goblin goblin;
    private final Vector3d fire = new Vector3d();
    private final WayHome wayHome = new WayHome();
    private boolean done;
    private boolean atFire;

    public CookBehavior(Goblin goblin) {
        this.goblin = goblin;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public EnumSet<Flag> flags() {
        return EnumSet.of(Flag.MOVE);
    }

    @Override
    public boolean canStart(AiContext context) {
        GoblinPack pack = goblin.pack();
        GoblinCamp camp = pack.camp();
        return camp != null && pack.isCook(goblin) && hasWork(context.world());
    }

    /** A free spot on the fire, and raw meat in the stash or the cook's pockets to fill it. */
    private boolean hasWork(World world) {
        GoblinCamp camp = goblin.pack().camp();
        if (camp == null) {
            return false;
        }
        CampfireRegistry fires = world != null ? world.getCampfireRegistry() : null;
        CampfireState state = fires != null ? fires.get(camp.fire()) : null;
        return state != null && state.hasFreeSpot()
                && (camp.stash().rawCount() > 0 || goblin.inventory().rawCount() > 0);
    }

    @Override
    public boolean shouldContinue(AiContext context) {
        GoblinPack pack = goblin.pack();
        return !done && pack.camp() != null && pack.isCook(goblin);
    }

    @Override
    public void start(AiContext context) {
        done = false;
        atFire = false;
        wayHome.reset();
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        GoblinCamp camp = goblin.pack().camp();
        World world = context.world();
        if (camp == null || world == null || !hasWork(world)) {
            done = true;
            return;
        }
        camp.fireCenter(fire);
        if (context.distanceTo(fire) > FIRE_REACH) {
            atFire = false;
            if (wayHome.check(goblin, context, fire, deltaTime)) {
                done = true; // stranded: brought home
                return;
            }
            context.nav().moveTo(fire, FIRE_REACH * 0.75f, SPEED);
            return;
        }
        atFire = true;
        context.nav().stop();
        context.facePoint(fire, 360.0f);
        cook(world, camp);
        done = true;
    }

    /** Fills the fire's free spots: the cook's own raw meat first, then the stash's. */
    private void cook(World world, GoblinCamp camp) {
        CampfireRegistry fires = world.getCampfireRegistry();
        BlockPos at = camp.fire();
        for (ItemStack stack : goblin.inventory().takeRaw(Integer.MAX_VALUE)) {
            putOn(world, fires, at, stack);
            if (!stack.isEmpty()) {
                camp.stash().add(stack); // the fire is full: it waits in the stash
            }
        }
        CampfireState state = fires.get(at);
        while (state != null && state.hasFreeSpot()) {
            List<ItemStack> taken = camp.stash().takeRaw(1);
            if (taken.isEmpty()) {
                break;
            }
            ItemStack one = taken.get(0);
            putOn(world, fires, at, one);
            if (!one.isEmpty()) {
                camp.stash().add(one); // would not go on after all: back it goes
                break;
            }
        }
    }

    private static void putOn(World world, CampfireRegistry fires, BlockPos at, ItemStack stack) {
        while (!stack.isEmpty() && FoodRules.isRawMeat(stack.getItem()) && fires.isCookable(stack.getItem())
                && fires.cook(world, at, stack.getItem())) {
            stack.decrementCount(1);
        }
    }

    @Override
    public void stop(AiContext context) {
        context.nav().stop();
    }

    @Override
    public MobBehaviorState animationState() {
        return atFire ? MobBehaviorState.IDLE : MobBehaviorState.WANDERING;
    }

    @Override
    public String debugName() {
        return "Cook";
    }
}
