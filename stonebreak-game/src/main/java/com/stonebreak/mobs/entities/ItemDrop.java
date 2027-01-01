package com.stonebreak.mobs.entities;

import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/** Items that lie about ({@link Drop}), in the state they were dropped in: a full bucket is full for whoever takes it. */
public class ItemDrop extends Drop {

    private final ItemStack itemStack;

    public ItemDrop(World world, Vector3dc position, ItemStack itemStack) {
        super(world, position, itemStack.getItem().getId(), itemStack.getCount(), itemStack.getState());
        this.itemStack = itemStack;
    }

    public ItemDrop(World world, Vector3dc position, ItemType itemType, int count) {
        this(world, position, new ItemStack(itemType, count));
    }

    public static ItemDrop createDrop(World world, Vector3dc position, ItemStack itemStack) {
        return new ItemDrop(world, position, itemStack);
    }

    public static ItemDrop createDropWithVelocity(World world, Vector3dc position, ItemStack itemStack, Vector3f initialVelocity) {
        ItemDrop drop = new ItemDrop(world, position, itemStack);
        drop.setVelocity(initialVelocity);
        return drop;
    }

    @Override
    NetItemStack packed(int count) {
        return NetItemStack.of(itemStack, count);
    }

    @Override
    public EntityType getType() {
        return EntityType.ITEM_DROP;
    }

    /** The stack it was made of; how many there are now is {@link #getStackCount}. */
    public ItemStack getItemStack() {
        return itemStack;
    }

    /** Null for a stack of blocks. */
    public ItemType getItemType() {
        return itemStack.asItemType();
    }
}
