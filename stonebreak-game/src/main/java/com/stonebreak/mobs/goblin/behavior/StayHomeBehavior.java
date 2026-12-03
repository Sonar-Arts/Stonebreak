package com.stonebreak.mobs.goblin.behavior;

import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.camp.GoblinCamp;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import org.joml.Vector3d;

import java.util.EnumSet;

/**
 * Off the hunt, a camp goblin keeps near its fire, out of the sun in its cave — and the cook keeps
 * near it always, hunt or not (GoblinPack#keepsHome).
 */
public final class StayHomeBehavior implements Behavior {

    public static final int PRIORITY = 85;

    /** ...until this close again. */
    static final float BACK_HOME = 4.0f;
    private static final float SPEED = 0.9f;

    private final Goblin goblin;
    private final Vector3d fire = new Vector3d();
    private final WayHome wayHome = new WayHome();

    public StayHomeBehavior(Goblin goblin) {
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
        return atHomeTime() && distanceHome(context) > GoblinCamp.HOME_RADIUS;
    }

    @Override
    public boolean shouldContinue(AiContext context) {
        return atHomeTime() && distanceHome(context) > BACK_HOME;
    }

    private boolean atHomeTime() {
        GoblinPack pack = goblin.pack();
        return pack.task() == GoblinPack.Task.ROAM || pack.keepsHome(goblin);
    }

    @Override
    public void start(AiContext context) {
        wayHome.reset();
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        GoblinCamp camp = goblin.pack().camp();
        if (camp != null && !wayHome.check(goblin, context, camp.fireCenter(fire), deltaTime)) {
            context.nav().moveTo(fire, BACK_HOME * 0.75f, SPEED);
        }
    }

    @Override
    public void stop(AiContext context) {
        context.nav().stop();
    }

    @Override
    public MobBehaviorState animationState() {
        return MobBehaviorState.WANDERING;
    }

    @Override
    public String debugName() {
        return "StayHome";
    }

    /** Zero for a goblin with no camp. */
    private float distanceHome(AiContext context) {
        GoblinCamp camp = goblin.pack().camp();
        return camp == null ? 0.0f : context.distanceTo(camp.fireCenter(fire));
    }
}
