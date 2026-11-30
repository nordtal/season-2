// The border wall's markers, shared by core/item.vsh and core/item.fsh.
// Each wall lookup texture (nordtal:item/border/field, nether, end) is a 128x128 RGBA tile whose four
// corner texels carry its dimension marker: #4A63D9 for Overworld, #D9634A for Nether, #9A4AD9 for End.
// Interior texels hold white noise (R) and two tileable smooth value noises (G, B). Upper half alpha is
// 2/255 and lower half alpha is 1/255 so the panel draws translucent, Iris discards layer0, and item.vsh
// tells which end of a panel each vertex is.
const vec3 WALL_MARKER = vec3(74.0, 99.0, 217.0) / 255.0;
const vec3 WALL_MARKER_NETHER = vec3(217.0, 99.0, 74.0) / 255.0;
const vec3 WALL_MARKER_END = vec3(154.0, 74.0, 217.0) / 255.0;

// Fallback body, top, fade and star tiles carry a visible body-palette marker (or alpha 1/255 on
// transparent top corners) at every 16px lane corner and the constant tint WALL_FALLBACK_TINT.
// The shared particle sheet carries white alpha 1/255 at every lane corner and one dimension tint.
const vec3 WALL_FB_FIELD = vec3(52.0, 90.0, 181.0) / 255.0;
const vec3 WALL_FB_NETHER = vec3(112.0, 52.0, 43.0) / 255.0;
const vec3 WALL_FB_END = vec3(70.0, 58.0, 127.0) / 255.0;
const vec3 WALL_FB_PARTICLE = vec3(240.0, 245.0, 254.0) / 255.0;

const ivec3 WALL_FALLBACK_TINT = ivec3(254, 255, 253);
const ivec3 WALL_PARTICLE_SNOW_TINT = ivec3(240, 245, 254);
const ivec3 WALL_PARTICLE_NETHER_TINT = ivec3(226, 164, 117);
const ivec3 WALL_PARTICLE_END_TINT = ivec3(168, 156, 221);

const float WALL_UPPER = 1.5 / 255.0;
const int WALL_LUT_SIZE = 128;

const int WALL_NONE = 0;
const int WALL_SNOW = 1;
const int WALL_NETHER = 2;
const int WALL_END = 3;

bool wallIsMarker(vec4 texel, vec3 marker) {
    return texel.a > 0.002 && all(lessThan(abs(texel.rgb - marker), vec3(0.0019)));
}

bool wallIsFallbackTint(ivec3 channel) {
    return channel == WALL_FALLBACK_TINT
        || channel == WALL_PARTICLE_SNOW_TINT
        || channel == WALL_PARTICLE_NETHER_TINT
        || channel == WALL_PARTICLE_END_TINT;
}

bool wallIsBodyCorner(vec4 texel, vec3 marker, float solidAlpha) {
    bool okAlpha = (texel.a > 0.002 && texel.a < WALL_UPPER) || abs(texel.a - solidAlpha) < 0.0019;
    return okAlpha && all(lessThan(abs(texel.rgb - marker), vec3(0.0019)));
}

// core/item.vsh drops every vertex that carries both a fallback tint and its matching lane-corner marker.
bool wallIsFallback(ivec3 channel, vec4 texel) {
    if (channel == WALL_FALLBACK_TINT) {
        return wallIsBodyCorner(texel, WALL_FB_FIELD, 148.0 / 255.0)
            || wallIsBodyCorner(texel, WALL_FB_NETHER, 146.0 / 255.0)
            || wallIsBodyCorner(texel, WALL_FB_END, 146.0 / 255.0);
    }
    return texel.a > 0.002 && texel.a < WALL_UPPER
        && all(lessThan(abs(texel.rgb - WALL_FB_PARTICLE), vec3(0.0019)));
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
