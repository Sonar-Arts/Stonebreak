package com.stonebreak.util;

import com.stonebreak.items.Item;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.Drop;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.world.World;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** For tests: what falls in a world is told here, and goes no further. */
public final class SeenDrops {

    /** One drop that came into the world, with what it is of. */
    @FunctionalInterface
    public interface Sink {
        void dropped(Item item, Drop drop);
    }

    private SeenDrops() {
    }

    public static void in(World world, Sink sink) {
        EntityManager entities = mock(EntityManager.class);
        doAnswer(inv -> {
            Drop drop = inv.getArgument(0);
            sink.dropped(drop instanceof BlockDrop block ? block.getBlockType() : ((ItemDrop) drop).getItemStack().getItem(), drop);
            return null;
        }).when(entities).addEntity(any());
        world.setEntityManager(entities);
    }
}
