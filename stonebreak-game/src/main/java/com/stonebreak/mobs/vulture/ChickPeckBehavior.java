package com.stonebreak.mobs.vulture;

import com.stonebreak.audio.EntitySounds;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import org.joml.Vector3d;

/**
 * All a chick does: sit, beg, and peck whatever is in the nest with it that is not a vulture, one
 * victim at a time.
 */
final class ChickPeckBehavior implements Behavior {

    private static final int PRIORITY = 0;
    private static final float TURN_SPEED = 360f;
    /** Seconds between looks round the nest while nothing is in it. */
    private static final float LOOK_INTERVAL = 0.25f;
    private static final float BEG_MIN_SECONDS = 8f;
    private static final float BEG_MAX_SECONDS = 20f;

    private final VultureChick chick;
    private final PreyFinder finder = new PreyFinder();
    private final Vector3d at = new Vector3d();

    private Prey victim;
    private float lookIn;
    /** Until the next peck may start. */
    private float readyIn;
    /** How far into a peck it is, or -1 when it is not pecking. */
    private float pecking = -1f;
    private boolean landed;
    private float begIn;
    /** Seconds it stays awake yet with nothing in the nest. */
    private float awakeFor;
    private boolean asleep;

    ChickPeckBehavior(VultureChick chick) {
        this.chick = chick;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public boolean canStart(AiContext context) {
        return true;
    }

    @Override
    public void start(AiContext context) {
        // Out of step with its siblings, which hatched on the same tick: their blows would land as one.
        readyIn = context.randomBetween(0f, VultureTuning.PECK_INTERVAL);
        begIn = context.randomBetween(0f, BEG_MAX_SECONDS);
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        context.steering().stopMoving();
        lookIn -= deltaTime;
        readyIn -= deltaTime;
        if (lookIn <= 0f) {
            lookIn = LOOK_INTERVAL;
            victim = findVictim(context);
        }
        Vector3d where = victim != null ? victim.feet(at) : null;
        awakeFor = where != null ? VultureTuning.WAKE_SECONDS : awakeFor - deltaTime;
        // It sleeps while its parent is home on guard, and wakes for anything that gets into the nest.
        asleep = awakeFor <= 0f && pecking < 0f && !VultureHuntBehavior.isHuntingTime(context.world());
        if (asleep) {
            return;
        }
        context.facePoint(where, TURN_SPEED);

        if (pecking >= 0f) {
            peck(context, deltaTime);
        } else if (where != null && readyIn <= 0f) {
            pecking = 0f;
            landed = false;
            readyIn = VultureTuning.PECK_INTERVAL;
        } else if (where == null) {
            beg(context, deltaTime);
        }
    }

    private Prey findVictim(AiContext context) {
        Vector3d self = chick.getPosition();
        return PreyFinder.nearestInNest(finder.around(context.world(), context.players(), self,
                VultureTuning.PECK_REACH + 1f), chick.den(), self);
    }

    private void peck(AiContext context, float deltaTime) {
        pecking += deltaTime;
        if (!landed && pecking >= VultureTuning.PECK_LANDS_AT) {
            landed = true;
            victim = findVictim(context); // whoever is still there when the beak comes down
            if (victim != null) {
                victim.peck(CombatRolls.attack(chick.random(), VultureTuning.PECK).amount(), chick.getPosition());
            }
            chick.emit(VultureChick.EVENT_PECK);
        }
        if (pecking >= VultureTuning.PECK_SECONDS) {
            pecking = -1f;
        }
    }

    private void beg(AiContext context, float deltaTime) {
        begIn -= deltaTime;
        if (begIn <= 0f) {
            begIn = context.randomBetween(BEG_MIN_SECONDS, BEG_MAX_SECONDS);
            chick.emit(EntitySounds.EVENT_AMBIENT);
        }
    }

    @Override
    public MobBehaviorState animationState() {
        if (pecking >= 0f) {
            return MobBehaviorState.PECK;
        }
        return asleep ? MobBehaviorState.SLEEPING : MobBehaviorState.IDLE;
    }

    @Override
    public String debugName() {
        return "Peck";
    }
}
