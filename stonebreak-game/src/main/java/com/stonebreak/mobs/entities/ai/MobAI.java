package com.stonebreak.mobs.entities.ai;

import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.mobs.entities.EntityClipClock;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.entities.ai.behavior.BehaviorController;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.nav.PathAgent;
import com.stonebreak.mobs.entities.ai.nav.Steering;

import java.util.List;
import java.util.Random;

/**
 * A mob's brain: a list of {@link Behavior}s, a {@link BehaviorController} choosing between them,
 * and a {@link PathAgent} carrying out whatever they decide. All three are one {@link Mind} in libstonebreak, whose tick is {@code sbg_mind_tick}.
 *
 * <p>It is also the stable face the rest of the game talks to. The renderer asks for an animation
 * state and a clip time, saves and network replication read and write that state by name, and
 * client-side shadow mobs have theirs pushed in from the server — none of which care that the
 * behaviour underneath became a set of small classes.
 *
 * <p>Concrete AI is composition now, not inheritance: a mob is assembled from behaviours instead of
 * subclassing this. That is why the class is final — a mob needing new behaviour writes a
 * {@link Behavior}, and every mob that shares it gets it too.
 */
public final class MobAI {

    private static final MobBehaviorState[] STATES = MobBehaviorState.values();

    private final LivingEntity entity;
    private final Mind mind;
    private final AiContext context;
    private final BehaviorController controller;
    private final PathAgent nav;
    /** Its clip is this mob's state, and its state half the state's timer (OpenMason #114). */
    private final EntityClipClock clock;

    /** The usual case: reacts to the players sharing the mob's world, with the mob's own chance. */
    public MobAI(LivingEntity entity, Steering steering, Behavior... behaviors) {
        this(entity, new PathAgent(entity, steering), PlayerLocator.ofWorld(entity), entity.random(),
                List.of(behaviors));
    }

    /** Full form, for tests and for mobs that need a specific navigation profile. */
    public MobAI(LivingEntity entity, PathAgent nav, PlayerLocator players, Random random,
                 List<Behavior> behaviors) {
        this.entity = entity;
        this.nav = nav;
        clock = entity.getClipClock();
        mind = nav.mind();
        context = new AiContext(entity, nav, random, players);
        controller = new BehaviorController(mind, behaviors, context, random == entity.random());
        EntityHost.check(MindsAbi.sbg_entity_mind(entity.handle(), mind.handle()));
        show(MobBehaviorState.IDLE);
    }

    /**
     * Runs one AI tick: behaviours decide, then navigation carries it out. The order matters —
     * a behaviour that sets a destination this tick starts moving toward it in the same tick.
     */
    public void update(float deltaTime) {
        EntityHost.check(MindsAbi.sbg_mind_tick(mind.handle(), deltaTime));
    }

    private void show(MobBehaviorState state) {
        LivingAbi.sbg_entity_clip_set(entity.handle(), state.ordinal(), state.isOneShot() ? 1 : 0);
    }

    /**
     * Switches the animation state, resetting the state clock. The tick does it from whatever
     * behaviour is running; called on clients when a replicated state arrives for a network
     * shadow mob.
     */
    public void setState(MobBehaviorState newState) {
        if (newState != getCurrentState()) show(newState);
    }

    public MobBehaviorState getCurrentState() {
        return STATES[clock.clip()];
    }

    public float getStateTimer() {
        return clock.stateTime();
    }

    /**
     * The time the renderer should sample the current state's clip at. Looping states ride the
     * entity's continuous animation clock; one-shot states use state-relative time so the clip
     * plays through once and holds instead of restarting.
     */
    public float clipTime() {
        return clock.clipTime();
    }

    /**
     * Damage hook — reaches every behaviour, so the one that reacts need not be running. The hit's
     * attacker, when the damage source knew one, rides along on the context: a fleeing mob runs
     * from whoever hit it, not from whichever player happens to be nearest.
     */
    public void onDamaged(float damage) {
        controller.onDamaged(context, damage);
    }

    /** This mob's navigation, for behaviours outside the controller and for the debug overlay. */
    public PathAgent nav() {
        return nav;
    }

    /** Name of the behaviour currently in charge, for the debug overlay. */
    public String activeBehaviorName() {
        return controller.activeName();
    }

    /** Releases AI resources when the entity is removed. */
    public void cleanup() {
        controller.stopAll(context);
        nav.cleanup();
    }
}
