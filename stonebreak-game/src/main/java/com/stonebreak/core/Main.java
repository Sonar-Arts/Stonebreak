package com.stonebreak.core;

import org.lwjgl.Version;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.stonebreak.core.diagnostics.MemoryProfiler;
import com.openmason.engine.platform.input.InputChain;
import com.openmason.engine.platform.loop.FrameLoop;
import com.openmason.engine.platform.window.DisplayBackend;
import com.openmason.engine.platform.window.Window;
import com.openmason.engine.platform.window.WindowSpec;
import com.stonebreak.config.Settings;
import com.stonebreak.core.render.FrameRenderer;
import com.stonebreak.input.InputHandler;
import com.stonebreak.input.MenuInputRouter;
import com.stonebreak.rendering.Renderer;
import com.openmason.engine.vram.VramPolicy;
import com.stonebreak.world.World;

import static org.lwjgl.opengl.GL11.GL_BACK;
import static org.lwjgl.opengl.GL11.GL_CCW;
import static org.lwjgl.opengl.GL11.GL_CULL_FACE;
import static org.lwjgl.opengl.GL11.GL_DEPTH_TEST;
import static org.lwjgl.opengl.GL11.glClearColor;
import static org.lwjgl.opengl.GL11.glCullFace;
import static org.lwjgl.opengl.GL11.glEnable;
import static org.lwjgl.opengl.GL11.glFrontFace;

/**
 * Entry point for Stonebreak: owns the application lifecycle — start up, run the frame loop, shut
 * down — and nothing else.
 *
 * <p>The pieces it drives each own one concern. The engine's platform layer (#96) picks and starts
 * the window system ({@link DisplayBackend}, native Wayland unless the NVIDIA driver is blocklisted),
 * owns the window and its GL context ({@link Window}) and runs the frame loop ({@link FrameLoop});
 * {@link MenuInputRouter} decides which screen an input event belongs to, and {@link FrameRenderer}
 * draws the frame.</p>
 */
public class Main {

    private static final Logger logger = LoggerFactory.getLogger(Main.class);

    private static final String WINDOW_TITLE = "Stonebreak";

    /** Largest frame delta the game simulates; a longer stall arrives as one 0.1 s step. */
    private static final float MAX_FRAME_DELTA = 0.1f;

    /** Dev: {@code -Dstonebreak.uncapped=true} lifts every frame cap for this session (benchmarks). */
    private static final boolean UNCAPPED = Boolean.getBoolean("stonebreak.uncapped");

    /** Dev: {@code -Dstonebreak.perf=<out.json>} measures a scripted scene and quits ({@code Testing/perf.sh}); else null. */
    private static final com.stonebreak.core.dev.PerfBench PERF = com.stonebreak.core.dev.PerfBench.get();

    /** Static handle for the few systems that need to reach the live window (settings, resolution). */
    private static Main instance;

    private Window window;
    private FrameLoop frameLoop;
    private MenuInputRouter inputRouter;
    private FrameRenderer frameRenderer;

    private Renderer renderer;
    private InputHandler inputHandler;

    public static void main(String[] args) {
        GcEnforcement.enforce();
        new Main().run();
    }

    private void run() {
        instance = this;
        logger.info("Starting Stonebreak with LWJGL {}", Version.getVersion());

        try {
            init();
            loop();
        } finally {
            cleanup();
            logger.debug("Stonebreak shutdown complete.");
        }
        System.exit(0);
    }

    // ─── Startup ──────────────────────────────────────────────────────────────

    private void init() {
        Settings settings = Settings.getInstance();
        logger.info("Settings loaded - Window size: {}x{}", settings.getWindowWidth(), settings.getWindowHeight());

        DisplayBackend.initialize();

        // GL 3.2 compatibility profile; swap interval 0 always: VSync is the limiter's monitor-rate
        // cap (see frameBudgetNanos), never a driver block.
        window = new Window(new WindowSpec(WINDOW_TITLE, settings.getWindowWidth(), settings.getWindowHeight())
                .gl(3, 2, WindowSpec.GlProfile.COMPAT)
                .appId("stonebreak")
                .swapInterval(0));
        window.addResizeListener(this::onFramebufferResized);
        // The resolution setting follows a window resized by hand, so Apply never puts the old size back.
        window.addWindowSizeListener((width, height) -> {
            if (width > 0 && height > 0) { // a minimised window can report 0x0
                settings.setResolution(width, height);
            }
        });
        window.setCloseHandler(() -> {
            logger.debug("Window close requested - initiating shutdown...");
            if (frameLoop != null) {
                frameLoop.stop();
            }
        });
        inputRouter = new MenuInputRouter(window);
        frameRenderer = new FrameRenderer(window);

        window.create();
        glEnable(GL_DEPTH_TEST);
        glEnable(GL_CULL_FACE);
        glCullFace(GL_BACK);
        glFrontFace(GL_CCW);
        logVsyncSetting();
        installCallbacks();
        // The card's size sets the VRAM budgets: before any renderer, whose staging ring reads its budget.
        VramPolicy.detect();
        if (PERF != null) PERF.initialize();
        initializeGameComponents();
    }

    /** Keeps the projection matrix and the Game singleton's cached dimensions on the real size. */
    private void onFramebufferResized(int width, int height) {
        if (renderer != null) {
            renderer.updateProjectionMatrix(width, height);
        }
        Game.getInstance().setWindowDimensions(width, height);
    }

    /**
     * Joins the window's input chain. Each method only adapts the event: which screen it reaches is
     * {@link MenuInputRouter}'s decision, not this class's. Window size, framebuffer, position and
     * close callbacks are the engine window's own.
     */
    private void installCallbacks() {
        // UI documents see letter keys by their layout label (Ctrl+Z on QWERTZ is the key labelled Z).
        com.stonebreak.ui.runtime.GameUiInput.get().setKeyTranslator(key -> Window.layoutKey(key, 0));
        window.input().add(new InputChain.Listener() {
            @Override
            public void key(int key, int scancode, int action, int mods) {
                inputRouter.onKey(key, action, mods);
            }

            @Override
            public void character(int codePoint) {
                inputRouter.onCharacter(codePoint);
            }

            @Override
            public void mouseButton(int button, int action, int mods) {
                inputRouter.onMouseButton(button, action, mods);
            }

            @Override
            public void cursor(double x, double y) {
                inputRouter.onMouseMove(x, y);
            }

            @Override
            public void scroll(double xOffset, double yOffset) {
                inputRouter.onScroll(xOffset, yOffset);
            }

            @Override
            public void focus(boolean focused) {
                if (!focused) {
                    // Releases made while unfocused never arrive: end UI drags, captures and held keys now (#288).
                    com.stonebreak.ui.runtime.GameUiInput.get().windowFocusLost();
                }
                var mouseCapture = Game.getInstance().getMouseCaptureManager();
                if (mouseCapture == null) {
                    return;
                }
                if (focused) {
                    mouseCapture.updateCaptureState();
                } else {
                    mouseCapture.temporaryRelease();
                }
            }
        });
    }

    /**
     * The frame budget: the lowest of the monitor rate (VSync on) and Max FPS (unless Unlimited);
     * 0 = no sleep. VSync here caps at the monitor's refresh rate with the limiter instead of the
     * driver's swap-interval 1, which halves the rate whenever a frame misses vblank.
     */
    private static long frameBudgetNanos(Window w) {
        if (UNCAPPED) {
            return 0L; // dev: -Dstonebreak.uncapped=true (benchmarks), never saved
        }
        Settings settings = Settings.getInstance();
        return FrameLoop.budgetNanos(settings.isVsyncEnabled(), w.monitorRefreshHz(),
                settings.isMaxFpsUnlimited() ? 0 : settings.getMaxFps());
    }

    private void logVsyncSetting() {
        Settings settings = Settings.getInstance();
        String fpsCap = settings.isMaxFpsUnlimited() ? "unlimited" : settings.getMaxFps() + " FPS";
        logger.info("[Display] VSync {}, Max FPS {}",
                settings.isVsyncEnabled() ? "enabled (cap " + window.monitorRefreshHz() + " Hz)" : "disabled",
                fpsCap);
    }

    private void initializeGameComponents() {
        MemoryProfiler profiler = MemoryProfiler.getInstance();
        profiler.takeSnapshot("before_initialization");

        com.stonebreak.assets.HotReload.startIfDevelopment();
        com.stonebreak.assets.GameAssets.preload();
        renderer = new Renderer(window.width(), window.height());
        profiler.takeSnapshot("after_renderer_init");

        inputHandler = new InputHandler(window.keys());
        inputRouter.setInputHandler(inputHandler);

        Game.getInstance().initCoreComponents(renderer, inputHandler, window);
        Game.getInstance().setWindowDimensions(window.width(), window.height());
        profiler.takeSnapshot("after_game_init");

        Game.logDetailedMemoryInfo("Core game components initialized - no world created");
        profiler.compareSnapshots("before_initialization", "after_game_init");
    }

    // ─── Frame loop ───────────────────────────────────────────────────────────

    /**
     * The engine frame loop: poll, {@code Game.update(dt)} with dt clamped to 0.1 s, render, swap,
     * then sleep to the frame budget. Dev automation runs after the update and before the swap.
     */
    private void loop() {
        glClearColor(0.5f, 0.8f, 1.0f, 0.0f);
        glEnable(GL_DEPTH_TEST);

        frameLoop = new FrameLoop(window, MAX_FRAME_DELTA, Main::frameBudgetNanos);
        frameLoop.run(new FrameLoop.Frame() {
            @Override
            public void beforePoll() {
                if (PERF != null) PERF.frameStart();
            }

            @Override
            public void update(float dt) {
                com.stonebreak.core.dev.Perf.begin("update");
                Game.getInstance().update(dt);
                com.stonebreak.core.dev.Perf.end("update");
            }

            @Override
            public void afterUpdate() {
                com.stonebreak.assets.HotReload.frame();
                maybeAutoStartWorld();
                maybeAutoView();
                com.stonebreak.core.dev.SkyCapture.update();
                maybeAutoPause();
                Game.displayDebugInfo();
                inputRouter.pollActiveScreen();
            }

            @Override
            public void render() {
                frameRenderer.renderFrame();
            }

            @Override
            public void beforeSwap() {
                com.stonebreak.core.render.Screenshots.captureIfRequested(window.width(), window.height());
                maybeAutoScreen();
                maybeAutoFx();
                maybeAutoBattle();
                maybeAutoScreenshot();
                maybeAutoShots();
                if (com.stonebreak.core.dev.SkyCapture.shoot(window.width(), window.height())) {
                    requestClose();
                }
                maybeAutoChat();
                maybeAutoFigure();
                maybeAutoDrop();
                maybeAutoChest();
                maybeAutoStairs();
                if (com.stonebreak.core.dev.AutoSpells.tick(window.width(), window.height())) {
                    requestClose();
                }
                if (com.stonebreak.core.dev.AutoGust.tick(window.width(), window.height())) {
                    requestClose();
                }
                if (PERF != null) PERF.frameEnd(window.width(), window.height());
            }
        });
    }

    // ─── Dev: -Dstonebreak.autoworld=<name>[:<seed>] ─────────────────────────

    private boolean autoWorldDone;
    private int autoWorldMenuFrames;

    /**
     * Development shortcut: once the main menu is up, start (or load) the named
     * singleplayer world exactly as the world-select screen would — the same
     * {@code MultiplayerSession.startSingleplayer} path, integrated server and
     * all — so rendering changes can be eyeballed from one command line
     * without clicking through menus. Inert unless the property is set.
     */
    private void maybeAutoStartWorld() {
        if (autoWorldDone) {
            return;
        }
        String spec = System.getProperty("stonebreak.autoworld");
        if (spec == null || spec.isBlank()) {
            autoWorldDone = true;
            return;
        }
        if (Game.getInstance().getState() != GameState.MAIN_MENU) {
            return;
        }
        if (++autoWorldMenuFrames < 10) {
            return; // let the menu settle for a few frames first
        }
        autoWorldDone = true;
        AutoWorldSpec world = AutoWorldSpec.parse(spec, System.getProperty("stonebreak.autoscale"));
        String name = world.name();
        long seed = world.seed();
        if (world.badSeed()) {
            System.err.println("[autoworld] bad seed in " + spec + " — using " + seed);
        }
        // -Dstonebreak.vrd=<blocks>: vertical render distance for this session only (never saved).
        String vrd = System.getProperty("stonebreak.vrd");
        if (vrd != null && !vrd.isBlank()) {
            com.stonebreak.config.Settings.getInstance().setVerticalRenderDistance(Integer.parseInt(vrd.trim()));
            System.out.println("[autoworld] vertical render distance "
                + com.stonebreak.config.Settings.getInstance().getVerticalRenderDistance() + " blocks");
        }
        // A new world is written here with the requested terrain scale (the server only ever creates
        // default-scale worlds itself); an existing world keeps the scale it was created with.
        // -Dstonebreak.autogen=<standard|diffusion>: the generator of a world the hook creates (default Standard).
        com.stonebreak.world.generation.TerrainGeneratorType gen = null;
        String autogen = System.getProperty("stonebreak.autogen");
        if (autogen != null && !autogen.isBlank()) {
            try {
                gen = com.stonebreak.world.generation.TerrainGeneratorType.valueOf(autogen.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                System.err.println("[autoworld] unknown generator " + autogen + " (standard | diffusion)");
            }
        }
        // -Dstonebreak.autoclimate=<belts|zones|latitude>: the EXP-2 climate layout of a world the hook creates
        // (default belts; part of the world's identity, so an existing world keeps its own).
        com.stonebreak.world.generation.ClimateLayout climate = null;
        String autoclimate = System.getProperty("stonebreak.autoclimate");
        if (autoclimate != null && !autoclimate.isBlank()) {
            climate = com.stonebreak.world.generation.ClimateLayout.parse(autoclimate);
            if (climate == null) {
                System.err.println("[autoworld] unknown climate layout " + autoclimate + " (belts | zones | latitude)");
            }
        }
        // -Dstonebreak.autocurve=<1|2> (NewWorlds): the height curve of a DaedalusTGM-Exp world the hook creates; it
        // means nothing for Standard worlds (review-java LOW 4: alone it used to be ignored silently).
        String autocurve = System.getProperty("stonebreak.autocurve");
        boolean curveSet = autocurve != null && !autocurve.isBlank();
        if (curveSet && gen != com.stonebreak.world.generation.TerrainGeneratorType.DIFFUSION
                && !com.stonebreak.core.world.NewWorlds.exists(name)) {
            System.err.println("[autoworld] autocurve=" + autocurve + " only applies to DaedalusTGM-Exp worlds; add "
                + "-Dstonebreak.autogen=diffusion (this world is created " + (gen != null ? gen : "STANDARD") + ")");
        }
        if (!com.stonebreak.core.world.NewWorlds.exists(name)) {
            if (world.scale() != null || gen != null || climate != null || curveSet) {
                try {
                    com.stonebreak.core.world.NewWorlds.write(new com.stonebreak.core.world.NewWorlds.Options(name, seed,
                        gen, world.scale(), climate, null, false));
                } catch (java.io.IOException e) {
                    System.err.println("[autoworld] could not write the new world: " + e.getMessage());
                }
            }
        } else if (world.scale() != null || climate != null || gen != null || curveSet) {
            var existing = com.stonebreak.core.world.NewWorlds.read(name);
            if (existing != null && gen != null && existing.getGeneratorType() != gen) {
                System.err.println("[autoworld] '" + name + "' exists with generator " + existing.getGeneratorType()
                    + "; ignoring autogen=" + gen + " (pick a fresh world name)");
            }
            var curve = curveSet ? com.stonebreak.world.generation.HeightCurveVersion.parse(autocurve, null) : null;
            if (existing != null && curve != null && existing.getHeightCurve() != curve) {
                System.err.println("[autoworld] '" + name + "' exists with height curve v"
                    + existing.getHeightCurve().number() + "; ignoring autocurve=" + autocurve + " (pick a fresh world name)");
            }
            if (existing != null && world.scale() != null && existing.getTerrainScale() != world.scale()) {
                System.err.println("[autoworld] '" + name + "' exists at terrain scale "
                    + com.stonebreak.config.TerrainScaleOption.label(existing.getTerrainScale())
                    + "; ignoring scale=" + com.stonebreak.config.TerrainScaleOption.label(world.scale())
                    + " (pick a fresh world name)");
            }
            if (existing != null && climate != null && existing.getClimateLayout() != climate) {
                System.err.println("[autoworld] '" + name + "' exists with climate layout "
                    + existing.getClimateLayout().label() + "; ignoring autoclimate=" + climate.label()
                    + " (pick a fresh world name)");
            }
        }
        // -Dstonebreak.tgmpipe.model names the model of NEW worlds: a saved Daedalus world keeps the one it was made with
        // (review-python HIGH-1) unless -Dstonebreak.tgmpipe.forceModel=true.
        String flagModel = System.getProperty("stonebreak.tgmpipe.model");
        if (flagModel != null && !flagModel.isBlank() && !Boolean.getBoolean("stonebreak.tgmpipe.forceModel")) {
            var existing = com.stonebreak.core.world.NewWorlds.read(name);
            if (existing != null && existing.getGeneratorType() == com.stonebreak.world.generation.TerrainGeneratorType.DIFFUSION
                    && !com.stonebreak.world.generation.diffusion.tgmpipe.TerrainModels.refOf(flagModel)
                        .equals(existing.getTerrainModel())) {
                System.err.println("[autoworld] '" + name + "' was made with terrain model "
                    + existing.getTerrainModel().path() + " and keeps it; -Dstonebreak.tgmpipe.model=" + flagModel
                    + " applies to new worlds (pick a fresh world name, or add -Dstonebreak.tgmpipe.forceModel=true)");
            }
        }
        if (climate != null) {
            System.out.println("[autoworld] climate layout " + climate.label());
        }
        if (world.scale() != null) {
            System.out.println("[autoworld] terrain scale " + com.stonebreak.config.TerrainScaleOption.describe(world.scale()));
        }
        // -Dstonebreak.autorender=<chunks>: render distance for this session only (never saved),
        // so join timing can be measured at a fixed view (issue #345).
        String render = System.getProperty("stonebreak.autorender");
        if (render != null && !render.isBlank()) {
            com.stonebreak.config.Settings.getInstance().setRenderDistance(Integer.parseInt(render.trim()));
            System.out.println("[autoworld] render distance "
                + com.stonebreak.config.Settings.getInstance().getRenderDistance());
        }
        System.out.println("[autoworld] starting singleplayer world '" + name + "' seed " + seed);
        com.stonebreak.network.MultiplayerSession.startSingleplayer(name, seed);
    }

    // ─── Dev: -Dstonebreak.autoview=<x>:<y|top[+n]>:<z>:<yaw>:<pitch>[:<bob>[:<period>]] ─
    //          -Dstonebreak.autolod=<LOW|MEDIUM|HIGH|ULTRA>[:<lodDistance>]
    //          -Dstonebreak.autotime=<absolute ticks> (day × 24000 + tick: picks the moon's phase too)
    //          -Dstonebreak.autoweather=<clear|cloudy|rain|storm|auto> (the whole world, as /weather <mode> world)

    private boolean autoViewArmed;
    private long autoViewStartNanos = -1;

    /**
     * Development shortcut paired with {@code stonebreak.autoworld}: once the
     * world is entered, holds the player as a spectator at a fixed point with a
     * fixed camera, so distant-terrain changes can be screenshotted
     * from the same viewpoint run after run. {@code stonebreak.autolod}
     * overrides the LOD quality preset (and optionally the LOD distance) for
     * this session only — nothing is saved. An optional {@code bob} sways the
     * camera that many blocks up and down every {@code period} seconds (default
     * 3), to reproduce artifacts that only show while the camera moves. Inert
     * unless a property is set.
     */
    private void maybeAutoView() {
        if (Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        if (!autoViewArmed) {
            autoViewArmed = true;
            String time = System.getProperty("stonebreak.autotime");
            if (time != null && !time.isBlank()) {
                long ticks = Long.parseLong(time.trim());
                // The integrated server owns the clock, so set it there as /timeset does.
                com.stonebreak.network.MultiplayerSession.requestServerTimeSet(ticks);
                if (Game.getTimeOfDay() != null) Game.getTimeOfDay().setTicks(ticks);
                System.out.println("[autoview] time set to " + ticks);
            }
            String weather = System.getProperty("stonebreak.autoweather");
            if (weather != null && !weather.isBlank()) {
                var mode = com.stonebreak.world.weather.WeatherMode.parse(weather);
                if (mode != null && com.stonebreak.network.MultiplayerSession.requestServerWeatherSet(mode, true)) {
                    System.out.println("[autoview] weather set to " + mode);
                }
            }
            // -Dstonebreak.autoperspective=third: the third-person body (shots of the player's pose, #457).
            if ("third".equalsIgnoreCase(System.getProperty("stonebreak.autoperspective", "").trim())
                    && Game.getPlayer() != null && !Game.getPlayer().isThirdPerson()) {
                Game.getPlayer().togglePerspective();
                System.out.println("[autoview] third person");
            }
            String lod = System.getProperty("stonebreak.autolod");
            if (lod != null && !lod.isBlank()) {
                String[] p = lod.split(":");
                var settings = com.stonebreak.config.Settings.getInstance();
                settings.setLodQuality(p[0]);
                if (p.length > 1) {
                    settings.setLodDistance(Integer.parseInt(p[1]));
                }
                var world = Game.getWorld();
                if (world != null && world.getConfig() != null) {
                    world.getConfig().setLodQuality(
                            com.stonebreak.world.fastlod.FastLodQuality.parse(settings.getLodQuality()));
                    world.getConfig().setLodRange(settings.getLodDistance());
                }
                System.out.println("[autoview] LOD quality " + settings.getLodQuality()
                        + ", distance " + settings.getLodDistance());
            }
        }
        String spec = System.getProperty("stonebreak.autoview");
        var player = Game.getPlayer();
        if (spec == null || spec.isBlank() || player == null) {
            return;
        }
        String[] p = spec.split(":");
        if (p.length < 5) {
            return;
        }
        player.setSpectator(true);
        double x = Double.parseDouble(p[0]);
        double z = Double.parseDouble(p[2]);
        double y = p[1].startsWith("top") ? autoViewTopY(x, z, p[1]) : Double.parseDouble(p[1]);
        y = autoViewClimb(y);
        double[] cruise = autoViewCruise();
        x += cruise[0];
        z += cruise[1];
        double[] motion = PERF != null ? PERF.motion() : new double[3];
        x += motion[0];
        z += motion[1];
        if (p.length > 5) {
            if (autoViewStartNanos < 0) {
                autoViewStartNanos = System.nanoTime();
            }
            double period = p.length > 6 ? Double.parseDouble(p[6]) : 3.0;
            double t = (System.nanoTime() - autoViewStartNanos) / 1e9;
            y += Double.parseDouble(p[5]) * Math.sin(2.0 * Math.PI * t / period);
        }
        player.setPosition(x, y, z);
        player.setVelocity(new org.joml.Vector3f());
        player.getCamera().setYaw(Float.parseFloat(p[3]) + (float) motion[2]);
        player.getCamera().setPitch(Float.parseFloat(p[4]));
    }

    private long autoClimbStartNanos = -1;
    private double autoClimbBaseY = Double.NaN;

    /**
     * {@code -Dstonebreak.autoview.climb=<toY>:<blocksPerSecond>[:<holdSeconds>]}: holds the autoview height
     * for {@code holdSeconds} (default 10: the ground streams in), then climbs straight up from it at a fixed
     * rate to {@code toY} - a continuous vertical flight, no horizontal movement. Inert unless set.
     */
    private double autoViewClimb(double y) {
        String spec = System.getProperty("stonebreak.autoview.climb");
        if (spec == null || spec.isBlank()) {
            return y;
        }
        String[] c = spec.split(":");
        double toY = Double.parseDouble(c[0]);
        double rate = c.length > 1 ? Double.parseDouble(c[1]) : 30.0;
        double hold = c.length > 2 ? Double.parseDouble(c[2]) : 10.0;
        if (autoClimbStartNanos < 0) {
            autoClimbStartNanos = System.nanoTime();
        }
        double t = (System.nanoTime() - autoClimbStartNanos) / 1e9 - hold;
        if (t < 0) {
            return y;
        }
        if (Double.isNaN(autoClimbBaseY)) {
            autoClimbBaseY = y;
            System.out.println("[autoview] climb from y " + y + " to " + toY + " at " + rate + " b/s");
        }
        double climbed = Math.min(toY, autoClimbBaseY + rate * t);
        if (climbed >= toY && autoClimbReachedNanos < 0) {
            autoClimbReachedNanos = System.nanoTime();
            System.out.println("[autoview] climb reached y " + toY);
        }
        return climbed;
    }

    private long autoClimbReachedNanos = -1;

    /**
     * {@code -Dstonebreak.autoview.cruise=<blocksPerSecond>:<headingDegrees>[:<delay s>]}: once the climb
     * ({@code stonebreak.autoview.climb}) reached its height (or from the start without one), flies horizontally
     * at a fixed rate along the heading (0 = +X, 90 = +Z) after {@code delay} seconds (default 2) - columns leave
     * and enter the load disc continuously while the camera stays high. Returns the {dx, dz} offset. Inert unless
     * set.
     */
    private double[] autoViewCruise() {
        String spec = System.getProperty("stonebreak.autoview.cruise");
        if (spec == null || spec.isBlank()) {
            return new double[2];
        }
        boolean climbing = System.getProperty("stonebreak.autoview.climb") != null;
        if (climbing && autoClimbReachedNanos < 0) {
            return new double[2];
        }
        if (!climbing && autoClimbReachedNanos < 0) {
            autoClimbReachedNanos = System.nanoTime();
        }
        String[] c = spec.split(":");
        double rate = Double.parseDouble(c[0]);
        double heading = Math.toRadians(c.length > 1 ? Double.parseDouble(c[1]) : 0.0);
        double delay = c.length > 2 ? Double.parseDouble(c[2]) : 2.0;
        double t = (System.nanoTime() - autoClimbReachedNanos) / 1e9 - delay;
        if (t <= 0) {
            return new double[2];
        }
        return new double[] {rate * t * Math.cos(heading), rate * t * Math.sin(heading)};
    }

    /**
     * {@code top[+n]}: stand on the highest block of the column (n blocks above it),
     * re-evaluated every frame so the camera rises as the column streams in.
     */
    private static double autoViewTopY(double x, double z, String spec) {
        double above = spec.length() > 3 ? Double.parseDouble(spec.substring(4)) : 0.0;
        var world = Game.getWorld();
        // The surface tracker's TOP (water included); the world floor until the column is known.
        long top = world != null ? world.topY((long) Math.floor(x), (long) Math.floor(z))
            : com.stonebreak.world.operations.WorldConfiguration.SEA_LEVEL;
        return top + above;
    }

    // ─── Dev: -Dstonebreak.autofx=<seconds> ──────────────────────────────────

    private long autoFxStartNanos = -1;
    private long autoFxNextNanos;
    private boolean autoFxOff;
    private boolean autoFxStaged;
    private float autoFxLookX = Float.NaN, autoFxLookY, autoFxLookZ;

    /**
     * Development shortcut for FX shots (Stonebreak#436/#437): N seconds after entering the world, and every
     * 0.7 s from then on, plays every first-content asset binding in front of the camera through the real
     * binding paths — stone, dirt, wood and leaf debris (their SBOs' {@code break}), dust from a step on dirt,
     * and the player SBE's {@code splash}. Inert unless the property is set.
     * Options after the seconds: {@code :torches} places ground torches on the air above the ground ahead (their
     * SBO's {@code ambient} flame — placing into air passes the server's edit rules, clearing would not), plus a
     * standing furnace-smoke FX beside them; {@code :night} sets midnight; {@code :quiet} skips the bursts;
     * {@code :gameplay} plays the Stonebreak#441 effects instead (a fire-bolt trail sweeping across the view, its
     * impact burst, a decoy's smoke and a swimmer's ripples).
     */
    private void maybeAutoFx() {
        if (autoFxOff) {
            return;
        }
        String spec = System.getProperty("stonebreak.autofx");
        if (spec == null || spec.isBlank()) {
            autoFxOff = true;
            return;
        }
        if (Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        long now = System.nanoTime();
        if (autoFxStartNanos < 0) {
            double seconds = 5;
            try {
                seconds = Double.parseDouble(spec.trim().split(":")[0]);
            } catch (NumberFormatException ignored) {
                // keep default
            }
            autoFxStartNanos = now + (long) (seconds * 1e9);
            autoFxNextNanos = autoFxStartNanos;
            return;
        }
        if (!Float.isNaN(autoFxLookX)) {
            aimCameraAt(autoFxLookX, autoFxLookY, autoFxLookZ);
        }
        if (now >= autoFxStartNanos && Game.getPlayer() != null && spec.contains(":gameplay")) {
            if (!autoFxStaged) {
                autoFxStaged = true;
                stageAutoFx(java.util.Arrays.asList(spec.trim().split(":")));
            }
            autoFxGameplay(now);
            return;
        }
        if (now < autoFxNextNanos || Game.getPlayer() == null) {
            return;
        }
        autoFxNextNanos = now + 700_000_000L;
        java.util.List<String> opts = java.util.Arrays.asList(spec.trim().split(":"));
        if (!autoFxStaged) {
            autoFxStaged = true;
            stageAutoFx(opts);
        }
        if (opts.contains("quiet")) {
            return;
        }
        var camera = Game.getPlayer().getCamera();
        org.joml.Vector3d eye = camera.getPosition();
        org.joml.Vector3f front = new org.joml.Vector3f(camera.getFront().x, 0, camera.getFront().z).normalize();
        org.joml.Vector3f right = new org.joml.Vector3f(-front.z, 0, front.x);
        com.stonebreak.blocks.BlockType[] blocks = {com.stonebreak.blocks.BlockType.STONE,
                com.stonebreak.blocks.BlockType.DIRT, com.stonebreak.blocks.BlockType.WOOD,
                com.stonebreak.blocks.BlockType.LEAVES};
        for (int i = 0; i < blocks.length; i++) {
            float side = (i - 1.5f) * 1.6f;
            int x = (int) Math.floor(eye.x + front.x * 4 + right.x * side);
            int y = (int) Math.floor(eye.y - 0.2f);
            int z = (int) Math.floor(eye.z + front.z * 4 + right.z * side);
            com.stonebreak.fx.bindings.BlockFx.breakAt(blocks[i], x, y, z);
        }
        com.stonebreak.fx.bindings.BlockFx.stepAt(com.stonebreak.blocks.BlockType.DIRT,
                eye.x + front.x * 3 - right.x * 1.2f, eye.y - com.stonebreak.player.PlayerCharacter.get().eyeHeight(), eye.z + front.z * 3 - right.z * 1.2f);
        com.stonebreak.fx.bindings.EntityFx.splash(com.stonebreak.player.PlayerCharacter.ASSET_ID,
                eye.x + front.x * 3 + right.x * 1.5f, eye.y - com.stonebreak.player.PlayerCharacter.get().eyeHeight(), eye.z + front.z * 3 + right.z * 1.5f, 9f);
        com.stonebreak.fx.FxRuntime rt = com.stonebreak.fx.Fx.installed();
        if (rt != null) {
            System.out.printf("[autofx] live=%d instances=%d sim=%.3fms enabled=%s%n", rt.liveParticles(),
                    rt.instanceCount(), rt.lastUpdateNanos() / 1e6, com.stonebreak.fx.Fx.enabled());
        }
    }

    private com.stonebreak.fx.TrailFx autoFxTrail;
    private float autoFxTrailAt = Float.NaN;
    private long autoFxLastNanos;

    /**
     * {@code :gameplay}: every frame a fire-bolt trail flies 25 blocks/s across the view 5 blocks ahead (a new
     * streak every 8 blocks, ending in its impact burst); every 0.7 s decoy smoke on the left and a ripple on the
     * ground (or water) to the right, all around where the camera faces (pair with {@code stonebreak.autoview}).
     */
    private void autoFxGameplay(long now) {
        var camera = Game.getPlayer().getCamera();
        org.joml.Vector3d eye = camera.getPosition();
        org.joml.Vector3f front = new org.joml.Vector3f(camera.getFront().x, 0, camera.getFront().z).normalize();
        org.joml.Vector3f right = new org.joml.Vector3f(-front.z, 0, front.x);
        float dt = autoFxLastNanos == 0 ? 0f : Math.min(0.1f, (now - autoFxLastNanos) / 1e9f);
        autoFxLastNanos = now;
        if (autoFxTrail == null) {
            autoFxTrail = new com.stonebreak.fx.TrailFx(com.stonebreak.mobs.entities.FireBolt.TRAIL_FX);
        }
        double cx = eye.x + front.x * 5f, cz = eye.z + front.z * 5f, by = eye.y - 1.4;
        autoFxTrailAt = Float.isNaN(autoFxTrailAt) ? -4f : autoFxTrailAt + 25f * dt;
        if (autoFxTrailAt > 4f) {
            autoFxTrail.end();
            com.stonebreak.fx.Fx.fire(com.stonebreak.mobs.entities.FireBolt.IMPACT_FX,
                    cx + right.x * 4f, by, cz + right.z * 4f);
            autoFxTrailAt = -4f;
        }
        autoFxTrail.follow(cx + right.x * autoFxTrailAt, by, cz + right.z * autoFxTrailAt, -right.x, 0, -right.z);
        if (now < autoFxNextNanos) {
            return;
        }
        autoFxNextNanos = now + 700_000_000L;
        double sx = eye.x + front.x * 4f - right.x * 2.5f, sz = eye.z + front.z * 4f - right.z * 2.5f;
        com.stonebreak.fx.Fx.fire(com.stonebreak.player.combat.illusionist.MirroredDeceitAbility.SMOKE_FX,
                sx, autoFxSurface(sx, eye.y, sz), sz);
        for (int i = 0; i < 2; i++) {
            double rx = eye.x + front.x * (5f + i * 1.5f) + right.x * (1.5f + i * 0.8f);
            double rz = eye.z + front.z * (5f + i * 1.5f) + right.z * (1.5f + i * 0.8f);
            com.stonebreak.fx.bindings.EntityFx.ripple(com.stonebreak.player.PlayerCharacter.ASSET_ID,
                    rx, autoFxSurface(rx, eye.y, rz), rz);
        }
        com.stonebreak.fx.FxRuntime rt = com.stonebreak.fx.Fx.installed();
        if (rt != null) {
            System.out.printf("[autofx] gameplay live=%d instances=%d%n", rt.liveParticles(), rt.instanceCount());
        }
    }

    /** The top of the first block (or water surface) below {@code (x, fromY, z)}, scanning 12 blocks down. */
    private static double autoFxSurface(double x, double fromY, double z) {
        var world = Game.getWorld();
        long bx = (long) Math.floor(x), bz = (long) Math.floor(z);
        for (long y = (long) Math.floor(fromY); world != null && y > fromY - 12; y--) {
            var block = world.getBlockAt(bx, y, bz);
            if (block == com.stonebreak.blocks.BlockType.WATER) return y + 0.875;
            if (block != null && block != com.stonebreak.blocks.BlockType.AIR && block.isSolid()) return y + 1.0;
        }
        return fromY - 1.62;
    }

    /** {@link #maybeAutoFx}'s one-time staging: torches on the ground ahead, night, a standing smoke FX. */
    private void stageAutoFx(java.util.List<String> opts) {
        var world = Game.getWorld();
        var player = Game.getPlayer();
        if (world == null || player == null) return;
        org.joml.Vector3d pos = player.getPosition();
        org.joml.Vector3f front = new org.joml.Vector3f(player.getCamera().getFront().x, 0,
                player.getCamera().getFront().z).normalize();
        if (opts.contains("torches")) {
            var torchBlock = com.stonebreak.blocks.torch.TorchBlock.block();
            String ground = com.stonebreak.blocks.torch.TorchState.ground().toStateString();
            int placed = 0;
            for (int i = 0; i < 5; i++) {
                float side = (i - 2) * 1.7f;
                int x = (int) Math.floor(pos.x + front.x * 4.5f - front.z * side);
                int z = (int) Math.floor(pos.z + front.z * 4.5f + front.x * side);
                for (int y = (int) Math.floor(pos.y) + 3; y > pos.y - 6; y--) {
                    var below = world.getBlockAt(x, y - 1, z);
                    if (world.getBlockAt(x, y, z) == com.stonebreak.blocks.BlockType.AIR
                            && below != null && below.isSolid()) {
                        if (world.setBlockAt(x, y, z, torchBlock, true, ground)) placed++;
                        // Survival worlds refuse a dev placement server-side; the flame FX itself still shows.
                        com.stonebreak.fx.Fx.play("stonebreak:torch_fire", x + 0.5, y + 0.62, z + 0.5);
                        break;
                    }
                }
            }
            double sx = pos.x + front.x * 6.5f, sz = pos.z + front.z * 6.5f;
            var smoke = com.stonebreak.fx.Fx.play("stonebreak:furnace_smoke", sx, pos.y + 0.5, sz);
            autoFxLookX = (float) (pos.x + front.x * 4.5f);
            autoFxLookY = (float) (pos.y + 0.3);
            autoFxLookZ = (float) (pos.z + front.z * 4.5f);
            System.out.println("[autofx] torches placed=" + placed + " smoke=" + (smoke != null));
        }
        if (opts.contains("night")) {
            long day = Game.getTimeOfDay() != null ? Game.getTimeOfDay().getDay() : 0L;
            long midnight = day * com.stonebreak.world.TimeOfDay.TICKS_PER_DAY + 18000L;
            com.stonebreak.network.MultiplayerSession.requestServerTimeSet(midnight);
            if (Game.getTimeOfDay() != null) Game.getTimeOfDay().setTicks(midnight);
        }
    }

    private void aimCameraAt(double x, double y, double z) {
        var player = Game.getPlayer();
        if (player == null) return;
        org.joml.Vector3d pos = player.getPosition();
        double dx = x - pos.x;
        double dz = z - pos.z;
        double dy = y - (pos.y + 1.6);
        player.getCamera().setYaw((float) Math.toDegrees(Math.atan2(dz, dx)));
        player.getCamera().setPitch((float) Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
    }

    // ─── Dev: -Dstonebreak.autoscreen=<seconds>:<inventory|workbench|chat|f3|character|talents|creation|terrain|death> 

    private long autoScreenDeadlineNanos = -1;
    private boolean autoScreenDone;

    /**
     * Development shortcut paired with {@code stonebreak.autoworld} (#300): N seconds after the world is
     * entered, opens the inventory screen, or places a crafting table in front of the player and opens
     * it, through the game's own paths, so the container documents can be screenshotted from a script.
     * Inert unless the property is set.
     */
    private void maybeAutoScreen() {
        if (autoScreenDone) {
            return;
        }
        String spec = System.getProperty("stonebreak.autoscreen");
        if (spec == null || spec.isBlank()) {
            autoScreenDone = true;
            return;
        }
        if (Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        String[] parts = spec.split(":");
        if (autoScreenDeadlineNanos < 0) {
            double seconds = 5;
            try {
                seconds = Double.parseDouble(parts[0].trim());
            } catch (NumberFormatException ignored) {
                // keep default
            }
            autoScreenDeadlineNanos = System.nanoTime() + (long) (seconds * 1e9);
            return;
        }
        if (System.nanoTime() < autoScreenDeadlineNanos) {
            return;
        }
        autoScreenDone = true;
        String which = parts.length > 1 ? parts[1].trim() : "inventory";
        if (which.equals("workbench")) {
            var world = Game.getWorld();
            var player = Game.getPlayer();
            if (world == null || player == null) {
                System.err.println("[autoscreen] world/player not ready");
                return;
            }
            org.joml.Vector3d pos = player.getPosition();
            int x = (int) Math.floor(pos.x) + 2;
            int y = (int) Math.floor(pos.y);
            int z = (int) Math.floor(pos.z);
            world.setBlockAt(x, y, z, com.stonebreak.blocks.BlockType.WORKBENCH, true);
            System.out.println("[autoscreen] using a workbench at " + x + "," + y + "," + z);
            Game.getInstance().useWorkbench(new com.stonebreak.util.BlockPos(x, y, z));
        } else if (which.equals("character")) { // the Character key: the merged Character tab (the inventory)
            System.out.println("[autoscreen] opening the Character tab");
            Game.getInstance().toggleCharacterScreen();
        } else if (which.equals("talents")) { // #301: the character sheet document (the Talents tab)
            System.out.println("[autoscreen] opening the Talents tab");
            Game.getInstance().toggleInventoryScreen();
            Game.getInstance().openCharacterTab(com.stonebreak.rpg.CharacterPanelTab.TALENTS);
        } else if (which.equals("creation") || which.equals("terrain")) { // #301: the two creation state documents
            System.out.println("[autoscreen] entering " + which);
            Game.getInstance().setState(which.equals("creation") ? GameState.CHARACTER_CREATION : GameState.TERRAIN_MAPPER);
        } else if (which.equals("death")) { // #302: the death screen (pair with autopause: pausing while dead)
            System.out.println("[autoscreen] killing the player");
            Game.getPlayer().damage(Float.MAX_VALUE);
        } else if (which.equals("f3")) { // #301: the F3 debug overlay document
            System.out.println("[autoscreen] showing the F3 overlay");
            Game.getDebugOverlay().toggleVisibility();
        } else if (which.equals("chat")) { // #301: the chat document, open with a line typed and the picker up
            var chat = Game.getInstance().getChatSystem();
            System.out.println("[autoscreen] opening the chat");
            chat.addMessage("<autoscreen> hello [banana] and [problem]");
            chat.addMessage("Teleported to 120, 64, -38", new float[]{0.6f, 1f, 0.6f, 1f});
            chat.openChat();
            for (char ch : "hi [sword]".toCharArray()) {
                chat.handleCharInput(ch);
            }
            chat.toggleEmojiPicker();
        } else {
            System.out.println("[autoscreen] opening the inventory");
            Game.getInstance().toggleInventoryScreen();
        }
    }

    // ─── Dev: -Dstonebreak.autobattle=<seconds>[:skipintro] ───────────────────

    private long autoBattleDeadlineNanos = -1;
    private boolean autoBattleDone;

    /**
     * Development shortcut paired with {@code stonebreak.autoworld}: N seconds after the world is
     * entered, starts the Focus battle exactly as {@code /battle} does (entering the arena on the
     * way), optionally skipping the camera intro, so the mode can be screenshotted from a script.
     * Inert unless the property is set.
     */
    private com.stonebreak.battle.stage.BattleAutoScript autoBattleScript;
    private boolean autoBattleSkipIntro;

    private void maybeAutoBattle() {
        if (autoBattleDone && autoBattleSkipIntro && com.stonebreak.battle.stage.FocusBattle.isActive()
                && !com.stonebreak.battle.stage.FocusBattle.encounterTransitionActive()) {
            autoBattleSkipIntro = false; // the battle begins a frame after it is requested
            com.stonebreak.battle.stage.FocusBattle.skipIntroNow();
            System.out.println("[autobattle] intro skipped");
        }
        if (autoBattleDone) {
            // ...:script:<dir> / ...:shots:<dir>: a bot plays the fight and dumps labelled screenshots.
            if (autoBattleScript != null
                    && autoBattleScript.frame(Game.getDeltaTime(), window.width(), window.height())) {
                autoBattleScript = null;
                stopLoop();
            }
            return;
        }
        String spec = System.getProperty("stonebreak.autobattle");
        if (spec == null || spec.isBlank()) {
            autoBattleDone = true;
            return;
        }
        // Arm on the first PLAYING frame, and only fire from PLAYING: a window that lost focus under
        // the compositor auto-pauses, and the battle refuses to start from the pause menu.
        if (Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        String[] parts = spec.split(":");
        if (autoBattleDeadlineNanos < 0) {
            double seconds = 3;
            try {
                seconds = Double.parseDouble(parts[0].trim());
            } catch (NumberFormatException ignored) {
                // keep default
            }
            autoBattleDeadlineNanos = System.nanoTime() + (long) (seconds * 1e9);
            return;
        }
        if (System.nanoTime() < autoBattleDeadlineNanos) {
            return;
        }
        autoBattleDone = true;
        String result = com.stonebreak.battle.stage.FocusBattle.start();
        System.out.println("[autobattle] " + result + " (pending="
                + com.stonebreak.battle.stage.FocusBattle.isStartPending() + ")");
        autoBattleScript = com.stonebreak.battle.stage.BattleAutoScript.parse(parts);
        autoBattleSkipIntro = parts.length > 1 && parts[1].trim().equalsIgnoreCase("skipintro");
    }

    // ─── Dev: -Dstonebreak.autochat=<seconds>:<line>[;<line>...][|<seconds>:...] ──

    private long autoChatStartNanos = -1;
    private java.util.ArrayDeque<String> autoChatGroups;

    /**
     * Types chat lines as the player at set times into the world, exactly as if entered in the
     * chat box — so server-side commands go to the server like any other. Groups are
     * {@code <seconds>:<line>;<line>} joined by {@code |}, seconds counted from entering the world
     * and in ascending order. Drives in-game checks that need a setup, e.g. a goblin hunt:
     * {@code -Dstonebreak.autochat="5:/cheats 1;/spawn sheep 4;/spawn goblin 3|60:/goblins list"}.
     * Inert unless set.
     */
    private com.stonebreak.mobs.entities.RemotePlayer autoFigure;
    private boolean autoDropDone;
    private long autoDropStartNanos = -1;

    /**
     * {@code -Dstonebreak.autodrop=<objectId>,<objectId>,...[@<seconds>[@<blocks>]]} (drop shots): once, after
     * {@code seconds} (default 4), drops one of each object (blocks and items) in a row across the view {@code blocks}
     * (default 2.2) ahead of the camera, without a toss, so they fall straight and lie side by side. Client-world drops (like the
     * autofigure): they render and bob but nobody can pick them up. Inert unless set.
     */
    private void maybeAutoDrop() {
        String spec = System.getProperty("stonebreak.autodrop");
        if (autoDropDone || spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        var player = Game.getPlayer();
        var world = Game.getWorld();
        if (player == null || world == null || world.getEntityManager() == null) return;
        String[] p = spec.split("@");
        if (autoDropStartNanos < 0) autoDropStartNanos = System.nanoTime();
        double delay = p.length > 1 ? Double.parseDouble(p[1]) : 4.0;
        double ahead = p.length > 2 ? Double.parseDouble(p[2]) : 2.2;
        if ((System.nanoTime() - autoDropStartNanos) / 1e9 < delay) return;
        autoDropDone = true;
        String[] ids = p[0].split(",");
        org.joml.Vector3f front = player.getCamera().getFront();
        org.joml.Vector3d cam = player.getCamera().getPosition();
        double fx = front.x, fz = front.z, len = Math.max(1e-6, Math.hypot(fx, fz));
        fx /= len;
        fz /= len;
        for (int i = 0; i < ids.length; i++) {
            String id = ids[i].trim();
            double side = (i - (ids.length - 1) / 2.0) * 0.55; // across the view, centred
            org.joml.Vector3d at = new org.joml.Vector3d(cam.x + fx * ahead - fz * side, cam.y - 0.6,
                    cam.z + fz * ahead + fx * side);
            org.joml.Vector3f still = new org.joml.Vector3f();
            com.stonebreak.items.ItemType item = com.stonebreak.items.ItemType.getByObjectId(id);
            com.stonebreak.mobs.entities.Entity drop;
            if (item != null) {
                drop = com.stonebreak.mobs.entities.ItemDrop.createDropWithVelocity(world, at,
                        new com.stonebreak.items.ItemStack(item, 1), still);
            } else {
                com.stonebreak.blocks.BlockType block = com.stonebreak.blocks.BlockType.getByObjectId(id);
                if (block == null) {
                    System.out.println("[autodrop] unknown object " + id);
                    continue;
                }
                drop = com.stonebreak.mobs.entities.BlockDrop.createDropWithVelocity(world, at, block, still);
            }
            world.getEntityManager().addEntity(drop);
            System.out.println("[autodrop] " + id + " at " + at);
        }
    }
    private long autoChestStartNanos = -1;
    private com.stonebreak.util.BlockPos autoChestPos;
    private boolean autoChestLid;

    /**
     * {@code -Dstonebreak.autochest=<seconds>[:<period>]} (chest shots, block meta sync): after {@code seconds}
     * (default 4) the INTEGRATED SERVER puts a chest 2.5 blocks ahead of the camera on the ground, facing the camera
     * (the generic SBO facing, as a placement would), then a stand-in viewer opens and closes it every {@code period}
     * seconds (default 2) through the chest's viewer count - so what the client draws arrived through the
     * replicated block, the facing echo and the animation-state echo. Needs a singleplayer/host session. Inert
     * unless set.
     */
    private void maybeAutoChest() {
        String spec = System.getProperty("stonebreak.autochest");
        if (spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        var player = Game.getPlayer();
        var world = Game.getWorld();
        var server = com.stonebreak.network.MultiplayerSession.getServer();
        if (player == null || world == null || server == null) return;
        String[] p = spec.split(":");
        double delay = Double.parseDouble(p[0]);
        double period = p.length > 1 ? Double.parseDouble(p[1]) : 2.0;
        if (autoChestStartNanos < 0) autoChestStartNanos = System.nanoTime();
        double t = (System.nanoTime() - autoChestStartNanos) / 1e9 - delay;
        if (t < 0) return;
        if (autoChestPos == null) {
            org.joml.Vector3f front = player.getCamera().getFront();
            org.joml.Vector3d cam = player.getCamera().getPosition();
            double fx = front.x, fz = front.z, len = Math.max(1e-6, Math.hypot(fx, fz));
            int x = (int) Math.floor(cam.x + fx / len * 2.5);
            int z = (int) Math.floor(cam.z + fz / len * 2.5);
            int y = (int) world.topY(x, z); // on the ground of its own column
            var facing = com.stonebreak.blocks.SboFacing.placedFacing(front.x, front.z);
            autoChestPos = new com.stonebreak.util.BlockPos(x, y, z);
            server.executeOnTick(() -> {
                var sw = server.worldContext().world();
                if (sw != null && com.stonebreak.world.SimBlockEdits.set(sw, x, y, z,
                        com.stonebreak.blocks.BlockType.CHEST)) {
                    sw.getChestRegistry().onBlockPlaced(sw, x, y, z);
                    sw.setBlockFacing(x, y, z, facing);
                }
            });
            System.out.println("[autochest] chest at " + autoChestPos + " facing " + facing);
        }
        boolean open = ((long) Math.floor(t / period)) % 2 == 1;
        if (open != autoChestLid) {
            autoChestLid = open;
            final var pos = autoChestPos;
            server.executeOnTick(() -> {
                var sw = server.worldContext().world();
                if (sw != null) sw.getChestRegistry().setViewing(sw, pos, AUTOCHEST_VIEWER, open);
            });
            System.out.println("[autochest] server lid " + (open ? "open" : "closed") + " at t=" + t);
        }
    }

    private long autoStairsStartNanos = -1;
    private boolean autoStairsDone;

    /**
     * {@code -Dstonebreak.autostairs=<seconds>} (model-facing stage): after {@code seconds} the INTEGRATED SERVER
     * lays a stone stage 3 blocks ahead (cleared above). Row 1: oak stairs climbing NORTH, EAST, SOUTH, WEST left to
     * right. Row 2: spiked walls leaning the same four ways. Row 3: a furnace, a bedroll and a chest turned toward the
     * camera, a stalagmite facing EAST, a stone pillar with wall torches on its camera side and its left, and a ground
     * torch. Everything replicated like any server edit. Needs a singleplayer/host session. Inert unless set.
     */
    private void maybeAutoStairs() {
        String spec = System.getProperty("stonebreak.autostairs");
        if (autoStairsDone || spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        var player = Game.getPlayer();
        var world = Game.getWorld();
        var server = com.stonebreak.network.MultiplayerSession.getServer();
        if (player == null || world == null || server == null) return;
        if (autoStairsStartNanos < 0) autoStairsStartNanos = System.nanoTime();
        if ((System.nanoTime() - autoStairsStartNanos) / 1e9 < Double.parseDouble(spec.trim())) return;
        autoStairsDone = true;
        org.joml.Vector3f front = player.getCamera().getFront();
        org.joml.Vector3d cam = player.getCamera().getPosition();
        double fx = front.x, fz = front.z, len = Math.max(1e-6, Math.hypot(fx, fz));
        fx /= len;
        fz /= len;
        com.openmason.engine.model.Facing[] climbs = {com.openmason.engine.model.Facing.NORTH, com.openmason.engine.model.Facing.EAST,
                com.openmason.engine.model.Facing.SOUTH, com.openmason.engine.model.Facing.WEST};
        // A clean stage: a stone floor one below the camera column's ground, cleared three high above it.
        final int cx = (int) Math.floor(cam.x + fx * 3.0), cz = (int) Math.floor(cam.z + fz * 3.0);
        final int y = (int) world.topY((int) Math.floor(cam.x), (int) Math.floor(cam.z));
        final int dx = (int) Math.round(-fz), dz = (int) Math.round(fx); // left to right across the view
        final int ax = (int) Math.round(fx), az = (int) Math.round(fz);    // away from the camera
        final com.openmason.engine.model.Facing towardCamera = com.stonebreak.blocks.SboFacing.placedFacing((float) fx, (float) fz);
        server.executeOnTick(() -> {
            var sw = server.worldContext().world();
            if (sw == null) return;
            for (int a = -4; a <= 5; a++) {
                for (int b = -1; b <= 6; b++) {
                    int x = cx + dx * a + ax * b, z = cz + dz * a + az * b;
                    com.stonebreak.world.SimBlockEdits.set(sw, x, y - 1, z, com.stonebreak.blocks.BlockType.STONE);
                    for (int h = 0; h < 3; h++) {
                        com.stonebreak.world.SimBlockEdits.set(sw, x, y + h, z, com.stonebreak.blocks.BlockType.AIR);
                    }
                }
            }
            for (int i = 0; i < climbs.length; i++) {
                // Row 1: stairs climbing N, E, S, W.
                int x = cx + dx * (2 * i - 3), z = cz + dz * (2 * i - 3);
                if (com.stonebreak.world.SimBlockEdits.set(sw, x, y, z, com.stonebreak.blocks.BlockType.OAK_STAIRS)) {
                    sw.setBlockFacing(x, y, z, com.stonebreak.blocks.stairs.StairState.genericFacing(climbs[i]));
                }
                // Row 2: spiked walls leaning N, E, S, W.
                int wx = x + ax * 2, wz = z + az * 2;
                com.stonebreak.world.SimBlockEdits.set(sw, wx, y, wz, com.stonebreak.blocks.BlockType.PALISADE,
                        com.stonebreak.blocks.palisade.PalisadeState.stateStringFor(climbs[i]));
            }
            // Row 3: blocks with a front, each turned toward the camera; a stalagmite; a stone pillar with torches.
            com.stonebreak.blocks.BlockType[] fronted = {com.stonebreak.blocks.BlockType.FURNACE,
                    com.stonebreak.blocks.BlockType.BEDROLL, com.stonebreak.blocks.BlockType.CHEST};
            for (int i = 0; i < fronted.length; i++) {
                int x = cx + dx * (2 * i - 3) + ax * 4, z = cz + dz * (2 * i - 3) + az * 4;
                if (com.stonebreak.world.SimBlockEdits.set(sw, x, y, z, fronted[i])) {
                    if (fronted[i] == com.stonebreak.blocks.BlockType.FURNACE && sw.getFurnaceRegistry() != null) {
                        sw.getFurnaceRegistry().onBlockPlaced(sw, x, y, z, fronted[i]);
                    }
                    if (fronted[i] == com.stonebreak.blocks.BlockType.CHEST) sw.getChestRegistry().onBlockPlaced(sw, x, y, z);
                    sw.setBlockFacing(x, y, z, towardCamera);
                }
            }
            int sx = cx + dx * 3 + ax * 4, sz = cz + dz * 3 + az * 4;
            com.stonebreak.world.SimBlockEdits.set(sw, sx, y, sz, com.stonebreak.blocks.BlockType.LIMESTONE_STALAGMITE,
                    new com.stonebreak.blocks.stalagmite.StalagmiteState(1, false, com.openmason.engine.model.Facing.EAST).toStateString());
            int px = cx + dx * 5 + ax * 4, pz = cz + dz * 5 + az * 4; // a pillar, torches on its camera side and its left
            com.stonebreak.world.SimBlockEdits.set(sw, px, y, pz, com.stonebreak.blocks.BlockType.STONE);
            com.stonebreak.world.SimBlockEdits.set(sw, px, y + 1, pz, com.stonebreak.blocks.BlockType.STONE);
            com.stonebreak.blocks.BlockType torch = com.stonebreak.blocks.torch.TorchBlock.block();
            int tx = px - ax, tz = pz - az; // in front of the pillar, toward the camera: hangs off the pillar's wall
            com.stonebreak.world.SimBlockEdits.set(sw, tx, y + 1, tz, torch, com.stonebreak.blocks.torch.TorchState.side(
                    com.openmason.engine.model.Facing.fromLook(-ax, -az)).toStateString());
            int lx = px - dx, lz = pz - dz; // on the pillar's left side
            com.stonebreak.world.SimBlockEdits.set(sw, lx, y + 1, lz, torch, com.stonebreak.blocks.torch.TorchState.side(
                    com.openmason.engine.model.Facing.fromLook(-dx, -dz)).toStateString());
            int gx = px + dx * 2, gz = pz + dz * 2; // and one on the ground
            com.stonebreak.world.SimBlockEdits.set(sw, gx, y, gz, torch, com.stonebreak.blocks.torch.TorchState.ground().toStateString());
        });
        System.out.println("[autostairs] stage at " + cx + "," + y + "," + cz + ": stairs, walls, fronted blocks, stalagmite, torches");
    }

    /** The stand-in viewer id the autochest hook opens chests as (no real player has it). */
    private static final int AUTOCHEST_VIEWER = -77;

    private long autoFigureStartNanos = -1;

    /**
     * {@code -Dstonebreak.autofigure=<item objectId>[@<seconds>[@<yaw offset degrees>]]} (#458 shots): after {@code seconds} (default 4)
     * in a world, places a client-only player figure 2.4 blocks ahead of the camera and to the left (floating, hands at eye level), facing it, holding the item on its
     * grip socket and swinging every 2.5 s (the remote-player held-item path seen from the front); the local player
     * selects the same item once it is in its hotbar. {@code -Dstonebreak.autofigure.look=hat:TOP_HAT,hair:MALE_HAIR_1,...}
     * gives the figure a look (#459, through the known looks like a real remote player) and
     * {@code -Dstonebreak.autofigure.decoy=true} puts its decoy beside it (decoys wear their caster's look);
     * {@code -Dstonebreak.autofigure.pitch=<degrees>} pitches its replicated look (#460). Inert unless set.
     */
    private void maybeAutoFigure() {
        String spec = System.getProperty("stonebreak.autofigure");
        if (spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) return;
        var player = Game.getPlayer();
        var world = Game.getWorld();
        if (player == null || world == null || Game.getEntityManager() == null) return;
        String[] p = spec.split("@");
        if (autoFigureStartNanos < 0) autoFigureStartNanos = System.nanoTime();
        double t = (System.nanoTime() - autoFigureStartNanos) / 1e9;
        double delay = p.length > 1 ? Double.parseDouble(p[1]) : 4.0;
        if (t < delay) return;
        String objectId = p[0].trim();
        if (autoFigure == null) {
            com.stonebreak.items.Item item = com.stonebreak.items.ItemType.getByObjectId(objectId);
            if (item == null) item = com.stonebreak.blocks.BlockType.getByObjectId(objectId);
            org.joml.Vector3f front = player.getCamera().getFront();
            org.joml.Vector3d cam = player.getCamera().getPosition();
            double fx = front.x, fz = front.z, len = Math.max(1e-6, Math.hypot(fx, fz));
            fx /= len;
            fz /= len;
            // 2.4 ahead of the camera, 0.7 to the left of the view axis, floating so its hands are just below the
            // camera's eye line: a clear, straight-on view of the held object whatever the terrain.
            org.joml.Vector3d at = new org.joml.Vector3d(cam.x + fx * 2.4 + fz * 0.7,
                    cam.y - com.stonebreak.player.PlayerCharacter.get().hipHeight() - 0.25,
                    cam.z + fz * 2.4 - fx * 0.7);
            float yaw = player.getCamera().getYaw() + 180f + (p.length > 2 ? Float.parseFloat(p[2]) : 0f);
            autoFigure = new com.stonebreak.mobs.entities.RemotePlayer(world, at, -458, "figure");
            autoFigure.setNetworkShadow(true);
            com.stonebreak.network.client.NetworkInterpolator interp =
                    new com.stonebreak.network.client.NetworkInterpolator();
            interp.seed(at.x, at.y, at.z, yaw, 0f);
            autoFigure.setInterpolator(interp);
            // -Dstonebreak.autofigure.pitch=<degrees>: the figure's replicated look pitch, as a state packet would
            // set it (#460 head-look shots; the graph's look limits clamp it at +-45).
            autoFigure.applyNetworkState(at.x, at.y, at.z, yaw,
                    Float.parseFloat(System.getProperty("stonebreak.autofigure.pitch", "0")));
            autoFigure.setHeldItem(item);
            Game.getEntityManager().addEntity(autoFigure);
            System.out.println("[autofigure] " + objectId + " -> " + item + " at " + at);
            // #459 shots: the figure's look through the real remote path (the known looks), and a decoy of it.
            String lookSpec = System.getProperty("stonebreak.autofigure.look");
            if (lookSpec != null && !lookSpec.isBlank()) {
                var look = com.stonebreak.player.appearance.PlayerAppearance.defaults();
                for (String part : lookSpec.split(",")) {
                    String[] kv = part.split(":", 2);
                    if (kv.length == 2) look = look.withItem(kv[0].trim(), kv[1].trim());
                }
                com.stonebreak.player.appearance.KnownLooks.put(-458, look);
            }
            if (Boolean.getBoolean("stonebreak.autofigure.decoy")) {
                org.joml.Vector3d side = new org.joml.Vector3d(at.x - fz * 1.6, at.y, at.z + fx * 1.6);
                var decoy = new com.stonebreak.mobs.entities.IllusionDecoy(world, side, null, 120f);
                decoy.setOwnerPlayerId(-458);
                decoy.setNetworkShadow(true);
                com.stonebreak.network.client.NetworkInterpolator di = new com.stonebreak.network.client.NetworkInterpolator();
                di.seed(side.x, side.y, side.z, yaw, 0f);
                decoy.setInterpolator(di);
                decoy.setHeldItem(item);
                Game.getEntityManager().addEntity(decoy);
                System.out.println("[autofigure] decoy of the figure at " + side);
            }
        }
        // The local player holds the same item once it is in the hotbar (e.g. after /obtain).
        com.stonebreak.items.ItemStack[] hotbar = player.getInventory().getHotbarSlots();
        for (int i = 0; i < hotbar.length; i++) {
            if (hotbar[i] != null && !hotbar[i].isEmpty() && hotbar[i].getItem() == autoFigure.getHeldItem()) {
                player.getInventory().setSelectedHotbarSlotIndex(i);
                break;
            }
        }
        // A bow draws (6 s cycle: from 1.0 s, held 3.6 s - a full draw and a moment at full draw); anything else swings.
        boolean bow = com.stonebreak.items.held.HeldKind.of(autoFigure.getHeldItem())
                == com.stonebreak.items.held.HeldKind.BOW;
        double cycle = bow ? 6.0 : 2.5;
        double ct = (t - delay) % cycle;
        boolean active = bow ? ct > 1.0 && ct < 4.6 : ct > 1.5 && ct < 1.85;
        autoFigure.setStateFlags((short) (com.stonebreak.network.packet.player.PlayerStateFlags.ON_GROUND
                | (active ? (bow ? com.stonebreak.network.packet.player.PlayerStateFlags.DRAWING_BOW
                        : com.stonebreak.network.packet.player.PlayerStateFlags.ATTACKING) : 0)));
        // -Dstonebreak.autofigure.local=true: the local player does the same (first-person shots of the swing / draw).
        if (Boolean.getBoolean("stonebreak.autofigure.local")) {
            if (bow) {
                if (active && !player.isDrawingBow()) player.startBowDraw();
                else if (!active && player.isDrawingBow()) player.getBowController().cancel();
            } else if (active && !autoFigureLocalSwung) {
                player.startAttackAnimation();
                autoFigureLocalSwung = true;
            } else if (!active) {
                autoFigureLocalSwung = false;
            }
        }
    }

    private boolean autoFigureLocalSwung;

    // ─── Dev: -Dstonebreak.autoshots=<start s>:<count>:<interval s>:<file prefix>[:quit] ─
    private long autoShotsStartNanos = -1;
    private int autoShotsTaken;
    private java.util.concurrent.ExecutorService autoShotsWriter;

    /**
     * Animation captures: from {@code start} seconds after the world is entered, writes {@code count} back-buffer
     * frames {@code interval} seconds apart to {@code <prefix>_NNN.png} (then quits with {@code :quit}). Pair with
     * {@code -Dstonebreak.autofigure} / {@code autoperspective=third} to see a held-object animation run in the game.
     * Inert unless set.
     */
    private void maybeAutoShots() {
        String spec = System.getProperty("stonebreak.autoshots");
        if (spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) return;
        String[] p = spec.split(":");
        int count = Integer.parseInt(p[1].trim());
        if (autoShotsTaken >= count) return;
        if (autoShotsStartNanos < 0) autoShotsStartNanos = System.nanoTime();
        double t = (System.nanoTime() - autoShotsStartNanos) / 1e9;
        double start = Double.parseDouble(p[0].trim()), interval = Double.parseDouble(p[2].trim());
        if (t < start + autoShotsTaken * interval) return;
        String file = String.format("%s_%03d.png", p[3].trim(), autoShotsTaken);
        // -Dstonebreak.autoshots.crop=x,y,w,h (top-left origin): read only that rectangle; frames encode off-thread so
        // the capture barely stalls the game (the animation's pace stays real).
        int W = window.width(), H = window.height();
        int cx = 0, cy = 0, w = W, h = H;
        String crop = System.getProperty("stonebreak.autoshots.crop");
        if (crop != null && !crop.isBlank()) {
            String[] c = crop.split(",");
            cx = Math.max(0, Integer.parseInt(c[0].trim()));
            cy = Math.max(0, Integer.parseInt(c[1].trim()));
            w = Math.min(W - cx, Integer.parseInt(c[2].trim()));
            h = Math.min(H - cy, Integer.parseInt(c[3].trim()));
        }
        java.nio.ByteBuffer pixels = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
        org.lwjgl.opengl.GL11.glReadBuffer(org.lwjgl.opengl.GL11.GL_BACK);
        org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT, 1);
        org.lwjgl.opengl.GL11.glReadPixels(cx, H - cy - h, w, h, org.lwjgl.opengl.GL11.GL_RGBA,
                org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, pixels);
        final int fw = w, fh = h;
        if (autoShotsWriter == null) {
            autoShotsWriter = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread th = new Thread(r, "autoshots");
                th.setDaemon(true);
                return th;
            });
        }
        autoShotsWriter.submit(() -> {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(fw, fh, java.awt.image.BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < fh; y++) {
                for (int x = 0; x < fw; x++) {
                    int i = ((fh - 1 - y) * fw + x) * 4;
                    img.setRGB(x, y, ((pixels.get(i) & 0xFF) << 16) | ((pixels.get(i + 1) & 0xFF) << 8) | (pixels.get(i + 2) & 0xFF));
                }
            }
            try {
                javax.imageio.ImageIO.write(img, "png", new java.io.File(file));
            } catch (java.io.IOException e) {
                System.err.println("[autoshots] failed: " + e.getMessage());
            }
        });
        autoShotsTaken++;
        if (autoShotsTaken >= count) {
            autoShotsWriter.shutdown();
            try {
                autoShotsWriter.awaitTermination(120, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            System.out.println("[autoshots] wrote " + count + " frames to " + p[3].trim() + "_NNN.png");
            if (p.length > 4 && "quit".equalsIgnoreCase(p[4].trim())) requestClose();
        }
    }

    private void maybeAutoChat() {
        if (autoChatGroups == null) {
            String spec = System.getProperty("stonebreak.autochat");
            autoChatGroups = new java.util.ArrayDeque<>();
            if (spec != null && !spec.isBlank()) {
                autoChatGroups.addAll(java.util.List.of(spec.split("\\|")));
            }
        }
        if (autoChatGroups.isEmpty() || Game.getInstance().getState() != GameState.PLAYING) {
            return;
        }
        if (autoChatStartNanos < 0) {
            autoChatStartNanos = System.nanoTime();
        }
        String group = autoChatGroups.peek();
        int colon = group.indexOf(':');
        double seconds = 5;
        try {
            seconds = Double.parseDouble(colon > 0 ? group.substring(0, colon).trim() : "5");
        } catch (NumberFormatException ignored) {
            // keep default
        }
        if (System.nanoTime() - autoChatStartNanos < (long) (seconds * 1e9)) {
            return;
        }
        autoChatGroups.poll();
        var chat = Game.getInstance().getChatSystem();
        if (chat == null) {
            System.err.println("[autochat] no chat system");
            return;
        }
        for (String line : group.substring(colon + 1).split(";")) {
            if (line.isBlank()) {
                continue;
            }
            chat.openChat();
            chat.setInput(line.trim());
            chat.handleEnter();
            System.out.println("[autochat] " + line.trim());
        }
    }

    // ─── Dev: -Dstonebreak.autopause=<seconds>[:online] ─────────────────────────

    private long autoPauseDeadlineNanos = -1;
    private boolean autoPauseDone;

    /**
     * Fidelity captures of the pause menu (#296): N seconds after the world is entered, opens the
     * pause menu; {@code :online} lays it out as in a host/join session (six buttons, Resync World;
     * documents see {@code session.online = true}) without touching the network ({@code UiOnlineState}). Pair with
     * {@code -Dstonebreak.autoscreenshot} (a later deadline) and {@code -Dstonebreak.ui.pinclock}.
     * Inert unless the property is set.
     */
    private void maybeAutoPause() {
        if (autoPauseDone) {
            return;
        }
        String spec = System.getProperty("stonebreak.autopause");
        if (spec == null || spec.isBlank()) {
            autoPauseDone = true;
            return;
        }
        if (autoPauseDeadlineNanos < 0) {
            if (Game.getInstance().getState() != GameState.PLAYING) {
                return;
            }
            double seconds = 3;
            try {
                seconds = Double.parseDouble(spec.split(":")[0].trim());
            } catch (NumberFormatException ignored) {
                // keep default
            }
            autoPauseDeadlineNanos = System.nanoTime() + (long) (seconds * 1e9);
            return;
        }
        if (System.nanoTime() < autoPauseDeadlineNanos) {
            return;
        }
        autoPauseDone = true;
        if (spec.trim().endsWith(":online")) {
            com.stonebreak.ui.UiOnlineState.override(() -> true);
        }
        com.stonebreak.ui.PauseMenu menu = Game.getInstance().getPauseMenu();
        if (Game.getInstance().getState() == GameState.PLAYING && menu != null && !menu.isVisible()) {
            Game.getInstance().togglePauseMenu();
        }
        System.out.println("[autopause] pause menu open: " + (menu != null && menu.isVisible())
            + (spec.trim().endsWith(":online") ? " (online layout)" : ""));
    }

    // ─── Dev: -Dstonebreak.autoscreenshot=<seconds>:<file.png>[:quit|:rejoin[N]] ─

    private long autoShotDeadlineNanos = -1;
    private boolean autoShotDone;
    private GameState lastLoggedState;

    /**
     * Development shortcut paired with {@code stonebreak.autoworld}: N seconds
     * after the world is entered, reads the back buffer into a PNG (and
     * optionally quits) so a rendering change can be verified from a script
     * without a compositor screenshot. Inert unless the property is set.
     */
    private void maybeAutoScreenshot() {
        if (autoShotDone) {
            return;
        }
        String spec = System.getProperty("stonebreak.autoscreenshot");
        if (spec == null || spec.isBlank()) {
            autoShotDone = true;
            return;
        }
        GameState state = Game.getInstance().getState();
        if (state != lastLoggedState) {
            lastLoggedState = state;
            System.out.println("[autoscreenshot] game state: " + state);
        }
        // A window that loses focus under the compositor auto-pauses; the back
        // buffer still holds the rendered world behind the pause menu.
        // Arm on the first PLAYING frame; afterwards shoot on schedule whatever
        // UI state stray focus/keys may have toggled (the world is still drawn).
        // -Dstonebreak.autoscreenshot.anystate=true arms on the first frame of any state (the main
        // menu with a -Dstonebreak.uidoc overlay needs no world).
        boolean anyState = Boolean.getBoolean("stonebreak.autoscreenshot.anystate");
        if (autoShotDeadlineNanos < 0 && state != GameState.PLAYING && !anyState) {
            return;
        }
        String[] parts = spec.split(":");
        if (autoShotDeadlineNanos < 0) {
            double seconds = 5;
            try {
                seconds = Double.parseDouble(parts[0]);
            } catch (NumberFormatException ignored) {
                // keep default
            }
            autoShotDeadlineNanos = System.nanoTime() + (long) (seconds * 1e9);
            return;
        }
        if (System.nanoTime() < autoShotDeadlineNanos) {
            return;
        }
        autoShotDone = true;
        var tracker = com.openmason.engine.diagnostics.GpuMemoryTracker.getInstance();
        StringBuilder vram = new StringBuilder("[autoscreenshot] vram");
        for (var c : com.openmason.engine.diagnostics.GpuMemoryTracker.Category.values()) {
            vram.append(' ').append(c).append('=').append(tracker.getBytes(c) >> 10).append("KiB");
        }
        System.out.println(vram.append(" total=").append(tracker.getTotalBytes() >> 10).append("KiB"));
        var near = com.stonebreak.rendering.gameWorld.regions.NearTerrain.peek();
        if (near != null) {
            var held = near.stats();
            StringBuilder regions = new StringBuilder("[autoscreenshot] regions");
            for (var layer : com.openmason.engine.voxel.terrain.TerrainCubes.Layer.values()) {
                regions.append(' ').append(layer.name().toLowerCase(java.util.Locale.ROOT)).append('=')
                    .append(held.bytes(layer) >> 10).append("KiB/").append(held.meshes(layer));
            }
            System.out.println(regions);
        }
        String file = parts.length > 1 ? parts[1] : "autoscreenshot.png";
        if (autoShotRejoins > 0) {
            file = file.endsWith(".png") ? file.substring(0, file.length() - 4) + "_rejoin" + autoShotRejoins + ".png"
                : file + "_rejoin" + autoShotRejoins;
        }
        int w = window.width();
        int h = window.height();
        java.nio.ByteBuffer pixels = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
        org.lwjgl.opengl.GL11.glReadBuffer(org.lwjgl.opengl.GL11.GL_BACK);
        org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT, 1);
        org.lwjgl.opengl.GL11.glReadPixels(0, 0, w, h, org.lwjgl.opengl.GL11.GL_RGBA,
            org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, pixels);
        java.awt.image.BufferedImage img =
            new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = ((h - 1 - y) * w + x) * 4;
                int r = pixels.get(i) & 0xFF, g = pixels.get(i + 1) & 0xFF, b = pixels.get(i + 2) & 0xFF;
                img.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        try {
            javax.imageio.ImageIO.write(img, "png", new java.io.File(file));
            System.out.println("[autoscreenshot] wrote " + file + " (" + w + "x" + h + ")");
        } catch (java.io.IOException e) {
            System.err.println("[autoscreenshot] failed: " + e.getMessage());
        }
        if (parts.length > 2 && "quit".equalsIgnoreCase(parts[2])) {
            stopLoop();
        } else if (parts.length > 2 && parts[2].toLowerCase(java.util.Locale.ROOT).startsWith("rejoin")) {
            // <s>:<png>:rejoin[N] (agent Q, 2026-11-19): save and quit to the menu, load the same world again through
            // autoworld and shoot again (<png> with _rejoin<k> before .png), N times (default 1), then quit - world
            // teardown (far terrain, terrain, integrated server) plus a reload in one session.
            int rounds = 1;
            try {
                rounds = Math.max(1, Integer.parseInt(parts[2].substring("rejoin".length())));
            } catch (NumberFormatException ignored) {
                // "rejoin" alone: once
            }
            if (autoShotRejoins < rounds) {
                autoShotRejoins++;
                System.out.println("[autoscreenshot] leaving to the menu, rejoin " + autoShotRejoins + "/" + rounds);
                Game.getInstance().leaveWorldToMenu();
                autoShotDone = false;
                autoShotDeadlineNanos = -1;
                autoWorldDone = false;
                autoWorldMenuFrames = 0;
            } else {
                stopLoop();
            }
        }
    }

    /** Rejoins done by {@code -Dstonebreak.autoscreenshot=<s>:<png>:rejoin[N]}. */
    private int autoShotRejoins;

    // ─── Shutdown ─────────────────────────────────────────────────────────────

    private void cleanup() {
        Game.logDetailedMemoryInfo("Before cleanup");

        // Stop the terrain-diffusion service processes (if this session started any) before the
        // rest of cleanup. Independent of the GL context, so safe to run first; also registered
        // as a JVM shutdown hook as a safety net if cleanup() itself never runs (crash/kill -9).
        com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe.getInstance().shutdown();

        // OpenGL resources must be released while their context is still current, so all of this
        // happens before the window (and with it the context) is destroyed.
        if (window != null) {
            window.makeContextCurrent();
        }

        // UI document screens (their Masonry handles) and the draw providers' GL textures (item
        // icon atlas, model previews) go before the renderer and its Skija backend.
        try {
            com.stonebreak.ui.runtime.screens.DocumentScreenHost.ifCreated()
                    .ifPresent(com.stonebreak.ui.runtime.screens.DocumentScreenHost::closeAll);
            com.stonebreak.ui.runtime.providers.GameDrawProviders.shutdown();
        } catch (Exception e) {
            logger.error("Error cleaning up UI document screens and draw providers", e);
        }

        if (renderer != null) {
            renderer.cleanup();
            Game.logDetailedMemoryInfo("After renderer cleanup");
        }

        World world = Game.getInstance().getWorld();
        if (world != null) {
            world.cleanup();
            Game.logDetailedMemoryInfo("After world cleanup");
        }

        Game.getInstance().cleanup();
        com.stonebreak.assets.GameAssets.close();
        Game.logDetailedMemoryInfo("After game cleanup");

        if (window != null) {
            window.destroy();
            Game.logDetailedMemoryInfo("After window cleanup");
        }

        Game.forceGCAndReport("Final cleanup");

        DisplayBackend.terminate();
    }

    // ─── Access for systems that outlive a single screen ──────────────────────

    /** Re-reads the real framebuffer size after a programmatic resize (e.g. a resolution change). */
    public static void refreshWindowSize() {
        if (instance != null && instance.window != null && instance.window.isOpen()) {
            instance.window.syncFramebufferSize();
        }
    }

    /**
     * Applies the persisted VSync preference. The limiter reads the settings every frame, so this
     * only re-asserts swap interval 0 and logs the active cap.
     */
    public static void applyVsyncSetting() {
        if (instance != null && instance.window != null && instance.window.isOpen()) {
            instance.window.setSwapInterval(0);
            instance.logVsyncSetting();
        }
    }

    /** Dev automation: quit after the current frame. */
    private void stopLoop() {
        if (frameLoop != null) {
            frameLoop.stop();
        }
    }

    /** The live game window, or null before startup completes. */
    public static Window window() {
        return instance != null ? instance.window : null;
    }

    /** Ends the frame loop after the current frame (dev benchmarks that quit when done). */
    public static void requestClose() {
        if (instance != null && instance.window != null) {
            instance.window.requestClose();
        }
    }
}
