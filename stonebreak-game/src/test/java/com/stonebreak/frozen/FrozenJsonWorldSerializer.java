package com.stonebreak.frozen;

import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.WorldFeatureVersion;
import com.stonebreak.world.save.model.WorldData;
import org.joml.Vector3d;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public class FrozenJsonWorldSerializer {
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    public byte[] serialize(WorldData world) {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"seed\": ").append(world.getSeed()).append(",\n");
        json.append("  \"worldName\": \"").append(FrozenJsonParsingUtil.escapeJson(world.getWorldName())).append("\",\n");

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
        json.append("  \"weatherZones\": \"").append(FrozenWorldValues.zonesText(world.getWeatherZones())).append("\",\n");
        json.append("  \"formatVersion\": ").append(world.getFormatVersion()).append(",\n");
        json.append("  \"generatorType\": \"").append(world.getGeneratorType().name()).append("\",\n");
        json.append("  \"terrainScale\": \"").append(world.getTerrainScale().name()).append("\",\n");
        json.append("  \"climateLayout\": \"").append(world.getClimateLayout().name()).append("\",\n");
        json.append("  \"heightCurve\": ").append(world.getHeightCurve().number()).append(",\n");
        json.append("  \"worldFeatures\": ").append(world.getWorldFeatures().number()).append(",\n");
        json.append("  \"standardShape\": ").append(world.getStandardShape().number()).append(",\n");
        json.append("  \"terrainModel\": \"").append(FrozenJsonParsingUtil.escapeJson(world.getTerrainModel().path())).append("\",\n");
        json.append("  \"terrainModelId\": \"").append(FrozenJsonParsingUtil.escapeJson(world.getTerrainModel().contentId())).append("\",\n");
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
                .seed(FrozenJsonParsingUtil.extractLong(json, "seed"))
                .worldName(FrozenJsonParsingUtil.extractString(json, "worldName"))
                .spawnPosition(FrozenJsonParsingUtil.extractVector3d(json, "spawnPosition"))
                .hasExplicitSpawn(FrozenJsonParsingUtil.extractBoolean(json, "hasExplicitSpawn", false))
                .createdTime(FrozenJsonParsingUtil.extractDateTime(json, "creationTime"))
                .lastPlayed(FrozenJsonParsingUtil.extractDateTime(json, "lastPlayed"))
                .totalPlayTimeMillis(FrozenJsonParsingUtil.extractLong(json, "totalPlayTimeMillis"))
                .worldTimeTicks(FrozenJsonParsingUtil.extractLong(json, "worldTimeTicks", 6000L)) // Default to NOON if not present
                .cheatsEnabled(FrozenJsonParsingUtil.extractBoolean(json, "cheatsEnabled", false))
                .pvpEnabled(FrozenJsonParsingUtil.extractBoolean(json, "pvpEnabled", false))
                .weatherSeconds(FrozenJsonParsingUtil.extractLong(json, "weatherSeconds", 0L))
                .weatherMode(FrozenWorldValues.weatherMode(
                    FrozenJsonParsingUtil.extractStringOptional(json, "weatherMode")))
                .weatherZones(FrozenWorldValues.zones(FrozenJsonParsingUtil.extractStringOptional(json, "weatherZones")))
                // A record without a version predates versioning: the column format.
                .formatVersion(FrozenJsonParsingUtil.extractInt(json, "formatVersion", FrozenWorldFormat.LEGACY_COLUMN_VERSION))
                .generatorType(FrozenWorldValues.generator(
                    FrozenJsonParsingUtil.extractStringOptional(json, "generatorType")))
                .terrainScale(FrozenWorldValues.terrainScale(FrozenJsonParsingUtil.extractStringOptional(json, "terrainScale")))
                .climateLayout(FrozenWorldValues.climateLayout(FrozenJsonParsingUtil.extractStringOptional(json, "climateLayout")))
                // Missing = a world saved before curve versions: it keeps the curve it was generated with.
                .heightCurve(FrozenWorldValues.heightCurve(
                    Long.toString(FrozenJsonParsingUtil.extractLong(json, "heightCurve", HeightCurveVersion.LEGACY.number())),
                    HeightCurveVersion.LEGACY))
                // Missing = a world saved before world feature versions: no boulders next to its old terrain.
                .worldFeatures(FrozenWorldValues.features(
                    FrozenJsonParsingUtil.extractLong(json, "worldFeatures", WorldFeatureVersion.LEGACY.number()),
                    WorldFeatureVersion.LEGACY))
                .standardShape(FrozenWorldValues.shape(
                    FrozenJsonParsingUtil.extractLong(json, "standardShape",
                        com.stonebreak.world.generation.StandardShapeVersion.LEGACY.number()),
                    com.stonebreak.world.generation.StandardShapeVersion.LEGACY))
                // Missing = a world saved before terrain models were recorded: made by v4 (TerrainModelRef.LEGACY, retired).
                .terrainModel(FrozenWorldValues.model(
                    FrozenJsonParsingUtil.extractStringOptional(json, "terrainModel"),
                    FrozenJsonParsingUtil.extractStringOptional(json, "terrainModelId")))
                // Missing bounds = the old 0..256 column world (FrozenWorldFormat then reports it incompatible).
                .bounds(FrozenJsonParsingUtil.extractLong(json, "minY", FrozenWorldFormat.LEGACY_MIN_Y),
                    FrozenJsonParsingUtil.extractLong(json, "maxY", FrozenWorldFormat.LEGACY_MAX_Y),
                    FrozenJsonParsingUtil.extractInt(json, "cubeEdge", FrozenWorldFormat.LEGACY_EDGE))
                .build();
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize WorldData: " + e.getMessage(), e);
        }
    }
}
