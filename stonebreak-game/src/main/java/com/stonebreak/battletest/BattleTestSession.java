package com.stonebreak.battletest;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.serialization.JsonPlayerSerializer;
import com.stonebreak.world.save.util.StateConverter;
import java.io.IOException;
import java.util.function.BiConsumer;
import org.joml.Vector3f;

/**
 * Command-only, temporary singleplayer scene (the ice arena, the {@link FiringRange}). The suspended world's player
 * snapshot remains saveable.
 */
public final class BattleTestSession {
    /**
     * What a session puts the player into.
     *
     * @param name     what messages call the place
     * @param time     its time of day, ticks
     * @param populate puts the scene's creatures into its world
     */
    public record Stage(String name, World world, BattleTestMesh mesh, BattleTestArena.Spawn playerSpawn, int time,
        BiConsumer<World, EntityManager> populate) {
    }
    /** Loads a stage, before any live state changes. */
    @FunctionalInterface
    public interface StageLoader {
        Stage load() throws IOException;
    }

    private static volatile BattleTestSession active;
    private final Player player;
    private final World returnWorld;
    private final PlayerData savedPlayer;
    private final Vector3f returnVelocity;
    private final boolean returnGrounded;
    private final Stage stage;
    private final EntityManager entities;
    private final TimeOfDay time;

    private BattleTestSession(Player player, World returnWorld, Stage stage) {
        this.player = player;
        this.returnWorld = returnWorld;
        // Serialize round trip severs ItemStack references: test inventory/progression must not mutate the
        // save snapshot.
        var serializer = new JsonPlayerSerializer();
        savedPlayer = serializer.deserialize(serializer.serialize(
            StateConverter.toPlayerData(player, Game.getInstance().getCurrentWorldName())));
        returnVelocity = new Vector3f(player.getVelocity());
        returnGrounded = player.isOnGround();
        this.stage = stage;
        time = new TimeOfDay(stage.time());
        entities = new EntityManager(stage.world());
        // Projectiles and zones find their targets through their own world's manager (there is
        // no Game singleton fallback any more, #340), so the arena's world must know its manager.
        stage.world().setEntityManager(entities);
        stage.populate().accept(stage.world(), entities);
    }
    public static BattleTestSession current() {
        return active;
    }
    public static boolean isActive() {
        return active != null;
    }
    public World world() {
        return stage.world();
    }
    public EntityManager entities() {
        return entities;
    }
    public TimeOfDay time() {
        return time;
    }
    public BattleTestMesh mesh() {
        return stage.mesh();
    }

    public static String enter() throws IOException {
        String refusal = begin("battletest", BattleTestSession::iceArena);
        return refusal != null ? refusal
            : "Frostbound Crucible: cyan = player spawn; violet = Ice Archon spawn. /battletest leave returns.";
    }
    private static Stage iceArena() throws IOException {
        BattleTestArena arena = BattleTestArena.load();
        return new Stage("Frostbound Crucible", new BattleTestWorld(arena), BattleTestMesh.load(arena),
            arena.playerSpawn(), TimeOfDay.SUNSET, (world, entities) -> { });
    }
    /**
     * Takes the player into a stage on behalf of {@code /command}.
     *
     * @return null once inside, otherwise why not
     */
    static String begin(String command, StageLoader loader) throws IOException {
        if (active != null)
            return "Already in " + active.stage.name() + ". Leave it first.";
        if (MultiplayerSession.getMode() != MultiplayerSession.Mode.SINGLEPLAYER)
            return "Use /" + command + " inside a singleplayer world.";
        Player player = Game.getPlayer();
        if (player == null || player.isDead() || !MultiplayerSession.isLocalPlayerDataReady())
            return "Load a world and respawn before using /" + command + ".";
        Stage stage = loader.load(); // Validate all assets before changing live state.
        BattleTestSession session = new BattleTestSession(player, Game.getWorld(), stage);
        active = session;
        try {
            player.setWorld(stage.world());
            session.reset();
        } catch (RuntimeException failure) {
            leave();
            throw failure;
        }
        return null;
    }
    /** Called by persistence even while the actual player is temporarily exploring the arena. */
    public static PlayerData persistentPlayerData(Player player) {
        BattleTestSession session = active;
        return session != null && session.player == player ? session.savedPlayer : null;
    }
    public void reset() {
        player.setSpectator(false);
        player.setFlying(false);
        player.resetForScene(new org.joml.Vector3d(stage.playerSpawn().position()));
        player.getVelocity().zero();
        player.setOnGround(false);
        player.getCamera().setYaw(stage.playerSpawn().yaw());
        player.getCamera().setPitch(0);
        player.setHealth(player.getMaxHealth());
    }
    public void update(float dt) {
        if (player.isDead())
            reset();
        player.update();
        entities.update(dt);
        org.joml.Vector3d p = player.getPosition();
        if (player.isDead() || p.y < -8 || Math.abs(p.x) > 55 || Math.abs(p.z) > 55)
            reset();
    }
    public static boolean leave() {
        BattleTestSession session = active;
        if (session == null)
            return false;
        // Restore first, then resume networking; packets can never publish arena coordinates to the saved
        // world.
        session.player.setWorld(session.returnWorld);
        session.player.resetForScene(session.savedPlayer.getPosition());
        StateConverter.applyPlayerData(session.player, session.savedPlayer);
        session.player.setVelocity(session.returnVelocity);
        session.player.setOnGround(session.returnGrounded);
        active = null;
        session.entities.cleanup();
        session.stage.world().cleanup();
        return true;
    }
}
