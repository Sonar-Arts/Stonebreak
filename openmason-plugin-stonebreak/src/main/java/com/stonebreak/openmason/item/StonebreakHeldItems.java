package com.stonebreak.openmason.item;

import com.openmason.api.viewport.HeldItemProvider;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.rendering.models.entities.HeldItemFrames;
import com.stonebreak.rendering.player.items.voxelization.SpriteVoxelizer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.lwjgl.opengl.GL33C.*;

/**
 * Stonebreak's held items for the Open Mason Animation / Animation Graph previews (#462): every voxel sprite item on
 * the socket its game grip names ({@link HeldGrips}: the defaults per kind + the SBO {@code held} overrides), placed
 * exactly like the game's held-item pass - {@code socket frame . grip . HeldItemFrames.SPRITE} - and drawn as its
 * voxelized sprite ({@link ItemRenderer}) with a small lit shader of its own. Ids are {@link ItemType} names.
 */
public final class StonebreakHeldItems implements HeldItemProvider, AutoCloseable {

    public static final String ID = "stonebreak.held";

    private ItemRenderer renderer;
    private int program;
    private int uViewProjection;
    private int uModel;
    private final float[] viewProjection = new float[16];
    private final Matrix4f scratch = new Matrix4f();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "Stonebreak items";
    }

    @Override
    public List<Item> items() {
        List<Item> out = new ArrayList<>();
        for (ItemType type : ItemType.values()) {
            if (SpriteVoxelizer.isVoxelizable(type) && HeldGrips.of(type) != null) {
                out.add(new Item(type.name(), type.getName()));
            }
        }
        out.sort(Comparator.comparing(Item::label, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private static ItemType type(String itemId) {
        try {
            return ItemType.valueOf(itemId);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public Mount mount(String itemId) {
        ItemType type = type(itemId);
        if (type == null || !SpriteVoxelizer.isVoxelizable(type)) return null;
        HeldGrip grip = HeldGrips.of(type);
        if (grip == null) return null;
        // Socket frame -> the item's canonical held frame (its grip) -> the sprite's voxel-mesh space.
        return new Mount(grip.socket(), new Matrix4f(grip.local()).mul(HeldItemFrames.SPRITE));
    }

    @Override
    public void render(String itemId, Matrix4fc model, Matrix4fc view, Matrix4fc projection) {
        ItemType type = type(itemId);
        if (type == null) return;
        if (renderer == null) {
            renderer = new ItemRenderer("HeldPreview");
            renderer.initialize();
        }
        if (program == 0) compile();
        int prevProgram = glGetInteger(GL_CURRENT_PROGRAM);
        boolean cull = glIsEnabled(GL_CULL_FACE), blend = glIsEnabled(GL_BLEND);
        try {
            projection.mul(view, scratch).get(viewProjection);
            renderer.renderItem(type, program, uViewProjection, uModel, viewProjection, new Matrix4f(model), -1);
        } finally {
            glUseProgram(prevProgram);
            if (cull) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
            if (blend) glEnable(GL_BLEND); else glDisable(GL_BLEND);
        }
    }

    /** The voxel shader: ItemRenderer's uniforms (uMVPMatrix = view-projection, uModelMatrix, uColor), lit simply. */
    private void compile() {
        String vs = """
                #version 330 core
                layout(location = 0) in vec3 aPos;
                layout(location = 2) in vec3 aNormal;
                uniform mat4 uMVPMatrix;
                uniform mat4 uModelMatrix;
                out vec3 vNormal;
                void main() {
                    vNormal = mat3(uModelMatrix) * aNormal;
                    gl_Position = uMVPMatrix * uModelMatrix * vec4(aPos, 1.0);
                }
                """;
        String fs = """
                #version 330 core
                in vec3 vNormal;
                uniform vec3 uColor;
                out vec4 oColor;
                void main() {
                    float light = 0.55 + 0.45 * max(dot(normalize(vNormal), normalize(vec3(0.4, 0.8, 0.5))), 0.0);
                    oColor = vec4(uColor * light, 1.0);
                }
                """;
        int v = shader(GL_VERTEX_SHADER, vs), f = shader(GL_FRAGMENT_SHADER, fs);
        program = glCreateProgram();
        glAttachShader(program, v);
        glAttachShader(program, f);
        glLinkProgram(program);
        glDeleteShader(v);
        glDeleteShader(f);
        if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) {
            String log = glGetProgramInfoLog(program);
            glDeleteProgram(program);
            program = 0;
            throw new IllegalStateException("held item shader: " + log);
        }
        uViewProjection = glGetUniformLocation(program, "uMVPMatrix");
        uModel = glGetUniformLocation(program, "uModelMatrix");
    }

    private static int shader(int type, String src) {
        int s = glCreateShader(type);
        glShaderSource(s, src);
        glCompileShader(s);
        if (glGetShaderi(s, GL_COMPILE_STATUS) == GL_FALSE) {
            String log = glGetShaderInfoLog(s);
            glDeleteShader(s);
            throw new IllegalStateException("held item shader: " + log);
        }
        return s;
    }

    @Override
    public void close() {
        if (renderer != null) renderer.close();
        renderer = null;
        if (program != 0) glDeleteProgram(program);
        program = 0;
    }
}
