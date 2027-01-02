package com.stonebreak.network.server;

import com.openmason.engine.audio.SoundSystem;
import com.openmason.engine.net.NetAddress;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.config.Settings;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.core.services.GameServices;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.client.ClientWorldView;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import com.stonebreak.world.save.WorldStorage;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The game as somebody has it who joined a server, without window, sound or menus: its session, its client view and handlers, the world it builds from
 * what arrives, its player with body, hands and inventory. {@link #frame} is what the game does for a frame. One in a JVM: the game is a singleton.
 */
final class JoinedGame implements AutoCloseable {

    /** As far as it asks to see, x 16 blocks; small, so that the land is there soon. */
    static final int VIEW = 4;
    private static final long PATIENCE_NS = 60_000_000_000L;

    private final Game game = Game.getInstance();
    private final ClientWorldView client = new ClientWorldView();
    private final int viewBefore = Settings.getInstance().getRenderDistance(), heightBefore = Settings.getInstance().getVerticalRenderDistance();
    private long lastFrame = System.nanoTime();
    /** The secret this server gave us. */
    String secret = "";

    /** Connects and says hello; nothing more happens before the first {@link #frame}. Whatever it may write goes into {@code home}. */
    JoinedGame(Path home, int port, String name, String secret) throws Exception {
        // A session that is lost leads to the main menu, and that shows the worlds of whoever runs the test.
        System.setProperty("stonebreak.showcase", "off");
        System.setProperty(WorldStorage.DATA_DIR_PROPERTY, home.toString());
        Settings.getInstance().setRenderDistance(VIEW);
        Settings.getInstance().setVerticalRenderDistance(64);
        this.secret = secret;
        Field field = Game.class.getDeclaredField("services");
        field.setAccessible(true);
        GameServices services = (GameServices) field.get(game);
        services.setSoundSystem(Mockito.mock(SoundSystem.class, Mockito.withSettings().stubOnly()));
        services.setRenderer(Mockito.mock(Renderer.class, Mockito.withSettings().stubOnly()));
        game.setState(GameState.LOADING);
        // As MultiplayerSession.joinServerAsync does it once it is connected; that one keeps its secrets in the working folder.
        client.connect(NetAddress.tcp("127.0.0.1", port), name, secret, given -> this.secret = given);
        session("client", client);
        setMode(MultiplayerSession.Mode.JOIN);
    }

    private static void session(String field, Object value) throws ReflectiveOperationException {
        Field f = MultiplayerSession.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, value);
    }

    private static void setMode(MultiplayerSession.Mode mode) throws ReflectiveOperationException {
        Method m = MultiplayerSession.class.getDeclaredMethod("setMode", MultiplayerSession.Mode.class);
        m.setAccessible(true);
        m.invoke(null, mode);
    }

    void frame() {
        long now = System.nanoTime();
        game.update(Math.min(0.1f, (now - lastFrame) / 1e9f));
        lastFrame = now;
        if (game.getState() == GameState.LOADING && Game.isClientWorldReady()) world().updateMainThread(); // else the land is asked for when play begins
    }

    void until(String what, BooleanSupplier holds) throws InterruptedException {
        until(what, holds, () -> { });
    }

    /** Frames until it holds; {@code each}: what the player does before every one. */
    void until(String what, BooleanSupplier holds, Runnable each) throws InterruptedException {
        long deadline = System.nanoTime() + PATIENCE_NS;
        while (!holds.getAsBoolean()) {
            if (client.isDisconnected()) throw new AssertionError("disconnected while waiting for " + what + ": " + client.kickReason());
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting for " + what + "; the player is at " + (player() == null ? null : player().getPosition()) + ", state "
                        + game.getState() + (world() == null ? "" : ", " + world().streamStats()));
            }
            each.run();
            frame();
            Thread.sleep(4);
        }
    }

    void play(double seconds) throws InterruptedException {
        play(seconds, () -> { });
    }

    void play(double seconds, Runnable each) throws InterruptedException {
        long end = System.nanoTime() + (long) (seconds * 1e9);
        until("time to pass", () -> System.nanoTime() >= end, each);
    }

    /** Makes a character if it is asked for, and waits for the world, until the player stands in it. Returns whether it was asked. */
    boolean enter() throws InterruptedException {
        until("an answer", () -> game.getState() == GameState.CHARACTER_CREATION || client.localPlayerId() != -1);
        boolean made = game.getState() == GameState.CHARACTER_CREATION;
        if (made) {
            game.setState(GameState.LOADING);
            MultiplayerSession.submitCharacterCreation(HarnessClient.creationJson());
        }
        until("the world", () -> Game.isClientWorldReady() && client.isRestoreApplied());
        until("the land under the player", () -> {
            var p = player().getPosition();
            return world().isColumnReadyAt((long) Math.floor(p.x), (long) Math.floor(p.z));
        });
        game.setState(GameState.PLAYING);
        until("the player to stand", () -> player().isOnGround() || player().getRiding().isRiding());
        return made;
    }

    ClientWorldView client() { return client; }

    Game game() { return game; }

    Player player() { return Game.getPlayer(); }

    World world() { return Game.getWorld(); }

    int holds(com.stonebreak.items.Item item) {
        int n = 0;
        for (int i = 0; i < 9; i++) n += count(player().getInventory().getHotbarSlot(i), item);
        for (int i = 0; i < 27; i++) n += count(player().getInventory().getMainInventorySlot(i), item);
        return n;
    }

    private static int count(com.stonebreak.items.ItemStack s, com.stonebreak.items.Item item) {
        return s != null && !s.isEmpty() && s.getItem() == item ? s.getCount() : 0;
    }

    /** Takes an item into the hand: selects its hotbar slot. */
    void hold(com.stonebreak.items.Item item) throws InterruptedException {
        until(item.getName() + " in the hotbar", () -> {
            for (int i = 0; i < 9; i++) {
                if (count(player().getInventory().getHotbarSlot(i), item) > 0) {
                    player().getInventory().setSelectedHotbarSlotIndex(i);
                    return true;
                }
            }
            return false;
        });
        play(0.15); // the server hears of it with the next report
    }

    /** Looks at the middle of a cell's face, or the point given. */
    void lookAt(double x, double y, double z) {
        var eye = player().getCamera().getPosition();
        double dx = x - eye.x, dy = y - eye.y, dz = z - eye.z;
        player().getCamera().setYaw((float) Math.toDegrees(Math.atan2(dz, dx)));
        player().getCamera().setPitch((float) Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
    }

    void lookAtTop(BlockPos of) {
        lookAt(of.x() + 0.5, of.y() + 1, of.z() + 0.5);
    }

    /**
     * Solid ground near the player with room above it: the cell of its top block, 1 to 3 blocks away, the nearest first.
     */
    List<BlockPos> ground() {
        int px = (int) Math.floor(player().getPosition().x), py = (int) Math.floor(player().getPosition().y), pz = (int) Math.floor(player().getPosition().z);
        List<BlockPos> out = new ArrayList<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                if (dx == 0 && dz == 0) continue;
                for (int y = py; y >= py - 2; y--) {
                    int x = px + dx, z = pz + dz;
                    if (!world().getBlockAt(x, y, z).isSolid()) continue;
                    if (world().getBlockIdAt(x, y + 1, z) == 0 && world().getBlockIdAt(x, y + 2, z) == 0) out.add(new BlockPos(x, y, z));
                    break;
                }
            }
        }
        out.sort(Comparator.comparingInt(p -> Math.abs(p.x() - px) + Math.abs(p.z() - pz) + Math.abs(p.y() - py + 1)));
        return out;
    }

    /** Right click with a block in hand on the top of the ground near the player; the cell it stands in then. */
    BlockPos place(BlockType block) throws InterruptedException {
        hold(block);
        for (BlockPos on : ground()) {
            if (Math.abs(on.x() + 0.5 - player().getPosition().x) < 1.2 && Math.abs(on.z() + 0.5 - player().getPosition().z) < 1.2) continue; // room for the body
            lookAtTop(on);
            play(0.1);
            Vector3i aim = player().raycast();
            if (aim == null || aim.x != on.x() || aim.y != on.y() || aim.z != on.z()) continue;
            player().placeBlock();
            BlockPos at = new BlockPos(on.x(), on.y() + 1, on.z());
            if (world().getBlockAt(at.x(), at.y(), at.z()) == block) return at;
        }
        throw new AssertionError("nowhere to put " + block.getName() + " around " + player().getPosition());
    }

    /** Holds the left button on a block until it is gone. */
    void mine(BlockPos at) throws InterruptedException {
        lookAt(at.x() + 0.5, at.y() + 0.5, at.z() + 0.5);
        until("the block to break", () -> world().getBlockIdAt(at.x(), at.y(), at.z()) == 0, () -> player().startBreakingBlock());
        player().stopBreakingBlock();
    }

    /** Runs toward a place until it holds. */
    void walkTo(Vector3dc to, String what, BooleanSupplier holds) throws InterruptedException {
        until(what, holds, () -> {
            lookAt(to.x(), player().getCamera().getPosition().y, to.z());
            boolean near = Math.hypot(to.x() - player().getPosition().x, to.z() - player().getPosition().z) < 0.3;
            player().processMovement(!near, false, false, false, false, false, false);
        });
        player().processMovement(false, false, false, false, false, false, false);
    }

    List<Entity> others() {
        return Game.getEntityManager().getAllEntities();
    }

    /** Leaves as "Quit to menu" does. */
    @Override
    public void close() {
        if (MultiplayerSession.hasSession()) game.leaveWorldToMenu(); // else it was thrown out, and has done so itself
        Settings.getInstance().setRenderDistance(viewBefore);
        Settings.getInstance().setVerticalRenderDistance(heightBefore);
    }
}
