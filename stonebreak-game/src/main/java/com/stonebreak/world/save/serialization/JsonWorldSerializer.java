package com.stonebreak.world.save.serialization;

import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.WorldFeatureVersion;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.save.model.WorldData;
import com.stonebreak.world.save.util.JsonParsingUtil;
import com.stonebreak.world.weather.Supercell;
import com.stonebreak.world.weather.WeatherZone;
import com.stonebreak.world.save.WorldFormat;
import org.joml.Vector3d;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;

/**
 * JSON serializer for WorldData.
 * All serialization logic centralized here - follows Single Responsibility.
 */
public class JsonWorldSerializer {
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    public byte[] serialize(WorldData world) {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"seed\": ").append(world.getSeed()).append(",\n");
        json.append("  \"worldName\": \"").append(JsonParsingUtil.escapeJson(world.getWorldName())).append("\",\n");

        Vector3d spawn = world.getSpawnPosition();
        json.append("  \"spawnPosition\": {\n");
        json.append("    \"x\": ").append(spawn.x).append(",\n");
        json.append("    \"y\": ").append(spawn.y).append(",\n");
        json.append("    \"z\": ").append(spawn.z).append("\n");
        json.append("  },\n");
        json.append("  \"hasExplicitSpawn\": ").append(world.hasExplicitSpawn()).append(",\n");

        json.append("  \"creationTime\": \"").append(world.getCreatedTime().format(FORMATTER)).append("\",\n");
        json.append("  \"lastPlayed\": \"").append(world.getLastPlayed().format(FORMATTER)).append("\",\n");
        json.append("  \"totalPlayTimeMillis\": ").append(world.getTotalPlayTimeMillis()).append(",\n");
        json.append("  \"worldTimeTicks\": ").append(world.getWorldTimeTicks()).append(",\n");
        json.append("  \"cheatsEnabled\": ").append(world.isCheatsEnabled()).append(",\n");
        json.append("  \"pvpEnabled\": ").append(world.isPvpEnabled()).append(",\n");
        json.append("  \"weatherSeconds\": ").append(world.getWeatherSeconds()).append(",\n");
        json.append("  \"weatherMode\": \"").append(world.getWeatherMode().name()).append("\",\n");
        json.append("  \"weatherZones\": \"").append(WeatherZone.formatAll(world.getWeatherZones())).append("\",\n");
        json.append("  \"supercells\": \"").append(Supercell.formatAll(world.getSupercells())).append("\",\n");
        json.append("  \"formatVersion\": ").append(world.getFormatVersion()).append(",\n");
        json.append("  \"generatorType\": \"").append(world.getGeneratorType().name()).append("\",\n");
        json.append("  \"terrainScale\": \"").append(world.getTerrainScale().name()).append("\",\n");
        json.append("  \"climateLayout\": \"").append(world.getClimateLayout().name()).append("\",\n");
        json.append("  \"heightCurve\": ").append(world.getHeightCurve().number()).append(",\n");
        json.append("  \"worldFeatures\": ").append(world.getWorldFeatures().number()).append(",\n");
        json.append("  \"standardShape\": ").append(world.getStandardShape().number()).append(",\n");
        json.append("  \"terrainModel\": \"").append(JsonParsingUtil.escapeJson(world.getTerrainModel().path())).append("\",\n");
        json.append("  \"terrainModelId\": \"").append(JsonParsingUtil.escapeJson(world.getTerrainModel().contentId())).append("\",\n");
        json.append("  \"minY\": ").append(world.getMinY()).append(",\n");
        json.append("  \"maxY\": ").append(world.getMaxY()).append(",\n");
        json.append("  \"cubeEdge\": ").append(world.getCubeEdge()).append("\n");
        json.append("}");

        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    public WorldData deserialize(byte[] data) {
        String json = new String(data, StandardCharsets.UTF_8);

        try {
            return WorldData.builder()
                .seed(JsonParsingUtil.extractLong(json, "seed"))
                .worldName(JsonParsingUtil.extractString(json, "worldName"))
                .spawnPosition(JsonParsingUtil.extractVector3d(json, "spawnPosition"))
                .hasExplicitSpawn(JsonParsingUtil.extractBoolean(json, "hasExplicitSpawn", false))
                .createdTime(JsonParsingUtil.extractDateTime(json, "creationTime"))
                .lastPlayed(JsonParsingUtil.extractDateTime(json, "lastPlayed"))
                .totalPlayTimeMillis(JsonParsingUtil.extractLong(json, "totalPlayTimeMillis"))
                .worldTimeTicks(JsonParsingUtil.extractLong(json, "worldTimeTicks", 6000L)) // Default to NOON if not present
                .cheatsEnabled(JsonParsingUtil.extractBoolean(json, "cheatsEnabled", false))
                .pvpEnabled(JsonParsingUtil.extractBoolean(json, "pvpEnabled", false))
                .weatherSeconds(JsonParsingUtil.extractLong(json, "weatherSeconds", 0L))
                .weatherMode(WorldData.parseWeatherMode(
                    JsonParsingUtil.extractStringOptional(json, "weatherMode")))
                .weatherZones(WeatherZone.parseAll(JsonParsingUtil.extractStringOptional(json, "weatherZones")))
                .supercells(Supercell.parseAll(JsonParsingUtil.extractStringOptional(json, "supercells")))
                // A record without a version predates versioning: the column format.
                .formatVersion(JsonParsingUtil.extractInt(json, "formatVersion", WorldFormat.LEGACY_COLUMN_VERSION))
                .generatorType(TerrainGeneratorType.parse(
                    JsonParsingUtil.extractStringOptional(json, "generatorType"), WorldData.LEGACY_GENERATOR))
                .terrainScale(WorldData.parseTerrainScale(JsonParsingUtil.extractStringOptional(json, "terrainScale")))
                .climateLayout(WorldData.parseClimateLayout(JsonParsingUtil.extractStringOptional(json, "climateLayout")))
                // Missing = a world saved before curve versions: it keeps the curve it was generated with.
                .heightCurve(HeightCurveVersion.parse(
                    Long.toString(JsonParsingUtil.extractLong(json, "heightCurve", HeightCurveVersion.LEGACY.number())),
                    HeightCurveVersion.LEGACY))
                // Missing = a world saved before world feature versions: no boulders next to its old terrain.
                .worldFeatures(WorldFeatureVersion.of(
                    JsonParsingUtil.extractLong(json, "worldFeatures", WorldFeatureVersion.LEGACY.number()),
                    WorldFeatureVersion.LEGACY))
                .standardShape(com.stonebreak.world.generation.StandardShapeVersion.of(
                    JsonParsingUtil.extractLong(json, "standardShape",
                        com.stonebreak.world.generation.StandardShapeVersion.LEGACY.number()),
                    com.stonebreak.world.generation.StandardShapeVersion.LEGACY))
                // Missing = a world saved before terrain models were recorded: made by v4 (TerrainModelRef.LEGACY, retired).
                .terrainModel(com.stonebreak.world.generation.TerrainModelRef.parse(
                    JsonParsingUtil.extractStringOptional(json, "terrainModel"),
                    JsonParsingUtil.extractStringOptional(json, "terrainModelId")))
                // Missing bounds = the old 0..256 column world (WorldFormat then reports it incompatible).
                .bounds(JsonParsingUtil.extractLong(json, "minY", WorldFormat.LEGACY_MIN_Y),
                    JsonParsingUtil.extractLong(json, "maxY", WorldFormat.LEGACY_MAX_Y),
                    JsonParsingUtil.extractInt(json, "cubeEdge", WorldFormat.LEGACY_EDGE))
                .build();
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize WorldData: " + e.getMessage(), e);
        }
    }
}
