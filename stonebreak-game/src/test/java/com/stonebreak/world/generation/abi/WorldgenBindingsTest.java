package com.stonebreak.world.generation.abi;

import com.openmason.engine.cenda.NativeLibraryLocator;
import com.stonebreak.world.generation.NativeCubeGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** What Open Mason's Bindgen makes of the game's C headers, held to the built libraries and to the C compiler. */
class WorldgenBindingsTest {

    private static final Path GAME = Files.isRegularFile(Path.of("bindings.txt")) ? Path.of("") : Path.of("stonebreak-game");
    private static final Path SDK = GAME.resolve("target/openmason-sdk");

    @TempDir
    Path temp;

    @Test
    void everyGeneratedFunctionIsInItsLibrary() throws Exception {
        Path worldgen = NativeLibraryLocator.locate(WorldgenLibraries.WORLDGEN);
        Path terrain = NativeLibraryLocator.locate(WorldgenLibraries.TERRAIN);
        assumeTrue(worldgen != null && terrain != null, "stonebreak-game/native is not built");
        List<String> functions = bindgen("--list").lines().map(line -> line.split(" ")[0]).toList();
        assertTrue(functions.contains("sbw_abi_version") && functions.contains("sbtg_abi_version"), functions::toString);
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup sbw = SymbolLookup.libraryLookup(worldgen, arena);
            SymbolLookup sbtg = SymbolLookup.libraryLookup(terrain, arena);
            assertEquals(List.of(),
                functions.stream().filter(name -> (name.startsWith("sbw_") ? sbw : sbtg).find(name).isEmpty()).toList());
        }
    }

    @Test
    void theCompilerAgreesWithEveryLayoutAndConstant() throws Exception {
        assumeTrue(hasCompiler(), "no C compiler");
        Path check = temp.resolve("layouts.c");
        bindgen("--check", check.toString());
        assertEquals("", run("cc", "-std=c11", "-fsyntax-only", "-I" + GAME.resolve("native/include"), check.toString()));
    }

    /** {@link NativeCubeGenerator.Block} sends its ids by ordinal. */
    @Test
    void everyBlockRoleHasItsJavaConstant() {
        assertEquals(WorldgenAbi.SBW_BLOCK_COUNT, NativeCubeGenerator.Block.values().length);
        assertEquals(WorldgenAbi.SBW_KELP, NativeCubeGenerator.Block.KELP.ordinal());
    }

    private static String bindgen(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            SDK.resolve("bindgen/Bindgen.java").toString(), GAME.resolve("bindings.txt").toString()));
        command.addAll(List.of(arguments));
        return run(command.toArray(String[]::new));
    }

    private static boolean hasCompiler() throws Exception {
        try {
            run("cc", "--version");
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), out);
        return out;
    }
}
