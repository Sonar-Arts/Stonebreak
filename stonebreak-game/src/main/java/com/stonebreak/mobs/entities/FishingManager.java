package com.stonebreak.mobs.entities;

import com.stonebreak.abi.Dice;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Random;

/**
 * Resolves a fishing catch. When the angler reels in while a fish is biting, this rolls the
 * loot table and spawns the caught item as an {@link ItemDrop} that arcs back toward the
 * angler.
 *
 * <p>Server-side (#341): the server owns the bobber, so it decides whether a fish is biting,
 * rolls the loot and spawns the drop in the bobber's own (server) world, from where it
 * replicates to every client and is picked up through the normal server path. The client
 * only sends the rod-use request.
 */
public final class FishingManager {

    /** Null = each catch is rolled with its bobber's own chance. */
    private final Random rng;

    public FishingManager() {
        this(null);
    }

    /** Seeded loot rolls (tests). */
    public FishingManager(Random rng) {
        this.rng = rng;
    }

    /**
     * Resolves the reel-in of {@code bobber} by an angler standing at {@code anglerPos}. Spawns
     * the caught item into {@code entityManager} (the bobber's world) only when a fish is
     * currently biting; otherwise does nothing (a plain reel-in with no catch).
     *
     * @return the spawned catch, or null when nothing was caught.
     */
    public ItemDrop tryCatch(FishingBobber bobber, Vector3dc anglerPos, EntityManager entityManager) {
        if (bobber == null || anglerPos == null || entityManager == null || !bobber.isFishBiting()) {
            return null;
        }

        try (Scratch s = Scratch.open()) {
            MemorySegment angler = s.point(anglerPos), speed = s.bytes(12);
            int item = rng == null ? reelIn(bobber, angler, MemorySegment.NULL, speed) : Dice.lend(rng, dice -> reelIn(bobber, angler, dice, speed));
            ItemDrop drop = ItemDrop.createDropWithVelocity(entityManager.getWorld(), bobber.getPosition(), new ItemStack(ItemType.getById(item), 1),
                new Vector3f(speed.getAtIndex(ValueLayout.JAVA_FLOAT, 0), speed.getAtIndex(ValueLayout.JAVA_FLOAT, 1), speed.getAtIndex(ValueLayout.JAVA_FLOAT, 2)));
            entityManager.addEntity(drop);
            return drop;
        }
    }

    private static int reelIn(FishingBobber bobber, MemorySegment angler, MemorySegment dice, MemorySegment speed) {
        return EntityHost.check(ThingsAbi.sbg_bobber_catch(bobber.handle(), GameContent.handle(), angler, dice, speed));
    }
}
