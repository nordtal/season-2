// The border wall's markers, shared by core/item.vsh and core/item.fsh.
// Every texel of a wall's texture is its marker and is not a colour drawn: nordtal:item/border/field is
// #4A63D9, one step beside the brand blue #4A63D8, nordtal:item/border/nether is #D9634A and
// nordtal:item/border/end is #9A4AD9. The server picks the model by the world's environment, so the
// marker names the dimension. No texture of Minecraft 26.3 or of the pack holds a marker. Its alpha
// stays below 1, so the client draws the panel as translucent and blends the field. A texture's
// upper half has alpha 2 of 255 and its lower half 1, so a vertex knows which end of the panel it is.
const vec3 WALL_MARKER = vec3(74.0, 99.0, 217.0) / 255.0;
const vec3 WALL_MARKER_NETHER = vec3(217.0, 99.0, 74.0) / 255.0;
const vec3 WALL_MARKER_END = vec3(154.0, 74.0, 217.0) / 255.0;
const vec3 WALL_MARKER_FALLBACK = vec3(74.0, 99.0, 218.0) / 255.0;
const ivec3 WALL_FALLBACK_TINT = ivec3(254, 255, 253);
const float WALL_UPPER = 1.5 / 255.0;

const int WALL_NONE = 0;
const int WALL_SNOW = 1;
const int WALL_NETHER = 2;
const int WALL_END = 3;

bool wallIsMarker(vec4 texel, vec3 marker) {
    return texel.a > 0.002 && all(lessThan(abs(texel.rgb - marker), vec3(0.0019)));
}

// The fallback is the textured wall a shader pack draws, since a shader pack replaces core/item. Each of its faces has
// this texel in every corner, invisible at alpha 1 of 255, and the tint WALL_FALLBACK_TINT. core/item.vsh drops a
// vertex that has both. The tint keeps a vertex of another item, whose sprite touches that corner in the atlas.
bool wallIsFallback(vec4 texel) {
    return texel.a > 0.002 && texel.a < WALL_UPPER && all(lessThan(abs(texel.rgb - WALL_MARKER_FALLBACK), vec3(0.0019)));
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
