package com.stonebreak.battletest;

import static org.junit.jupiter.api.Assertions.*;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.ui.runes.RuneCraftSpots;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FiringRangeTest {

    private BattleTestSession.Stage stage;
    private EntityManager entities;

    @BeforeEach
    void open() {
        stage = FiringRange.stage();
        entities = new EntityManager(stage.world());
        stage.world().setEntityManager(entities);
        stage.populate().accept(stage.world(), entities);
        entities.update(0.05f);
    }

    @AfterEach
    void close() {
        entities.cleanup();
        stage.world().cleanup();
    }

    @Test
    void ringsStandEveryFiveBlocksOutToThirtyAndNoTargetHidesAnother() {
        List<Vector3d> posts = FiringRange.posts();
        for (int ring = 1; ring <= 6; ring++) {
            double radius = ring * 5;
            assertEquals(8, posts.stream().filter(p -> Math.abs(Math.hypot(p.x, p.z) - radius) < 1e-6).count());
        }
        assertEquals(48, posts.stream().mapToLong(p -> Math.round(Math.toDegrees(Math.atan2(p.z, p.x)) * 10)).distinct().count());
        assertEquals(48, entities.getLivingEntities().size());
    }

    @Test
    void targetsFaceTheMiddle() {
        for (LivingEntity target : entities.getLivingEntities()) {
            Vector3d p = target.getPosition();
            Vector3f front = target.getForwardDirection();
            assertTrue(front.x * -p.x + front.z * -p.z > 0.99 * Math.hypot(p.x, p.z));
        }
    }

    @Test
    void targetsTakeDamageButNeitherMoveNorDie() {
        LivingEntity target = entities.getLivingEntities().getFirst();
        Vector3d post = target.getPosition();
        for (int i = 0; i < 200; i++) {
            float before = target.getHealth();
            assertTrue(target.damage(500f, LivingEntity.DamageSource.PLAYER, DamageType.BLUNT, i, new Vector3d(), false));
            assertEquals(500f, before - target.getHealth(), 0.01f);
            target.applyKnockback(new Vector3f(1, 0, 0), 20f, 5f);
            target.applyStatusEffect(StatusEffectType.BURNING, 5f, 3f);
            entities.update(0.05f);
        }
        assertTrue(target.isAlive());
        assertEquals(target.getMaxHealth(), target.getHealth(), 1f);
        assertEquals(post, target.getPosition());
    }

    @Test
    void theRoomIsClosedSolidAndCannotBeChanged() {
        var world = stage.world();
        assertTrue(world.getBlockAt(0, 0, 0).isSolid());
        assertTrue(world.getBlockAt(36, 5, 0).isSolid());
        assertTrue(world.getBlockAt(-37, 5, 0).isSolid());
        assertEquals(BlockType.AIR, world.getBlockAt(35, 5, -36));
        assertFalse(world.setBlockAt(0, 0, 0, BlockType.AIR, true));
        assertTrue(world.getBlockAt(0, 0, 0).isSolid());
        // The ceiling stops bodies without shading the room.
        assertTrue(world.physics().overlaps(-0.3, 12.5, -0.3, 0.3, 13.5, 0.3,
            com.stonebreak.world.physics.WorldPhysics.PLAYER_MASK));
        assertEquals(1, world.surfaceY(0, 0));
    }

    @Test
    void aCampfireByTheStartIsThereToChangeSpellsAt() {
        var world = stage.world();
        var fire = new BlockPos(FiringRangeWorld.FIRE_X, FiringRangeWorld.FLOOR_Y, FiringRangeWorld.FIRE_Z);
        assertEquals(BlockType.CAMPFIRE, world.getBlockAt(fire.x(), fire.y(), fire.z()));
        assertTrue(world.getAnimatedBlockRegistry().positions().contains(fire), "listed, so it is drawn and lit");
        assertTrue(RuneCraftSpots.near(world, new Vector3d(stage.playerSpawn().position()),
            PlayerConstants.RUNE_CRAFT_SPOT_RADIUS));
    }

    @Test
    void theRoomIsDrawnWhereItCollides() {
        float[] v = FiringRange.mesh().vertices();
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < v.length; i += BattleTestMesh.STRIDE) {
            min = Math.min(min, v[i + 1]);
            max = Math.max(max, v[i + 1]);
            assertTrue(Math.abs(v[i]) <= 36 && Math.abs(v[i + 2]) <= 36);
        }
        assertEquals(1f, min);
        assertEquals(13f, max);
    }
}
