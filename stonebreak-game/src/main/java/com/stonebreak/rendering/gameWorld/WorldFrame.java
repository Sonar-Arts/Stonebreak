package com.stonebreak.rendering.gameWorld;

import com.openmason.engine.rendering.sky.SkyParams;
import com.stonebreak.battletest.BattleTestSession;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.lighting.SkyLight;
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
    SkyLight sky;
    SkyParams skyParams;
    Vector3f sunDirection;
    /** The light that lights faces and casts shadows: the sun, or the moon at night. */
    Vector3f keyDirection;
    Vector3f skyColor;
    float ambientLight;
    /** The distance fog away from any sunset gold, and the gold at the horizon. */
    Vector3f clearFogColor;
    Vector3f horizonGold;
    float sunsetCoverage;
    /** The Earth's shadow on the land opposite the sun, and the sun's aureole toward it. */
    Vector3f earthShadow;
    float earthShadowHeight;
    float twilightBand;
    Vector3f sunAureole;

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

    /** The LOD batcher's cycle stamp of this frame's terrain draw; the water pass draws the same buckets. */
    int lodStamp;

    /** Starts a frame; the vectors are new ones, since what they are handed to may keep them. */
    void begin(World world, Player player, float totalTime, BattleTestSession battle) {
        this.world = world;
        this.player = player;
        this.totalTime = totalTime;
        this.battle = battle;
        this.cameraPos = player.getCamera().getPosition();
        horizonGold = new Vector3f();
        earthShadow = new Vector3f();
        sunAureole = new Vector3f();
        sunsetCoverage = -1f;
        earthShadowHeight = 0f;
        twilightBand = 0f;
        cameraUnderwater = false;
        lodStamp = 0;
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
