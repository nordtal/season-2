#version 330
#extension GL_ARB_separate_shader_objects : require

// Vanilla 26.3 core/item.vsh plus four outputs for the Nordtal border wall. Every Nordtal line is
// marked "nordtal"; the rest is vanilla, unchanged.

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:globals.glsl> // nordtal: CameraBlockPos, CameraOffset
#include <nordtal:wall_marker.glsl> // nordtal

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV1;
layout(location = 4) in ivec2 UV2;
#ifdef GLINT_SPECIAL
layout(location = 5) in vec2 UV3;
#endif
layout(location = 6) in vec3 Normal;

uniform sampler2D Sampler0; // nordtal: the texel at the vertex tells which end of a panel it is

#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
#endif
layout(location = 2) out vec4 vertexColor;
#ifndef OIT_ALPHA_ONLY
layout(location = 3) out vec4 lightMapColor;
layout(location = 4) out vec4 overlayColor;
#endif

layout(location = 5) out vec2 texCoord0;
#ifdef GLINT
layout(location = 6) out vec2 texCoordGlint;
#endif

// nordtal: x = blocks along the wall, y = world height in blocks, zw = horizontal offset from the camera.
layout(location = 7) out vec4 wallCoord;
// nordtal: the vertex seen from the camera, in blocks: x along the wall, y up, z at a right angle to the wall.
layout(location = 8) out vec3 wallView;
// nordtal: x = ground under the panel in blocks, or below -100000 when unknown, y = rise tilted across seams.
layout(location = 9) out vec2 wallGround;
// nordtal: x = 1 at the panel's upper end and 0 at its lower end, y = x times the upper end's height,
// z = 1 - x times the lower end's, so a fragment divides both heights out again.
layout(location = 10) out vec3 wallSpan;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    #ifndef OIT_ALPHA_ONLY
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    #endif
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, Color);
    #ifndef OIT_ALPHA_ONLY
    lightMapColor = sample_lightmap(Sampler2, UV2);
    overlayColor = texelFetch(Sampler1, UV1, 0);
    #endif

    texCoord0 = UV0;
    #ifdef GLINT
    #ifdef GLINT_SPECIAL
    texCoordGlint = (TextureMat * vec4(UV3, 0.0, 1.0)).xy;
    #else
    texCoordGlint = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
    #endif
    #endif

    // nordtal: Position is relative to the camera on the world's axes (the fog functions rely on that
    // too), and the camera is at CameraBlockPos - CameraOffset, as core/terrain.vsh shows. The wall's
    // direction is the horizontal tangent of the face, with one sign for both faces of a panel, so
    // both sides and all panels of one edge share one pattern that stays where it is in the world.
    vec2 tangent = vec2(-Normal.z, Normal.x);
    if (tangent.x < -0.0001 || (abs(tangent.x) <= 0.0001 && tangent.y < 0.0)) {
        tangent = -tangent;
    }
    vec3 world = (Position - CameraOffset) + vec3(CameraBlockPos);
    wallCoord = vec4(dot(world.xz, tangent), world.y, Position.xz);
    // nordtal: all three are linear in Position, so they are exact between the vertices
    wallView = vec3(dot(Position.xz, tangent), Position.y, dot(Position.xz, vec2(tangent.y, -tangent.x)));
    // nordtal: the server packs 24 bits into Color.rgb:
    // 9 bits for ground + 64, 5 bits for rise, 5 bits for left seam delta + 15, 5 bits for right seam delta + 15.
    ivec3 channel = ivec3(round(Color.rgb * 255.0));
    bool unknown = all(equal(channel, ivec3(255)));
    int ground = channel.r << 16 | channel.g << 8 | channel.b;
    int foot = (ground >> 15) - 64;
    int rise = (ground >> 10) & 31;
    int leftDelta = ((ground >> 5) & 31) - 15;
    int rightDelta = (ground & 31) - 15;
    bool sameDir = dot(vec2(Normal.z, -Normal.x), tangent) > 0.0;
    bool plusTangent = ((gl_VertexIndex & 2) != 0) == sameDir;
    float slopeOffset = plusTangent ? 0.5 * float(rightDelta) : 0.5 * float(leftDelta);
    wallGround = unknown ? vec2(-1000000.0, 0.0) : vec2(float(foot), float(rise) + slopeOffset);
    // nordtal: a vertex sits on a corner of its texture, so one of the four texels around it is the
    // panel's own, and that texel's alpha names the end. Any other item has no marker and no span.
    ivec2 atlas = textureSize(Sampler0, 0);
    vec2 corner = UV0 * vec2(atlas);
    wallSpan = vec3(0.0);
    for (int i = 0; i < 4; i++) {
        ivec2 at = clamp(ivec2(floor(corner + vec2(i & 1, i >> 1) - 0.5)), ivec2(0), atlas - 1);
        vec4 texel = texelFetch(Sampler0, at, 0);
        if (channel == WALL_FALLBACK_TINT && wallIsFallback(texel)) {
            // nordtal: this shader draws the wall itself, so the fallback's face goes at no fragment cost
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            return;
        }
        if (wallLook(texel) != WALL_NONE) {
            float upper = texel.a > WALL_UPPER ? 1.0 : 0.0;
            wallSpan = vec3(upper, upper * world.y, (1.0 - upper) * world.y);
        }
    }
}
