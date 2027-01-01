package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/** Blocks of one kind that lie about ({@link Drop}), drawn as a small one. */
public class BlockDrop extends Drop {

    private final BlockType blockType;

    public BlockDrop(World world, Vector3dc position, BlockType blockType) {
        super(world, position, blockType.getId(), 1, null);
        this.blockType = blockType;
    }

    public static BlockDrop createDrop(World world, Vector3dc position, BlockType blockType) {
        return new BlockDrop(world, position, blockType);
    }

    public static BlockDrop createDropWithVelocity(World world, Vector3dc position, BlockType blockType, Vector3f initialVelocity) {
        BlockDrop drop = new BlockDrop(world, position, blockType);
        drop.setVelocity(initialVelocity);
        return drop;
    }

    @Override
    NetItemStack packed(int count) {
        return new NetItemStack(blockType.getId(), count);
    }

    @Override
    public EntityType getType() {
        return EntityType.BLOCK_DROP;
    }

    public BlockType getBlockType() {
        return blockType;
    }
}
