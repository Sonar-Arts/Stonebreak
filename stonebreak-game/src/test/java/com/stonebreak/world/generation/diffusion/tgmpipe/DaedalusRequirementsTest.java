package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_machine;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The machine the terrain model needs ({@code sbg_machine_judge}). */
class DaedalusRequirementsTest {

    private record SystemSpecs(String gpuName, long vramMiB, long ramMiB, int logicalCpus) { }

    private record Verdict(boolean met, String reason) { }

    private static Verdict evaluate(SystemSpecs m) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = judge(s, m.gpuName == null ? "" : m.gpuName + ", " + m.vramMiB, m.ramMiB, m.logicalCpus);
            return new Verdict(sbg_machine.get_enough(out) != 0, NativeApi.text(sbg_machine.get_reason(out)));
        }
    }

    /** Name and MiB. */
    private static String[] pickGpu(List<String> lines) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = judge(s, String.join("\n", lines), -1, 8);
            String name = NativeApi.text(sbg_machine.get_gpu(out));
            return name == null ? null : new String[] {name, String.valueOf(sbg_machine.get_vram_mib(out))};
        }
    }

    private static MemorySegment judge(Scratch s, String smi, long ramMiB, int cpus) {
        MemorySegment out = s.bytes(sbg_machine.BYTES);
        GameLibrary.check(TerrainModelAbi.sbg_machine_judge(s.of(smi), ramMiB, cpus, out));
        return out;
    }

    /** The reference dev laptop: meets the RAM and CPU floors, fails on VRAM. */
    private static final SystemSpecs DEV_LAPTOP =
            new SystemSpecs("NVIDIA GeForce RTX 3050 Ti Laptop GPU", 4096, 16_179, 8);

    @Test
    void devLaptopIsBelowTheBarOnVramAlone() {
        Verdict v = evaluate(DEV_LAPTOP);
        assertFalse(v.met());
        assertTrue(v.reason().contains("4096 MiB of VRAM"), v.reason());
        assertTrue(v.reason().contains("needs more than 4096 MiB"), v.reason());
        assertFalse(v.reason().contains("CPU kernels"), "there is no CPU path any more: " + v.reason());
        assertFalse(v.reason().contains("GiB of RAM"), v.reason());
        assertFalse(v.reason().contains("logical CPUs"), v.reason());
    }

    @Test
    void aBiggerGpuOnTheSameMachineMeetsThem() {
        Verdict v = evaluate(new SystemSpecs("NVIDIA GeForce RTX 4070", 12_282, 16_179, 8));
        assertTrue(v.met());
        assertNull(v.reason());
    }

    @Test
    void noNvidiaGpuIsBelowTheBar() {
        Verdict v = evaluate(new SystemSpecs(null, -1, 32_768, 16));
        assertFalse(v.met());
        assertTrue(v.reason().contains("no NVIDIA GPU"), v.reason());
    }

    @Test
    void everyMissingRequirementIsListed() {
        Verdict v = evaluate(new SystemSpecs("NVIDIA GeForce RTX 4070", 12_282, 8_000, 4));
        assertFalse(v.met());
        assertTrue(v.reason().contains("GiB of RAM"), v.reason());
        assertTrue(v.reason().contains("4 logical CPUs"), v.reason());
    }

    @Test
    void unknownRamIsNotHeldAgainstTheMachine() {
        assertTrue(evaluate(new SystemSpecs("NVIDIA GeForce RTX 4070", 12_282, -1, 8)).met());
    }

    @Test
    void picksTheServiceGpuFromNvidiaSmi() {
        assertArrayEquals(new String[] {"NVIDIA GeForce RTX 3050 Ti Laptop GPU", "4096"},
                pickGpu(List.of("NVIDIA GeForce RTX 3050 Ti Laptop GPU, 4096")));
        // Two GPUs: the service runs on the second, leaving GPU 0 to the game.
        assertArrayEquals(new String[] {"NVIDIA RTX A2000", "6138"},
                pickGpu(List.of("NVIDIA GeForce RTX 4090, 24564", "NVIDIA RTX A2000, 6138")));
        assertNull(pickGpu(List.of()));
        assertNull(pickGpu(List.of("NVIDIA-SMI has failed because it couldn't communicate")));
    }
}
