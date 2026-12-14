#version 330
#extension GL_ARB_separate_shader_objects : require

// Vanilla 26.3 core/item.vsh plus outputs for the Nordtal border wall. Every Nordtal line is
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
// nordtal: x = foot in blocks (-99999 deep cliff, <-500000 unknown), y = smoothed top tilted across seams.
layout(location = 9) out vec2 wallGround;
// nordtal: x = 1 at the panel's upper end and 0 at its lower end, y = x times the upper end's height,
// z = 1 - x times the lower end's, so a fragment divides both heights out again.
layout(location = 10) out vec3 wallSpan;
// nordtal: x = look ID (bits 0..3) | underground (bit 4) | dynamic stub (bit 5) | seam deltas (bits 6..15) | bottom (bits 16..23), yz = LUT origin.
layout(location = 11) flat out ivec3 wallMeta;
// nordtal: signed world offset in blocks along the wall tangent for dynamic 1-column stubs ([-2, +2], 0 otherwise).
layout(location = 12) out float wallLocalX;

void main() {
    // nordtal: identify fallback strips (dropped off-screen) and field strip slivers (widened before projection) first.
    ivec3 channel = ivec3(round(Color.rgb * 255.0));
    bool fallbackTint = wallIsFallbackTint(channel);
    int wallLookId = WALL_NONE;
    ivec2 wallLutOrigin = ivec2(0);
    float wallUpper = 0.0;
    bool wallRightU = false;
    bool wallDynamic = false;
    int wallRealBottomIdx = 0;
    int wallMode = 0;
    // nordtal: field strips encode underground mode, dynamic stub flag and 4-block lower bound in UV2 with block light >= 1.
    if (fallbackTint) {
        ivec2 atlas = textureSize(Sampler0, 0);
        vec2 corner = UV0 * vec2(atlas);
        for (int i = 0; i < 4; i++) {
            ivec2 at = clamp(ivec2(floor(corner + vec2(i & 1, i >> 1) - 0.5)), ivec2(0), atlas - 1);
            vec4 texel = texelFetch(Sampler0, at, 0);
            if (wallIsFallback(channel, texel)) {
                // nordtal: this shader draws the wall itself, so the fallback's face goes at no fragment cost
                #ifndef OIT_ALPHA_ONLY
                sphericalVertexDistance = 0.0;
                cylindricalVertexDistance = 0.0;
                lightMapColor = vec4(0.0);
                overlayColor = vec4(0.0);
                #endif
                texCoord0 = vec2(0.0);
                #ifdef GLINT
                texCoordGlint = vec2(0.0);
                #endif
                vertexColor = vec4(0.0);
                wallCoord = vec4(0.0);
                wallView = vec3(0.0);
                wallGround = vec2(0.0);
                wallSpan = vec3(0.0);
                wallMeta = ivec3(WALL_NONE, 0, 0);
                wallLocalX = 0.0;
                gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                return;
            }
        }
    }
    if (UV2.x >= 16) {
        // nordtal: strip faces inset UVs by half a texel so each corner samples its own encoded marker
        ivec2 atlas = textureSize(Sampler0, 0);
        ivec2 at = clamp(ivec2(floor(UV0 * vec2(atlas))), ivec2(0), atlas - 1);
        vec4 texel = texelFetch(Sampler0, at, 0);
        int look = wallLook(texel);
        int cornerBits = int(round(texel.a * 255.0)) - 1;
        if (look != WALL_NONE && cornerBits >= 0 && cornerBits <= 3) {
            bool isRightU = (cornerBits & 1) != 0;
            bool isUpper = (cornerBits & 2) != 0;
            ivec2 origin = at - ivec2(isRightU ? (WALL_LUT_SIZE - 1) : 0, isUpper ? 0 : (WALL_LUT_SIZE - 1));
            if (all(greaterThanEqual(origin, ivec2(0))) && all(lessThanEqual(origin + WALL_LUT_SIZE, atlas))) {
                int code = ((UV2.x >> 4) - 1) * 16 + (UV2.y >> 4);
                if (code <= 1) {
                    wallMode = code;
                } else if (code <= 120) {
                    wallMode = 0;
                    wallDynamic = true;
                    wallRealBottomIdx = code - 2;
                } else {
                    wallMode = 1;
                    wallDynamic = true;
                    wallRealBottomIdx = code - 121;
                }
                wallRightU = isRightU;
                wallUpper = isUpper ? 1.0 : 0.0;
                wallLookId = look;
                wallLutOrigin = origin;
            }
        }
    }

    // nordtal: normalize the horizontal tangent safely so vertical normals on ordinary items never produce NaN.
    vec2 rawTangent = vec2(-Normal.z, Normal.x);
    vec2 tangent = rawTangent * inversesqrt(max(dot(rawTangent, rawTangent), 1e-8));
    if (tangent.x < -0.0001 || (abs(tangent.x) <= 0.0001 && tangent.y < 0.0)) {
        tangent = -tangent;
    }
    bool sameDir = dot(vec2(Normal.z, -Normal.x), tangent) > 0.0;
    bool plusTangent = wallRightU == sameDir;

    // nordtal: widen 0.001-block slivers to 1.0 block (static) or 4.0 blocks (dynamic 1-column stub clipped in item.fsh).
    vec3 pos = Position;
    if (wallLookId != WALL_NONE) {
        float halfWiden = wallDynamic ? 1.9995 : 0.4995;
        pos.xz += tangent * (plusTangent ? halfWiden : -halfWiden);
    }
    wallLocalX = wallDynamic ? (plusTangent ? 2.0 : -2.0) : 0.0;

    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);

    #ifndef OIT_ALPHA_ONLY
    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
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

    vec3 world = (pos - CameraOffset) + vec3(CameraBlockPos);
    wallCoord = vec4(dot(world.xz, tangent), world.y, pos.xz);
    // nordtal: all three are linear in pos, so they are exact between the vertices
    wallView = vec3(dot(pos.xz, tangent), pos.y, dot(pos.xz, vec2(tangent.y, -tangent.x)));
    // nordtal: unpack 11-bit topQ above -64, 3-bit 4-block foot drop (7 extends to bottom), and 5-bit left/right seam deltas.
    bool unknown = all(equal(channel, ivec3(255)));
    int groundBits = channel.r << 16 | channel.g << 8 | channel.b;
    int topQ = (groundBits >> 13) & 2047;
    int footDrop = (groundBits >> 10) & 7;
    int leftBits = (groundBits >> 5) & 31;
    int rightBits = groundBits & 31;
    int leftQ = leftBits - 15;
    int rightQ = rightBits - 15;
    float topBase = float(topQ) * 0.25 - 64.0;
    float slopeOffset = wallDynamic ? 0.0 : (plusTangent ? 0.5 * float(rightQ) : 0.5 * float(leftQ)) * 0.25;
    float footVal = footDrop == 7 ? -99999.0 : (topBase - float(footDrop) * 4.0);
    wallGround = unknown ? vec2(-1000000.0, 0.0) : vec2(footVal, topBase + slopeOffset);
    wallSpan = wallLookId != WALL_NONE
        ? vec3(wallUpper, wallUpper * world.y, (1.0 - wallUpper) * world.y)
        : vec3(0.0);
    int metaFlags = wallLookId | (wallMode << 4);
    if (wallDynamic) {
        metaFlags |= (1 << 5) | (leftBits << 6) | (rightBits << 11) | (wallRealBottomIdx << 16);
    }
    wallMeta = ivec3(metaFlags, wallLutOrigin);
}
