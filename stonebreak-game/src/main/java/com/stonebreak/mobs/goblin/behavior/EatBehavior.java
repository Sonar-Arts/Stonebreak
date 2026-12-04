package com.stonebreak.mobs.goblin.behavior;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.camp.GoblinCamp;
import com.stonebreak.mobs.goblin.food.FoodLedger;
import com.stonebreak.mobs.goblin.food.FoodStore;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import org.joml.Vector3d;

import java.util.EnumSet;
import java.util.List;

/**
 * A goblin eats a meal — the only way goblin food is ever eaten (FoodLedger). When the band owes a
 * meal nobody has gone for yet ({@link FoodLedger#mealFree}) and this goblin has not eaten for
 * {@link Goblin#MIN_MEAL_GAP_SECONDS}, it claims the meal and eats it:
 * <ul>
 *   <li>cooked meat in its own pockets is eaten where it stands;</li>
 *   <li>otherwise a camp goblin at home walks to the food — the meat rack while cooked meat hangs
 *       there, the chest while the camp keeps one, the fire for leftovers or a chestless stash —
 *       and eats there.</li>
 * </ul>
 * Raw meat is never eaten. A campless band eats only what cooked meat its goblins carry.
 * Eating takes {@link #EAT_SECONDS}; a goblin pulled away by something more pressing (a fight, a
 * hunt) gives its claim back and the meal is still owed.
 */
public final class EatBehavior implements Behavior {

    /** Above settling camp, below unloading the hunt (which brings the food home) and everything urgent. */
    public static final int PRIORITY = 45;

    /** Seconds a meal takes. */
    public static final float EAT_SECONDS = 2.5f;
    /** Close enough to the food to eat it. */
    static final float REACH = 2.0f;
    private static final float SPEED = 0.9f;

    private final Goblin goblin;
    private final Vector3d spot = new Vector3d();
    private final WayHome wayHome = new WayHome();
    /** The ledger the meal was claimed from: given back to the same one, whatever pack it is in by then. */
    private FoodLedger claimedFrom;
    private float eating;
    private boolean atFood;
    private boolean done;

    public EatBehavior(Goblin goblin) {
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
        if (!goblin.readyToEat() || !atRest(pack)) {
            return false;
        }
        FoodLedger ledger = pack.ledger();
        return ledger.mealFree() && (goblin.inventory().food() > 0 || ledger.canEat(campFood(pack.camp())));
    }

    /** Eats only while the band is not out on a hunt or raid (a camp's cook, who stays home, always may). */
    private boolean atRest(GoblinPack pack) {
        return pack.task() == GoblinPack.Task.ROAM || pack.keepsHome(goblin);
    }

    /** The food a camp goblin can walk to: the stash and the rack (none for a campless goblin). */
    private static FoodStore campFood(GoblinCamp camp) {
        return camp != null ? camp.stores() : FoodStore.union(List.of());
    }

    @Override
    public void start(AiContext context) {
        eating = 0.0f;
        atFood = false;
        done = false;
        wayHome.reset();
        FoodLedger ledger = goblin.pack().ledger();
        claimedFrom = ledger.claimMeal() ? ledger : null;
        if (claimedFrom == null) {
            done = true; // someone else got there first
        }
    }

    @Override
    public boolean shouldContinue(AiContext context) {
        return !done && claimedFrom == goblin.pack().ledger() && atRest(goblin.pack());
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        GoblinPack pack = goblin.pack();
        GoblinCamp camp = pack.camp();
        boolean fromPockets = goblin.inventory().food() > 0;
        if (!fromPockets) {
            if (camp == null || !claimedFrom.canEat(camp.stores())) {
                done = true; // the food is gone
                return;
            }
            foodSpot(camp, spot);
            if (context.distanceTo(spot) > REACH) {
                atFood = false;
                eating = 0.0f;
                if (wayHome.check(goblin, context, spot, deltaTime)) {
                    done = true; // stranded: brought home
                    return;
                }
                context.nav().moveTo(spot, REACH * 0.75f, SPEED);
                return;
            }
            context.facePoint(spot, 360.0f);
        }
        atFood = true;
        context.nav().stop();
        eating += deltaTime;
        if (eating < EAT_SECONDS) {
            return;
        }
        FoodStore from = fromPockets ? goblin.inventory()
                : camp != null ? camp.stores() : goblin.inventory();
        if (claimedFrom.eat(from)) {
            goblin.ateMeal();
        }
        done = true;
    }

    /**
     * Where the food is: the rack while cooked meat hangs on it, else the chest, else the fire
     * (leftovers by the fire, or a chestless camp's stash).
     */
    static Vector3d foodSpot(GoblinCamp camp, Vector3d out) {
        if (camp.ledger().leftovers() < FoodLedger.MEAL) {
            BlockPos rack = camp.rack();
            if (rack != null && camp.rackStash() != null && camp.rackStash().food() > 0) {
                return out.set(rack.x() + 0.5, rack.y(), rack.z() + 0.5);
            }
            BlockPos chest = camp.chest();
            if (chest != null && camp.chestBound() && camp.stash().food() > 0) {
                return out.set(chest.x() + 0.5, chest.y(), chest.z() + 0.5);
            }
        }
        return camp.fireCenter(out);
    }

    @Override
    public void stop(AiContext context) {
        context.nav().stop();
        if (claimedFrom != null) {
            claimedFrom.releaseMeal();
            claimedFrom = null;
        }
    }

    @Override
    public MobBehaviorState animationState() {
        return atFood ? MobBehaviorState.IDLE : MobBehaviorState.WANDERING;
    }

    @Override
    public String debugName() {
        return atFood ? "Eat" : "GoToEat";
    }
}
