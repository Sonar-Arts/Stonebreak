package com.stonebreak.rendering.gameWorld;

import com.openmason.engine.atmosphere.SkyState;
import com.openmason.engine.rendering.sky.SkyParams;
import com.stonebreak.battletest.BattleTestSession;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;
import com.stonebreak.world.weather.ClientWeather;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * What the passes of one world frame share: set by {@link WorldRenderer} before the frame graph runs and by its
 * early passes, read by the later ones.
 */
final class WorldFrame {

    World world;
    Player player;
    float totalTime;
    /** The battle stage this frame draws instead of the world, or null. */
    BattleTestSession battle;

    // Light and sky.
    /** The sky's light at this moment, before any weather ... */
    SkyState sky;
    /** ... and as the eye sees it, the weather over it: what the sky, the fog, the clouds and the water draw. */
    SkyState air;
    SkyParams skyParams;
    /** The light that lights faces and casts shadows: the sun, or the moon at night. */
    Vector3f keyDirection;
    float ambientLight;

    // Weather and fog.
    ClientWeather weather;
    /** Blocks to the edge of the drawn terrain, where the weather ends too. */
    float weatherReach;
    Vector3f fogColor;
    float fogStart;
    float fogEnd;

    // The eye.
    Vector3d cameraPos;
    boolean cameraUnderwater;

    void begin(World world, Player player, float totalTime, BattleTestSession battle) {
        this.world = world;
        this.player = player;
        this.totalTime = totalTime;
        this.battle = battle;
        this.cameraPos = player.getCamera().getPosition();
        cameraUnderwater = false;
    }

    /** The frame draws the world, not a battle stage. */
    boolean inWorld() {
        return battle == null;
    }

    boolean aboveWater() {
        return inWorld() && !cameraUnderwater;
    }

    boolean underwater() {
        return inWorld() && cameraUnderwater;
    }
}
