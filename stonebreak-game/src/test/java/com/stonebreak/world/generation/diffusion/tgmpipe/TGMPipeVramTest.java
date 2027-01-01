package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.ui.debug.DebugCard;
import com.stonebreak.ui.debug.VramPanel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The F3 screen's Daedalus VRAM reading: what a status says. How often it is asked: {@code terrain_model_test.cpp}. */
class TGMPipeVramTest {

    private static final String GPU_STATUS = "{\"name\": \"DaedalusTGM-Exp\", \"queue\": 0, \"vram\": {"
            + "\"device\": \"cuda:1\", \"gpu\": \"NVIDIA RTX PRO 6000\", \"allocated_bytes\": 1073741824,"
            + " \"reserved_bytes\": 2147483648, \"peak_bytes\": 1610612736, \"process_bytes\": 3221225472,"
            + " \"device_used_bytes\": 4294967296, \"device_total_bytes\": 102641958912}}";

    @Test
    void parsesTheVramObject() {
        TGMPipeVram.Reading r = TGMPipeVram.parse(GPU_STATUS);
        assertNotNull(r);
        assertEquals("cuda:1", r.device());
        assertTrue(r.onGpu());
        assertEquals(3221225472L, r.processBytes());
        assertEquals(1073741824L, r.allocatedBytes());
        assertEquals(2147483648L, r.reservedBytes());
        assertEquals(1610612736L, r.peakBytes());
        assertEquals(102641958912L, r.deviceTotalBytes());
    }

    @Test
    void missingFieldsAreMinusOneAndBadRepliesAreNull() {
        TGMPipeVram.Reading cpu = TGMPipeVram.parse("{\"vram\": {\"device\": \"cpu\"}}");
        assertNotNull(cpu);
        assertFalse(cpu.onGpu());
        assertEquals(-1, cpu.processBytes());
        assertNull(TGMPipeVram.parse("{\"queue\": 0}"), "an older service without vram");
        assertNull(TGMPipeVram.parse("not json"));
    }

    @Test
    void panelSectionShowsProcessTensorsAndCardOnlyWithAReading() {
        DebugCard none = new DebugCard("vram", "VRAM", DebugCard.Column.RIGHT);
        VramPanel.addDaedalus(none, null);
        assertTrue(none.lines().isEmpty());

        DebugCard gpu = new DebugCard("vram", "VRAM", DebugCard.Column.RIGHT);
        VramPanel.addDaedalus(gpu, TGMPipeVram.parse(GPU_STATUS));
        List<DebugCard.Line> l = gpu.lines();
        assertEquals("Daedalus (cuda:1)", l.get(0).label());
        assertTrue(l.get(0).section());
        assertEquals("Process", l.get(1).label());
        assertEquals("3.00 GB", l.get(1).value());
        assertEquals("1.00 GB (peak 1.50 GB, pool 2.00 GB)", l.get(2).value());
        assertEquals("4.00 GB / 95.59 GB", l.get(3).value());

        DebugCard cpu = new DebugCard("vram", "VRAM", DebugCard.Column.RIGHT);
        VramPanel.addDaedalus(cpu, TGMPipeVram.parse("{\"vram\": {\"device\": \"cpu\"}}"));
        assertEquals("CPU (no VRAM)", cpu.lines().get(1).value());
    }
}
