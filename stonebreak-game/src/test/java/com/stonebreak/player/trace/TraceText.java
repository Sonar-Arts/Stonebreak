package com.stonebreak.player.trace;

import com.openmason.engine.rig.JointPalette;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HexFormat;

/**
 * The text of a trace: a line is a word that names it and then values. Floating point numbers are their IEEE bits in hex
 * (8 digits a float, 16 a double); what is too much to write down is a hash of its bits (FNV-1a 64, {@code #} before it).
 */
final class TraceText {

    private final BufferedWriter out;
    private final StringBuilder line = new StringBuilder(256);
    private final Matrix4f matrix = new Matrix4f();
    private final float[] cells = new float[16];

    TraceText(BufferedWriter out) {
        this.out = out;
    }

    TraceText line(String kind) {
        if (!line.isEmpty()) end();
        line.append(kind);
        return this;
    }

    void end() {
        try {
            out.write(line.append('\n').toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        line.setLength(0);
    }

    TraceText word(Object text) {
        String s = String.valueOf(text);
        line.append(' ').append(s.isEmpty() ? "-" : s.replace(' ', '_').replace('\n', '_'));
        return this;
    }

    TraceText add(int v) {
        line.append(' ').append(v);
        return this;
    }

    TraceText add(boolean v) {
        line.append(v ? " 1" : " 0");
        return this;
    }

    TraceText add(float v) {
        line.append(' ').append(HexFormat.of().toHexDigits(Float.floatToIntBits(v)));
        return this;
    }

    TraceText add(double v) {
        line.append(' ').append(HexFormat.of().toHexDigits(Double.doubleToLongBits(v)));
        return this;
    }

    TraceText add(Vector3fc v) {
        return v == null ? word("-") : add(v.x()).add(v.y()).add(v.z());
    }

    TraceText add(Vector3dc v) {
        return v == null ? word("-") : add(v.x()).add(v.y()).add(v.z());
    }

    /** Twelve numbers that say where something is and how it is turned. */
    TraceText hash(Matrix4fc m) {
        return m == null ? word("-") : hash(mix(START, m));
    }

    /** Every skin and world matrix of a pose. */
    TraceText hash(JointPalette palette) {
        if (palette == null) return word("-");
        long h = START;
        for (int j = 0; j < palette.count(); j++) {
            h = mix(h, palette.skinMatrix(j, matrix));
            h = mix(h, palette.worldMatrix(j, matrix));
        }
        return add(palette.count()).hash(h);
    }

    TraceText hash(float[] values) {
        if (values == null) return word("-");
        long h = START;
        for (float v : values) h = mix(h, Float.floatToIntBits(v));
        return hash(h);
    }

    TraceText hash(long h) {
        line.append(" #").append(HexFormat.of().toHexDigits(h));
        return this;
    }

    static final long START = 0xcbf29ce484222325L;

    static long mix(long h, int v) {
        for (int i = 0; i < 4; i++, v >>>= 8) h = (h ^ (v & 0xff)) * 0x100000001b3L;
        return h;
    }

    private long mix(long h, Matrix4fc m) {
        m.get(cells);
        for (float v : cells) h = mix(h, Float.floatToIntBits(v));
        return h;
    }
}
