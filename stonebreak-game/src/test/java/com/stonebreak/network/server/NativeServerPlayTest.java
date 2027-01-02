package com.stonebreak.network.server;

import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.bed.BedInteraction;
import com.stonebreak.blocks.container.ChestRegistry;
import com.stonebreak.blocks.container.ChestState;
import com.stonebreak.core.GameState;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerViewC2S;
import com.stonebreak.network.packet.player.PlayerStateS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.util.BlockPos;
import com.stonebreak.util.DropUtil;
import com.stonebreak.vehicles.VehicleInteraction;
import com.stonebreak.world.TimeOfDay;
import org.joml.Vector3d;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Java game itself on the native server, over TCP: {@link JoinedGame} is its client as it is, only without a window. Somebody makes a character,
 * sees the land, builds, shares a chest, throws things, rows, sleeps, dies and comes back; a second player, who only speaks the protocol, looks on.
 */
@Tag("integration")
@Tag("data")
@Timeout(value = 240, unit = TimeUnit.SECONDS)
class NativeServerPlayTest {

    private static final int STICK = ItemType.STICK.getId();

    @TempDir
    Path home;

    private NativeServer boot(String world) throws Exception {
        return NativeServer.boot(home.resolve("server"), world);
    }

    private JoinedGame join(NativeServer server, String secret) throws Exception {
        return new JoinedGame(home.resolve("client"), server.port(), "Ann", secret);
    }

    /** The server gives her something, and she has heard of it. */
    private static void give(NativeServer server, JoinedGame ann, Item item, String name, int count) throws Exception {
        int had = ann.holds(item);
        server.give("Ann", name, count);
        ann.until(name, () -> ann.holds(item) == had + count);
    }

    @Test
    void theLandIsTheServersAndBlocksStayWhereTheyWerePut() throws Exception {
        NativeServer server = boot("land");
        try (HarnessClient ben = HarnessClient.join(server, "Ben"); JoinedGame ann = join(server, "")) {
            assertTrue(ann.enter(), "a new player makes a character");
            assertTrue(ann.client().localPlayerId() == ServerWorldContext.stablePlayerIdFor("Ann"));
            ben.reportAtSpawn();
            ann.until("Ben's figure", () -> ann.others().stream().anyMatch(e -> e instanceof RemotePlayer));

            give(server, ann, BlockType.COBBLESTONE, "stonebreak:cobblestone", 10);
            BlockPos first = ann.place(BlockType.COBBLESTONE), second = ann.place(BlockType.COBBLESTONE);
            assertEquals(8, ann.holds(BlockType.COBBLESTONE));
            BlockPos hole = ann.ground().stream().filter(p -> !p.equals(new BlockPos(first.x(), first.y() - 1, first.z()))
                    && !p.equals(new BlockPos(second.x(), second.y() - 1, second.z()))).findFirst().orElseThrow();
            BlockType ground = ann.world().getBlockAt(hole.x(), hole.y(), hole.z());
            System.out.println("mines " + ground.getName() + " at " + hole + ", built at " + first + " and " + second);
            ann.mine(hole);
            ann.play(3); // what was refused would have come back by now, and what is still on its way is there
            assertEquals(BlockType.COBBLESTONE, ann.world().getBlockAt(first.x(), first.y(), first.z()));
            assertEquals(BlockType.AIR, ann.world().getBlockAt(hole.x(), hole.y(), hole.z()));
            assertEquals(8, ann.holds(BlockType.COBBLESTONE), "the server counts as the client does");
            assertTrue(ben.await(PlayerStateS2C.class, s -> s.playerId() == ann.client().localPlayerId(), HarnessClient.PROMPT).isPresent(), "Ben sees Ann move");
            assertNull(server.failure());

            server.close();
            try (SavedWorld saved = new SavedWorld(home.resolve("server"), "land")) {
                assertEquals(BlockType.COBBLESTONE, blockOf(saved, ann, first));
                SavedWorld.Compared c = saved.compare(ann.world());
                System.out.println("compared: " + c);
                assertEquals(List.of(), c.differences());
                assertTrue(c.cubes() > 50 && c.saved() > 0, "there was something to compare: " + c);
            }
        } finally {
            server.close();
        }
    }

    private static BlockType blockOf(SavedWorld saved, JoinedGame like, BlockPos p) throws InterruptedException {
        saved.look(like.world().streamCenters(), List.of(like.world().getCubeAt(p.x(), p.y(), p.z())));
        return saved.world.getBlockAt(p.x(), p.y(), p.z());
    }

    private static String inside(JoinedGame game, BlockPos chest) {
        ChestState s = game.world().getChestRegistry().getOrCreate(chest);
        StringBuilder out = new StringBuilder();
        for (ItemStack i : s.getSlots()) if (i != null && !i.isEmpty()) out.append(i.getItem().getName()).append(' ').append(i.getCount()).append(';');
        return out.toString();
    }

    @Test
    void twoPlayersShareAChest() throws Exception {
        try (NativeServer server = boot("chest"); HarnessClient ben = HarnessClient.join(server, "Ben"); JoinedGame ann = join(server, "")) {
            ann.enter();
            give(server, ann, BlockType.CHEST, "stonebreak:chest", 1);
            give(server, ann, ItemType.STICK, "stonebreak:stick", 12);
            int sticks = ann.holds(ItemType.STICK);
            BlockPos chest = ann.place(BlockType.CHEST);
            ann.play(0.5);

            ann.game().openChestScreen(chest);
            assertEquals(GameState.CHEST_UI, ann.game().getState());
            byte slot = -1;
            for (byte i = 0; i < 9; i++) if (ann.player().getInventory().getHotbarSlot(i).getItem() == ItemType.STICK) slot = i;
            MultiplayerSession.sendContainerAction(chest.x(), chest.y(), chest.z(), ContainerActionC2S.ContainerKind.CHEST, ContainerActionC2S.Region.PLAYER_HOTBAR, slot,
                    ContainerActionC2S.Region.NONE, (byte) -1, ContainerActionC2S.Action.QUICK_MOVE, (short) 0, true);
            ann.until("the sticks in the chest", () -> inside(ann, chest).equals("Stick " + sticks + ";"));
            ann.until("none left with her", () -> ann.holds(ItemType.STICK) == 0);

            // Ben comes up to it, opens it too, and takes them out; she sees it go.
            ben.standAt(ann.player().getPosition().x, ann.player().getPosition().y, ann.player().getPosition().z, 0f);
            ben.send(new ContainerViewC2S(chest.x(), chest.y(), chest.z(), ContainerActionC2S.ContainerKind.CHEST, true));
            int had = ben.holds(STICK);
            ben.send(new ContainerActionC2S(chest.x(), chest.y(), chest.z(), ContainerActionC2S.ContainerKind.CHEST, ContainerActionC2S.Region.CHEST_SLOTS, (byte) 0,
                    ContainerActionC2S.Action.QUICK_MOVE, (short) 0, true));
            ann.until("the chest empty again", () -> inside(ann, chest).isEmpty());
            ann.until("Ben's sticks", () -> ben.holds(STICK) == had + sticks);

            // The lid stays up while one of them looks in, for him; her client lets it down when she closes hers, whatever the server says.
            ann.game().closeChestScreen();
            ann.play(0.5);
            assertEquals(ChestRegistry.LID_OPEN, lid(ben, chest));
            ben.send(new ContainerViewC2S(chest.x(), chest.y(), chest.z(), ContainerActionC2S.ContainerKind.CHEST, false));
            ann.until("the lid down", () -> ChestRegistry.LID_CLOSED.equals(lid(ben, chest)));
            assertFalse(ann.world().getChestRegistry().isLidOpen(chest));
            assertNull(server.failure());
        }
    }

    /** The lid as the server last told him. */
    private static String lid(HarnessClient who, BlockPos chest) {
        return who.received(BlockStateS2C.class).stream().filter(s -> s.x() == chest.x() && s.y() == chest.y() && s.z() == chest.z())
                .map(s -> BlockMeta.get(s.state(), BlockMeta.ANIM)).reduce((a, b) -> b).orElse(null);
    }

    private static Entity one(JoinedGame game, EntityType type) {
        return game.others().stream().filter(e -> e.getType() == type && e.isAlive()).findFirst().orElse(null);
    }

    @Test
    void whatIsThrownCanBePickedUpAgain() throws Exception {
        try (NativeServer server = boot("throw"); JoinedGame ann = join(server, "")) {
            ann.enter();
            give(server, ann, ItemType.STICK, "stonebreak:stick", 1);
            int had = ann.holds(ItemType.STICK);
            ann.hold(ItemType.STICK);
            BlockPos toward = ann.ground().getLast();
            ann.lookAt(toward.x() + 0.5, ann.player().getCamera().getPosition().y, toward.z() + 0.5);
            ann.play(0.2);
            DropUtil.dropSingleItemFromPlayer(ann.player()); // Q
            assertEquals(had - 1, ann.holds(ItemType.STICK));
            ann.until("the stick in the world", () -> one(ann, EntityType.ITEM_DROP) != null);
            ann.play(0.5);
            assertEquals(had - 1, ann.holds(ItemType.STICK), "the server has taken it too");
            Entity drop = one(ann, EntityType.ITEM_DROP);
            if (drop != null) ann.walkTo(drop.getPosition(), "it in her hands", () -> ann.holds(ItemType.STICK) == had);
            ann.until("nothing left in the world", () -> one(ann, EntityType.ITEM_DROP) == null);
            assertNull(server.failure());
        }
    }

    @Test
    void sheTakesASeatInABoat() throws Exception {
        try (NativeServer server = boot("boat"); HarnessClient ben = HarnessClient.join(server, "Ben"); JoinedGame ann = join(server, "")) {
            ann.enter();
            give(server, ann, ItemType.DINGHY, "stonebreak:dinghy", 1);
            ann.hold(ItemType.DINGHY);
            for (BlockPos on : ann.ground().reversed()) {
                ann.lookAtTop(on);
                VehicleInteraction.tryPlace(ann.player(), ann.player().getHeldStack());
                if (ann.holds(ItemType.DINGHY) == 0) break;
            }
            ann.until("the boat in the world", () -> one(ann, EntityType.DINGHY) != null);
            ann.play(0.5);
            Entity boat = one(ann, EntityType.DINGHY);
            ann.walkTo(boat.getPosition(), "the seat", () -> {
                Vector3d p = boat.getPosition();
                ann.lookAt(p.x, p.y + 0.3, p.z);
                VehicleInteraction.tryBoard(ann.player());
                return ann.player().getRiding().isRiding();
            });
            ann.play(1, () -> ann.player().getRiding().setKeys(true, false, false, false));
            assertTrue(ann.player().getRiding().isRiding(), "the server keeps her in it while she rows");
            ann.player().getRiding().requestDismount(ann.player());
            ann.until("her on her feet", () -> !ann.player().getRiding().isRiding());
            assertNull(server.failure());
            assertTrue(ben.isConnected());
        }
    }

    @Test
    void sheSleepsDiesAndComesBackWithHerThings() throws Exception {
        String secret;
        Vector3d left;
        try (NativeServer server = boot("life")) {
            try (JoinedGame ann = join(server, "")) {
                assertTrue(ann.enter());
                // Asleep, and it is morning.
                give(server, ann, BlockType.BED, "stonebreak:bed", 1);
                server.setTime(5 * TimeOfDay.TICKS_PER_DAY + TimeOfDay.MIDNIGHT);
                BlockPos bed = ann.place(BlockType.BED);
                ann.play(0.3);
                BedInteraction.use(bed.x(), bed.y(), bed.z());
                ann.until("her asleep", () -> ann.player().isSleeping());
                ann.until("the morning", () -> !ann.player().isSleeping());
                assertEquals(6, server.time() / TimeOfDay.TICKS_PER_DAY, "the night has passed");
                ann.game().setState(GameState.PLAYING);
                ann.play(0.5);
                assertEquals(6, com.stonebreak.core.Game.getTimeOfDay().getTotalTicks() / TimeOfDay.TICKS_PER_DAY, "her clock went on with it");

                // A fall from far too high: the server says that she is dead, and what she had lies about.
                give(server, ann, ItemType.STICK, "stonebreak:stick", 5);
                Vector3d p = ann.player().getPosition();
                ann.player().teleport(p.x, p.y + 50, p.z);
                ann.play(0.2);
                ann.until("her death", () -> ann.player().isDead());
                ann.until("her things on the ground", () -> one(ann, EntityType.ITEM_DROP) != null);
                assertEquals(0, ann.holds(ItemType.STICK));
                ann.play(0.5);
                ann.player().respawn();
                ann.until("her alive", () -> !ann.player().isDead() && ann.player().getHealth() == ann.player().getMaxHealth());
                ann.play(2);
                assertFalse(ann.player().isDead(), "and she stays so");
                String health = String.format(java.util.Locale.ROOT, "health %.1f,", ann.player().getMaxHealth()), line = server.ask("list", l -> l.startsWith("Ann  at "));
                assertTrue(line.contains(health), line + " against " + health);

                // She leaves with what she has now, from where she stands.
                give(server, ann, BlockType.COBBLESTONE, "stonebreak:cobblestone", 33);
                BlockPos aside = ann.ground().getLast();
                ann.walkTo(new Vector3d(aside.x() + 0.5, aside.y() + 1, aside.z() + 0.5), "a few steps", () ->
                        Math.hypot(aside.x() + 0.5 - ann.player().getPosition().x, aside.z() + 0.5 - ann.player().getPosition().z) < 0.5);
                ann.play(0.5);
                left = new Vector3d(ann.player().getPosition());
                secret = ann.secret;
                assertFalse(secret.isEmpty());
            }
            assertTrue(ServerHarness.await(() -> !server.has("Ann"), HarnessClient.PROMPT));
            comesBack(server, secret, left);
        }
        // And again after the server was ended and started.
        try (NativeServer server = boot("life")) {
            comesBack(server, secret, left);
        }
    }

    private void comesBack(NativeServer server, String secret, Vector3d left) throws Exception {
        try (JoinedGame ann = join(server, secret)) {
            assertFalse(ann.enter(), "she is known");
            ann.play(0.5);
            assertEquals(33, ann.holds(BlockType.COBBLESTONE), "her things");
            Vector3d p = ann.player().getPosition();
            assertTrue(p.distance(left) < 0.6, "she stands at " + p + ", and left at " + left);
            assertEquals("adventurer", ann.player().getCharacterStats().getSelectedBackground());
            assertNull(server.failure());
        }
        assertTrue(ServerHarness.await(() -> !server.has("Ann"), HarnessClient.PROMPT));
    }
}
