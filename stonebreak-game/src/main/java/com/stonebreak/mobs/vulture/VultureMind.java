package com.stonebreak.mobs.vulture;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What a vulture is up to, and when that changes. Only decisions live here: {@link VultureHuntBehavior}
 * tells it what happened and flies what it decides.
 *
 * <pre>
 * ROOST → SCOUT → STALK → SWOOP → CARRY → RECOVER → SCOUT (or ROOST once the hunting hours are over)
 * ROOST → WARN → STALK → SWOOP → CARRY → RECOVER → ROOST   (guarding the nest from an intruder)
 * </pre>
 *
 * <p>Guarding reuses the hunt's stalk, dive and carry: what differs is the {@linkplain #intruder()
 * intruder}, set while it defends the nest. Carried then, a player is thrown off the peak, not fed to
 * the chicks.
 *
 * <p>A player who hurts a chick is held a grudge against ({@link #avenge}): it drops what it is doing and
 * goes for them, and neither hiding, distance, sunset nor blows make it stop. Only throwing them off
 * settles it, or their death.
 */
final class VultureMind {

    enum State {
        /** On its nest, walking round it on guard, or on the way there. */
        ROOST,
        /** On its nest, drawn up and shrieking at someone who came too near. */
        WARN,
        /** Circling high, looking for prey. */
        SCOUT,
        /** Hanging over prey, waiting for a clear dive. */
        STALK,
        /** Diving at it. */
        SWOOP,
        /** Bringing it home in the talons. */
        CARRY,
        /** Climbing away and circling before it hunts again. */
        RECOVER,
        /** Its nest is gone: flying off for good. */
        LEAVE
    }

    private State state = State.ROOST;
    private float seconds;
    private float recoverFor;
    private Prey prey;
    /** Who it defends the nest from, until they go or are thrown off; null when nobody provoked it. */
    private Prey intruder;
    /** Who hurt its chicks and has not been thrown off for it yet, in the order they did. */
    private final Set<Prey> grudges = new LinkedHashSet<>();
    /** How long the prey has been out of sight or under a roof without a break. */
    private float unseen;
    /** Prey left alone, and for how many seconds yet. */
    private final Map<Prey, Float> ignored = new HashMap<>();

    State state() {
        return state;
    }

    /** Seconds since it took up its current state. */
    float seconds() {
        return seconds;
    }

    /** What it stalks, dives at, carries or warns off; null in any other state. */
    Prey prey() {
        return prey;
    }

    /** Who provoked it, or null. */
    Prey intruder() {
        return intruder;
    }

    /** Whether it is defending its nest rather than hunting. */
    boolean guarding() {
        return intruder != null;
    }

    /** Whether the one it is after hurt a chick: it does not let them go. */
    boolean avenging() {
        return intruder != null && grudges.contains(intruder);
    }

    boolean ignores(Prey candidate) {
        return ignored.containsKey(candidate);
    }

    /** Time passes. A dive or a carry under way at sunset is finished. */
    void tick(float deltaTime, boolean huntingHour, boolean homeStands) {
        seconds += deltaTime;
        ignored.replaceAll((who, left) -> left - deltaTime);
        ignored.values().removeIf(left -> left <= 0f);

        if (!homeStands && !avenging() && state != State.CARRY && state != State.LEAVE) {
            become(State.LEAVE);
            return;
        }
        switch (state) {
            case ROOST -> {
                if (huntingHour && !guarding()) {
                    become(State.SCOUT);
                }
            }
            case WARN -> {
                if (seconds >= VultureTuning.WARN_SECONDS) {
                    defend(prey); // ignored the warning
                }
            }
            case SCOUT, STALK -> {
                if (!huntingHour && !guarding()) {
                    become(State.ROOST);
                }
            }
            case RECOVER -> {
                recoverFor -= deltaTime;
                if (recoverFor <= 0f && avenging()) {
                    defend(intruder);
                } else if (recoverFor <= 0f) {
                    become(huntingHour && !guarding() ? State.SCOUT : State.ROOST);
                }
            }
            case SWOOP, CARRY, LEAVE -> { }
        }
    }

    /** {@code who} came near the nest while it was home: it warns them off. */
    void warn(Prey who) {
        become(State.WARN, who);
    }

    /** It goes for {@code who}, who would not leave its nest alone. */
    void defend(Prey who) {
        intruder = who;
        become(State.STALK, who);
        unseen = 0f;
    }

    /**
     * {@code who} hurt a chick: it goes for them now, whatever else it was after. With somebody in its
     * talons already, or another grudge to settle, it does that first.
     *
     * @return whether its course changed: a new stalk, or a carry that no longer goes to the nest
     */
    boolean avenge(Prey who) {
        boolean busy = avenging();
        if (!grudges.add(who) || state == State.LEAVE) {
            return false;
        }
        if (who.equals(prey) && (state == State.STALK || state == State.SWOOP || state == State.CARRY)) {
            intruder = who; // after them already
            return state == State.CARRY;
        }
        if (busy || state == State.CARRY) {
            return false;
        }
        defend(who);
        return true;
    }

    /** Drops its grudges against whoever is {@code gone}: dead, or no longer in the world. */
    void forget(Predicate<Prey> gone) {
        boolean avenging = avenging();
        grudges.removeIf(gone);
        if (avenging && !avenging()) {
            intruder = nextGrudge();
        }
    }

    private Prey nextGrudge() {
        return grudges.isEmpty() ? null : grudges.iterator().next();
    }

    /** The intruder has gone (or there never was one past a warning): back to its rounds. */
    void calm() {
        intruder = null;
        become(State.ROOST);
    }

    /** It picked {@code found} to hunt. */
    void hunt(Prey found) {
        become(State.STALK, found);
        unseen = 0f;
    }

    /**
     * How the stalk goes. Prey out of sight or under a roof for {@link VultureTuning#LOSE_SECONDS}, or
     * that never gave a chance to dive, has got away; one who hurt a chick never does.
     *
     * @param exposed in plain sight, under open sky
     */
    void watch(float deltaTime, boolean exposed) {
        unseen = exposed ? 0f : unseen + deltaTime;
        if (!avenging()
                && (unseen >= VultureTuning.LOSE_SECONDS || seconds >= VultureTuning.STALK_MAX_SECONDS)) {
            giveUp();
        }
    }

    /** Lets the prey go for a good while and looks for other prey; an intruder who hid, it lets be. */
    void giveUp() {
        if (guarding()) {
            calm();
            return;
        }
        ignore(prey);
        become(State.SCOUT);
    }

    /**
     * The prey died, left, or something else has it: looks for other prey. An intruder it lost sight of
     * for a moment it looks for from its nest, still provoked.
     */
    void lostPrey() {
        become(guarding() ? State.ROOST : State.SCOUT);
    }

    void dive() {
        become(State.SWOOP, prey);
    }

    /** The talons closed on the prey. */
    void grabbed() {
        become(State.CARRY, prey);
    }

    /** The dive missed, was dodged or was broken off, or the prey got out of the talons. */
    void breakOff() {
        if (!guarding()) {
            intruder = nextGrudge();
        }
        recover(guarding() ? VultureTuning.DEFEND_RECOVER_SECONDS : VultureTuning.RECOVER_SECONDS);
    }

    /** The prey was let go over the nest (or, unable to get there, elsewhere); an intruder, off the peak. */
    void delivered() {
        boolean evicted = guarding();
        if (evicted) {
            grudges.remove(intruder);
        }
        ignore(prey);
        intruder = nextGrudge();
        recover(guarding() ? VultureTuning.DEFEND_RECOVER_SECONDS
                : evicted ? VultureTuning.RECOVER_SECONDS : VultureTuning.FED_SECONDS);
    }

    /**
     * It was hit: it climbs away to try again, unless it has its talons full. Hit while it warns, it
     * goes for whoever it was warning. Nothing drives it off whoever hurt a chick.
     */
    void hurt() {
        if (avenging()) {
            return;
        }
        if (state == State.WARN) {
            defend(prey);
        } else if (state == State.RECOVER) {
            recoverFor = Math.max(recoverFor, VultureTuning.RECOVER_SECONDS);
        } else if (state != State.CARRY && state != State.LEAVE) {
            breakOff();
        }
    }

    private void recover(float howLong) {
        become(State.RECOVER);
        recoverFor = howLong;
    }

    private void ignore(Prey who) {
        if (who != null) {
            ignored.put(who, VultureTuning.IGNORE_SECONDS);
        }
    }

    private void become(State next) {
        become(next, null);
    }

    private void become(State next, Prey with) {
        state = next;
        seconds = 0f;
        prey = with;
    }
}
