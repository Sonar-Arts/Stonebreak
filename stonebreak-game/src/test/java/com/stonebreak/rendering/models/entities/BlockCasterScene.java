package com.stonebreak.rendering.models.entities;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.container.ChestRegistry;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import com.stonebreak.world.World;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

/** The game's animated blocks over their shipped models, without GL: what they cast goes to a mocked model renderer. */
public final class BlockCasterScene {
    public final AnimatedBlockRenderer renderer;
    /** Gets the model of every block that is posed. */
    public final SbeEntityRenderer models;
    private int version;

    public BlockCasterScene() {
        SBOBlockRegistry blocks = new SBOBlockRegistry();
        assertTrue(blocks.scanAndLoad() > 0, "the shipped blocks load");
        BlockRegistry.getInstance().loadFrom(blocks);
        SBOBlockBridge bridge = new SBOBlockBridge();
        bridge.initialize(blocks);
        try (var made = mockConstruction(SbeEntityRenderer.class)) {
            renderer = new AnimatedBlockRenderer();
            models = made.constructed().getFirst();
            renderer.initialize(bridge);
        }
    }

    /** Every block type drawn by the animated renderer. */
    public static List<BlockType> animatedTypes() {
        return BlockRegistry.getInstance().all().stream().map(e -> BlockType.getByObjectId(e.objectId()))
                .filter(AnimatedBlockRegistry::isAnimatedType).distinct().toList();
    }

    /** A world holding {@code blocks} and nothing else. */
    public World world(Map<BlockPos, BlockType> blocks) {
        World world = mock(World.class);
        AnimatedBlockRegistry registry = mock(AnimatedBlockRegistry.class);
        when(registry.positions()).thenReturn(blocks.keySet());
        when(registry.version()).thenReturn(++version);
        when(world.getAnimatedBlockRegistry()).thenReturn(registry);
        when(world.getChestRegistry()).thenReturn(mock(ChestRegistry.class));
        when(world.getBlockAt(anyLong(), anyLong(), anyLong())).thenAnswer(at -> blocks.getOrDefault(
                new BlockPos(at.<Long>getArgument(0).intValue(), at.<Long>getArgument(1).intValue(), at.<Long>getArgument(2).intValue()), BlockType.AIR));
        return world;
    }
}
