package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.rendering.shaders.ShaderProgram;

/** Depth of plain positions (attribute 0), for tests that draw shapes of their own into the engine's shadow layers. */
final class DepthShader {
    private DepthShader() {
    }

    static ShaderProgram create() {
        ShaderProgram shader = new ShaderProgram();
        shader.createVertexShader("""
                #version 330 core
                layout (location = 0) in vec3 position;
                uniform mat4 u_lightViewProj;
                void main() { gl_Position = u_lightViewProj * vec4(position, 1.0); }
                """);
        shader.createFragmentShader("#version 330 core\nvoid main() {}\n");
        shader.link();
        shader.createUniform("u_lightViewProj");
        return shader;
    }
}
