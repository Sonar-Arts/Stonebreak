package com.stonebreak.frozen.living;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.CubeEvents;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/** {@code CubeEntityStore} as it was in Java (#481), without how a list of entities is written. Never edit. */
public final class FrozenCubeEntityStore implements CubeEvents.InstallListener, CubeEvents.SaveHook,
        CubeEvents.UnloadPendingHook, CubeEvents.ColumnReadinessListener {

    private static final Logger LOGGER = Logger.getLogger(FrozenCubeEntityStore.class.getName());

    /** Blob section marking a cube whose column got its initial animals. */
    static final String SECTION_GENERATED = "entities.gen";
    static final byte GENERATED_VERSION = 1;

    private final FrozenEntityManager manager;
    private final World world;

    /** Owner cube -> its entities; rebuilt lazily after the entity set or positions may have changed. */
    private final Map<CubePos, List<FrozenEntity>> index = new HashMap<>();
    private boolean indexStale = true;

    FrozenCubeEntityStore(FrozenEntityManager manager, World world) {
        this.manager = manager;
        this.world = world;
    }

    void register() {
        world.addInstallListener(this);
        world.addSaveHook(this);
        world.addUnloadPendingHook(this);
        world.addColumnReadinessListener(this);
    }

    void unregister() {
        world.removeInstallListener(this);
        world.removeSaveHook(this);
        world.removeUnloadPendingHook(this);
        world.removeColumnReadinessListener(this);
    }

    /** The entity set or positions may have changed: the next hook rebuilds the owner index. */
    void invalidate() {
        indexStale = true;
    }

    // ---- events ---------------------------------------------------------------------------------------------

    @Override
    public void onCubeInstalled(World w, Cube cube) {
        if (!w.isAuthoritative()) {
            return;
        }
        manager.generated(cube, cube.blobSection(SECTION_GENERATED) != null);
        byte[] section = cube.blobSection("entities");
        if (section == null) {
            return;
        }
        manager.restore(cube.pos(), section);
        invalidate();
    }

    @Override
    public void onCubeSave(World w, Cube cube) {
        if (!w.isAuthoritative()) {
            return;
        }
        List<FrozenEntity> owned = ownedBy(cube.pos());
        List<FrozenEntity> records = new ArrayList<>(owned.size());
        for (FrozenEntity entity : owned) {
            if (!entity.isAlive() || !entity.isPersistent() || entity.isNetworkShadow() || manager.isLeaving(entity)) {
                continue;
            }
            records.add(entity);
        }
        cube.putBlobSection("entities", manager.keep(cube.pos(), records));
        if (manager.generated(cube) && cube.blobSection(SECTION_GENERATED) == null) {
            cube.putBlobSection(SECTION_GENERATED, new byte[]{GENERATED_VERSION});
        }
    }

    /** The world already ran {@link #onCubeSave} for this cube; the entities leave with it. */
    @Override
    public void onCubeUnloadPending(World w, Cube cube) {
        if (!w.isAuthoritative()) {
            return;
        }
        for (FrozenEntity entity : ownedBy(cube.pos())) {
            if (!entity.isNetworkShadow() && entity.getType() != FrozenEntityType.REMOTE_PLAYER) {
                manager.removeEntity(entity);
            }
        }
        index.remove(cube.pos());
    }

    /**
     * The cube stays after all: its entities come back from the section {@link #onCubeSave} wrote at pending
     * (removed entities are already gone or leaving, so nothing is doubled - exactly an unload + reload).
     */
    @Override
    public void onCubeUnloadCancelled(World w, Cube cube) {
        onCubeInstalled(w, cube);
    }

    @Override
    public void onColumnReady(World w, long cx, long cz) {
        if (!w.isAuthoritative()) {
            return;
        }
        long centerX = (cx << WorldConfiguration.CUBE_SHIFT) + WorldConfiguration.CUBE_EDGE / 2;
        long centerZ = (cz << WorldConfiguration.CUBE_SHIFT) + WorldConfiguration.CUBE_EDGE / 2;
        long surface = w.topY(centerX, centerZ) - 1;
        if (!WorldConfiguration.inBounds(surface)) {
            return;
        }
        Cube surfaceCube = w.getCube(cx, surface >> WorldConfiguration.CUBE_SHIFT, cz);
        if (surfaceCube == null || manager.generated(surfaceCube)) {
            return;
        }
        try {
            manager.firstAnimals(cx, cz);
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Initial animals failed for column (" + cx + ", " + cz + ")", e);
        }
        // Mark every loaded cube of the column: the surface cube of a later visit may be another one.
        for (long cy = WorldConfiguration.MIN_CUBE_Y; cy < WorldConfiguration.MAX_CUBE_Y; cy++) {
            Cube cube = w.getCube(cx, cy, cz);
            if (cube != null) {
                markGenerated(cube);
            }
        }
        invalidate();
    }

    @Override
    public void onColumnUnready(World w, long cx, long cz) {
        // Entities leave with their cubes (UNLOAD_PENDING), not with readiness.
    }

    void markGenerated(Cube cube) {
        manager.generated(cube, true);
        cube.putBlobSection(SECTION_GENERATED, new byte[]{GENERATED_VERSION});
    }

    // ---- ownership ------------------------------------------------------------------------------------------

    /** The entities owned by cube {@code pos} (live + queued), from the owner index. */
    List<FrozenEntity> ownedBy(CubePos pos) {
        if (indexStale) {
            rebuildIndex();
        }
        List<FrozenEntity> owned = index.get(pos);
        return owned != null ? owned : List.of();
    }

    private void rebuildIndex() {
        index.clear();
        for (FrozenEntity entity : manager.getAllEntitiesIncludingPending()) {
            CubePos owner = ownerCube(world, entity.getX(), entity.getY(), entity.getZ());
            if (owner != null) {
                index.computeIfAbsent(owner, p -> new ArrayList<>()).add(entity);
            }
        }
        indexStale = false;
    }

    /**
     * The loaded cube owning a body at (x, y, z): its own cube, else (known air over the column's loaded
     * cubes) the highest loaded cube below it in the column; null when there is none.
     */
    static CubePos ownerCube(World world, double x, double y, double z) {
        long cx = (long) Math.floor(x) >> WorldConfiguration.CUBE_SHIFT;
        long cz = (long) Math.floor(z) >> WorldConfiguration.CUBE_SHIFT;
        long cy = Math.min((long) Math.floor(y) >> WorldConfiguration.CUBE_SHIFT, WorldConfiguration.MAX_CUBE_Y - 1L);
        for (long c = cy; c >= WorldConfiguration.MIN_CUBE_Y; c--) {
            if (world.hasCube(cx, c, cz)) {
                return new CubePos(cx, c, cz);
            }
        }
        return null;
    }
}
