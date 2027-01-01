package com.stonebreak.mobs.entities.ai.nav;

import com.openmason.engine.nav.GroundProfile;
import com.openmason.engine.nav.NavPath;
import com.openmason.engine.nav.NavWorld;
import com.openmason.engine.physics.PhysicsWorld;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_paths_load;
import com.stonebreak.abi.MindsAbi.sbg_reached;
import com.stonebreak.abi.MindsAbi.sbg_way;
import com.stonebreak.abi.MindsAbi.sbg_way_found;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.world.World;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * A world's mob path searching ({@code sbg_paths}, {@code stonebreak/minds.h}): searches over the cells that bodies collide with, so a route and the
 * mob walking it can never disagree about a block.
 *
 * <p><b>When searches run.</b> Agents queue them; {@link #step} runs them on the world's simulation
 * thread — the tick of the world's entities does it — at most {@link #STEP_EXPANSION_BUDGET} expansions per
 * tick (a started search always finishes within its own limit). A route asked for in one tick is
 * adopted the next. Over {@link #DEFAULT_MAX_IN_FLIGHT} queued searches the service refuses more, and
 * a refused agent simply asks again after its own back-off, so load sheds instead of piling up.
 */
public final class PathfindingService implements AutoCloseable {

    /**
     * Queued searches allowed. Generous: at the spawner's density a full render distance holds a few
     * hundred mobs, and only the ones actively repathing are ever in here at once.
     */
    public static final int DEFAULT_MAX_IN_FLIGHT = MindsAbi.SBG_PATHS_MOST;

    /**
     * Expansions one {@link #step} may spend: about forty full ground searches or eight full air
     * searches — a pathological cave system cannot stretch a tick much past that.
     */
    public static final int STEP_EXPANSION_BUDGET = MindsAbi.SBG_PATHS_BUDGET;

    private final MemorySegment handle;
    /** What it reads has to stay. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final Object over;

    private PathfindingService(MemorySegment made, Object over) {
        this.over = over;
        handle = made.reinterpret(Arena.ofAuto(), MindsAbi::sbg_paths_destroy);
    }

    /** The service of {@code world}, over its physics; null when nobody began it and {@code start} is false, or the world is closed. Simulation thread to start it. */
    public static PathfindingService ofWorld(World world, boolean start) {
        Place place = Place.of(world);
        MemorySegment paths = MindsAbi.sbg_place_paths(place.handle(), start ? 1 : 0);
        return paths.address() == 0 ? null : new PathfindingService(paths, place);
    }

    /** The world goes: nobody finds a way in it any more. */
    public static void endIn(World world) {
        MindsAbi.sbg_place_paths_end(Place.of(world).handle());
    }

    /**
     * A service over {@code physics} whose routes stay inside the absolute vertical bounds [minY, maxY)
     * ({@code NavWorld.Y_UNBOUNDED_MIN/MAX} for none).
     */
    public static PathfindingService over(PhysicsWorld physics, long minY, long maxY) {
        MemorySegment paths = MindsAbi.sbg_paths_create(physics.nativeHandle(), minY, maxY);
        if (paths.address() == 0) throw new IllegalStateException(GameLibrary.error());
        return new PathfindingService(paths, physics);
    }

    /** Runs this tick's queued searches; a world's are run by the tick of its entities. */
    public void step() {
        EntityHost.check(MindsAbi.sbg_paths_step(handle));
    }

    // ---- Single questions -------------------------------------------------------------------------------------------------------------------

    /** What the cell is to those who walk: {@code NavWorld.CELL_*}. */
    public int cell(long x, long y, long z) {
        return EntityHost.check(MindsAbi.sbg_paths_cell(handle, x, y, z, MemorySegment.NULL));
    }

    /** How high in the cell one stands or swims, 0 .. 1. */
    public float cellTop(long x, long y, long z) {
        try (Scratch s = Scratch.open()) {
            MemorySegment top = s.bytes(4);
            EntityHost.check(MindsAbi.sbg_paths_cell(handle, x, y, z, top));
            return top.get(ValueLayout.JAVA_FLOAT, 0);
        }
    }

    /** Queues a search; its number, or 0 when it is refused. */
    public long searchGround(NavWorld.GroundQuery q) {
        try (Scratch s = Scratch.open()) {
            MemorySegment way = s.bytes(sbg_way.BYTES);
            sbg_way.set_feet(way, 0, q.feetX());
            sbg_way.set_feet(way, 1, q.feetY());
            sbg_way.set_feet(way, 2, q.feetZ());
            sbg_way.set_goal(way, 0, q.goalX());
            sbg_way.set_goal(way, 1, q.goalY());
            sbg_way.set_goal(way, 2, q.goalZ());
            sbg_way.set_within(way, q.goalRadius());
            sbg_way.set_down(way, q.snapDown());
            sbg_way.set_up(way, q.snapUp());
            sbg_way.set_most(way, q.limits().maxExpansions());
            sbg_way.set_most_cost(way, q.limits().maxCost());
            sbg_way.set_haste(way, q.limits().heuristicWeight());
            sbg_way.set_tall(way, q.limits().verticalBound() ? 1 : 0);
            NavProfiles.write(sbg_way.slice_walk(way, 0), q.profile());
            long id = MindsAbi.sbg_way_ask(handle, way);
            if (id == GameAbi.SBG_ERROR) throw new IllegalStateException(GameLibrary.error());
            return id;
        }
    }

    /** Null while it waits. @throws IllegalArgumentException for a search nobody asked for */
    public NavWorld.Outcome poll(long id) {
        try (Scratch s = Scratch.open()) {
            MemorySegment found = s.bytes(sbg_way_found.BYTES);
            int room = 256;
            MemorySegment points = s.bytes(24L * room);
            int answered = MindsAbi.sbg_way_answer(handle, id, found, points, room);
            if (answered == GameAbi.SBG_ERROR) throw new IllegalArgumentException(GameLibrary.error());
            if (answered == 0) return null;
            int n = sbg_way_found.get_points(found);
            if (n > room) {
                points = s.bytes(24L * n);
                EntityHost.check(MindsAbi.sbg_way_answer(handle, id, found, points, n));
            }
            double[] xyz = new double[n * 3];
            MemorySegment.copy(points, ValueLayout.JAVA_DOUBLE, 0, xyz, 0, xyz.length);
            int how = sbg_way_found.get_how(found);
            return new NavWorld.Outcome(how, NavPath.of(xyz, how == MindsAbi.SBG_WAY_FOUND), sbg_way_found.get_looked_at(found), sbg_way_found.get_cost(found));
        }
    }

    /** Cancels a queued search or forgets a finished one. */
    public void release(long id) {
        EntityHost.check(MindsAbi.sbg_way_forget(handle, id));
    }

    /** Every cell a walker can get to from there, the cheapest first ({@code sbg_paths_reach}). */
    public NavWorld.Reach reachGround(double feetX, double feetY, double feetZ, int snapDown, int snapUp, int radius, int maxCells, float maxCost,
                                      GroundProfile profile) {
        try (Arena arena = Arena.ofConfined(); Scratch s = Scratch.open()) {
            MemorySegment feet = s.bytes(24);
            feet.setAtIndex(ValueLayout.JAVA_DOUBLE, 0, feetX);
            feet.setAtIndex(ValueLayout.JAVA_DOUBLE, 1, feetY);
            feet.setAtIndex(ValueLayout.JAVA_DOUBLE, 2, feetZ);
            MemorySegment out = arena.allocate(sbg_reached.BYTES * maxCells, sbg_reached.ALIGN);
            int n = Math.min(maxCells, EntityHost.check(MindsAbi.sbg_paths_reach(handle, feet, snapDown, snapUp, radius, maxCells, maxCost,
                NavProfiles.write(s, profile), out, maxCells)));
            long[] cells = new long[n * 3];
            int[] parents = new int[n];
            double[] surfaces = new double[n];
            float[] costs = new float[n];
            for (int i = 0; i < n; i++) {
                long at = i * sbg_reached.BYTES;
                cells[i * 3] = sbg_reached.get_x(out, at);
                cells[i * 3 + 1] = sbg_reached.get_y(out, at);
                cells[i * 3 + 2] = sbg_reached.get_z(out, at);
                parents[i] = sbg_reached.get_from(out, at);
                surfaces[i] = sbg_reached.get_y_feet(out, at);
                costs[i] = sbg_reached.get_cost(out, at);
            }
            return new NavWorld.Reach(n, cells, parents, surfaces, costs);
        }
    }

    // ---- How busy it is ---------------------------------------------------------------------------------------------------------------------

    /** Snapshot of service load, for the debug overlay. Any thread. */
    public Stats stats() {
        try (Scratch s = Scratch.open()) {
            MemorySegment load = s.bytes(sbg_paths_load.BYTES);
            MindsAbi.sbg_paths_load_get(handle, load);
            long done = sbg_paths_load.get_done(load);
            return new Stats(sbg_paths_load.get_asked(load), sbg_paths_load.get_refused(load), done, sbg_paths_load.get_failed(load),
                sbg_paths_load.get_partial(load), sbg_paths_load.get_waiting(load), done == 0 ? 0 : sbg_paths_load.get_nanos(load) / done / 1000L);
        }
    }

    public record Stats(long submitted, long rejected, long completed, long failed, long partial,
                        int inFlight, long averageMicros) {
    }

    /** Drops every queued search and result. Idempotent. */
    @Override
    public void close() {
        MindsAbi.sbg_paths_end(handle);
    }

    public boolean isClosed() {
        return MindsAbi.sbg_paths_ended(handle) != 0;
    }
}
