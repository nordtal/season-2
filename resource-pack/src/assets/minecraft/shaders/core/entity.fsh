#version 330
#extension GL_ARB_separate_shader_objects : require

#ifdef GLINT
#include <minecraft:globals.glsl>
#endif
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
#include <nordtal:rig_fragment.glsl> // rig

uniform sampler2D Sampler0;

#ifdef DISSOLVE
uniform sampler2D DissolveMaskSampler;
#endif

#ifdef GLINT
uniform sampler2D GlintSampler;
#endif

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
#ifdef PER_FACE_LIGHTING
layout(location = 2) in vec4 vertexPerFaceColorBack;
layout(location = 3) in vec4 vertexPerFaceColorFront;
#else
layout(location = 2) in vec4 vertexColor;
#endif

#ifndef EMISSIVE
layout(location = 4) in vec4 lightMapColor;
layout(location = 11) in vec4 rigLightMapColor; // rig
#endif

#ifndef NO_OVERLAY
layout(location = 5) in vec4 overlayColor;
#endif

layout(location = 6) in vec2 texCoord0;
#ifdef GLINT
layout(location = 7) in vec2 texCoordGlint;
#endif

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

vec4 calculateFinalColor(vec4 color, bool rigConfirmed) { // rig
    #ifndef NO_OVERLAY
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    #endif

    #ifndef EMISSIVE
    color *= rigConfirmed ? rigLightMapColor : lightMapColor; // rig
    #endif

    #ifdef GLINT
    vec4 glintColor = GlintAlpha * texture(GlintSampler, texCoordGlint);
    // Matches BlendFuntion.GLINT
    color.rgb += glintColor.rgb * glintColor.rgb;
    #endif

    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    vec4 fogColor = vec4(FogColor.rgb * color.a, FogColor.a);
    #else
    vec4 fogColor = FogColor;
    #endif

    return apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
}

void main() {
    bool rigConfirmed = rigCode >= 0 && (gl_FrontFacing != (dot(rigViewNormal, rigViewPos) < 0.0)); // rig
    vec4 color = rigConfirmed ? rigColor(Sampler0, texCoord0) : texture(Sampler0, texCoord0); // rig
    // On Mesa radeonsi a discard of rig fragments in the passes of improved transparency drops other fragments of
    // the same draw, in blocks of pixels and in single passes. There an empty rig fragment stays and writes what
    // leaves the target of each pass unchanged. // rig
    bool rigEmpty = rigConfirmed && color.a < RIG_CUTOUT; // rig
    #ifdef OIT // rig
    if (rigEmpty) { // rig
        color = vec4(0.0); // rig
    } // rig
    #else // rig
    if (rigEmpty) { // rig
        discard; // rig
    } // rig
    #endif // rig

    #ifdef OIT_ADDITIVE
    color.a = min(0.99, color.a);
    #endif

    #ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT && !rigEmpty) { // rig
        discard;
    }
    #endif

    #ifdef PER_FACE_LIGHTING
    vec4 faceVertexColor = (gl_FrontFacing != rigConfirmed) ? vertexPerFaceColorFront : vertexPerFaceColorBack; // rig
    #else
    vec4 faceVertexColor = vertexColor;
    #endif

    #ifdef DISSOLVE
    if (faceVertexColor.a < texture(DissolveMaskSampler, texCoord0).a) {
        discard;
    }
    // The dissolve effect entirely replaces translucency
    faceVertexColor.a = 1.0;
    #endif

    color *= faceVertexColor * ColorModulator;

    #ifdef GLINT
    color.a = max(color.a, GlintAlpha);
    #endif

    #ifdef OIT_ALPHA_ONLY
    #ifdef OIT_DEPTH_BOUNDS // rig
    if (rigEmpty) { // rig
        fragColor = RIG_NO_BOUNDS; // rig
        return; // rig
    } // rig
    #endif // rig
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    fragColor = calculateFinalColor(color, rigConfirmed); // rig
    #endif
}
