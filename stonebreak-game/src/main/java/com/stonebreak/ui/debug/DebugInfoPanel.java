package com.stonebreak.ui.debug;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.config.TerrainScaleOption;
import com.stonebreak.core.Game;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.NativeCubeGenerator;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.ArrayList;
import java.util.List;

import static com.stonebreak.ui.debug.DebugFormat.getCardinalDirection;

/**
 * The game-state cards of the F3 overlay, rebuilt on the fast cadence so the player's position feels
 * live. Left column: <b>Player</b> (position, cube, facing, the block underfoot, the targeted block and
 * water), <b>Terrain</b> (surface, generator column, noise backend), <b>World</b> (clock, moon, cube
 * streaming, view distance, navigation), <b>Network</b> (multiplayer only) and <b>Perception</b> (nearby
 * aware mobs only). Right column: <b>Rendering</b> (mesh builds, terrain draw stats, particles) and
 * <b>Graphics</b> (GPU identity). Numbers come from {@link DebugDiagnostics} and {@link GpuInfoProbe}.
 */
public final class DebugInfoPanel implements DebugPanel {

    private final DebugDiagnostics diagnostics;
    private final GpuInfoProbe gpu;

    public DebugInfoPanel(DebugDiagnostics diagnostics, GpuInfoProbe gpu) {
        this.diagnostics = diagnostics;
        this.gpu = gpu;
    }

    @Override
    public List<DebugCard> build() {
        Player player = Game.getPlayer();
        World world = Game.getWorld();
        List<DebugCard> out = new ArrayList<>(7);
        if (player == null || world == null) {
            out.add(new DebugCard("player", "Player", DebugCard.Column.LEFT)
                .row("World", "not loaded", DebugCard.Tone.DIM));
            out.add(graphics());
            return out;
        }
        var pos = player.getPosition();
        long x = (long) Math.floor(pos.x);
        long y = (long) Math.floor(pos.y);
        long z = (long) Math.floor(pos.z);

        out.add(player(player, world, x, y, z));
        out.add(terrain(world, x, z));
        out.add(world(world));
        out.add(network());
        DebugCard perception = new DebugCard("perception", "Perception", DebugCard.Column.LEFT);
        PerceptionDebug.appendRows(perception);
        out.add(perception);
        out.add(rendering(world));
        out.add(graphics());
        out.removeIf(DebugCard::isEmpty);
        return out;
    }

    private DebugCard player(Player player, World world, long x, long y, long z) {
        var pos = player.getPosition();
        int edge = WorldConfiguration.CUBE_EDGE - 1;
        long cubeX = x >> WorldConfiguration.CUBE_SHIFT;
        long cubeY = y >> WorldConfiguration.CUBE_SHIFT;
        long cubeZ = z >> WorldConfiguration.CUBE_SHIFT;
        boolean loaded = world.isLoaded(x, y, z);
        BlockType below = world.getBlockAt(x, y - 1, z);

        DebugCard card = new DebugCard("player", "Player", DebugCard.Column.LEFT)
            .row("XYZ", String.format("%.2f  %.2f  %.2f", (double) pos.x, (double) pos.y, (double) pos.z))
            .row("Block", String.format("%d  %d  %d", x, y, z))
            .row("Cube", String.format("%d %d %d in %d %d %d", x & edge, y & edge, z & edge, cubeX, cubeY, cubeZ))
            .row("Facing", getCardinalDirection(player.getCamera().getFront()))
            .row("Standing on", below != null ? below.name() : "Unknown");
        if (!loaded) {
            card.row("Cube state", world.isKnown(x, y, z) ? "known air" : "missing",
                world.isKnown(x, y, z) ? DebugCard.Tone.DIM : DebugCard.Tone.BAD);
        }
        String target = diagnostics.getTargetedBlockSummary(player);
        String water = diagnostics.getWaterStateSummary(player);
        if (target != null || water != null) {
            card.section("Target");
            if (target != null) {
                card.row("Block", target);
            }
            if (water != null) {
                card.row("Water", water);
            }
        }
        return card;
    }

    private static DebugCard terrain(World world, long x, long z) {
        boolean ready = world.isColumnReadyAt(x, z);
        DebugCard card = new DebugCard("terrain", "Terrain", DebugCard.Column.LEFT)
            .row("Surface", String.format("sky %d / top %d", world.surfaceY(x, z), world.topY(x, z)))
            .row("Column", ready ? "ready" : "loading", ready ? DebugCard.Tone.GOOD : DebugCard.Tone.WARN);
        try {
            NativeCubeGenerator.ColumnInfo column = world.terrain().queryColumn(x, z);
            BiomeType[] biomes = BiomeType.values();
            int b = column.biome();
            card.row("Biome", b >= 0 && b < biomes.length ? biomes[b].name() : "#" + b);
            card.row("Height", String.format("%d / carved %d", column.height(), column.carvedHeight()));
            card.row("Water level", column.waterLevel() == NativeCubeGenerator.NO_WATER ? "-"
                : String.valueOf(column.waterLevel()));
            card.row("Scale", TerrainScaleOption.label(world.getTerrainScale()));
            if (world.getGeneratorType() == com.stonebreak.world.generation.TerrainGeneratorType.DIFFUSION) {
                card.row("Climate", String.valueOf(world.getClimateLayout().value()));
            }
        } catch (RuntimeException e) {
            // Generator library missing: the generator rows are simply absent.
        }
        card.row("Noise", DebugDiagnostics.noiseBackendSummary(), DebugCard.Tone.DIM);
        return card;
    }

    private DebugCard world(World world) {
        DebugCard card = new DebugCard("world", "World", DebugCard.Column.LEFT);
        com.stonebreak.world.TimeOfDay clock = Game.getTimeOfDay();
        if (clock != null) {
            card.row("Time", clock.getTimeString() + "  ·  day " + clock.getDay());
            float phase = com.stonebreak.world.MoonCycle.phase(clock);
            card.row("Moon", String.format("%s %d%%", com.stonebreak.world.MoonCycle.phaseName(phase),
                Math.round(com.stonebreak.world.MoonCycle.illuminatedFraction(phase) * 100f)));
        }
        card.row("View", String.format("%d blocks, %d up/down",
            world.getConfig().getHorizontalRenderRadiusBlocks(), world.getConfig().getVerticalRenderDistance()));
        card.row("Nav", DebugDiagnostics.navigationSummary(world));

        var stream = world.streamStats();
        card.section("Streaming");
        card.row("Cubes", DebugDiagnostics.streamCubesSummary(stream));
        card.row("Pipeline", diagnostics.chunkPipelineSummary());
        card.row("Tick", DebugDiagnostics.streamTickSummary(stream));
        var server = DebugDiagnostics.serverStreamStats();
        if (server != null) {
            card.section("Server streaming");
            card.row("Cubes", DebugDiagnostics.streamCubesSummary(server));
            card.row("Pipeline", diagnostics.serverPipelineSummary());
            card.row("Tick", DebugDiagnostics.streamTickSummary(server));
        }
        return card;
    }

    private static DebugCard network() {
        DebugCard card = new DebugCard("network", "Network", DebugCard.Column.LEFT);
        if (!com.stonebreak.network.MultiplayerSession.isInWorld()) {
            return card;
        }
        int rtt = com.stonebreak.network.MultiplayerSession.lastRttMs();
        card.row("Mode", com.stonebreak.network.MultiplayerSession.getMode().name());
        card.row("Ping", rtt >= 0 ? rtt + " ms" : "…",
            rtt < 0 ? DebugCard.Tone.DIM : rtt < 80 ? DebugCard.Tone.GOOD : rtt < 200 ? DebugCard.Tone.WARN
                : DebugCard.Tone.BAD);
        com.stonebreak.network.client.ClientWorldView cwv = com.stonebreak.network.MultiplayerSession.getClient();
        if (cwv != null) {
            card.row("Entity shadows", String.valueOf(cwv.trackedEntityShadows()));
        }
        return card;
    }

    private static DebugCard rendering(World world) {
        DebugCard card = new DebugCard("rendering", "Rendering", DebugCard.Column.RIGHT);
        var stream = world.streamStats();
        if (stream != null && stream.meshedTotal() > 0) {
            card.row("Mesh builds", String.format("%,d built, %d pending", stream.meshedTotal(),
                stream.meshesPending()));
            card.row("Mesh queue", String.format("%,d KiB waiting, %d stale", stream.meshBytesPending() >> 10,
                stream.staleMeshesTotal()));
        }
        // Terrain draws: cube meshes, cube/region draws, GPU cull, visibility walk, Hi-Z, handover, LOD, uploads.
        for (String[] r : com.stonebreak.rendering.gameWorld.TerrainRenderStats.rows()) {
            card.row(r[0], r[1]);
        }
        com.stonebreak.fx.FxRuntime fx = com.stonebreak.fx.Fx.installed();
        if (fx != null) {
            // Particle VRAM is the "Particles" row of the video memory card (GpuMemoryTracker PARTICLES).
            if (!com.stonebreak.fx.Fx.enabled()) {
                card.row("Particles", "off", DebugCard.Tone.DIM);
            } else {
                card.meter("Particles", String.format("%,d / %,d  ·  %.2f ms", fx.liveParticles(), fx.budget(),
                    fx.lastUpdateNanos() / 1e6), fx.budget() > 0 ? (double) fx.liveParticles() / fx.budget() : 0);
                card.row("FX instances", String.valueOf(fx.instanceCount()));
            }
        }
        return card;
    }

    private DebugCard graphics() {
        gpu.queryGPUInfo();
        return new DebugCard("graphics", "Graphics", DebugCard.Column.RIGHT)
            .row("GPU", gpu.gpuRenderer() != null ? gpu.gpuRenderer() : "Unknown")
            .row("Vendor", gpu.gpuVendor() != null ? gpu.gpuVendor() : "Unknown")
            .row("OpenGL", gpu.gpuVersion() != null ? gpu.gpuVersion() : "Unknown");
    }
}
