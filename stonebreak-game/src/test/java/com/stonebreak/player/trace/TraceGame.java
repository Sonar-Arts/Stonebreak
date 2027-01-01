package com.stonebreak.player.trace;

import com.openmason.engine.audio.SoundSystem;
import com.openmason.engine.net.Packet;
import com.stonebreak.audio.PlayerSounds;
import com.stonebreak.config.Settings;
import com.stonebreak.core.Game;
import com.stonebreak.core.services.GameServices;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.operations.WorldConfiguration;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * A game with no window, server, or menus: a world without a stream, a player in it, and the clock in the trace's hands.
 * What the player would tell a server is written down instead of sent.
 */
final class TraceGame implements AutoCloseable {

    /** The player's id, as a server would have given it. */
    static final int ME = 7;

    final World world;
    final Player player;
    final EntityManager entities;
    private final GameServices services;
    private final Game game = Game.getInstance();
    private final MockedStatic<MultiplayerSession> session;
    private float elapsed;

    TraceGame(TraceText out) throws ReflectiveOperationException {
        System.setProperty(WorldRandom.SEED_PROPERTY, "481");
        Settings.getInstance().setReducedMotion(false); // else whatever the machine's settings say
        Field field = Game.class.getDeclaredField("services");
        field.setAccessible(true);
        services = (GameServices) field.get(game);
        world = World.createDetached(new WorldConfiguration(4, 1), 1L);
        entities = new EntityManager(world);
        world.setEntityManager(entities);
        services.setWorld(world);
        services.setEntityManager(entities);
        services.setSoundSystem(Mockito.mock(SoundSystem.class, Mockito.withSettings().stubOnly()));
        services.setPlayerSounds(Mockito.mock(PlayerSounds.class, Mockito.withSettings().stubOnly().defaultAnswer(call -> {
            if (call.getMethod().getReturnType() == void.class) out.line("sound").word(call.getMethod().getName()).end();
            return Mockito.RETURNS_DEFAULTS.answer(call);
        })));
        services.setTimeOfDay(new TimeOfDay());
        // Sending needs a session; saying what would be sent does not. Everything else of it is as without one.
        session = Mockito.mockStatic(MultiplayerSession.class, Mockito.withSettings().stubOnly().defaultAnswer(call -> {
            String name = call.getMethod().getName();
            if (name.equals("localPlayerId")) return ME;
            if (name.startsWith("send") || name.startsWith("onLocal")) {
                out.line("tells").word(name).word(Arrays.stream(call.getArguments()).map(TraceGame::told).collect(Collectors.joining(","))).end();
                return call.getMethod().getReturnType() == boolean.class ? true : Mockito.RETURNS_DEFAULTS.answer(call);
            }
            return call.callRealMethod();
        }));
        player = new Player(world);
        services.setPlayer(player);
        time(0f);
    }

    private static String told(Object argument) {
        return switch (argument) {
            case null -> "null";
            case Float f -> Integer.toHexString(Float.floatToIntBits(f));
            case org.joml.Vector3dc v -> "(" + Long.toHexString(Double.doubleToLongBits(v.x())) + ":" + Long.toHexString(Double.doubleToLongBits(v.y()))
                + ":" + Long.toHexString(Double.doubleToLongBits(v.z())) + ")";
            case org.joml.Vector3fc v -> "(" + Integer.toHexString(Float.floatToIntBits(v.x())) + ":" + Integer.toHexString(Float.floatToIntBits(v.y()))
                + ":" + Integer.toHexString(Float.floatToIntBits(v.z())) + ")";
            case float[] a -> Arrays.stream(box(a)).map(TraceGame::told).collect(Collectors.joining(";"));
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case String s -> s;
            case Enum<?> e -> e.name();
            case com.stonebreak.mobs.entities.Entity e -> e.getType().name();
            case com.stonebreak.items.ItemStack i -> i.getItem().getName() + "x" + i.getCount();
            case Packet p -> p.toString();
            case Record r -> r.toString();
            default -> argument.getClass().getSimpleName();
        };
    }

    private static Float[] box(float[] a) {
        Float[] boxed = new Float[a.length];
        for (int i = 0; i < a.length; i++) boxed[i] = a[i];
        return boxed;
    }

    /** The next frame is {@code dt} long: what {@code Game.update} does before anything else. */
    void frame(float dt) throws ReflectiveOperationException {
        time(dt);
    }

    private void time(float dt) throws ReflectiveOperationException {
        Game.setDeltaTimeForTesting(dt);
        elapsed += dt;
        Field field = Game.class.getDeclaredField("totalTimeElapsed");
        field.setAccessible(true);
        field.setFloat(game, elapsed);
    }

    @Override
    public void close() {
        session.close();
        entities.cleanup();
        services.setPlayer(null);
        services.setEntityManager(null);
        services.setWorld(null);
        world.cleanup();
    }
}
