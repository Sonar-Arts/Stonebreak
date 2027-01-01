package com.stonebreak.assets;

import com.openmason.engine.entity.model.EntityModelSource;
import com.openmason.engine.format.container.AssetFile;
import com.openmason.engine.format.fx.FxData;
import com.openmason.engine.format.fx.FxDef;
import com.openmason.engine.format.sound.SoundData;
import com.openmason.engine.format.sound.SoundDef;
import com.stonebreak.format.ModelFiles;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.format.sbt.SBTFormat;
import com.stonebreak.frozen.FrozenRendering;
import com.stonebreak.gameplay.SboGameplay;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every shipped {@code .sbo}, {@code .sbe} and {@code .sbt} says what the Java parsers read in it on 2026-12-30, before the engine
 * read them (OpenMason #222): {@code src/test/resources/containers/shipped.txt}. After a change of the assets themselves,
 * {@code -Dstonebreak.containers.record=true} writes it anew.
 */
@Tag("data")
class ShippedContainersTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path RECORDED = Path.of("src/test/resources/containers/shipped.txt");

    @Test
    void everyFileSaysWhatItSaid() throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(RESOURCES)) {
            files = walk.filter(p -> p.toString().matches(".*\\.sb[oet]")).toList();
        }
        StringBuilder out = new StringBuilder();
        files.stream().map(p -> RESOURCES.relativize(p).toString().replace('\\', '/')).sorted().forEach(name -> {
            try {
                describe(out.append("== ").append(name).append('\n'), name, Files.readAllBytes(RESOURCES.resolve(name)));
            } catch (IOException e) {
                out.append("refused ").append(e.getMessage()).append('\n');
            }
        });
        if (Boolean.getBoolean("stonebreak.containers.record")) Files.writeString(RECORDED, out);
        List<String> now = out.toString().lines().toList(), then = Files.readAllLines(RECORDED);
        for (int i = 0; i < Math.min(now.size(), then.size()); i++) assertEquals(then.get(i), now.get(i));
        assertEquals(then.size(), now.size());
    }

    private static void describe(StringBuilder out, String name, byte[] bytes) throws IOException {
        if (name.endsWith(".sbt")) {
            AssetFile sbt = SBTFormat.format().read(bytes, name, false);
            out.append("texture ").append(sbt.id()).append('|').append(sbt.name()).append('|').append(sbt.type()).append('|')
                .append(sum(sbt.content().bytes())).append('\n');
        } else if (name.endsWith(".sbe")) {
            EntityModelSource sbe = ModelFiles.read(name, bytes);
            out.append("entity ").append(sbe.objectId()).append('|').append(sbe.displayName()).append('|').append(sum(sbe.baseModel()))
                .append('|').append(sum(sbe.character())).append('\n');
            sbe.variantModels().forEach((variant, model) -> out.append("variant ").append(variant).append(' ').append(sum(model)).append('\n'));
            sbe.stateClips().forEach((state, clip) -> out.append("clip ").append(state).append(' ').append(sum(clip)).append('\n'));
            bindings(out, sbe.sounds(), sbe.soundBytes()::get, sbe.fx());
        } else {
            SBOParseResult sbo = SBOParseResult.read(bytes, name);
            out.append(sbo.isModelBearing() ? "model " : "sprite ").append(sbo.getObjectId()).append('|').append(sbo.getObjectName()).append('|')
                .append(sbo.getObjectType()).append('|').append(sbo.isTextureOnly() ? sum(sbo.embeddedOmtBytes()) : "-").append('|')
                .append(sum(sbo.meshBytesFor(null))).append('|').append(FrozenRendering.of(sbo).renderLayer()).append('|')
                .append(FrozenRendering.of(sbo).transparent()).append('\n');
            for (AssetFile.State s : sbo.states()) {
                byte[] content = sbo.isModelBearing() ? sbo.stateOmoBytes(s.name()) : sbo.stateOmtBytes(s.name());
                out.append("state ").append(s.name()).append(s.name().equals(sbo.defaultStateName()) ? "* " : " ").append(sum(content))
                    .append('|').append(sum(sbo.meshBytesFor(s.name()))).append('|').append(sum(sbo.clipBytesFor(s.name())))
                    .append(s.clip() == null ? "" : s.clipLoops() ? " loops" : " once").append('\n');
            }
            bindings(out, sbo.sounds(), sbo::soundBytesFor, sbo.fx());
            out.append("gameplay ").append(sum(SboGameplay.of(sbo).toString().getBytes(StandardCharsets.UTF_8))).append('\n');
        }
    }

    private static void bindings(StringBuilder out, SoundData sounds, Function<String, byte[]> samples, FxData fx) {
        if (sounds != null) {
            for (SoundDef s : sounds.sounds()) {
                out.append("sound ").append(s.event()).append('|').append(s.isEmbedded() ? s.filename() + "|" + s.checksum() : s.resourcePath())
                    .append('|').append(s.volume()).append('|').append(s.pitchMin()).append('|').append(s.pitchMax()).append('|')
                    .append(s.variation()).append('|').append(s.isEmbedded() ? sum(samples.apply(s.filename())) : "-").append('\n');
            }
        }
        if (fx != null) {
            for (FxDef f : fx.fx()) {
                out.append("fx ").append(f.event()).append('|').append(f.fx()).append('|').append(f.offsetX()).append('|').append(f.offsetY())
                    .append('|').append(f.offsetZ()).append('|').append(f.tintFromTexture());
                f.params().forEach((name, value) -> out.append('|').append(name).append('=').append(value.components()));
                out.append('\n');
            }
        }
    }

    private static String sum(byte[] bytes) {
        if (bytes == null) return "-";
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return bytes.length + ":" + String.format("%08x", crc.getValue());
    }
}
