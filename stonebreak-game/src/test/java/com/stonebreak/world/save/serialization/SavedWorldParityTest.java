package com.stonebreak.world.save.serialization;

import com.stonebreak.frozen.FrozenJsonWorldSerializer;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.StandardShapeVersion;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.generation.TerrainModelRef;
import com.stonebreak.world.generation.WorldFeatureVersion;
import com.stonebreak.world.save.SaveFuzz;
import com.stonebreak.world.save.model.WorldData;
import com.stonebreak.world.weather.WeatherMode;
import com.stonebreak.world.weather.WeatherZone;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code world.json} and {@code metadata.json} by libstonebreak against the Java before it (#480): the same bytes written, and the same read from any. */
class SavedWorldParityTest {

    private final FrozenJsonWorldSerializer was = new FrozenJsonWorldSerializer();
    private final JsonWorldSerializer is = new JsonWorldSerializer();

    static WorldData world(SaveFuzz f) {
        List<WeatherZone> zones = new ArrayList<>();
        for (int n = f.below(4); n > 0; n--) zones.add(new WeatherZone(f.random.nextGaussian() * 1e6, f.any(0.0, -0.0, 2048.0, 1e10), f.any(1500f, (float) Math.abs(f.random.nextGaussian()) * 1000), f.any(WeatherMode.CLEAR, WeatherMode.CLOUDY, WeatherMode.RAIN, WeatherMode.STORM)));
        return WorldData.builder().seed(f.large()).worldName(f.text()).spawnPosition(new Vector3d(f.real(), f.real(), f.real())).hasExplicitSpawn(f.one(2))
            .createdTime(f.time()).lastPlayed(f.time()).totalPlayTimeMillis(f.large()).worldTimeTicks(f.large()).cheatsEnabled(f.one(2)).pvpEnabled(f.one(2))
            .weatherSeconds(f.large()).weatherMode(f.any(WeatherMode.values())).weatherZones(zones).formatVersion(f.any(1, 2, 2, 2, 3, f.whole()))
            .generatorType(f.any(TerrainGeneratorType.values())).terrainScale(f.any(TerrainScalePreset.values())).climateLayout(f.any(ClimateLayout.values()))
            .heightCurve(f.any(HeightCurveVersion.values())).worldFeatures(f.any(WorldFeatureVersion.values())).standardShape(f.any(StandardShapeVersion.values()))
            .terrainModel(new TerrainModelRef("m" + f.text(), f.one(2) ? null : f.text())).bounds(f.any(-384L, f.large()), f.any(640L, f.large()), f.any(32, f.whole())).build();
    }

    private void same(byte[] file) {
        String expected = SaveFuzz.outcome(() -> was.deserialize(file));
        assertEquals(expected, SaveFuzz.outcome(() -> is.deserialize(file)), () -> new String(file, StandardCharsets.UTF_8));
        if (expected.startsWith("FAILS")) failed++;
        else read++;
    }

    private int read, failed;

    @Test
    void theSameBytesBothWays() {
        SaveFuzz f = new SaveFuzz(480);
        for (int i = 0; i < SaveFuzz.rounds(600); i++) {
            WorldData world = world(f);
            byte[] file = was.serialize(world);
            assertEquals(new String(file, StandardCharsets.UTF_8), new String(is.serialize(world), StandardCharsets.UTF_8));
            same(file);
        }
        assertTrue(read > 400, "read " + read + ", failed " + failed);
    }

    @Test
    void damagedFilesReadTheSame() {
        SaveFuzz f = new SaveFuzz(481);
        for (int i = 0; i < SaveFuzz.rounds(6000); i++) same(f.damaged(was.serialize(world(f))));
        assertTrue(read > 1200 && failed > 400, "read " + read + ", failed " + failed);
    }

    @Test
    void whatCanStandForAValue() {
        String file = new String(was.serialize(world(new SaveFuzz(3))), StandardCharsets.UTF_8);
        String[] lines = file.split("\n");
        SaveFuzz f = new SaveFuzz(482);
        for (int line = 0; line < lines.length; line++) {
            if (!lines[line].contains(": ")) continue;
            for (String value : new String[]{"", "\"\"", "\" \"", "null", "-0", "00012", "1.9", "-9223372036854775808", "9223372036854775808", "2147483648", "\"\u0001\"", "\" \\\\ \"", "\"V2\"", "\"2\"", "99", "6", "3", "-1", "\"rAiN\"",
                "\" standard\"", "\"Latitude \"", "\"1,2,3,RAIN;4,5,6,auto;;1,2,3\"", "\"1,2,3,RAIN,,;x,2,3,CLEAR;1,2,3,4,RAIN;-1.5E3, 2.5 ,7,storm\"", "\"2024-02-30T00:00:00\"", "\"2024-12-31T23:59:59.999999999\""}) {
                String before = lines[line];
                lines[line] = before.substring(0, before.indexOf(": ") + 2) + value + (f.one(2) ? "," : "");
                same(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
                lines[line] = before;
            }
            String gone = lines[line];
            lines[line] = "";
            same(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            lines[line] = gone;
        }
        assertTrue(read > 200 && failed > 20, "read " + read + ", failed " + failed);
        same(new byte[0]);
        same("not json".getBytes(StandardCharsets.UTF_8));
    }
}
