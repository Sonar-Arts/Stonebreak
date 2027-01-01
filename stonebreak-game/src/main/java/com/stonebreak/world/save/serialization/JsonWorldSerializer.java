package com.stonebreak.world.save.serialization;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_saved_world;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi.sbg_weather_zone;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.StandardShapeVersion;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.generation.TerrainModelRef;
import com.stonebreak.world.generation.WorldFeatureVersion;
import com.stonebreak.world.save.model.WorldData;
import com.stonebreak.world.weather.Supercell;
import com.stonebreak.world.weather.WeatherMode;
import com.stonebreak.world.weather.WeatherZone;
import org.joml.Vector3d;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

import static com.stonebreak.world.save.serialization.SavedMemory.text;
import static com.stonebreak.world.save.serialization.SavedMemory.time;

/**
 * {@code world.json} and {@code metadata.json} as {@link WorldData}. What is in them and how it is read is libstonebreak's ({@code stonebreak/saves.h});
 * this only moves the values.
 */
public class JsonWorldSerializer {

    public byte[] serialize(WorldData world) {
        try (Scratch s = Scratch.open()) {
            MemorySegment record = record(s, world);
            return SavedMemory.result(s, (out, cap) -> SavesAbi.sbg_saved_world_text(record, out, cap));
        }
    }

    /** @throws RuntimeException when it is no world's record */
    public WorldData deserialize(byte[] data) {
        try (Scratch s = Scratch.open()) {
            MemorySegment bytes = SavedMemory.bytes(s, data);
            WorldData world = SavedMemory.read(() -> SavesAbi.sbg_saved_world_read(bytes, data.length), sbg_saved_world.BYTES, JsonWorldSerializer::of,
                SavesAbi::sbg_saved_world_drop);
            if (world == null) throw new RuntimeException(GameLibrary.error());
            return world;
        }
    }

    /** A {@code sbg_saved_world}. */
    public static MemorySegment record(Scratch s, WorldData w) {
        MemorySegment to = SavedMemory.struct(s, sbg_saved_world.BYTES);
        sbg_saved_world.set_seed(to, w.getSeed());
        text(s, sbg_saved_world.slice_name(to, 0), w.getWorldName());
        Vector3d spawn = w.getSpawnPosition();
        sbg_saved_world.set_spawn(to, 0, spawn.x);
        sbg_saved_world.set_spawn(to, 1, spawn.y);
        sbg_saved_world.set_spawn(to, 2, spawn.z);
        sbg_saved_world.set_explicit_spawn(to, w.hasExplicitSpawn() ? 1 : 0);
        sbg_saved_world.set_cheats(to, w.isCheatsEnabled() ? 1 : 0);
        sbg_saved_world.set_pvp(to, w.isPvpEnabled() ? 1 : 0);
        sbg_saved_world.set_format(to, w.getFormatVersion());
        time(sbg_saved_world.slice_created(to, 0), w.getCreatedTime());
        time(sbg_saved_world.slice_last_played(to, 0), w.getLastPlayed());
        sbg_saved_world.set_played_ms(to, w.getTotalPlayTimeMillis());
        sbg_saved_world.set_ticks(to, w.getWorldTimeTicks());
        sbg_saved_world.set_weather_seconds(to, w.getWeatherSeconds());
        List<WeatherZone> zones = w.getWeatherZones();
        MemorySegment row = SavedMemory.struct(s, sbg_weather_zone.BYTES * zones.size());
        for (int i = 0; i < zones.size(); i++) {
            WeatherZone zone = zones.get(i);
            long at = sbg_weather_zone.BYTES * i;
            sbg_weather_zone.set_x(row, at, zone.x());
            sbg_weather_zone.set_z(row, at, zone.z());
            sbg_weather_zone.set_radius(row, at, zone.radius());
            sbg_weather_zone.set_mode(row, at, zone.mode().ordinal());
        }
        sbg_saved_world.set_zones(to, row);
        sbg_saved_world.set_zone_count(to, zones.size());
        text(s, sbg_saved_world.slice_supercells(to, 0), Supercell.formatAll(w.getSupercells()));
        sbg_saved_world.set_weather(to, w.getWeatherMode().ordinal());
        sbg_saved_world.set_generator(to, w.getGeneratorType().ordinal());
        sbg_saved_world.set_terrain_scale(to, w.getTerrainScale().ordinal());
        sbg_saved_world.set_climate(to, w.getClimateLayout().ordinal());
        sbg_saved_world.set_height_curve(to, w.getHeightCurve().number());
        sbg_saved_world.set_features(to, w.getWorldFeatures().number());
        sbg_saved_world.set_standard_shape(to, w.getStandardShape().number());
        text(s, sbg_saved_world.slice_model(to, 0), w.getTerrainModel().path());
        text(s, sbg_saved_world.slice_model_id(to, 0), w.getTerrainModel().contentId());
        sbg_saved_world.set_min_y(to, w.getMinY());
        sbg_saved_world.set_max_y(to, w.getMaxY());
        sbg_saved_world.set_cube_edge(to, w.getCubeEdge());
        text(s, sbg_saved_world.slice_blobs(to, 0), w.getScriptData());
        return to;
    }

    /** Of a {@code sbg_saved_world}. */
    public static WorldData of(MemorySegment w) {
        int count = sbg_saved_world.get_zone_count(w);
        MemorySegment row = SavedMemory.row(sbg_saved_world.get_zones(w), count, sbg_weather_zone.BYTES);
        List<WeatherZone> zones = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long at = sbg_weather_zone.BYTES * i;
            zones.add(new WeatherZone(sbg_weather_zone.get_x(row, at), sbg_weather_zone.get_z(row, at), sbg_weather_zone.get_radius(row, at),
                WeatherMode.values()[sbg_weather_zone.get_mode(row, at)]));
        }
        return WorldData.builder()
            .seed(sbg_saved_world.get_seed(w))
            .worldName(text(sbg_saved_world.slice_name(w, 0)))
            .spawnPosition(new Vector3d(sbg_saved_world.get_spawn(w, 0), sbg_saved_world.get_spawn(w, 1), sbg_saved_world.get_spawn(w, 2)))
            .hasExplicitSpawn(sbg_saved_world.get_explicit_spawn(w) != 0)
            .createdTime(time(sbg_saved_world.slice_created(w, 0)))
            .lastPlayed(time(sbg_saved_world.slice_last_played(w, 0)))
            .totalPlayTimeMillis(sbg_saved_world.get_played_ms(w))
            .worldTimeTicks(sbg_saved_world.get_ticks(w))
            .cheatsEnabled(sbg_saved_world.get_cheats(w) != 0)
            .pvpEnabled(sbg_saved_world.get_pvp(w) != 0)
            .weatherSeconds(sbg_saved_world.get_weather_seconds(w))
            .weatherMode(WeatherMode.values()[sbg_saved_world.get_weather(w)])
            .weatherZones(zones)
            .supercells(Supercell.parseAll(text(sbg_saved_world.slice_supercells(w, 0))))
            .formatVersion(sbg_saved_world.get_format(w))
            .generatorType(TerrainGeneratorType.values()[sbg_saved_world.get_generator(w)])
            .terrainScale(TerrainScalePreset.values()[sbg_saved_world.get_terrain_scale(w)])
            .climateLayout(ClimateLayout.values()[sbg_saved_world.get_climate(w)])
            .heightCurve(HeightCurveVersion.of(sbg_saved_world.get_height_curve(w)))
            .worldFeatures(WorldFeatureVersion.of(sbg_saved_world.get_features(w)))
            .standardShape(StandardShapeVersion.of(sbg_saved_world.get_standard_shape(w)))
            .terrainModel(new TerrainModelRef(text(sbg_saved_world.slice_model(w, 0)), text(sbg_saved_world.slice_model_id(w, 0))))
            .bounds(sbg_saved_world.get_min_y(w), sbg_saved_world.get_max_y(w), sbg_saved_world.get_cube_edge(w))
            .scriptData(text(sbg_saved_world.slice_blobs(w, 0)))
            .build();
    }
}
