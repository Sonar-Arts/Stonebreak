package com.stonebreak.network.server;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.world.TimeOfDay;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Who is asleep, and when the night is slept through. Server-owned, like the clock it moves: a
 * player gets into a bed with the block-toggle intent (right-click), stays asleep while lying
 * unhurt in the bed's cell (its client steps there), and once <b>every</b> live player has been asleep for
 * {@link #FALL_ASLEEP_TICKS} the world jumps to the next morning ({@link #nextMorning}), which is
 * the next day.
 *
 * <p>The rules are free of the server's types (bodies come in as {@link Body}, beds are checked
 * through a predicate) so they can be tested without a running server. Tick thread only.
 */
public final class SleepCoordinator {

    /** Server ticks (20 Hz) everyone must stay asleep before the night is skipped: 3 seconds. */
    public static final int FALL_ASLEEP_TICKS = 60;
    /** Moving further than this from the bed's cell centre gets a sleeper out of bed, in blocks. */
    public static final double LEAVE_DISTANCE = 0.75;
    /**
     * Server ticks a new sleeper has to arrive in the bed's cell: its own client steps there when it hears it is
     * asleep ({@code PlayerSleepS2C}), and position reports already on the way still say where it stood.
     */
    public static final int SETTLE_TICKS = 40;

    /**
     * A player as the sleep rules see it. {@code counts} is false for players who never hold the
     * night back: the dead, observers and spectators.
     */
    public record Body(int id, double x, double y, double z, float health, boolean counts) { }

    /** What using a bed did. */
    public enum Use { FELL_ASLEEP, GOT_UP, NOT_NIGHT }

    /** What one tick decided: who was woken (moved, hurt, bed gone, left) and whether morning came. */
    public record Tick(List<Integer> woken, boolean morning) { }

    /** {@code x/y/z}: the bed's cell centre, on its floor; {@code settled}: the body has been seen there. */
    private record Sleeper(BlockPos bed, double x, double y, double z, float health, boolean settled, int waited) { }

    private final Map<Integer, Sleeper> sleepers = new LinkedHashMap<>();
    private int everyoneAsleepTicks;

    /** Beds can be slept in from dusk until dawn. */
    public static boolean canSleepAt(long tickOfDay) {
        return tickOfDay >= TimeOfDay.DUSK;
    }

    /** Dawn of the day after {@code totalTicks}' day: where a slept-through night ends. */
    public static long nextMorning(long totalTicks) {
        long day = Math.floorDiv(totalTicks, (long) TimeOfDay.TICKS_PER_DAY);
        return Math.min((day + 1) * TimeOfDay.TICKS_PER_DAY + TimeOfDay.DAWN, TimeOfDay.MAX_TOTAL_TICKS);
    }

    /** {@code body} used the bed at {@code bed}: lies down at night, gets up if already asleep. */
    public Use use(Body body, BlockPos bed, long tickOfDay) {
        if (sleepers.remove(body.id()) != null) {
            everyoneAsleepTicks = 0;
            return Use.GOT_UP;
        }
        if (!canSleepAt(tickOfDay)) {
            return Use.NOT_NIGHT;
        }
        sleepers.put(body.id(), new Sleeper(bed, bed.x() + 0.5, bed.y(), bed.z() + 0.5, body.health(), false, 0));
        everyoneAsleepTicks = 0;
        return Use.FELL_ASLEEP;
    }

    public boolean isSleeping(int playerId) {
        return sleepers.containsKey(playerId);
    }

    public int sleeping() {
        return sleepers.size();
    }

    /** A player left the server (or died): no longer asleep, without a word. */
    public void remove(int playerId) {
        if (sleepers.remove(playerId) != null) {
            everyoneAsleepTicks = 0;
        }
    }

    /** How many of {@code bodies} must be asleep for the night to pass. */
    public static int needed(Collection<Body> bodies) {
        int n = 0;
        for (Body b : bodies) {
            if (b.counts()) {
                n++;
            }
        }
        return n;
    }

    /**
     * One server tick. Wakes sleepers who moved away, were hurt, stopped counting, are gone, or
     * whose bed is no longer a bed; then, with every counting player asleep, counts toward
     * morning. On {@code morning} every sleeper has been woken (they are in {@code woken}) and the
     * caller moves the clock to {@link #nextMorning}.
     */
    public Tick tick(Collection<Body> bodies, long tickOfDay, Predicate<BlockPos> isBed) {
        List<Integer> woken = new ArrayList<>();
        Set<Integer> present = new HashSet<>();
        int counting = 0;
        for (Body b : bodies) {
            present.add(b.id());
            if (b.counts()) {
                counting++;
            }
            Sleeper s = sleepers.get(b.id());
            if (s == null) {
                continue;
            }
            double dx = b.x() - s.x(), dy = b.y() - s.y(), dz = b.z() - s.z();
            boolean away = dx * dx + dy * dy + dz * dz > LEAVE_DISTANCE * LEAVE_DISTANCE;
            // away from the bed: got up once it had settled there, never arrived after the settle window
            boolean left = away && (s.settled() || s.waited() >= SETTLE_TICKS);
            if (left || !b.counts() || b.health() < s.health() || !isBed.test(s.bed())) {
                sleepers.remove(b.id());
                woken.add(b.id());
            } else {
                // healed while asleep: later damage is measured from the higher health
                sleepers.put(b.id(), new Sleeper(s.bed(), s.x(), s.y(), s.z(), Math.max(s.health(), b.health()),
                        s.settled() || !away, away ? s.waited() + 1 : s.waited()));
            }
        }
        sleepers.keySet().removeIf(id -> !present.contains(id));

        if (!sleepers.isEmpty() && !canSleepAt(tickOfDay)) {
            // morning came on its own (or the clock was set): everyone gets up
            woken.addAll(sleepers.keySet());
            sleepers.clear();
        }
        if (sleepers.isEmpty() || sleepers.size() < counting) {
            everyoneAsleepTicks = 0;
            return new Tick(woken, false);
        }
        if (++everyoneAsleepTicks < FALL_ASLEEP_TICKS) {
            return new Tick(woken, false);
        }
        everyoneAsleepTicks = 0;
        woken.addAll(sleepers.keySet());
        sleepers.clear();
        return new Tick(woken, true);
    }
}
