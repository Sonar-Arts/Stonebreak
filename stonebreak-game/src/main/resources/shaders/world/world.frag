#version 330 core
in vec2 outTexCoord;
in vec3 outNormal;
in vec3 fragPos;
in vec3 v_modelLinearPos;
in float v_isWater;
in float v_isAlphaTested;
in float v_isTranslucent;
in float v_light;
in float v_layer;
in float v_viewDepth;
layout(location = 0) out vec4 fragColor;
// The engine post stack's ambient capture (OpenMason #127): location 1, a draw buffer only while
// WorldRenderer captures the opaque terrain for ambient occlusion.
#include "/shaders/postfx/ambient_out.glsl"

#include "/shaders/shadow/csm_uniforms.glsl"
#include "/shaders/lighting/point_lights.glsl"
#include "/shaders/lighting/far_lights.glsl"
#include "/shaders/shadow/csm_functions.glsl"
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shadow.glsl"
// Ice and glass draw after the clouds are composited; this keeps them behind them.
#include "/shaders/clouds/clouds_in_front.glsl"
// The engine's fog model, with the Shade's ground fog as its host layer.
#define MASON_FOG_HOST_LAYER
#include "/shaders/atmosphere/fog.glsl"
#include "/shaders/world/ground_fog.glsl"

uniform sampler2D texture_sampler;
// Block texture array — sampled when u_useTextureArray is true.
uniform sampler2DArray block_sampler;
uniform bool u_useTextureArray;
// >=0 overrides the per-vertex layer (used by flat UI quads).
uniform float u_layerOverride;
// Forces alpha-test discard regardless of the per-vertex flag.
uniform bool u_forceAlphaTest;
uniform vec4 u_color;
uniform bool u_useSolidColor;
uniform bool u_isText;
uniform bool u_isUIElement;
uniform int u_renderPass;
uniform vec3 u_cameraPos;
uniform float u_underwaterFogDensity;
uniform vec3 u_underwaterFogColor;
uniform float u_ambientLight;
uniform vec3 u_sunDirection;   // the key light: the sun by day, the moon by night
uniform vec3 u_keyLight;       // its colour × strength: white by day, faint blue moonlight
uniform vec3 u_viewPos;
uniform float u_playerLight;
// Held blocks (DropRenderer): their hand meshes have no normals or per-vertex light. u_derivedNormals takes the face
// normal from screen-space derivatives of the position (flat faces, facing the viewer) - of v_modelLinearPos, the
// same derivatives without the model's translation: render Y is not rebased, so fragPos.y is the absolute altitude,
// and high up its float steps (3e-5 above y 256, 6e-5 above 512) were a large share of the first-person block's
// per-pixel step (pulled 0.2 toward the eye), speckling its light every frame. u_lightAt >= 0 replaces the
// per-vertex light with one probe at the block. Both off (false / -1) for everything else.
uniform bool u_derivedNormals;
uniform float u_lightAt;
// On while the opaque terrain is captured for ambient occlusion: write the ambient share to location 1.
uniform bool u_ambientCapture;
// FastLOD crossfade opacity (1.0 = solid). <1 engages the
// screen-door dither below so LOD nodes dissolve over/under the
// native chunk mesh without blending or depth artifacts.
uniform float u_lodFade;
// Ground fog taken at one render-space point rather than per fragment (DropRenderer).
uniform bool u_groundFogAtPoint;
uniform vec3 u_groundFogPoint;
// Dev cost probe (WorldRenderer.DEBUG_SHADE): 1 no cloud shadow, 2 no sun cascades, 4 no torch lights, 8 texture only.
uniform int u_debugShade;

// 4x4 Bayer thresholds for the LOD crossfade dither.
const float LOD_BAYER[16] = float[16](
     0.0,  8.0,  2.0, 10.0,
    12.0,  4.0, 14.0,  6.0,
     3.0, 11.0,  1.0,  9.0,
    15.0,  7.0, 13.0,  5.0);

void main() {
    masonAmbientOut = vec4(0.0);  // nothing captured unless the lit opaque path below says otherwise
    // FastLOD crossfade: per-pixel screen-door discard. Only LOD
    // node draws ever set u_lodFade below 1.0, so this costs one
    // coherent branch for all other geometry. Covers the LOD
    // water branch too — sea sheets fade with their node.
    if (u_lodFade < 1.0) {
        int di = (int(gl_FragCoord.y) & 3) * 4 + (int(gl_FragCoord.x) & 3);
        if (u_lodFade < (LOD_BAYER[di] + 0.5) / 16.0) discard;
    }
    if (u_isText) {
        float alpha = texture(texture_sampler, outTexCoord).a;
        fragColor = vec4(u_color.rgb, u_color.a * alpha);
    } else if (u_useSolidColor) {
        // Voxelized held sprites draw per-voxel solid colors — darken
        // by player world light so held tools fade out in caves too.
        float playerFactor = (u_playerLight >= 0.0)
            ? mix(0.30, 1.0, u_playerLight)
            : 1.0;
        fragColor = vec4(u_color.rgb * playerFactor, u_color.a);
    } else {
        float arrayLayer = (u_layerOverride >= 0.0) ? u_layerOverride : v_layer;
        vec4 textureColor = u_useTextureArray
            ? texture(block_sampler, vec3(outTexCoord, arrayLayer))
            : texture(texture_sampler, outTexCoord);
        float sampledAlpha = textureColor.a;

        // UI elements get simple flat lighting. When u_playerLight is set
        // (first-person arm / held item in the world), scale brightness by
        // the player's current world light so the arm darkens in caves.
        if (u_isUIElement) {
            float playerWorldFactor = (u_playerLight >= 0.0)
                ? mix(0.30, 1.0, u_playerLight)
                : 1.0;
            float brightness = 0.9 * playerWorldFactor;

            if (v_isAlphaTested > 0.5 || u_forceAlphaTest) {
                if (sampledAlpha < 0.1) discard;
                fragColor = vec4(textureColor.rgb * brightness, 1.0);
            } else if (v_isTranslucent > 0.5) {
                if (u_renderPass == 0) discard;
                else fragColor = vec4(textureColor.rgb * brightness, sampledAlpha);
            } else {
                if (u_renderPass == 0) fragColor = vec4(textureColor.rgb * brightness, 1.0);
                else discard;
            }
            return;
        }

        if ((u_debugShade & 16) != 0 && u_playerLight < 0.0) {
            // dev check of the cloud-shadow column cache: R = |cached - exact| x 10, G = 0 (marks terrain pixels in a
            // screenshot: no sky, cloud or water pixel has G = 0), B = the exact shadow
            float exact = cloudShadowExact(fragPos), cached = cloudShadow(fragPos);
            if (u_renderPass != 0) discard;
            fragColor = vec4(clamp(abs(cached - exact) * 10.0, 0.0, 1.0), 0.0, exact, 1.0);
            return;
        }
        if ((u_debugShade & 8) != 0) {   // dev cost probe: texture only (cutouts and translucency not handled)
            if (u_renderPass != 0) discard;
            fragColor = vec4(textureColor.rgb, 1.0);
            return;
        }

        // --- Phong Lighting Model for World Objects ---
        // (FastLOD water sheets no longer render through this
        // shader — they have their own mesh drawn by the
        // dedicated WaterRenderer, same as native water.)
        vec3 norm = u_derivedNormals
                ? normalize(cross(dFdx(v_modelLinearPos), dFdy(v_modelLinearPos)))
                : normalize(outNormal);
        vec3 lightDir = normalize(u_sunDirection);
        vec3 viewDir = normalize(u_viewPos - fragPos);

        // Ambient component (base lighting from sky/environment)
        float ambientStrength = u_ambientLight * 0.4; // Scale down ambient
        vec3 ambient = ambientStrength * textureColor.rgb;

        // Cascaded sun-shadow visibility — attenuates direct light only
        // (diffuse + specular); ambient stays so shadows never go black.
        // Player-held geometry (u_playerLight >= 0) renders in arm-local
        // coordinates, so its fragPos is meaningless in light space — skip.
        // Clouds dim the same direct light: thin cover only partly, storm
        // towers almost entirely (Beer-Lambert through the column above).
        float shadowFactor = (u_playerLight >= 0.0)
            ? 1.0
            : ((u_debugShade & 2) != 0 ? 1.0 : csmShadowFactor(fragPos, norm, v_viewDepth))
              * ((u_debugShade & 1) != 0 ? 1.0 : cloudShadow(fragPos));

        // Diffuse component (directional sunlight)
        float diff = max(dot(norm, lightDir), 0.0);
        // Only apply full diffuse during daytime
        float diffuseStrength = 0.6 * u_ambientLight;
        vec3 diffuse = diff * diffuseStrength * shadowFactor * u_keyLight * textureColor.rgb;

        // Specular component (shiny highlights)
        float specularStrength = 0.3;
        vec3 halfwayDir = normalize(lightDir + viewDir);
        float spec = pow(max(dot(norm, halfwayDir), 0.0), 32.0);
        // Only ice gets strong specular (water has its own shader now)
        float specularIntensity = (v_isTranslucent > 0.5) ? 0.5 : 0.1;
        vec3 specular = specularIntensity * spec * specularStrength * u_ambientLight * shadowFactor * u_keyLight;

        // Combine lighting components
        vec3 result = ambient + diffuse + specular;
        // Ambient capture: the same light without the ambient term, carried through every step after
        // (world light, torches, fog), so the ambient share of the final colour is the difference.
        bool captureAmbient = u_ambientCapture && u_renderPass == 0 && u_playerLight < 0.0
                && !u_groundFogAtPoint;
        vec3 lessAmbient = diffuse + specular;

        // World light — per-vertex by default. Player-held geometry (arm, held item)
        // overrides via u_playerLight so it shades with whatever cell the player is in.
        float worldLight = (u_playerLight >= 0.0) ? u_playerLight
                : (u_lightAt >= 0.0 ? u_lightAt : clamp(v_light, 0.0, 1.0));
        // Linear ramp with a 30% floor: per-vertex shadow values already
        // encode sky × AO, and real sun shadows now come from the shadow
        // map — the baked term only needs to suggest occlusion, so keep
        // it light or the two stack into pitch-black corners.
        float worldLightFactor = mix(0.30, 1.0, worldLight);
        result *= worldLightFactor;
        lessAmbient *= worldLightFactor;

        // Dynamic point lights (torches) add on top of the baked/sun terms so
        // they light caves and night. Player-held geometry has no world-space
        // fragPos; it is lit through u_playerLight instead.
        if (u_playerLight < 0.0 && (u_debugShade & 4) == 0) {
            float torchWeight = pointLightWeight(u_ambientLight, worldLight, shadowFactor);
            vec3 torch = pointLightContribution(fragPos, norm, torchWeight)
                    + farLightContribution(fragPos, norm, torchWeight);
            result = applyPointLight(result, textureColor.rgb, torch);
            if (captureAmbient) lessAmbient = applyPointLight(lessAmbient, textureColor.rgb, torch);
        }

        if (v_isAlphaTested > 0.5 || u_forceAlphaTest) {
            if (sampledAlpha < 0.1) {
                discard;
            }
            // Always render alpha-tested blocks in opaque pass, discard in transparent
            if (u_renderPass == 0) {
                fragColor = vec4(result, 1.0);
            } else {
                discard;
            }
        } else if (v_isTranslucent > 0.5) {
            // Translucent blocks (e.g. ice): rendered in transparent
            // pass only, depth-write ON so they occlude distant
            // translucents. Water no longer renders through this
            // shader — it has its own mesh + WaterRenderer pass.
            if (u_renderPass == 0) {
                discard;
            } else {
                fragColor = vec4(result, sampledAlpha);
            }
        } else {
            // Regular opaque blocks are rendered in opaque pass only
            if (u_renderPass == 0) {
                fragColor = vec4(result, 1.0);
            } else {
                discard;
            }
        }

        // Everything between the eye and the fragment, in one call (engine /shaders/atmosphere/fog.glsl,
        // its values in the MasonFog block): the height haze, rain and snow, the far LOD ring's
        // dissolve into the sky behind it, and the Shade's ground fog on top (ground_fog.glsl's host
        // layer). Skipped for player-held geometry (arm-local fragPos).
        if (!u_isUIElement && u_playerLight < 0.0) {
            fragColor.rgb = masonApplyFog(fragColor.rgb, fragPos - u_viewPos);
            if (captureAmbient) lessAmbient = masonApplyFog(lessAmbient, fragPos - u_viewPos);
            // Only the translucent pass turns this on (WorldRenderer).
            fragColor.rgb = behindClouds(fragColor.rgb, u_viewPos, fragPos);
        }

        // Apply underwater fog effect if not UI element and fog density > 0
        if (!u_isUIElement && u_underwaterFogDensity > 0.0) {
            float distance = length(fragPos - u_cameraPos);
            float fogFactor = exp(-u_underwaterFogDensity * distance);
            fogFactor = clamp(fogFactor, 0.0, 1.0);

            // Blend fragment color with fog color, preserving alpha
            fragColor = mix(vec4(u_underwaterFogColor, fragColor.a), fragColor, fogFactor);
            if (captureAmbient) lessAmbient = mix(u_underwaterFogColor, lessAmbient, fogFactor);
        }
        if (captureAmbient) masonWriteAmbient(fragColor.rgb - lessAmbient);
    }

    // Drops and held items (DropRenderer): their model rides in viewMatrix, so
    // fragPos is model-local; they are fogged at their centre instead.
    if (u_groundFogAtPoint) {
        fragColor.rgb = applyGroundFog(fragColor.rgb, u_viewPos, u_groundFogPoint - u_viewPos);
    }
}
