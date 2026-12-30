package com.stonebreak.rendering.UI.backend.skija;

import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.Typeface;
import com.openmason.engine.ui.rendering.GpuMasonryBackend;
import com.openmason.engine.ui.rendering.UiRenderTarget;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL33C.*;

/** One Masonry frame in a framebuffer of its own, read back; needs a current GL context. Not a test class. */
public final class PreviewFrame {

    @FunctionalInterface
    public interface Painter {
        void paint(MasonryUI ui, Canvas canvas);
    }

    private PreviewFrame() {
    }

    /** The frame's pixels as {@code 0xRRGGBBAA}, premultiplied, rows top-down. The canvas starts with whatever was there: clear it. */
    public static int[] paint(int w, int h, Typeface typeface, Painter painter) {
        GpuMasonryBackend backend = new GpuMasonryBackend() {
            @Override
            public Typeface typeface() {
                return typeface;
            }
        };
        backend.initialize(UiRenderTarget.offscreen(0, 1, 1, 1f));
        OffscreenFramebuffer fbo = new OffscreenFramebuffer();
        MasonryUI ui = new MasonryUI(backend);
        try {
            fbo.ensureSize(w, h);
            backend.setTarget(fbo.target(1f));
            ui.beginFrame(fbo.allocatedWidth(), fbo.allocatedHeight(), 1f);
            try {
                painter.paint(ui, backend.getCanvas());
            } finally {
                ui.endFrame();
            }
            return read(fbo.framebufferId(), w, h);
        } finally {
            ui.dispose();
            backend.releaseTargetSurface();
            fbo.close();
            backend.dispose();
        }
    }

    private static int[] read(int framebuffer, int w, int h) {
        int previous = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, previous);
        int[] out = new int[w * h];
        for (int i = 0; i < out.length; i++) {
            out[i] = (buf.get(i * 4) & 0xFF) << 24 | (buf.get(i * 4 + 1) & 0xFF) << 16
                | (buf.get(i * 4 + 2) & 0xFF) << 8 | (buf.get(i * 4 + 3) & 0xFF);
        }
        return out;
    }
}
