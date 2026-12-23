package com.stonebreak.rendering.gameWorld.clouds;

import com.stonebreak.world.weather.CloudField;
import org.lwjgl.BufferUtils;

import java.nio.IntBuffer;
import java.util.function.IntBinaryOperator;
import java.util.stream.IntStream;

import static org.lwjgl.opengl.GL11.*;

/**
 * The GPU copy of the {@link CloudField}'s raw channels around the camera: two
 * {@link #SIZE}² RGBA8 textures ({@link CloudField#raw}, {@link CloudField#rawLife})
 * addressed toroidally in cloud space (texel = cell mod SIZE, wrap mode REPEAT).
 * As the camera and wind move, only the newly exposed strips are computed and
 * uploaded; neither weather changes nor the clouds' own coming and going touch
 * them, because both are applied on the GPU.
 */
final class CloudMap {

    /** Cells per side: {@code SIZE * CloudField.CELL} blocks of sky. */
    static final int SIZE = 1024;
    /** Blocks one wrap of the map spans; offsets are reduced modulo this. */
    static final int PERIOD_BLOCKS = SIZE * CloudField.CELL;

    /** Cells from which a fill is spread over the cores. */
    private static final int PARALLEL_CELLS = SIZE * 32;

    private final int texture;
    private final int lifeTexture;
    private IntBuffer scratch = BufferUtils.createIntBuffer(SIZE * 64);
    private int[] cells = new int[SIZE * 64];

    private CloudField field;
    private int windowX;
    private int windowZ;

    CloudMap() {
        texture = create();
        lifeTexture = create();
    }

    private static int create() {
        int texture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, SIZE, SIZE, 0, GL_RGBA, GL_UNSIGNED_BYTE, (IntBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        glBindTexture(GL_TEXTURE_2D, 0);
        return texture;
    }

    /**
     * Brings the map up to date for a camera over cloud-space cell
     * ({@code centerX}, {@code centerZ}) of {@code field}. A new field (another
     * world) refills everything. Leaves the active unit's 2D binding changed.
     */
    void update(CloudField field, int centerX, int centerZ) {
        int newX = centerX - SIZE / 2;
        int newZ = centerZ - SIZE / 2;
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        if (field != this.field) {
            this.field = field;
            fill(new CloudMapWindow.Rect(newX, newZ, SIZE, SIZE));
        } else if (newX != windowX || newZ != windowZ) {
            for (CloudMapWindow.Rect r : CloudMapWindow.exposed(windowX, windowZ, newX, newZ, SIZE)) {
                fill(r);
            }
        }
        windowX = newX;
        windowZ = newZ;
    }

    private void fill(CloudMapWindow.Rect cells) {
        for (CloudMapWindow.Rect[] piece : CloudMapWindow.wrap(cells, SIZE)) {
            CloudMapWindow.Rect src = piece[0];
            CloudMapWindow.Rect dst = piece[1];
            glBindTexture(GL_TEXTURE_2D, texture);
            upload(src, dst, field::raw);
            glBindTexture(GL_TEXTURE_2D, lifeTexture);
            upload(src, dst, field::rawLife);
        }
    }

    /** Uploads {@code src}'s cells to {@code dst} of the bound texture. */
    private void upload(CloudMapWindow.Rect src, CloudMapWindow.Rect dst, IntBinaryOperator channels) {
        int area = src.area();
        if (cells.length < area) {
            cells = new int[area];
            scratch = BufferUtils.createIntBuffer(area);
        }
        int[] out = cells;
        // The strips of a moving camera are small; a new world is a million cells.
        IntStream rows = IntStream.range(0, src.h());
        (area >= PARALLEL_CELLS ? rows.parallel() : rows).forEach(z -> {
            for (int x = 0; x < src.w(); x++) {
                out[z * src.w() + x] = channels.applyAsInt(src.x() + x, src.z() + z);
            }
        });
        scratch.clear();
        scratch.put(out, 0, area).flip();
        glTexSubImage2D(GL_TEXTURE_2D, 0, dst.x(), dst.z(), dst.w(), dst.h(),
                GL_RGBA, GL_UNSIGNED_BYTE, scratch);
    }

    int texture() {
        return texture;
    }

    int lifeTexture() {
        return lifeTexture;
    }

    void cleanup() {
        glDeleteTextures(texture);
        glDeleteTextures(lifeTexture);
    }
}
