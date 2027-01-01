package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_vram;

import java.lang.foreign.MemorySegment;

/**
 * The terrain pipeline's GPU memory, for the F3 debug screen: {@code sbg_model_vram} of libstonebreak, which asks the pipeline for its status at most
 * once a second and never starts it.
 */
public final class TGMPipeVram {

    /** One reading; {@code -1} = not reported. */
    public record Reading(String device, String gpu, long processBytes, long allocatedBytes, long reservedBytes,
                          long peakBytes, long deviceUsedBytes, long deviceTotalBytes) {

        public boolean onGpu() {
            return device != null && device.startsWith("cuda");
        }
    }

    private TGMPipeVram() {
    }

    /** The newest reading still fresh, or null. Any thread. */
    public static Reading latest() {
        try (Scratch s = Scratch.open()) {
            MemorySegment v = s.bytes(sbg_vram.BYTES);
            return read(TerrainModelAbi.sbg_model_vram(ModelHost.model(), System.currentTimeMillis(), v), v);
        }
    }

    /** What a status of the pipeline says of it, or null. */
    static Reading parse(String status) {
        try (Scratch s = Scratch.open()) {
            MemorySegment v = s.bytes(sbg_vram.BYTES);
            return read(TerrainModelAbi.sbg_vram_parse(s.of(status), v), v);
        }
    }

    private static Reading read(int result, MemorySegment v) {
        if (GameLibrary.check(result) == GameAbi.SBG_NONE) return null;
        return new Reading(text(v.asSlice(sbg_vram.device, 32)), text(v.asSlice(sbg_vram.gpu, 128)), sbg_vram.get_process(v), sbg_vram.get_allocated(v),
            sbg_vram.get_reserved(v), sbg_vram.get_peak(v), sbg_vram.get_device_used(v), sbg_vram.get_device_total(v));
    }

    private static String text(MemorySegment chars) {
        String s = chars.getString(0);
        return s.isEmpty() ? null : s;
    }
}
