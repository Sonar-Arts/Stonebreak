package com.stonebreak.rendering.gameWorld.weather;

import com.openmason.engine.atmosphere.SkyState;
import com.openmason.engine.atmosphere.SkyVeil;
import com.stonebreak.rendering.lighting.SceneLight;
import com.stonebreak.world.World;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.world.weather.WeatherSurface;
import org.joml.Vector3f;

/**
 * How the weather around the camera changes the look of the scene: under rain
 * and storm cloud the light dims and the sky goes grey, and this sets how thick
 * and what colour the rain and snow fog around the camera is
 * ({@link PrecipitationFog}). Driven by the same {@link ClientWeather} field the clouds and
 * rain come from, eased over a few seconds so walking under a cloud edge
 * doesn't pop.
 *
 * <p>The fog is Beer-Lambert extinction, {@code exp(-b·d)}, the same law the
 * clouds use. Its coefficient comes from a visibility through Koschmieder's
 * relation {@code b = 3.912 / V} (the distance at which contrast falls to 2%).
 * The visibilities follow the meteorological ordering: rain thins the view
 * less than snow does at the same precipitation rate, because flakes are
 * large, slow and bright. Heavy snow is reported below 400 m, and heavy rain
 * keeps roughly a kilometre. Both are compressed here to fit the render
 * distance.
 */
public final class WeatherEffects {

    /** Time constant of the ease toward the local storminess. */
    private static final float RESPONSE_SECONDS = 4f;
    /** Spacing of the samples averaged around the camera, in blocks. */
    private static final float SAMPLE_SPREAD = 24f;
    /** Most the ambient light drops under the heaviest storm. */
    private static final float MAX_DIMMING = 0.45f;
    /** Most the sky moves toward storm grey. */
    private static final float MAX_GREYING = 0.6f;
    /** That grey, for a sky of luminance 1: a dimmer, cool one. */
    private static final float[] STORM_GREY = {0.6f, 0.624f, 0.672f};
    /** The weights {@link #luminance} measures a colour with. */
    private static final float[] LUMINANCE = {0.3f, 0.55f, 0.15f};

    /** Visibility in the heaviest rain, in blocks. */
    static final float HEAVY_RAIN_VISIBILITY = 192f;
    /** Visibility in the heaviest snow, in blocks. */
    static final float HEAVY_SNOW_VISIBILITY = 64f;
    /** Koschmieder's constant: ln(1 / 0.02), the 2% contrast threshold. */
    private static final float KOSCHMIEDER = 3.912f;
    /**
     * How visibility scales with precipitation: {@code V ∝ rate^-0.7}, which
     * lies between the power laws fitted for rain and for snow. Light
     * precipitation therefore already hazes the view, rather than fog
     * appearing only at the peak of a storm.
     */
    private static final float RATE_EXPONENT = 0.7f;
    /** How much lightning lights up the fog, as a share of the flash. */
    private static final float FLASH_IN_FOG = 0.6f;
    /**
     * Light left in rain fog under the thickest cloud: storm curtains are dark.
     * Snow keeps more, because its bright flakes scatter what light there is.
     */
    private static final float RAIN_SHADE_MIN = 0.4f;
    private static final float SNOW_SHADE_MIN = 0.8f;
    /**
     * Fog brightness as a share of the time of day's ambient light: about what a
     * pale surface in that light reflects. Tied to the light the terrain gets,
     * not to the sky's own glow, so the fog fades the land toward its own
     * light instead of laying a bright sheet over it at dusk.
     */
    private static final float FOG_BRIGHTNESS = 0.72f;
    /** How much of the sky's hue the fog takes by day: blue-grey. */
    private static final float SKY_HUE = 0.5f;
    /**
     * How much it takes with the sun down. Twilight and moonlit air are blue but
     * dim, and fog in them reads as indigo-grey, not as saturated colour.
     */
    private static final float NIGHT_SKY_HUE = 0.3f;

    /**
     * Blocks of world over the camera ({@link WeatherSurface#coverAround}) at which the rain fog starts to thin...
     */
    static final double FOG_COVER_FROM = 4.0;
    /** ...and at which it is gone: under ground there is no rain to haze the air. */
    static final double FOG_COVER_TO = 16.0;
    /** Time constant of the fog clearing (or returning) as the camera goes under (or out of) ground. */
    private static final float SHELTER_SECONDS = 1.5f;

    /** The part of a supercell's dry base that dims and greys as rain cloud does, less for the bright sky around it. */
    private static final float GLOOM = 0.8f;

    private float storminess;
    /** 0..1: how dark the cloud over the camera is, whether or not it rains. */
    private float gloom;
    private float snow;
    /** 1 in the open, 0 under ground: how much of the rain fog reaches the camera. */
    private float open = 1f;
    private float extinction;
    private float flash;
    private final Vector3f fogColor = new Vector3f(0.5f);
    private float lastTime = Float.NaN;

    /**
     * Updates from the weather around {@code cameraPos} and publishes the
     * light change to {@link SceneLight}. Call once per frame, before the
     * frame's ambient light is read.
     *
     * @param flash lightning light to add this frame (0 = none)
     */
    public void update(ClientWeather weather, World world, org.joml.Vector3dc cameraPos, float totalTime, float flash) {
        float target = weather == null ? 0f : sampleAround(weather, cameraPos);
        float targetGloom = weather == null ? 0f : GLOOM * weather.gloomAt(cameraPos.x(), cameraPos.z());
        float targetSnow = world == null ? snow : snowAround(world, cameraPos);
        float targetOpen = world == null || world.isClosed() ? 1f
                : openness(WeatherSurface.coverAround(world, cameraPos.x(), cameraPos.y(), cameraPos.z()));
        if (Float.isNaN(lastTime)) {
            gloom = Math.max(target, targetGloom);
            storminess = target; // first frame: start where the weather already is
            snow = targetSnow;
            open = targetOpen;
        } else {
            float dt = Math.max(0f, totalTime - lastTime);
            float ease = 1f - (float) Math.exp(-dt / RESPONSE_SECONDS);
            storminess += (target - storminess) * ease;
            gloom += (Math.max(target, targetGloom) - gloom) * ease;
            snow += (targetSnow - snow) * ease;
            open += (targetOpen - open) * (1f - (float) Math.exp(-dt / SHELTER_SECONDS));
        }
        lastTime = totalTime;
        this.flash = flash;
        // Rain and snow fall from the cloud base down; above the clouds the air is clear.
        float under = smoothstep(Math.clamp(
                (float) ((PrecipitationFog.BASE + PrecipitationFog.RISE - cameraPos.y()) / PrecipitationFog.RISE), 0f, 1f));
        extinction = extinction(storminess, snow) * under * open;
        SceneLight.setWeather(1f - MAX_DIMMING * gloom, flash);
    }

    private static float sampleAround(ClientWeather weather, org.joml.Vector3dc p) {
        float sum = weather.precipitationAt(p.x(), p.z());
        sum += weather.precipitationAt(p.x() + SAMPLE_SPREAD, p.z());
        sum += weather.precipitationAt(p.x() - SAMPLE_SPREAD, p.z());
        sum += weather.precipitationAt(p.x(), p.z() + SAMPLE_SPREAD);
        sum += weather.precipitationAt(p.x(), p.z() - SAMPLE_SPREAD);
        return sum / 5f;
    }

    /** Share of the ground around the camera where it snows instead of rains (as the precipitation renderer decides). */
    private static float snowAround(World world, org.joml.Vector3dc p) {
        int x = (int) Math.floor(p.x()), z = (int) Math.floor(p.z()), s = (int) SAMPLE_SPREAD;
        int n = 0;
        if (WeatherSurface.isSnow(world, x, z)) n++;
        if (WeatherSurface.isSnow(world, x + s, z)) n++;
        if (WeatherSurface.isSnow(world, x - s, z)) n++;
        if (WeatherSurface.isSnow(world, x, z + s)) n++;
        if (WeatherSurface.isSnow(world, x, z - s)) n++;
        return n / 5f;
    }

    /**
     * Fog extinction coefficient (per block) for a precipitation rate in
     * [0, 1], where {@code snow} is the share of it falling as snow.
     */
    static float extinction(float precipitation, float snow) {
        if (precipitation <= 0f) return 0f;
        float heaviest = KOSCHMIEDER / HEAVY_RAIN_VISIBILITY
                + (KOSCHMIEDER / HEAVY_SNOW_VISIBILITY - KOSCHMIEDER / HEAVY_RAIN_VISIBILITY) * snow;
        return heaviest * (float) Math.pow(Math.min(precipitation, 1f), RATE_EXPONENT);
    }

    /** How much rain fog reaches a camera under {@code cover} blocks of world: 1 in the open, 0 under ground. */
    static float openness(double cover) {
        float t = (float) Math.clamp((cover - FOG_COVER_FROM) / (FOG_COVER_TO - FOG_COVER_FROM), 0.0, 1.0);
        return 1f - t * t * (3f - 2f * t);
    }

        /** 0 = clear, 1 = the heaviest storm, around the camera. */
    public float storminess() {
        return storminess;
    }

    /** Share of the ground around the camera where it snows instead of rains, 0..1. */
    public float snow() {
        return snow;
    }

    /** Fog extinction right around the camera, per block ({@link PrecipitationFog}). 0 above the clouds. */
    public float extinction() {
        return extinction;
    }

    /** Light left in the fog under the thickest cloud, for the snow share around the camera. */
    public float shadeMin() {
        return RAIN_SHADE_MIN + (SNOW_SHADE_MIN - RAIN_SHADE_MIN) * snow;
    }

    /** Fog colour under a thin cloud, set by the last {@link #updateFogColor}. */
    public Vector3f fogColor() {
        return fogColor;
    }

    /**
     * {@link #fogColor()} as it is right around the camera, darkened by the
     * storm overhead the way the map shades it, into {@code dest}.
     */
    public Vector3f localFogColor(Vector3f dest) {
        return dest.set(fogColor).mul(1f + (shadeMin() - 1f) * storminess);
    }

    /**
     * What this weather puts between the sky and the eye: the sky's colours greyed toward the overcast's, what the
     * sun paints on it hidden by the cloud.
     *
     * @param aureole    0..1: how much of the painted glow round the sun is drawn
     * @param seaHorizon the sea's edge from the eye ({@code SkyModel.seaHorizon})
     */
    public SkyVeil veil(float aureole, float seaHorizon) {
        float storm = Math.clamp(gloom, 0f, 1f);
        return new SkyVeil(storm, MAX_GREYING * storm, STORM_GREY, LUMINANCE, aureole, seaHorizon);
    }

    /**
     * Sets {@link #fogColor()}: the light the fog scatters toward the eye.
     * {@code sky} is the time of day's own, before any storm: the map shades the
     * fog by the cloud over each place, so the storm over the camera must not
     * darken a distant shower too.
     *
     * <p>Fog is lit by the sky, so from the sun's setting to its rising it is never
     * brighter than the sky's horizon. Before this rule, pre-dawn fog took a
     * fixed night ambient against an almost black sky, and glowed orange above
     * the cloud deck.
     */
    public void updateFogColor(SkyState sky) {
        // The fog's hue comes from the zenith, the light pouring down on it. That
        // is blue at twilight; the orange sunrise is only a band toward the sun.
        // By day the sky lower down has its part: a high sun's zenith alone is too deep a blue for haze.
        Vector3f hue = new Vector3f(sky.zenith()).lerp(sky.clearSkyColor(), sky.daylight());
        float lum = Math.max(luminance(hue), 1e-3f);
        float brightness = FOG_BRIGHTNESS * sky.ambient();
        // The sky's hue at unit brightness, partly greyed: rain is grey, but it
        // is lit by the sky like everything else.
        // Full colour by day and through the evening's sunset, as before the moon.
        float share = NIGHT_SKY_HUE + (SKY_HUE - NIGHT_SKY_HUE) * Math.max(sky.daylight(), sky.evening());
        float hr = 1f + (hue.x / lum - 1f) * share;
        float hg = 1f + (hue.y / lum - 1f) * share;
        float hb = 1f + (hue.z / lum - 1f) * share;
        // Rain fog is a cool grey. Snow scatters far more, and its bright
        // flakes push the air toward white.
        float rainR = brightness * hr * 0.94f, rainG = brightness * hg, rainB = brightness * hb * 1.07f;
        float bright = Math.min(brightness * 1.3f, 0.95f);
        float snowR = bright * hr * 0.97f, snowG = bright * hg * 0.99f, snowB = bright * hb * 1.04f;
        float glow = FLASH_IN_FOG * flash;
        fogColor.set(rainR + (snowR - rainR) * snow,
                rainG + (snowG - rainG) * snow,
                rainB + (snowB - rainB) * snow);
        // No brighter than the horizon behind it while the sun is down; by full
        // day the cap has faded out, so daylight snow fog may still go white.
        float cap = luminance(sky.horizon());
        float fogLum = luminance(fogColor);
        if (fogLum > cap) {
            fogColor.mul(1f + (cap / fogLum - 1f) * (1f - sky.daylight()));
        }
        fogColor.add(glow * 0.85f, glow * 0.88f, glow);
    }

    private static float luminance(Vector3f c) {
        return LUMINANCE[0] * c.x + LUMINANCE[1] * c.y + LUMINANCE[2] * c.z;
    }

    private static float smoothstep(float t) {
        return t * t * (3f - 2f * t);
    }
}
