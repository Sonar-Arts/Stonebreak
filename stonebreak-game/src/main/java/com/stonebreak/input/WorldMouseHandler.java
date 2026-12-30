package com.stonebreak.input;

import com.stonebreak.blocks.stalagmite.StalagmiteInteraction;
import com.stonebreak.rendering.player.items.StaffHead;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.blueberrybush.BlueberryBushInteraction;
import com.stonebreak.blocks.blueberrybush.BlueberryBushPlanting;
import com.stonebreak.blocks.door.DoorInteraction;
import com.stonebreak.core.Game;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.sheep.SheepShearing;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.player.Player;

import static com.openmason.engine.input.InputCodes.MOUSE_BUTTON_LEFT;
import static com.openmason.engine.input.InputCodes.MOUSE_BUTTON_MIDDLE;
import static com.openmason.engine.input.InputCodes.MOUSE_BUTTON_RIGHT;
import static com.openmason.engine.input.InputCodes.PRESS;
import static com.openmason.engine.input.InputCodes.RELEASE;

/**
 * World interaction clicks while PLAYING: left-click attack, right-click item
 * use (bow, staff, fishing rod, food) and block interaction (workbench,
 * furnace, door, placement), plus the bow release on right-button up.
 */
final class WorldMouseHandler {

    // Staff fire-bolt cast cooldown so right-click spam can't flood the world
    // with projectiles. Minimum 0.4s between casts.
    private static final long STAFF_CAST_COOLDOWN_NANOS = 400_000_000L;
    private long lastFireBoltCastNanos = 0L;

    /** Handles a mouse button event that reached the world (no UI consumed it, state is PLAYING). */
    void handleMouseButton(int button, int action) {
        Player player = Game.getPlayer();
        if (player == null) {
            return;
        }

        if (action == PRESS) {
            if (player.getConstrained().refuses(player)) {
                return; // held in talons: no swing, no use, no sorting
            }
            if (button == MOUSE_BUTTON_LEFT) {
                handleAttack(player);
            } else if (button == MOUSE_BUTTON_RIGHT) {
                handleUse(player);
            } else if (button == MOUSE_BUTTON_MIDDLE) {
                // Inventory Tweaks-style: sort the inventory anywhere, even mid-world.
                player.getInventory().sortInventory();
            }
        } else if (action == RELEASE && button == MOUSE_BUTTON_RIGHT) {
            handleBowRelease(player);
        }
    }

    /**
     * Left press: swing, and strike the first living entity under the crosshair. Does nothing
     * while the previous swing is still cooling down. Block breaking is continuous, handled per-frame.
     */
    private void handleAttack(Player player) {
        if (!player.tryStartAttackSwing()) {
            return;
        }
        EntityManager em = Game.getEntityManager();
        if (em != null) {
            // Remote players and decoys are not melee targets until PvP exists (#343/#374):
            // a swing passes through them to whatever stands behind.
            LivingEntity target = player.getRaycastEngine().raycastEntity(em, Player::isCombatTarget);
            // Someone else's Glint orb of light in front of the target (or with nothing behind it) is put out.
            if (com.stonebreak.mobs.entities.LightOrbStrike.tryMelee(player, em, target)) {
                return;
            }
            if (target != null) {
                player.attackEntity(target);
            } else {
                com.stonebreak.vehicles.VehicleInteraction.tryHit(player);
            }
        }
    }

    /** Right press: held-item actions first (bow/staff/rod/food), then block interaction/placement. Package-private for tests. */
    void handleUse(Player player) {
        ItemStack held = player.getInventory().getSelectedHotbarSlot();

        // A boat under the crosshair takes the click whatever is in hand: climb in.
        if (com.stonebreak.vehicles.VehicleInteraction.tryBoard(player)) {
            return;
        }
        if (com.stonebreak.vehicles.VehicleInteraction.tryPlace(player, held)) {
            return;
        }

        // Bow → start drawing (no attack swing).
        if (!held.isEmpty() && held.getItem() == ItemType.BOW) {
            player.startBowDraw();
            return;
        }

        player.startUseAnimation(); // Animate for interaction attempts as well (ACTION_USE until refined)

        if (!held.isEmpty() && held.getItem() == ItemType.STAFF) {
            castFireBolt(player);
            return;
        }

        if (!held.isEmpty() && held.getItem() == ItemType.FISHING_ROD) {
            useFishingRod(player, held);
            return;
        }

        // A blueberry aimed at grass plants a bush instead of being eaten.
        if (!held.isEmpty() && BlueberryBushPlanting.isBerryItem(held.getItem()) && isAimingAtGrass(player)) {
            interactOrPlaceBlock(player);
            return;
        }

        // Raw meat (anything smeltable) aimed at a campfire goes on the fire instead of being eaten.
        if (!held.isEmpty() && tryCookOnCampfire(player, held)) {
            return;
        }

        // Food aimed at a meat rack hangs on its hooks instead of being eaten.
        if (!held.isEmpty() && tryHangOnMeatRack(player, held)) {
            return;
        }

        // Food consumption takes priority over block placement; a full-health player can't eat.
        if (!held.isEmpty() && held.isFood() && !player.isFullHealth()) {
            ItemType foodType = held.asItemType();
            if (foodType != null && foodType.getHealAmount() > 0) {
                player.markAction(com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_EAT);
                player.heal(foodType.getHealAmount());
                // Consume via removeItem so its depletion auto-switch moves the
                // next matching stack into the selected slot (#64/#355); the server
                // replays the same debit + switch on its replica (#334).
                int foodId = held.getBlockTypeId();
                player.getInventory().removeItem(held.getItem(), 1);
                MultiplayerSession.sendConsumeHeld(foodId);
                return;
            }
        }

        // Shears shear the sheep under the crosshair (before block placement).
        if (!held.isEmpty() && SheepShearing.tryShear(player, held)) {
            return;
        }

        interactOrPlaceBlock(player);
    }

    /**
     * Staff fire bolt, rate-limited: leaves the staff head, aimed at the crosshair.
     * Server-authoritative spawn with a local fallback when sessionless.
     */
    private void castFireBolt(Player player) {
        long now = System.nanoTime();
        if (now - lastFireBoltCastNanos < STAFF_CAST_COOLDOWN_NANOS) {
            return;
        }
        Vector3d spawnPos = player.getRaycastEngine().launchOrigin(StaffHead.world(player));
        Vector3f dir = player.getRaycastEngine().aimDirectionFrom(spawnPos);
        if (!MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_FIRE_BOLT, spawnPos, dir)) {
            EntityManager em = Game.getEntityManager();
            if (em != null) {
                em.spawnFireBolt(spawnPos, dir);
            }
        }
        lastFireBoltCastNanos = now;
    }

    /**
     * Fishing rod: the SERVER casts a bobber or reels the out one in, rolling for a catch it
     * spawns in the server world (#341) — the bobber and any catch reach us as replicated
     * entities. The rod's cast/reeled-in flip is predicted on the mirror; the server's answering
     * sync confirms it (or undoes a refused use). Without a session there is no server, so the
     * rod does nothing.
     */
    private void useFishingRod(Player player, ItemStack rod) {
        Vector3f dir = player.getRaycastEngine().aimDirection();
        Vector3d pos = player.getRaycastEngine().eyeOrigin();
        if (!MultiplayerSession.sendFishingRodUse(pos, dir)) {
            return;
        }
        boolean cast = ItemType.FISHING_ROD_STATE_CAST.equals(rod.getState());
        rod.setState(cast ? ItemType.FISHING_ROD_STATE_REELED_IN : ItemType.FISHING_ROD_STATE_CAST);
        if (cast) {
            player.setActiveBobber(null); // the server retires it; the line goes at once
        }
    }

    private static boolean tryCookOnCampfire(Player player, ItemStack held) {
        if (!com.stonebreak.blocks.campfire.CampfireState.isCookable(
                Game.getInstance().getSmeltingManager(), held.getItem())) {
            return false; // nothing to cook: no need to look for a fire
        }
        Vector3i target = player.raycast();
        return target != null
                && Game.getWorld().getBlockAt(target.x, target.y, target.z) == BlockType.CAMPFIRE
                && com.stonebreak.blocks.campfire.CampfireInteraction.tryCook(player, held, target.x, target.y, target.z);
    }

    private static boolean tryHangOnMeatRack(Player player, ItemStack held) {
        if (!com.stonebreak.blocks.meatrack.MeatRackState.accepts(held.getItem())) {
            return false; // not food: no need to look for a rack
        }
        Vector3i target = player.raycast();
        return target != null
                && Game.getWorld().getBlockAt(target.x, target.y, target.z) == BlockType.MEAT_RACK
                && com.stonebreak.blocks.meatrack.MeatRackInteraction.tryHang(player, held, target.x, target.y, target.z);
    }

    private static boolean isAimingAtGrass(Player player) {
        Vector3i target = player.raycast();
        return target != null
                && BlueberryBushPlanting.canPlantOn(Game.getWorld().getBlockAt(target.x, target.y, target.z));
    }

    /** Interactable blocks (workbench/furnace/door) open/toggle; anything else falls through to placement. */
    private void interactOrPlaceBlock(Player player) {
        Vector3i targetedBlockPos = player.raycast();
        if (targetedBlockPos == null) {
            // Targeting air or out of range, try to place block (normal behavior).
            player.placeBlock();
            return;
        }

        BlockType targetedBlockType = Game.getWorld().getBlockAt(targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z);
        if (targetedBlockType == BlockType.WORKBENCH) {
            Game.getInstance().useWorkbench(
                    new com.stonebreak.util.BlockPos(targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z));
        } else if (targetedBlockType == BlockType.CHEST) {
            Game.getInstance().openChestScreen(
                    new com.stonebreak.util.BlockPos(targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z));
        } else if (targetedBlockType == BlockType.FURNACE) {
            Game.getInstance().openFurnaceScreen(
                    new com.stonebreak.util.BlockPos(targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z));
        } else if (targetedBlockType == BlockType.LIMESTONE_STALAGMITE
                && StalagmiteInteraction.tryGrow(player, targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z)) {
            // Watered with a full bucket: grew one size.
        } else if (com.stonebreak.blocks.farming.HoeInteraction.tryTill(
                player, targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z)) {
            // Tilled the soil with a hoe.
        } else if (targetedBlockType == BlockType.BLUEBERRY_BUSH
                && BlueberryBushInteraction.tryHarvest(player, targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z)) {
            // Picked a ripe bush: it goes back to Mature instead of breaking.
        } else if (targetedBlockType == BlockType.MEAT_RACK
                && player.getInventory().getSelectedHotbarSlot().isEmpty()
                && com.stonebreak.blocks.meatrack.MeatRackInteraction.tryTake(
                        targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z)) {
            // Empty-handed: took the food off the last filled hook.
        } else if (targetedBlockType == BlockType.CAMPFIRE
                && player.getInventory().getSelectedHotbarSlot().isEmpty()
                && com.stonebreak.player.combat.arcanist.ArcanistAbilityController.isArcanist(player.getCharacterStats())) {
            // Empty-handed Arcanist: rest by the fire (cooking with food in hand is handled before this).
            Game.getInstance().openRuneScreen(com.stonebreak.ui.runes.RuneScreenController.Source.CAMPFIRE);
        } else if (targetedBlockType == BlockType.BED) {
            // Lie down (or get up): the server owns who is asleep and when the night passes.
            com.stonebreak.blocks.bed.BedInteraction.use(targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z);
        } else if (targetedBlockType == BlockType.OAK_DOOR) {
            // Toggle the door open/closed — plays the target state's one-shot
            // clip and holds the final pose.
            DoorInteraction.toggle(targetedBlockPos.x, targetedBlockPos.y, targetedBlockPos.z);
        } else {
            player.placeBlock();
        }
    }

    /** Right release with a bow: fire if drawn long enough and an arrow is available. */
    private void handleBowRelease(Player player) {
        ItemStack held = player.getInventory().getSelectedHotbarSlot();
        if (held.isEmpty() || held.getItem() != ItemType.BOW) {
            return;
        }
        // Capture speed before releaseAndFire() resets state.
        float arrowSpeed = player.getBowController().getArrowSpeed();
        if (player.getBowController().releaseAndFire() && player.getInventory().hasItem(ItemType.ARROW)) {
            player.getInventory().removeItem(ItemType.ARROW);
            Vector3f dir = player.getRaycastEngine().aimDirection();
            Vector3f vel = new Vector3f(dir).mul(arrowSpeed);
            Vector3d spawnPos = player.getRaycastEngine().eyeOrigin();
            // Server-authoritative spawn (replicated to all); local fallback
            // only when there is no session at all.
            if (!MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_ARROW, spawnPos, vel)) {
                EntityManager em = Game.getEntityManager();
                if (em != null) {
                    em.spawnArrow(spawnPos, vel);
                }
            }
        }
    }
}
