package com.stonebreak.mobs.entities.ai.behavior;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_behaviour;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.ai.Mind;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Decides which of a mob's {@link Behavior}s are running, and ticks them ({@code sbg_mind_choose}): stop anything that no longer applies, start the
 * most urgent things that do and whose {@link Behavior.Flag}s are free, then tick what is running. Two rules give it all the expressiveness the mobs
 * need:
 *
 * <ul>
 *   <li><b>Preemption.</b> A behaviour may take a flag from a less urgent one that holds it, which
 *       is how being hit interrupts grazing without either behaviour knowing about the other.</li>
 *   <li><b>Weighted choice among equals.</b> When several behaviours of the same priority could
 *       start, one is picked by {@link Behavior#weight()} — so a mob's ambient personality ("mostly
 *       idle, sometimes wander") is three numbers rather than a scheduler of its own.</li>
 * </ul>
 *
 * <p>This class is the list of them: libstonebreak names them by their place in it.
 */
public final class BehaviorController implements Mind.Script {

    private final List<Behavior> behaviors;
    private final Mind mind;

    /** The context of the call in progress. */
    private AiContext context;

    /** By itself, for whatever context it is ticked with. */
    public BehaviorController(List<Behavior> behaviors) {
        this(new Mind(null), behaviors, null, false);
    }

    /** As part of a creature's mind. {@code ownChance}: the context's chance is the creature's own. */
    public BehaviorController(Mind mind, List<Behavior> behaviors, AiContext context, boolean ownChance) {
        this.behaviors = List.copyOf(behaviors);
        this.mind = mind;
        this.context = context;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment all = arena.allocate(sbg_behaviour.BYTES * Math.max(1, behaviors.size()), sbg_behaviour.ALIGN);
            for (int i = 0; i < behaviors.size(); i++) {
                Behavior behavior = behaviors.get(i);
                long at = i * sbg_behaviour.BYTES;
                sbg_behaviour.set_urgency(all, at, behavior.priority());
                sbg_behaviour.set_weight(all, at, behavior.weight());
                sbg_behaviour.set_uses(all, at, bits(behavior.flags()));
            }
            mind.behave(this, all, behaviors.size(), ownChance);
        }
    }

    private static int bits(EnumSet<Behavior.Flag> flags) {
        int bits = 0;
        for (Behavior.Flag flag : flags) {
            bits |= flag == Behavior.Flag.MOVE ? MindsAbi.SBG_USES_LEGS : MindsAbi.SBG_USES_EYES;
        }
        return bits;
    }

    private void with(AiContext context, Runnable call) {
        AiContext outer = this.context;
        this.context = context;
        try {
            call.run();
        } finally {
            this.context = outer;
        }
    }

    public void tick(AiContext context, float deltaTime) {
        context.setDeltaTime(deltaTime);
        with(context, () -> EntityHost.check(MindsAbi.sbg_mind_choose(mind.handle(), deltaTime)));
    }

    /** Delivers a damage event to every behaviour, running or not, most urgent first. */
    public void onDamaged(AiContext context, float damage) {
        with(context, () -> EntityHost.check(MindsAbi.sbg_mind_hurt(mind.handle(), damage)));
    }

    /** Stops everything, e.g. when the mob dies or is removed. */
    public void stopAll(AiContext context) {
        with(context, () -> EntityHost.check(MindsAbi.sbg_mind_stop(mind.handle())));
    }

    /**
     * The animation state of the most urgent running behaviour, or {@link MobBehaviorState#IDLE}
     * when nothing is running.
     */
    public MobBehaviorState animationState() {
        Behavior leader = leader();
        return leader == null ? MobBehaviorState.IDLE : leader.animationState();
    }

    /** Name of the most urgent running behaviour, for the debug overlay. */
    public String activeName() {
        Behavior leader = leader();
        return leader == null ? "none" : leader.debugName();
    }

    /** Whether {@code behavior} is currently running. Test seam and debug aid. */
    public boolean isRunning(Behavior behavior) {
        for (int i = 0; i < behaviors.size(); i++) {
            if (behaviors.get(i) == behavior) return MindsAbi.sbg_mind_does(mind.handle(), i) != 0;
        }
        return false;
    }

    /** The running behaviours, in the order they started. */
    public List<Behavior> runningBehaviors() {
        try (Scratch s = Scratch.open()) {
            MemorySegment running = s.bytes(4L * Math.max(1, behaviors.size()));
            int n = MindsAbi.sbg_mind_doing(mind.handle(), running, behaviors.size());
            List<Behavior> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) out.add(behaviors.get(running.getAtIndex(ValueLayout.JAVA_INT, i)));
            return List.copyOf(out);
        }
    }

    private Behavior leader() {
        int index = MindsAbi.sbg_mind_leader(mind.handle());
        return index == GameAbi.SBG_NONE ? null : behaviors.get(index);
    }

    // ---- What the mind asks ------------------------------------------------------------------------

    @Override
    public boolean canBegin(int which) { return behaviors.get(which).canStart(context); }
    @Override
    public boolean goesOn(int which) { return behaviors.get(which).shouldContinue(context); }
    @Override
    public void begin(int which) { behaviors.get(which).start(context); }
    @Override
    public void tick(int which, float seconds) { behaviors.get(which).tick(context, seconds); }
    @Override
    public void end(int which) { behaviors.get(which).stop(context); }
    @Override
    public int shows(int which) { return behaviors.get(which).animationState().ordinal(); }
    @Override
    public void hurt(int which, float damage) { behaviors.get(which).onDamaged(context, damage); }
    @Override
    public float chance() { return context.random().nextFloat(); }
}
