package com.stonebreak.rendering.UI.backend.skija;

import java.util.Arrays;

import static org.lwjgl.opengl.GL33C.*;

/** What GL tests set before a paint and expect afterwards, read piece by piece. Not a test class. */
public final class CallerGlState {

    private static final int[] VALUES = {GL_CURRENT_PROGRAM, GL_VERTEX_ARRAY_BINDING, GL_ELEMENT_ARRAY_BUFFER_BINDING,
        GL_DRAW_FRAMEBUFFER_BINDING, GL_READ_FRAMEBUFFER_BINDING, GL_BLEND_SRC_RGB, GL_BLEND_DST_RGB, GL_BLEND_SRC_ALPHA,
        GL_BLEND_DST_ALPHA, GL_ACTIVE_TEXTURE, GL_UNPACK_ALIGNMENT, GL_UNPACK_SKIP_ROWS, GL_PACK_ROW_LENGTH,
        GL_STENCIL_BACK_FUNC, GL_STENCIL_BACK_REF, GL_STENCIL_BACK_VALUE_MASK};
    private static final int[] SWITCHES = {GL_SCISSOR_TEST, GL_DEPTH_TEST, GL_BLEND, GL_DITHER};

    private CallerGlState() {
    }

    /** One line a value, so that a failed comparison shows which. */
    public static String read() {
        StringBuilder out = new StringBuilder();
        for (int name : VALUES) {
            out.append(Integer.toHexString(name)).append(" = ").append(glGetInteger(name)).append('\n');
        }
        for (int name : SWITCHES) {
            out.append(Integer.toHexString(name)).append(" is ").append(glIsEnabled(name) ? "on" : "off").append('\n');
        }
        int[] box = new int[4];
        for (int name : new int[]{GL_VIEWPORT, GL_SCISSOR_BOX}) {
            glGetIntegerv(name, box);
            out.append(Integer.toHexString(name)).append(" = ").append(Arrays.toString(box)).append('\n');
        }
        float[] numbers = new float[4];
        for (int name : new int[]{GL_BLEND_COLOR, GL_COLOR_CLEAR_VALUE}) {
            glGetFloatv(name, numbers);
            out.append(Integer.toHexString(name)).append(" = ").append(Arrays.toString(numbers)).append('\n');
        }
        out.append("polygon offset ").append(glGetFloat(GL_POLYGON_OFFSET_FACTOR)).append(' ').append(glGetFloat(GL_POLYGON_OFFSET_UNITS)).append('\n');
        int unit = glGetInteger(GL_ACTIVE_TEXTURE);
        for (int i = 0; i < 4; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            out.append("unit ").append(i).append(": texture ").append(glGetInteger(GL_TEXTURE_BINDING_2D)).append(", sampler ")
                .append(glGetInteger(GL_SAMPLER_BINDING)).append('\n');
        }
        glActiveTexture(unit);
        return out.toString();
    }
}
