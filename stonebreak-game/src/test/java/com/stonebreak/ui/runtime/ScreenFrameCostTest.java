package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.paint.MasonPaint;
import com.stonebreak.ui.fidelity.DocumentStage;
import com.stonebreak.ui.fidelity.FidelityImage;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What a frame of every shipped screen costs, and a checksum of what it shows: one line a screen in
 * {@code target/ui-frame-cost.tsv} (or {@code -Dstonebreak.ui.frameCost=<file>}). Run it on two builds and compare the
 * files; it asserts nothing about time.
 */
@Tag("data")
@Tag("timing")
class ScreenFrameCostTest {

    private static final int W = 1280, H = 720, WARM = 1500, MEASURED = 1000, PAINTED = 40;

    @Test
    void aFrameOfEveryScreen() throws Exception {
        assumeTrue(MasonPaint.isAvailable(), "the native UI library is not built");
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        List<String> lines = new ArrayList<>(List.of("screen\tpublish_us\tupdate_us\tpaint_us\tpublish_bytes\tupdate_bytes\tpaint_bytes\tpicture"));
        for (int round = 0; round < 2; round++) { // the first one warms the JVM up
            lines.subList(1, lines.size()).clear();
            for (String id : ShippedScreensTest.screenIds()) {
                lines.add(measure(id, threads));
            }
        }
        assertFalse(lines.size() < 20, "screens: " + lines);
        Path out = Path.of(System.getProperty("stonebreak.ui.frameCost", "target/ui-frame-cost.tsv"));
        Files.write(out, lines);
        lines.forEach(System.out::println);
    }

    private static String measure(String id, ThreadMXBean threads) throws Exception {
        try (DocumentStage stage = new DocumentStage(GameUiDocuments.readScreen(id), W, H, 1f)) {
            stage.paint();
            FidelityImage shown = stage.raster.capture();
            for (int i = 0; i < WARM; i++) {
                stage.host.drain();
                update(stage);
            }
            long[] publish = new long[MEASURED];
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < MEASURED; i++) {
                long t = System.nanoTime();
                stage.host.drain();
                publish[i] = System.nanoTime() - t;
            }
            long publishBytes = (threads.getCurrentThreadAllocatedBytes() - before) / MEASURED;
            long[] update = new long[MEASURED];
            long bytes = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < MEASURED; i++) {
                long t = System.nanoTime();
                update(stage);
                update[i] = System.nanoTime() - t;
            }
            long updateBytes = (threads.getCurrentThreadAllocatedBytes() - bytes) / MEASURED;
            long[] paint = new long[PAINTED];
            bytes = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < PAINTED; i++) {
                long t = System.nanoTime();
                stage.view.prepareProviders();
                stage.masonry.beginFrame(W, H, 1f);
                stage.view.paint(stage.masonry);
                stage.masonry.endFrame();
                paint[i] = System.nanoTime() - t;
            }
            long paintBytes = (threads.getCurrentThreadAllocatedBytes() - bytes) / PAINTED;
            Arrays.sort(publish);
            Arrays.sort(update);
            Arrays.sort(paint);
            return String.format(Locale.ROOT, "%s\t%.2f\t%.2f\t%.1f\t%d\t%d\t%d\t%08x", id, publish[MEASURED / 2] / 1e3, update[MEASURED / 2] / 1e3,
                paint[PAINTED / 2] / 1e3, publishBytes, updateBytes, paintBytes, checksum(shown));
        }
    }

    private static void update(DocumentStage stage) {
        GameUiDocuments.frame(stage.view, 0.016, 0);
        stage.view.layout(W, H, 1f, 1f);
    }

    private static long checksum(FidelityImage image) {
        ByteBuffer bytes = ByteBuffer.allocate(image.argb().length * 4);
        bytes.asIntBuffer().put(image.argb());
        CRC32 crc = new CRC32();
        crc.update(bytes.array());
        return crc.getValue();
    }
}
