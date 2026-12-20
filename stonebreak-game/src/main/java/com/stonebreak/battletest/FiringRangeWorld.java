package com.stonebreak.battletest;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import java.util.List;
import org.joml.Vector3f;

/**
 * The firing range's disposable world: a closed room. Floor and walls are real (unbreakable) blocks, so bodies, shots
 * and spells meet them as they meet any ground; they are drawn by the scene's mesh. The ceiling is only a collider: a
 * block there would put the room, and everyone in it, in the dark. A campfire by the start is where an Arcanist changes
 * spells.
 */
final class FiringRangeWorld extends World {

    /** Half the room's side, blocks: the farthest ring is 30 out. */
    static final int HALF_SIZE = 36;
    /** Where feet stand, and the underside of the ceiling. */
    static final int FLOOR_Y = 1, CEILING_Y = 13;

    /** The campfire's cell: behind the player's start and within reach of it. It is low: targets show over it. */
    static final int FIRE_X = 1, FIRE_Z = 2;

    private static final List<float[]> CEILING =
        List.of(new float[] {-HALF_SIZE, CEILING_Y, -HALF_SIZE, HALF_SIZE, CEILING_Y + 1, HALF_SIZE});

    FiringRangeWorld() {
        super(new WorldConfiguration(), 0L, true, TerrainGeneratorType.STANDARD); // detached: no terrain, no saves
        for (int x = -HALF_SIZE - 1; x <= HALF_SIZE; x++) {
            for (int z = -HALF_SIZE - 1; z <= HALF_SIZE; z++) {
                boolean wall = x < -HALF_SIZE || x == HALF_SIZE || z < -HALF_SIZE || z == HALF_SIZE;
                for (int y = FLOOR_Y - 1; y < (wall ? CEILING_Y : FLOOR_Y); y++) {
                    setBlockRaw(x, y, z, BlockType.BEDROCK);
                }
            }
        }
        // Through the block-change funnel, not raw: that is what lists the fire for drawing, light and flames.
        super.setBlockAt(FIRE_X, FLOOR_Y, FIRE_Z, BlockType.CAMPFIRE, false, null);
        setSpawnPosition(0f, FLOOR_Y, 0f);
    }

    @Override
    public boolean isScene() {
        return true;
    }

    @Override
    public boolean isAreaReadyAt(long x, long y, long z) {
        return true;
    }

    /** The room stays as it is: what would be built or dug here is not drawn. */
    @Override
    public boolean setBlockAt(long x, long y, long z, BlockType type, boolean edited, String state) {
        return false;
    }

    @Override
    public List<float[]> getStaticCollisionBoxes(Vector3f position, float range) {
        return CEILING;
    }
}
