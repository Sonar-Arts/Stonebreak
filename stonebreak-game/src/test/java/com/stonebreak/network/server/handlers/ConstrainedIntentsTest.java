package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.server.ServerConnection;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.status.StatusEffectBits;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.network.packet.entity.DecoyCastC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.EntityKnockbackC2S;
import com.stonebreak.network.packet.entity.EntityStatusEffectC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.entity.RuneCastC2S;
import com.stonebreak.network.packet.entity.RuneHoldC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.InventorySyncS2C;
import com.stonebreak.network.packet.player.PlayerDamageC2S;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What the server refuses a player held in talons, and that each refusal corrects their client. */
class ConstrainedIntentsTest {

    private static final int ID = 4;

    private final World world = mock(World.class);
    private final ServerWorldContext ctx = mock(ServerWorldContext.class);
    private final DireVulture vulture = new DireVulture(null, new Vector3d(0, 66, 0));
    private ConstrainedIntents intents;
    private ServerPlayer player;

    @BeforeEach
    void held() {
        when(ctx.world()).thenReturn(world);
        ServerBlockHandler blocks = new ServerBlockHandler(mock(ServerChunkHandler.class));
        ContainerActionProcessor containers = new ContainerActionProcessor(
                new com.stonebreak.crafting.CraftingManager(), new com.stonebreak.crafting.SmeltingManager());
        intents = new ConstrainedIntents(blocks, new ServerEntityHandler(), containers);
        player = new ServerPlayer(mock(ServerConnection.class), ID);
        player.markHandshakeDone();
        player.updateState(0, 64, 0, 0f, 0f);
        player.setCaptor(vulture);
        vulture.holdPlayer(ID);
    }

    private boolean refused(Packet packet) {
        return intents.refuse(player, packet, ctx);
    }

    private <T extends Packet> List<T> sent(Class<T> type) {
        ArgumentCaptor<Packet> packets = ArgumentCaptor.forClass(Packet.class);
        verify(player.connection(), atLeast(0)).send(packets.capture(), anyBoolean());
        return packets.getAllValues().stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static RuneCastC2S cast(RuneType... runes) {
        return new RuneCastC2S(1, 0, 64, 0, 1f, 0f, 0f, 1f, false, List.of(runes));
    }

    private static EntityStatusEffectC2S effect(StatusEffectType type) {
        return new EntityStatusEffectC2S(9, (byte) StatusEffectBits.wireId(type), 1f, 1f);
    }

    private static final BlockChangeC2S PLACE = new BlockChangeC2S(1, 64, 0,
            (short) BlockType.STONE.getId(), (short) BlockType.AIR.getId());

    @Test
    void aFreePlayerIsRefusedNothing() {
        vulture.openTalons();
        assertFalse(refused(PLACE));
        assertFalse(refused(new HotbarSelectC2S(5)));
        assertFalse(refused(cast(RuneType.FIRE, RuneType.PROJECTILE)));
    }

    @Test
    void blowsAndTheirSideEffectsAreRefused() {
        assertTrue(refused(new EntityDamageC2S(9, 4f, (byte) 0, (byte) 0, (byte) 0, false)));
        assertTrue(refused(new EntityKnockbackC2S(9, 1f, 0f, 3f, 1f)));
        assertTrue(refused(new PlayerDamageC2S(5, 4f, (byte) 0, (byte) 0, (byte) 0, false)));
        assertTrue(refused(new DecoyCastC2S()));
        assertTrue(refused(effect(StatusEffectType.STUNNED)));
    }

    @Test
    void whatAlreadyLiesOnTheGroundGoesOnWorking() {
        assertFalse(refused(effect(StatusEffectType.BURNING)), "Rampage's trail");
        assertFalse(refused(effect(StatusEffectType.ARMOR_BREAK)), "the Skull Crusher's crater");
        assertFalse(refused(effect(StatusEffectType.ROOT)), "a Snare");
    }

    @Test
    void onlyAreaSpellsGoOff() {
        assertFalse(refused(cast(RuneType.FIRE, RuneType.RADIUS)));
        assertFalse(refused(cast(RuneType.FIRE)));
        assertFalse(refused(new RuneHoldC2S(1, true)), "a held area may be held");
        assertTrue(refused(cast(RuneType.FIRE, RuneType.PROJECTILE)));
        assertTrue(refused(cast(RuneType.FIRE, RuneType.RADIUS, RuneType.PROJECTILE)));
        assertTrue(refused(cast(RuneType.PROJECTILE)), "no spelling at all");
    }

    @Test
    void projectilesOfEveryKindAreRefusedAndTheArrowGivenBack() {
        byte[] kinds = {ProjectileSpawnC2S.KIND_ARROW, ProjectileSpawnC2S.KIND_FIRE_BOLT,
                ProjectileSpawnC2S.KIND_CALTROP, ProjectileSpawnC2S.KIND_RUNE_BOLT,
                ProjectileSpawnC2S.KIND_RUNE_CONE, ProjectileSpawnC2S.KIND_LIGHT_ORB};
        for (byte kind : kinds) {
            assertTrue(refused(new ProjectileSpawnC2S(kind, 0, 65, 0, 1f, 0f, 0f, new float[0])), "kind " + kind);
        }
        assertEquals(kinds.length, sent(InventorySyncS2C.class).size());
    }

    @Test
    void theHotbarIsLockedAndTheClientToldItsSlot() {
        player.inventory().selectHotbarSlot(2);
        assertFalse(refused(new HotbarSelectC2S(2)), "no change");
        assertTrue(refused(new HotbarSelectC2S(6)));
        assertEquals(2, player.inventory().selectedHotbarSlot());
        assertEquals(1, sent(InventorySyncS2C.class).size());
    }

    @Test
    void aRefusedEditIsPutBack() {
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(BlockType.AIR);
        assertTrue(refused(PLACE));
        BlockChangeS2C revert = sent(BlockChangeS2C.class).get(0);
        assertEquals(1, revert.x());
        assertEquals(BlockType.AIR.getId(), revert.blockTypeId());
        assertEquals(1, sent(InventorySyncS2C.class).size(), "and the block spent on it");
        assertTrue(refused(new BlockBreakStartC2S(1, 64, 0)));
        assertTrue(refused(new BlockToggleC2S(1, 64, 0)));
    }

    @Test
    void itemsStayWhereTheyAreButAClosingScreenPutsTheCarriedStackBack() {
        assertTrue(refused(inventoryAction(ContainerActionC2S.Action.TAKE_ALL)));
        assertTrue(refused(inventoryAction(ContainerActionC2S.Action.DROP_CARRIED)));
        assertFalse(refused(inventoryAction(ContainerActionC2S.Action.DEPOSIT_CARRIED)));
        assertTrue(refused(VehicleActionC2S.on(VehicleActionC2S.BOARD, 3)));
    }

    @Test
    void reportsStillArrive() {
        assertFalse(refused(new PlayerStateC2S(0, 70, 0, 0f, 0f, (short) 0, (byte) 0)));
    }

    private static ContainerActionC2S inventoryAction(byte action) {
        return new ContainerActionC2S(0, 0, 0, ContainerActionC2S.ContainerKind.INVENTORY,
                ContainerActionC2S.Region.PLAYER_HOTBAR, (byte) 0, action, (short) 1, false);
    }
}
