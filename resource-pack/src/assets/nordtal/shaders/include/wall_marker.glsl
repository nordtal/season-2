// The border wall's markers, shared by core/item.vsh and core/item.fsh.
// Each wall lookup texture (nordtal:item/border/field, nether, end) is a 128x128 RGBA tile whose four
// corner texels carry its dimension marker: #4A63D9 for Overworld, #D9634A for Nether, #9A4AD9 for End.
// Interior texels hold white noise (R) and two tileable smooth value noises (G, B). Corner alpha encodes
// the quad corner bits ((upper << 1) | rightU) + 1: BL=1, BR=2, TL=3, TR=4 out of 255, so item.vsh
// identifies each vertex without gl_VertexIndex and shader packs still discard the 0.001-block sliver.
const vec3 WALL_MARKER = vec3(74.0, 99.0, 217.0) / 255.0;
const vec3 WALL_MARKER_NETHER = vec3(217.0, 99.0, 74.0) / 255.0;
const vec3 WALL_MARKER_END = vec3(154.0, 74.0, 217.0) / 255.0;

// Fallback body, top and fade tiles carry a body-palette marker at their local alpha (0 on transparent edges)
// at every lane corner and the constant tint WALL_FALLBACK_TINT.
// The particle sheets carry #F0F5FE at alpha 0 at every lane corner and one dimension tint.
// build-logic's BorderFallbacks writes these same values.
const vec3 WALL_FB_FIELD = vec3(98.0, 164.0, 254.0) / 255.0;
const vec3 WALL_FB_NETHER = vec3(255.0, 123.0, 21.0) / 255.0;
const vec3 WALL_FB_END = vec3(118.0, 98.0, 221.0) / 255.0;
const vec3 WALL_FB_PARTICLE = vec3(240.0, 245.0, 254.0) / 255.0;

const ivec3 WALL_FALLBACK_TINT = ivec3(254, 255, 253);
const ivec3 WALL_PARTICLE_SNOW_TINT = ivec3(184, 220, 255);
const ivec3 WALL_PARTICLE_NETHER_TINT = ivec3(255, 216, 160);
const ivec3 WALL_PARTICLE_END_TINT = ivec3(232, 226, 255);

const float WALL_UPPER = 1.5 / 255.0;
const int WALL_LUT_SIZE = 128;

const int WALL_NONE = 0;
const int WALL_SNOW = 1;
const int WALL_NETHER = 2;
const int WALL_END = 3;

bool wallIsMarker(vec4 texel, vec3 marker) {
    return texel.a > 0.002 && all(lessThan(abs(texel.rgb - marker), vec3(0.0019)));
}

bool wallIsFallbackRgb(vec4 texel, vec3 marker) {
    return all(lessThan(abs(texel.rgb - marker), vec3(0.0019)));
}

bool wallIsFallbackTint(ivec3 channel) {
    return channel == WALL_FALLBACK_TINT
        || channel == WALL_PARTICLE_SNOW_TINT
        || channel == WALL_PARTICLE_NETHER_TINT
        || channel == WALL_PARTICLE_END_TINT;
}

// core/item.vsh drops every vertex that carries both a fallback tint and its matching lane-corner marker.
bool wallIsFallback(ivec3 channel, vec4 texel) {
    if (channel == WALL_FALLBACK_TINT) {
        return wallIsFallbackRgb(texel, WALL_FB_FIELD)
            || wallIsFallbackRgb(texel, WALL_FB_NETHER)
            || wallIsFallbackRgb(texel, WALL_FB_END);
    }
    return texel.a < WALL_UPPER && wallIsFallbackRgb(texel, WALL_FB_PARTICLE);
}

// Which wall the texel marks: WALL_NONE for a texel of any other item.
int wallLook(vec4 texel) {
    if (wallIsMarker(texel, WALL_MARKER)) {
        return WALL_SNOW;
    }
    if (wallIsMarker(texel, WALL_MARKER_NETHER)) {
        return WALL_NETHER;
    }
    return wallIsMarker(texel, WALL_MARKER_END) ? WALL_END : WALL_NONE;
}
