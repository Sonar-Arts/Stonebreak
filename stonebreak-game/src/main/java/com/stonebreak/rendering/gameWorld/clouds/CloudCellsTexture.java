package com.stonebreak.rendering.gameWorld.clouds;

import com.stonebreak.world.weather.CloudCells;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.GL_R8;
import static org.lwjgl.opengl.GL30.GL_RED;

/**
 * The GPU copy of {@link CloudCells}: the same bytes on a repeating R8 texture, filtered as
 * {@link CloudCells#sample} does. Built once; the cells never change. It has no mipmaps:
 * receivers read it in branches, where they must name a level, and the cells are kilometres
 * from needing a coarser one.
 */
final class CloudCellsTexture {

    private final int texture;

    CloudCellsTexture() {
        byte[] texels = CloudCells.texels();
        ByteBuffer buf = BufferUtils.createByteBuffer(texels.length);
        buf.put(texels).flip();
        int previous = glGetInteger(GL_TEXTURE_BINDING_2D);
        texture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, texture);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, CloudCells.SIZE, CloudCells.SIZE, 0, GL_RED, GL_UNSIGNED_BYTE, buf);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        glBindTexture(GL_TEXTURE_2D, previous);
    }

    int texture() {
        return texture;
    }

    void cleanup() {
        glDeleteTextures(texture);
    }
}
